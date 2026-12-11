package br.com.ricardo.arcondicionado.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Text
import br.com.ricardo.arcondicionado.AcMode
import br.com.ricardo.arcondicionado.AcStatus
import br.com.ricardo.arcondicionado.Connection
import br.com.ricardo.arcondicionado.DeviceUi
import br.com.ricardo.arcondicionado.FanSpeed
import kotlinx.coroutines.delay

/* Textos de apresentação (o protocolo continua nos enums de Models.kt) */

fun FanSpeed.title(): String = when (this) {
    FanSpeed.AUTO -> "Automático"
    FanSpeed.QUIET -> "Silencioso"
    else -> "Velocidade $short"
}

fun FanSpeed.barText(): String = when (this) {
    FanSpeed.AUTO -> "Auto"
    FanSpeed.QUIET -> "Silenc."
    else -> short
}

fun summary(device: DeviceUi, searching: Boolean): String {
    val s = device.status ?: return when (device.connection(searching)) {
        Connection.CONNECTING -> "Conectando..."
        else -> device.error ?: "Sem conexão"
    }
    val parts = buildList {
        if (s.mode.tempRange != null) add("${s.temperature}°")
        add(s.mode.label)
        add(if (s.power) "Ligado" else "Desligado")
    }
    return parts.joinToString(" · ")
}

/* ================================================================ Tela principal */

/** O que o aro está controlando na tela principal. */
enum class BezelTarget { TEMPERATURE, FAN }

/**
 * Página 1: controle. Página 2: ajustes (deslizar para a esquerda).
 * Toda regra de negócio fica no AcViewModel; aqui só entram dados e callbacks.
 */
@Composable
fun ControlPager(
    pagerState: PagerState,
    device: DeviceUi,
    searching: Boolean,
    multipleDevices: Boolean,
    onTempStep: (Int) -> Boolean,
    onFanStep: (Int) -> Boolean,
    onPower: () -> Unit,
    onMode: () -> Unit,
    onFanList: () -> Unit,
    onSwing: (horizontal: Boolean) -> Unit,
    onEco: () -> Unit,
    onTouchAdjust: () -> Unit,
    onRetry: () -> Unit,
    onDevices: () -> Unit,
    onCloud: () -> Unit,
    pagerModifier: Modifier = Modifier,
) {
    HorizontalPager(state = pagerState, modifier = pagerModifier.fillMaxSize()) { page ->
        when (page) {
            0 -> ControlPage(
                device = device,
                searching = searching,
                isCurrentPage = pagerState.currentPage == 0,
                onTempStep = onTempStep,
                onFanStep = onFanStep,
                onPower = onPower,
                onMode = onMode,
                onFanList = onFanList,
                onSwing = onSwing,
                onEco = onEco,
                onTouchAdjust = onTouchAdjust,
                onRetry = onRetry,
                pageCount = pagerState.pageCount,
            )
            else -> SettingsPage(
                device = device,
                searching = searching,
                multipleDevices = multipleDevices,
                onTouchAdjust = onTouchAdjust,
                onRetry = onRetry,
                onDevices = onDevices,
                onCloud = onCloud,
                pageCount = pagerState.pageCount,
            )
        }
    }
}

