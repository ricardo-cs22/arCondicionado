package br.com.ricardo.arcondicionado

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.wear.compose.foundation.edgeSwipeToDismiss
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import androidx.wear.compose.navigation.rememberSwipeDismissableNavHostState
import br.com.ricardo.arcondicionado.ui.AcTheme
import br.com.ricardo.arcondicionado.ui.CloudScreen
import br.com.ricardo.arcondicionado.ui.ControlPager
import br.com.ricardo.arcondicionado.ui.DeviceListScreen
import br.com.ricardo.arcondicionado.ui.FanScreen
import br.com.ricardo.arcondicionado.ui.ModeScreen
import br.com.ricardo.arcondicionado.ui.TouchTemperatureScreen

class MainActivity : ComponentActivity() {

    private val viewModel: AcViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AcTheme {
                App(viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setVisible(true)
    }

    override fun onStop() {
        viewModel.setVisible(false)
        super.onStop()
    }
}

/**
 * Navegação: principal (com página de ajustes ao deslizar) → modo / ventilação / ajuste por toque.
 * Com mais de um aparelho, começa pela lista. Deslizar para a direita volta (padrão do Wear OS).
 */
@Composable
private fun App(viewModel: AcViewModel) {
    val state by viewModel.state.collectAsState()
    val swipeState = rememberSwipeToDismissBoxState()
    val nav = rememberSwipeDismissableNavController()
    val start = if (state.devices.size == 1) "control/0" else "list"
    var selected by remember { mutableIntStateOf(0) }

    fun indexOf(entry: androidx.navigation.NavBackStackEntry) =
        entry.arguments?.getString("i")?.toIntOrNull() ?: 0

    SwipeDismissableNavHost(
        navController = nav,
        startDestination = start,
        state = rememberSwipeDismissableNavHostState(swipeState),
    ) {
        composable("list") {
            DeviceListScreen(
                devices = state.devices,
                searching = state.searching,
                selected = selected,
                message = state.message,
                onOpen = { i ->
                    selected = i
                    nav.navigate("control/$i")
                },
                onRetry = viewModel::retry,
            )
        }
        composable("control/{i}") { entry ->
            val i = indexOf(entry)
            val device = state.devices.getOrNull(i) ?: return@composable
            val pager = rememberPagerState(pageCount = { 2 })
            ControlPager(
                pagerState = pager,
                device = device,
                searching = state.searching,
                multipleDevices = state.devices.size > 1,
                onTempStep = { delta -> viewModel.changeTemperature(i, delta) },
                onFanStep = { delta -> viewModel.changeFanStep(i, delta) },
                onPower = { device.status?.let { viewModel.setPower(i, !it.power) } },
                onMode = { nav.navigate("mode/$i") },
                onFanList = { nav.navigate("fan/$i") },
                onSwing = { horizontal ->
                    device.status?.let {
                        if (horizontal) viewModel.setHSwing(i, !it.hSwing) else viewModel.setVSwing(i, !it.vSwing)
                    }
                },
                onEco = { device.status?.let { viewModel.setEcono(i, !it.econo) } },
                onTouchAdjust = { nav.navigate("temp/$i") },
                onRetry = viewModel::retry,
                onDevices = {
                    if (!nav.popBackStack("list", inclusive = false)) nav.navigate("list")
                },
                onCloud = { nav.navigate("cloud") },
                // Pager e "deslizar para voltar" convivem: só a borda esquerda volta.
                pagerModifier = Modifier.edgeSwipeToDismiss(swipeState),
            )
        }
        composable("cloud") {
            CloudScreen(state.cloud, onLogin = viewModel::cloudLogin, onLogout = viewModel::cloudLogout)
        }
        composable("temp/{i}") { entry ->
            val i = indexOf(entry)
            val device = state.devices.getOrNull(i) ?: return@composable
            TouchTemperatureScreen(device) { delta -> viewModel.changeTemperature(i, delta) }
        }
        composable("mode/{i}") { entry ->
            val i = indexOf(entry)
            val device = state.devices.getOrNull(i) ?: return@composable
            ModeScreen(device) { mode ->
                viewModel.setMode(i, mode)
                nav.popBackStack()
            }
        }
        composable("fan/{i}") { entry ->
            val i = indexOf(entry)
            val device = state.devices.getOrNull(i) ?: return@composable
            FanScreen(device) { speed ->
                viewModel.setFan(i, speed)
                nav.popBackStack()
            }
        }
    }
}
