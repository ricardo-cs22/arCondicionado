package br.com.ricardo.arcondicionado

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.ricardo.arcondicionado.cloud.CloudException
import br.com.ricardo.arcondicionado.cloud.DaikinCloud
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class Connection { CONNECTING, CONNECTED, UNSTABLE, OFFLINE }

data class DeviceUi(
    val config: AcConfig,
    val ip: String? = null,
    val canHeat: Boolean = false,
    /** Capacidades de oscilação lidas de /device (v_sw, h_sw). */
    val canVSwing: Boolean = true,
    val canHSwing: Boolean = false,
    val status: AcStatus? = null,
    /** Problema de comunicação (leitura/conexão). */
    val error: String? = null,
    /** Último comando não chegou; some na próxima leitura bem-sucedida. */
    val commandError: String? = null,
    val firmware: String? = null,
    /** thing_id na nuvem Daikin; usado quando o ar não responde pela Wi-Fi local. */
    val cloudId: String? = null,
) {
    /** Local tem prioridade; a nuvem é usada fora de casa. */
    val viaCloud: Boolean get() = ip == null && cloudId != null
    private val reachable: Boolean get() = ip != null || cloudId != null

    fun connection(searching: Boolean): Connection = when {
        reachable && error == null -> Connection.CONNECTED
        reachable -> Connection.UNSTABLE
        searching -> Connection.CONNECTING
        else -> Connection.OFFLINE
    }
}

data class UiState(
    val devices: List<DeviceUi>,
    val searching: Boolean = true,
    val message: String? = null,
    val cloud: CloudUi = CloudUi(),
)

data class CloudUi(
    val loggedIn: Boolean = false,
    val email: String? = null,
    val busy: Boolean = false,
    /** Último erro da nuvem (login ou conexão). */
    val error: String? = null,
)

class AcViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("aparelhos", Context.MODE_PRIVATE)
    private val wifi = WifiNetwork(app).also { it.start() }
    private val client = DaikinClient { wifi.socketFactory() }
    private val discovery = NsdDiscovery(app)
    private val cloud = DaikinCloud(app)

    private val configs = DeviceConfig.parse(BuildConfig.DAIKIN_DEVICES)
    private val keys = configs.map { runCatching { DaikinProtocol.decodeKey(it.key) }.getOrNull() }

    private val _state = MutableStateFlow(
        UiState(
            devices = configs.mapIndexed { i, c ->
                DeviceUi(c, error = if (keys[i] == null) "Chave inválida no local.properties" else null)
            },
            searching = configs.isNotEmpty(),
            message = if (configs.isEmpty()) "Nenhum aparelho configurado" else null,
            cloud = CloudUi(loggedIn = cloud.loggedIn, email = cloud.email),
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loopJob: Job? = null
    private val lastCommandAt = LongArray(configs.size)
    private val failures = IntArray(configs.size)
    private val pendingJobs = mutableMapOf<Pair<Int, String>, Job>()

    /** Atualiza só com o app na tela, para não gastar bateria. */
    fun setVisible(visible: Boolean) {
        loopJob?.cancel()
        loopJob = null
        if (visible && configs.isNotEmpty()) loopJob = viewModelScope.launch { runLoop() }
        if (!visible) cloud.disconnect()
    }

    /* ------------------------------------------------------------ Conta da nuvem */

    fun cloudLogin(email: String, password: String) {
        if (email.isBlank() || password.isEmpty()) {
            _state.update { it.copy(cloud = it.cloud.copy(error = "Preencha e-mail e senha")) }
            return
        }
        _state.update { it.copy(cloud = it.cloud.copy(busy = true, error = null)) }
        viewModelScope.launch {
            try {
                cloud.login(email, password)
                _state.update { it.copy(cloud = CloudUi(loggedIn = true, email = cloud.email)) }
                retry()
            } catch (e: Exception) {
                _state.update { it.copy(cloud = it.cloud.copy(busy = false, error = e.message ?: "Falha no login")) }
            }
        }
    }

    fun cloudLogout() {
        cloud.logout()
        _state.update { s ->
            s.copy(
                cloud = CloudUi(),
                devices = s.devices.map { if (it.ip == null) it.copy(cloudId = null, error = "Sem conexão") else it.copy(cloudId = null) },
            )
        }
    }

    fun retry() = setVisible(true)

    private suspend fun runLoop() {
        // Teste: "adb shell setprop log.tag.AcForceCloud DEBUG" ignora a Wi-Fi local e usa só a nuvem.
        val forceCloud = android.util.Log.isLoggable("AcForceCloud", android.util.Log.DEBUG)
        val onWifi = !forceCloud && wifi.await(if (cloud.loggedIn) 4_000 else 8_000) != null
        if (_state.value.devices.any { it.ip == null }) {
            // Wi-Fi de casa e nuvem em paralelo: o local ganha quando responde.
            coroutineScope {
                if (onWifi) launch { locate() }
                if (cloud.loggedIn) launch { linkCloud() }
            }
            finishSearch()
        }
        while (true) {
            refreshAll()
            delay(POLL_MS)
        }
    }

    private suspend fun locate() {
        _state.update { it.copy(searching = true, message = null) }

        // 1) IP que funcionou da última vez e o IP do local.properties
        configs.forEachIndexed { i, c ->
            if (_state.value.devices[i].ip != null) return@forEachIndexed
            val candidates = listOfNotNull(prefs.getString("ip_$i", null), c.ip.ifEmpty { null }).distinct()
            for (ip in candidates) if (tryDevice(i, ip)) break
        }

        // 2) Procura na rede quem ainda não foi achado (o IP pode ter mudado)
        if (_state.value.devices.any { it.ip == null }) {
            val hosts = discovery.findHosts()
            configs.indices.forEach { i ->
                if (_state.value.devices[i].ip != null) return@forEach
                val taken = _state.value.devices.mapNotNull { it.ip }.toSet()
                for (host in hosts) if (host !in taken && tryDevice(i, host)) break
            }
        }

    }

    private fun finishSearch() {
        val found = _state.value.devices.count { it.ip != null || it.cloudId != null }
        _state.update {
            it.copy(
                searching = false,
                message = when {
                    found > 0 -> null
                    it.cloud.loggedIn -> "Nenhum ar encontrado.\n" + (it.cloud.error ?: "Sem resposta da nuvem")
                    else -> "Nenhum ar encontrado.\nFora de casa? Entre com a conta Daikin nos Ajustes."
                },
            )
        }
    }

    /** Casa cada aparelho do local.properties com a conta pela chave (é a mesma nos dois). */
    private suspend fun linkCloud() {
        try {
            val things = cloud.things()
            configs.forEachIndexed { i, c ->
                val thing = things.firstOrNull { it.secretKey.trim() == c.key.trim() }
                    ?: things.singleOrNull()?.takeIf { configs.size == 1 }
                    ?: return@forEachIndexed
                updateDevice(i) { it.copy(cloudId = thing.id) }
                if (_state.value.devices[i].ip == null) readCloud(i, thing.id)
            }
            _state.update { it.copy(cloud = it.cloud.copy(error = null)) }
        } catch (e: Exception) {
            cloudFailed(e)
        }
    }

    private suspend fun readCloud(i: Int, thingId: String) {
        val reported = cloud.read(thingId)
        failures[i] = 0
        updateDevice(i) {
            it.copy(
                status = AcStatus.fromJson(reported, it.status),
                canHeat = it.canHeat || reported.optString("ac_unit_type") == "HEAT_PUMP",
                firmware = reported.optJSONObject("port1")?.optString("fw_ver")?.ifEmpty { null } ?: it.firmware,
                error = if (reported.has("connected") && !reported.optBoolean("connected", true)) "Ar sem internet" else null,
                commandError = null,
            )
        }
    }

    private fun cloudFailed(e: Exception) {
        val message = e.message ?: "Erro na nuvem"
        val wrongLogin = (e as? CloudException)?.wrongLogin == true
        _state.update { it.copy(cloud = it.cloud.copy(error = if (wrongLogin) "$message. Entre de novo." else message)) }
    }

    private suspend fun tryDevice(i: Int, ip: String): Boolean {
        val key = keys[i] ?: return false
        return try {
            val info = client.read(ip, key, "device", 3_000)
            val status = client.read(ip, key, "acstatus", 4_000)
            prefs.edit().putString("ip_$i", ip).apply()
            failures[i] = 0
            updateDevice(i) {
                it.copy(
                    ip = ip,
                    canHeat = info.optInt("heat", 0) == 1,
                    canVSwing = info.optInt("v_sw", 1) == 1,
                    canHSwing = info.optInt("h_sw", 0) == 1,
                    status = AcStatus.fromJson(status, it.status),
                    firmware = status.optJSONObject("port1")?.optString("fw_ver")?.ifEmpty { null } ?: it.firmware,
                    error = null,
                )
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun refreshAll() {
        var lostAny = false
        _state.value.devices.forEachIndexed { i, d ->
            // Logo depois de um comando, o aparelho ainda pode devolver o estado antigo.
            val settle = if (d.viaCloud) CLOUD_SETTLE_MS else SETTLE_MS
            if (SystemClock.elapsedRealtime() - lastCommandAt[i] < settle) return@forEachIndexed
            if (d.viaCloud) {
                try {
                    readCloud(i, d.cloudId!!)
                } catch (e: Exception) {
                    cloudFailed(e)
                    updateDevice(i) { it.copy(error = "Sem resposta da nuvem") }
                }
                return@forEachIndexed
            }
            val ip = d.ip ?: return@forEachIndexed
            val key = keys[i] ?: return@forEachIndexed
            try {
                val status = client.read(ip, key, "acstatus")
                failures[i] = 0
                updateDevice(i) {
                    it.copy(status = AcStatus.fromJson(status, it.status), error = null, commandError = null)
                }
            } catch (e: Exception) {
                failures[i]++
                if (failures[i] >= 3) {
                    lostAny = true
                    // Se tiver nuvem, a próxima leitura já vai por ela.
                    updateDevice(i) { it.copy(ip = null, error = if (it.cloudId != null) null else "Sem resposta, procurando…") }
                } else {
                    updateDevice(i) { it.copy(error = "Sem resposta") }
                }
            }
        }
        if (lostAny && wifi.available) {
            locate()
            finishSearch()
        }
    }

    fun setPower(i: Int, on: Boolean) = command(i, AcCommands.power(on)) { it.copy(power = on) }

    fun setMode(i: Int, mode: AcMode) = command(i, AcCommands.mode(mode)) {
        it.copy(power = true, mode = mode, fan = if (mode == AcMode.DRY) FanSpeed.AUTO else it.fan)
    }

    fun setFan(i: Int, speed: FanSpeed) = command(i, AcCommands.fan(speed)) { it.copy(fan = speed) }

    fun setVSwing(i: Int, on: Boolean) = command(i, AcCommands.vSwing(on)) { it.copy(vSwing = on) }

    fun setHSwing(i: Int, on: Boolean) = command(i, AcCommands.hSwing(on)) { it.copy(hSwing = on) }

    /** Como na integração oficial, o modo eco só é enviado com o aparelho ligado. */
    fun setEcono(i: Int, on: Boolean) {
        if (_state.value.devices.getOrNull(i)?.status?.power != true) return
        command(i, AcCommands.econo(on)) { it.copy(econo = on) }
    }

    /**
     * Muda na tela na hora e só envia depois que a pessoa para de mexer (único debounce do app,
     * usado pelo aro e pelos botões de toque). Devolve true se o valor mudou (para a vibração).
     */
    fun changeTemperature(i: Int, delta: Int): Boolean {
        val status = _state.value.devices.getOrNull(i)?.status ?: return false
        if (!status.canAdjustTemperature) return false
        val range = status.mode.tempRange ?: return false
        val target = (status.temperature + delta).coerceIn(range)
        if (target == status.temperature) return false
        updateDevice(i) { it.copy(status = status.copy(temperature = target)) }
        sendDebounced(i, "temperature", AcCommands.temperature(target))
        return true
    }

    /**
     * Aro no modo ventilação: anda um passo na escala Silencioso → 1…5 → Automático.
     * Mesmo debounce da temperatura. Devolve true se mudou (para a vibração).
     */
    fun changeFanStep(i: Int, delta: Int): Boolean {
        val status = _state.value.devices.getOrNull(i)?.status ?: return false
        val order = FanSpeed.BEZEL_ORDER
        val current = order.indexOf(status.fan).coerceAtLeast(0)
        val next = (current + delta).coerceIn(0, order.lastIndex)
        if (next == current) return false
        val speed = order[next]
        updateDevice(i) { it.copy(status = status.copy(fan = speed)) }
        sendDebounced(i, "fan", AcCommands.fan(speed))
        return true
    }

    /** Único debounce do app: muda na tela já e só envia o valor final 700 ms depois do último passo. */
    private fun sendDebounced(i: Int, field: String, port1: JSONObject) {
        lastCommandAt[i] = SystemClock.elapsedRealtime()
        val key = i to field
        pendingJobs.remove(key)?.cancel()
        pendingJobs[key] = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            pendingJobs.remove(key)
            send(i, port1)
        }
    }

    private fun command(i: Int, port1: JSONObject, optimistic: (AcStatus) -> AcStatus) {
        val status = _state.value.devices.getOrNull(i)?.status ?: return
        updateDevice(i) { it.copy(status = optimistic(status)) }
        lastCommandAt[i] = SystemClock.elapsedRealtime()
        viewModelScope.launch { send(i, port1) }
    }

    private suspend fun send(i: Int, port1: JSONObject) {
        val device = _state.value.devices[i]
        if (device.viaCloud) {
            try {
                // A nuvem só confirma o pedido; o estado novo chega na próxima leitura.
                cloud.send(device.cloudId!!, port1)
                lastCommandAt[i] = SystemClock.elapsedRealtime()
                updateDevice(i) { it.copy(commandError = null) }
            } catch (e: Exception) {
                lastCommandAt[i] = 0
                cloudFailed(e)
                updateDevice(i) { it.copy(commandError = "Não foi possível enviar o comando") }
            }
            return
        }
        val ip = device.ip ?: return
        val key = keys[i] ?: return
        try {
            val response = client.send(ip, key, AcCommands.wrap(port1))
            lastCommandAt[i] = SystemClock.elapsedRealtime()
            updateDevice(i) {
                it.copy(status = AcStatus.fromJson(response, it.status), error = null, commandError = null)
            }
        } catch (e: Exception) {
            lastCommandAt[i] = 0 // a próxima leitura mostra o estado real
            updateDevice(i) { it.copy(commandError = "Não foi possível enviar o comando") }
        }
    }

    private fun updateDevice(i: Int, change: (DeviceUi) -> DeviceUi) {
        _state.update { s -> s.copy(devices = s.devices.mapIndexed { j, d -> if (j == i) change(d) else d }) }
    }

    override fun onCleared() {
        wifi.stop()
        cloud.disconnect()
    }

    private companion object {
        const val POLL_MS = 10_000L
        const val SETTLE_MS = 4_000L
        const val CLOUD_SETTLE_MS = 6_000L
        const val DEBOUNCE_MS = 700L
    }
}