@Composable
private fun ControlPage(
    device: DeviceUi,
    searching: Boolean,
    isCurrentPage: Boolean,
    onTempStep: (Int) -> Boolean,
    onFanStep: (Int) -> Boolean,
    onPower: () -> Unit,
    onMode: () -> Unit,
    onFanList: () -> Unit,
    onSwing: (horizontal: Boolean) -> Unit,
    onEco: () -> Unit,
    onTouchAdjust: () -> Unit,
    onRetry: () -> Unit,
    pageCount: Int,
) {
    val status = device.status
    val connection = device.connection(searching)
    val focus = remember { FocusRequester() }

    // O aro precisa de foco; pedimos sempre que esta página volta a ficar visível.
    LaunchedEffect(isCurrentPage) { if (isCurrentPage) runCatching { focus.requestFocus() } }

    // Dica "Gire o aro" some sozinha depois de alguns segundos.
    var showHint by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(HINT_MS)
        showHint = false
    }

    // Toque na ventilação → o aro passa a escolher a velocidade (item fica azul).
    // Volta sozinho para a temperatura após alguns segundos sem mexer, ou com outro toque.
    var target by remember { mutableStateOf(BezelTarget.TEMPERATURE) }
    var fanTouches by remember { mutableIntStateOf(0) }
    LaunchedEffect(target, fanTouches) {
        if (target == BezelTarget.FAN) {
            delay(FAN_MODE_TIMEOUT_MS)
            target = BezelTarget.TEMPERATURE
        }
    }
    LaunchedEffect(status?.power) { if (status?.power != true) target = BezelTarget.TEMPERATURE }

    val rotaryEnabled = when (target) {
        BezelTarget.TEMPERATURE -> status?.canAdjustTemperature == true
        BezelTarget.FAN -> status?.power == true
    }

    RoundCanvas {
        Box(
            Modifier
                .fillMaxSize()
                .rotaryStepper(focus, enabled = rotaryEnabled) { delta ->
                    when (target) {
                        BezelTarget.TEMPERATURE -> onTempStep(delta)
                        BezelTarget.FAN -> onFanStep(delta).also { fanTouches++ }
                    }
                },
        ) {
            when {
                status == null && connection == Connection.CONNECTING ->
                    LoadingState(device.config.name, Modifier.fillMaxSize())
                status == null ->
                    ErrorState(device.error ?: "Ar não encontrado.\nO relógio está na Wi-Fi de casa?", onRetry, Modifier.fillMaxSize())
                else -> MainLayout(
                    device = device,
                    status = status,
                    connection = connection,
                    showHint = showHint,
                    target = target,
                    onPower = onPower,
                    onMode = onMode,
                    onFanTap = {
                        target = when {
                            target == BezelTarget.FAN -> BezelTarget.TEMPERATURE
                            status.power -> BezelTarget.FAN
                            else -> { onFanList(); BezelTarget.TEMPERATURE }   // desligado: abre a lista
                        }
                        fanTouches++
                    },
                    onFanList = onFanList,
                    onSwing = onSwing,
                    onEco = onEco,
                    onCenterTap = {
                        if (target == BezelTarget.FAN) target = BezelTarget.TEMPERATURE else onTouchAdjust()
                    },
                )
            }
            PageDots(pageCount, 0, Modifier.align(Alignment.TopCenter).offset(y = 200.dp))
        }
    }
}

/** Posições pensadas para o círculo de 206 dp (Watch8 40 mm). */
@Composable
private fun MainLayout(
    device: DeviceUi,
    status: AcStatus,
    connection: Connection,
    showHint: Boolean,
    target: BezelTarget,
    onPower: () -> Unit,
    onMode: () -> Unit,
    onFanTap: () -> Unit,
    onFanList: () -> Unit,
    onSwing: (horizontal: Boolean) -> Unit,
    onEco: () -> Unit,
    onCenterTap: () -> Unit,
) {
    val fanMode = target == BezelTarget.FAN
    val adjustable = status.canAdjustTemperature
    val range = status.mode.tempRange
    val fanOrder = FanSpeed.BEZEL_ORDER
    val fanIndex = fanOrder.indexOf(status.fan).coerceAtLeast(0)

    Box(Modifier.fillMaxSize()) {
        // 1. Topo: oscilação · ícone do modo · eco
        TopBar(
            modeGlyph = status.mode.glyph(),
            power = status.power,
            vSwing = status.vSwing.takeIf { device.canVSwing },
            hSwing = status.hSwing.takeIf { device.canHSwing },
            eco = status.econo,
            onSwing = onSwing,
            onEco = onEco,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = 6.dp),
        )

        // 2. Arco + valor central (temperatura ou, no modo ventilação, a velocidade)
        TemperatureArc(
            fraction = when {
                fanMode -> fanIndex.toFloat() / fanOrder.lastIndex
                adjustable && range != null -> (status.temperature - range.first).toFloat() / (range.last - range.first)
                else -> null
            },
            modifier = Modifier.align(Alignment.TopCenter).offset(y = 36.dp).size(124.dp),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = 66.dp)
                .size(width = 120.dp, height = 62.dp)
                .clip(CircleShape)
                // Modo ventilação: toque volta para a temperatura. Senão: abre o ajuste por toque.
                .clickable(
                    enabled = fanMode || adjustable,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onCenterTap,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = fanMode,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                contentAlignment = Alignment.Center,
                label = "centerTarget",
            ) { showFan ->
                if (showFan) FanDisplay(fanIndex, status.fan.barText())
                else TemperatureDisplay(status.temperature, active = adjustable)
            }
        }

        // 3. Legenda: erro > conexão > modo ventilação > bloqueio > dica do aro > nome do modo
        val (caption, captionColor) = when {
            device.commandError != null -> device.commandError to Palette.Error
            connection == Connection.OFFLINE -> "Sem conexão" to Palette.Error
            connection == Connection.CONNECTING -> "Conectando…" to Palette.Amber
            connection == Connection.UNSTABLE -> "Reconectando…" to Palette.Amber
            fanMode -> "Ventilação · gire o aro" to Palette.Cyan
            !status.power -> "Desligado" to Palette.TextSecondary
            range == null -> "Sem ajuste no ${status.mode.label}" to Palette.TextSecondary
            showHint -> "Gire o aro para ajustar" to Palette.Cyan.copy(alpha = 0.85f)
            else -> status.mode.label to Palette.TextSecondary
        }
        TemperatureCaption(
            caption, captionColor,
            Modifier.align(Alignment.TopCenter).offset(y = 120.dp).width(104.dp),
        )

        // 4. Ambiente · energia · externa
        SensorTemperature(
            Glyph.Thermometer, status.roomTemp,
            Modifier.align(Alignment.TopStart).offset(x = 34.dp, y = 140.dp).width(52.dp),
        )
        PowerButton(
            on = status.power,
            diameter = 36.dp,
            onClick = onPower,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = 132.dp),
        )
        SensorTemperature(
            Glyph.Sun, status.outTemp,
            Modifier.align(Alignment.TopStart).offset(x = 120.dp, y = 140.dp).width(52.dp),
        )

        // 5. Modo e ventilação
        ModeFanBar(
            modeGlyph = status.mode.glyph(),
            modeText = status.mode.short,
            fanText = status.fan.barText(),
            fanActive = fanMode,
            onMode = onMode,
            onFan = onFanTap,
            onFanLongClick = onFanList,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = 170.dp),
        )
    }
}

