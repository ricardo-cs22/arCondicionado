package br.com.ricardo.arcondicionado.ui

import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.ViewConfiguration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Text
import br.com.ricardo.arcondicionado.Connection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/** Diâmetro de referência: Galaxy Watch8 40 mm (438 px a 340 dpi ≈ 206 dp). */
val DesignSize = 206.dp

/**
 * Desenha o conteúdo numa área fixa de 206 dp e escala para a tela real.
 * No Watch8 40 mm a escala é 1; no 44 mm tudo cresce na mesma proporção (toques inclusive).
 */
@Composable
fun RoundCanvas(content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Background),
        contentAlignment = Alignment.Center,
    ) {
        val scale = minOf(maxWidth, maxHeight) / DesignSize
        Box(
            modifier = Modifier
                .requiredSize(DesignSize)
                .graphicsLayer { scaleX = scale; scaleY = scale },
            content = content,
        )
    }
}

/* ---------------------------------------------------------------- Aro / coroa */

/**
 * Converte a rotação do aro em passos inteiros de 1 °C.
 * - No Galaxy Watch8 cada clique do aro digital (detent_bezel) chega como ±1 × fator de rolagem.
 * - Em coroas contínuas (outros relógios) os eventos são frações: acumulamos até o limiar.
 * - No máximo 1 passo por evento e o acumulador zera a cada passo e ao inverter o sentido,
 *   então um movimento nunca gera alterações em rajada.
 * - Horário = valor positivo = aumenta.
 * onStep devolve true se a temperatura mudou; só então vibra (nada de vibrar no limite).
 */
@Composable
fun Modifier.rotaryStepper(
    focusRequester: FocusRequester,
    enabled: Boolean,
    onStep: (Int) -> Boolean,
): Modifier {
    val view = LocalView.current
    val threshold = remember(view) {
        ViewConfiguration.get(view.context).scaledVerticalScrollFactor * ROTARY_THRESHOLD_FRACTION
    }
    var accumulated by remember { mutableFloatStateOf(0f) }
    return this
        .onRotaryScrollEvent { event ->
            val px = event.verticalScrollPixels
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "rotary px=$px threshold=$threshold")
            if (!enabled) {
                accumulated = 0f
                return@onRotaryScrollEvent true
            }
            if (accumulated != 0f && sign(px) != sign(accumulated)) accumulated = 0f
            accumulated += px
            if (abs(accumulated) >= threshold) {
                val direction = if (accumulated > 0) 1 else -1
                accumulated = 0f
                if (onStep(direction)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            true
        }
        .focusRequester(focusRequester)
        .focusable()
}

private const val TAG = "AcRotary"
private const val ROTARY_THRESHOLD_FRACTION = 0.5f

/* ---------------------------------------------------------------- Cabeçalho */

@Composable
fun AcHeader(name: String, power: Boolean, connection: Connection, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AcIcon(Glyph.Snowflake, Palette.Cyan, 12.dp)
            Spacer(Modifier.width(5.dp))
            Text(name, color = Palette.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        StatusPill(power, connection)
    }
}

/** Estado ligado/desligado; quando a conexão tem problema, a pílula mostra isso no lugar. */
@Composable
fun StatusPill(power: Boolean, connection: Connection) {
    val (dot, text, border) = when (connection) {
        Connection.CONNECTED ->
            if (power) Triple(Palette.Green, "Ligado", Palette.Green.copy(alpha = 0.55f))
            else Triple(Palette.TextSecondary, "Desligado", Palette.Divider)
        Connection.UNSTABLE -> Triple(Palette.Amber, "Reconectando…", Palette.Divider)
        Connection.CONNECTING -> Triple(Palette.Amber, "Conectando…", Palette.Divider)
        Connection.OFFLINE -> Triple(Palette.Error, "Sem conexão", Palette.Divider)
    }
    val dotColor by animateColorAsState(dot, tween(250), label = "dot")
    val borderColor by animateColorAsState(border, tween(250), label = "border")
    Row(
        modifier = Modifier
            .height(17.dp)
            .border(1.dp, borderColor, CircleShape)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(5.dp))
        Text(text, color = if (power || connection != Connection.CONNECTED) Palette.Text else Palette.TextSecondary, fontSize = 10.sp)
    }
}

/* ---------------------------------------------------------------- Temperatura */