private const val FAN_MODE_TIMEOUT_MS = 6_000L
private const val HINT_MS = 4_000L

/* ================================================================ Ajustes (página 2) */

@Composable
private fun SettingsPage(
    device: DeviceUi,
    searching: Boolean,
    multipleDevices: Boolean,
    onTouchAdjust: () -> Unit,
    onRetry: () -> Unit,
    onDevices: () -> Unit,
    onCloud: () -> Unit,
    pageCount: Int,
) {
    val connection = device.connection(searching)
    RoundCanvas {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MenuIconView(MenuIcon.Gear, Palette.TextSecondary, 12.dp)
            Spacer(Modifier.height(4.dp))
            Text(device.config.name, color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ConnectionDot(connection, 6.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = when (connection) {
                        Connection.CONNECTED -> "Conectado" + (device.ip?.let { " · $it" } ?: if (device.viaCloud) " · nuvem" else "")
                        Connection.UNSTABLE -> "Reconectando…"
                        Connection.CONNECTING -> "Conectando..."
                        Connection.OFFLINE -> "Sem conexão"
                    },
                    color = Palette.TextSecondary, fontSize = 10.sp, maxLines = 1,
                )
            }
            device.firmware?.let {
                Text("Firmware $it", color = Palette.TextSecondary, fontSize = 9.sp)
            }
            Spacer(Modifier.height(6.dp))
            // Os dois primeiros com a mesma largura (a do maior)
            Column(Modifier.width(IntrinsicSize.Max)) {
                if (device.status?.canAdjustTemperature == true) {
                    MenuButton("Ajustar por toque", MenuIcon.Touch, onTouchAdjust, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                }
                MenuButton("Procurar aparelhos", MenuIcon.Search, onRetry, Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(4.dp))
            MenuButton("Conta Daikin", MenuIcon.Account, onCloud)
            if (multipleDevices) {
                Spacer(Modifier.height(4.dp))
                MenuButton("Trocar aparelho", MenuIcon.Search, onDevices)
            }
        }
        PageDots(pageCount, 1, Modifier.align(Alignment.TopCenter).offset(y = 200.dp))
    }
}

/* ================================================================ Ajuste por toque */

/** Alternativa ao aro: botões − / + discretos; o aro também funciona aqui. */
@Composable
fun TouchTemperatureScreen(device: DeviceUi, onStep: (Int) -> Boolean) {
    val status = device.status
    val focus = remember { FocusRequester() }
    val view = LocalView.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun tap(delta: Int) {
        if (onStep(delta)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    RoundCanvas {
        Box(Modifier.fillMaxSize().rotaryStepper(focus, status?.canAdjustTemperature == true, onStep)) {
            if (status == null) return@Box
            val range = status.mode.tempRange
            val adjustable = status.canAdjustTemperature
            Text(
                "TEMPERATURA",
                color = Palette.TextSecondary, fontSize = 10.sp, letterSpacing = 1.2.sp,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = 26.dp),
            )
            TemperatureArc(
                fraction = if (adjustable && range != null) {
                    (status.temperature - range.first).toFloat() / (range.last - range.first)
                } else null,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = 42.dp).size(120.dp),
            )
            TemperatureDisplay(
                status.temperature, adjustable,
                Modifier.align(Alignment.TopCenter).offset(y = 66.dp).size(width = 112.dp, height = 56.dp),
            )
            TemperatureCaption(
                text = when {
                    device.commandError != null -> device.commandError
                    range != null -> "${range.first}° a ${range.last}°"
                    else -> "Sem ajuste neste modo"
                },
                color = if (device.commandError != null) Palette.Error else Palette.TextSecondary,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = 125.dp).width(120.dp),
            )
            StepCircle("−", adjustable, Modifier.align(Alignment.TopStart).offset(x = 52.dp, y = 146.dp)) { tap(-1) }
            StepCircle("+", adjustable, Modifier.align(Alignment.TopStart).offset(x = 116.dp, y = 146.dp)) { tap(+1) }
        }
    }
}

@Composable
private fun StepCircle(symbol: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { drawCircle(Palette.Surface) }
        Text(symbol, color = if (enabled) Palette.Cyan else Palette.Off, fontSize = 22.sp, textAlign = TextAlign.Center)
    }
}

/* ================================================================ Listas */

@Composable
fun ModeScreen(device: DeviceUi, onPick: (AcMode) -> Unit) {
    // Quente só aparece se o aparelho suportar aquecimento (/device → heat: 1).
    val modes = AcMode.entries.filter { it != AcMode.HEAT || device.canHeat }
    OptionList(title = "Modo", selectedIndex = modes.indexOf(device.status?.mode)) {
        modes.forEach { mode ->
            item(key = mode.name) {
                OptionRow(
                    title = mode.label,
                    glyph = mode.glyph(),
                    selected = device.status?.mode == mode,
                    onClick = { onPick(mode) },
                )
            }
        }
    }
}

@Composable
fun FanScreen(device: DeviceUi, onPick: (FanSpeed) -> Unit) {
    OptionList(title = "Ventilação", selectedIndex = FanSpeed.entries.indexOf(device.status?.fan)) {
        FanSpeed.entries.forEach { speed ->
            item(key = speed.name) {
                OptionRow(
                    title = speed.title(),
                    glyph = Glyph.Fan,
                    selected = device.status?.fan == speed,
                    onClick = { onPick(speed) },
                )
            }
        }
    }
}

@Composable
fun DeviceListScreen(
    devices: List<DeviceUi>,
    searching: Boolean,
    selected: Int,
    message: String?,
    onOpen: (Int) -> Unit,
    onRetry: () -> Unit,
) {
    OptionList(title = "Aparelhos", selectedIndex = selected) {
        devices.forEachIndexed { i, d ->
            item(key = "dev$i") {
                OptionRow(
                    title = d.config.name.uppercase(),
                    subtitle = summary(d, searching),
                    selected = i == selected,
                    onClick = { onOpen(i) },
                    leading = { ConnectionDot(d.connection(searching), 7.dp) },
                )
            }
        }
        if (message != null) {
            item(key = "msg") {
                Text(
                    message, color = Palette.TextSecondary, fontSize = 11.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item(key = "retry") { PillButton("Procurar de novo", onRetry) }
        }
    }
}

/** Lista que abre já centralizada na opção selecionada (o título é o item 0). */
@Composable
private fun OptionList(
    title: String,
    selectedIndex: Int,
    content: androidx.wear.compose.foundation.lazy.ScalingLazyListScope.() -> Unit,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = selectedIndex.coerceAtLeast(0) + 1)
    RoundCanvas {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = 24.dp, bottom = 24.dp, start = 12.dp, end = 12.dp,
            ),
        ) {
            item(key = "title") { ScreenTitle(title) }
            content()
        }
    }
}