/** Arco de 220° em volta da temperatura, com a posição do valor dentro da faixa do modo. */
@Composable
fun TemperatureArc(fraction: Float?, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(fraction ?: 0f, tween(220), label = "arc")
    val active = fraction != null
    Canvas(modifier) {
        val stroke = 2.5.dp.toPx()
        val inset = stroke / 2 + 8.dp.toPx()   // espaço para o brilho do marcador
        val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
        val topLeft = Offset(inset, inset)
        // Trilho fino e discreto
        drawArc(
            ArcTrack, START_ANGLE, SWEEP, false, topLeft, arcSize,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        if (!active) return@Canvas
        // Parte preenchida: azul escuro → azul claro, terminando num anel com brilho
        val brush = Brush.horizontalGradient(listOf(ArcDeep, ArcLight), startX = inset, endX = size.width - inset)
        drawArc(
            brush, START_ANGLE, SWEEP * animated.coerceAtLeast(0.001f), false, topLeft, arcSize,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        val angle = (START_ANGLE + SWEEP * animated) * PI.toFloat() / 180f
        val r = arcSize.width / 2
        val knob = center + Offset(cos(angle) * r, sin(angle) * r)
        drawCircle(
            Brush.radialGradient(listOf(ArcLight.copy(alpha = 0.45f), Color.Transparent), knob, 9.dp.toPx()),
            9.dp.toPx(), knob,
        )
        drawCircle(Palette.Background, 4.5.dp.toPx(), knob)
        drawCircle(ArcLight, 4.5.dp.toPx(), knob, style = Stroke(2.dp.toPx()))
    }
}

private const val START_ANGLE = 160f
private const val SWEEP = 220f
private val ArcTrack = Color(0xFF1A2633)
private val ArcDeep = Color(0xFF1E4F78)
private val ArcLight = Color(0xFF7FCDF2)
private val BigText = Color(0xFFE8F3FF)
private val Muted = Color(0xFF8E959E)
private val SensorText = Color(0xFFB9BEC5)

/** Temperatura no centro, com o símbolo de grau. */
@Composable
fun TemperatureDisplay(value: Int, active: Boolean, modifier: Modifier = Modifier) {
    BigValue(order = value, text = "$value°", active = active, modifier = modifier)
}

/** Velocidade no centro (modo ventilação do aro): "1"…"5", "Auto", "Silenc.". */
@Composable
fun FanDisplay(order: Int, text: String, modifier: Modifier = Modifier) {
    BigValue(order = order, text = text, active = true, modifier = modifier)
}

/**
 * Valor grande com animação vertical: sobe ao aumentar, desce ao diminuir (pela posição `order`).
 * Números ficam bem grandes; palavras ("Auto", "Silenc.") usam fonte menor para caber no círculo.
 */
@Composable
private fun BigValue(order: Int, text: String, active: Boolean, modifier: Modifier = Modifier) {
    val color by animateColorAsState(if (active) BigText else Palette.TextSecondary.copy(alpha = 0.6f), tween(250), label = "big")
    AnimatedContent(
        targetState = order to text,
        transitionSpec = {
            val up = targetState.first > initialState.first
            (slideInVertically(tween(180)) { h -> if (up) h / 2 else -h / 2 } + fadeIn(tween(180))) togetherWith
                (slideOutVertically(tween(180)) { h -> if (up) -h / 2 else h / 2 } + fadeOut(tween(120))) using
                SizeTransform(clip = false)
        },
        contentAlignment = Alignment.Center,
        modifier = modifier,
        label = "bigValue",
    ) { (_, t) ->
        Text(
            text = t,
            color = color,
            fontSize = if (t.trimEnd('°').all { it.isDigit() }) 44.sp else 28.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** Linha sob a temperatura: erro > dica do aro > motivo de estar bloqueado > rótulo. */
@Composable
fun TemperatureCaption(text: String, color: Color, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = text to color,
        transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) },
        contentAlignment = Alignment.Center,
        modifier = modifier,
        label = "caption",
    ) { (t, c) ->
        Text(t, color = c, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/* ---------------------------------------------------------------- Energia e sensores */

@Composable
fun PowerButton(on: Boolean, diameter: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, tween(120), label = "press")
    val color by animateColorAsState(if (on) Palette.Green else Palette.Off, tween(300), label = "power")
    val glow by animateFloatAsState(if (on) 1f else 0f, tween(300), label = "glow")
    Box(
        modifier = modifier
            .size(diameter)
            .scale(scale)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null) {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        // Só o símbolo, com um brilho verde suave quando ligado
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Brush.radialGradient(
                    listOf(Palette.Green.copy(alpha = 0.32f * glow), Color.Transparent),
                    center, size.minDimension / 2,
                ),
                size.minDimension / 2,
            )
        }
        AcIcon(Glyph.Power, color, diameter * 0.5f)
    }
}

/** Sensor em linha: ícone + "25°". */
@Composable
fun SensorTemperature(glyph: Glyph, value: Double?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        AcIcon(glyph, Muted, 13.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            text = value?.let { "${it.toInt()}°" } ?: "--",
            color = SensorText, fontSize = 15.sp, fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun VerticalDivider(height: Dp, modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).height(height).background(Palette.Divider))
}

/* ---------------------------------------------------------------- Modo / ventilação */

/**
 * Barra inferior: [Modo] | [Ventilação].
 * Modo abre a lista. Ventilação: toque liga/desliga o controle pelo aro (fica azul);
 * toque longo abre a lista completa.
 */
@Composable
fun ModeFanBar(
    modeGlyph: Glyph,
    modeText: String,
    fanText: String,
    fanActive: Boolean,
    onMode: () -> Unit,
    onFan: () -> Unit,
    onFanLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.height(22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarItem(modeGlyph, modeText, active = false, onClick = onMode)
        Box(Modifier.size(3.dp).clip(CircleShape).background(Muted.copy(alpha = 0.7f)))
        BarItem(Glyph.Fan, fanText, active = fanActive, onClick = onFan, onLongClick = onFanLongClick)
    }
}

/**
 * Topo: [oscilação]  ícone do modo  [eco].
 * Oscilação ligada = ciano; eco ligado = verde; desligados = cinza.
 * vSwing/hSwing null = o aparelho não tem essa oscilação.
 */
@Composable
fun TopBar(
    modeGlyph: Glyph,
    power: Boolean,
    vSwing: Boolean?,
    hSwing: Boolean?,
    eco: Boolean,
    onSwing: (horizontal: Boolean) -> Unit,
    onEco: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(44.dp), horizontalArrangement = Arrangement.End) {
            hSwing?.let { TopToggle(Glyph.SwingH, it, Palette.Cyan) { onSwing(true) } }
            vSwing?.let { TopToggle(Glyph.SwingV, it, Palette.Cyan) { onSwing(false) } }
        }
        Box(Modifier.size(width = 30.dp, height = 28.dp), contentAlignment = Alignment.Center) {
            AcIcon(modeGlyph, if (power) Palette.Cyan else Palette.Off, 17.dp)
        }
        Row(Modifier.width(44.dp), horizontalArrangement = Arrangement.Start) {
            TopToggle(Glyph.Leaf, eco && power, Palette.Green, enabled = power, onClick = onEco)
        }
    }
}

@Composable
private fun TopToggle(glyph: Glyph, on: Boolean, onColor: Color, enabled: Boolean = true, onClick: () -> Unit) {
    val view = LocalView.current
    val fg by animateColorAsState(
        when {
            on -> onColor
            enabled -> Muted.copy(alpha = 0.7f)
            else -> Palette.Off
        },
        tween(200), label = "topToggle",
    )
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        AcIcon(glyph, fg, 14.dp)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BarItem(glyph: Glyph, text: String, active: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val bg by animateColorAsState(if (active) Palette.Blue else Color.Transparent, tween(200), label = "barBg")
    val fg by animateColorAsState(if (active) Palette.Text else Muted, tween(200), label = "barFg")
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AcIcon(glyph, fg, 11.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, color = fg, fontSize = 11.sp, maxLines = 1)
    }
}

/* ---------------------------------------------------------------- Listas */

/** Linha compacta de opção (modo, ventilação, aparelho). Selecionada = ciano. */
@Composable
fun OptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val bg by animateColorAsState(if (selected) Palette.Cyan.copy(alpha = 0.14f) else Palette.BackgroundAlt, tween(200), label = "row")
    val fg = if (selected) Palette.Cyan else Palette.Text
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (subtitle != null) 50.dp else 44.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        glyph?.let { AcIcon(it, if (selected) Palette.Cyan else Palette.TextSecondary, 16.dp) }
        if (glyph != null || leading != null) Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = fg, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
            subtitle?.let { Text(it, color = Palette.TextSecondary, fontSize = 11.sp, maxLines = 1) }
        }
        if (selected) Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.Cyan))
    }
}

@Composable
fun ScreenTitle(text: String) {
    Text(
        text.uppercase(),
        color = Palette.TextSecondary,
        fontSize = 11.sp,
        letterSpacing = 1.2.sp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        textAlign = TextAlign.Center,
    )
}

@Composable
fun ConnectionDot(connection: Connection, size: Dp = 7.dp) {
    val color = when (connection) {
        Connection.CONNECTED -> Palette.Green
        Connection.UNSTABLE, Connection.CONNECTING -> Palette.Amber
        Connection.OFFLINE -> Palette.Error
    }
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

/** Botão pequeno em formato de pílula (ações secundárias). */
@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, accent: Color = Palette.Cyan, fontSize: TextUnit = 11.sp) {
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(Palette.Surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = accent, fontSize = fontSize, maxLines = 1)
    }
}

/* ---------------------------------------------------------------- Estados */

@Composable
fun LoadingState(name: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        CircularProgressIndicator(
            indicatorColor = Palette.Cyan,
            trackColor = Palette.Divider,
            strokeWidth = 3.dp,
            modifier = Modifier.size(30.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("Conectando...", color = Palette.Text, fontSize = 13.sp)
        Text(name, color = Palette.TextSecondary, fontSize = 10.sp)
    }
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ConnectionDot(Connection.OFFLINE, 9.dp)
        Spacer(Modifier.height(8.dp))
        Text(message, color = Palette.Text, fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        PillButton("Tentar de novo", onRetry)
    }
}

/** Pontos de página (pager). */
@Composable
fun PageDots(count: Int, selected: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(count) { i ->
            val c by animateColorAsState(if (i == selected) Palette.Text else Palette.Off, tween(200), label = "dot$i")
            Box(Modifier.size(4.dp).clip(CircleShape).background(c))
        }
    }
}
