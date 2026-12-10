package br.com.ricardo.arcondicionado

import org.json.JSONObject
import kotlin.math.roundToInt

data class AcConfig(val name: String, val key: String, val ip: String)

object DeviceConfig {
    /** "Sala|chave|192.168.0.10;Quarto|chave2|" → lista de aparelhos. IP é opcional. */
    fun parse(raw: String): List<AcConfig> = raw.split(';').mapNotNull { entry ->
        val parts = entry.split('|').map { it.trim() }
        if (parts.size < 2 || parts[1].isEmpty()) null
        else AcConfig(name = parts[0].ifEmpty { "Ar-condicionado" }, key = parts[1], ip = parts.getOrElse(2) { "" })
    }
}

/** Códigos de modo do aparelho (pyiotdevice.device_utils). */
enum class AcMode(val code: Int, val label: String, val short: String) {
    COOL(3, "Frio", "Frio"),
    DRY(2, "Seco", "Seco"),
    FAN(6, "Ventilar", "Vent."),
    AUTO(1, "Automático", "Auto"),
    HEAT(4, "Quente", "Quente");

    /** Faixa de temperatura por modo (igual à integração oficial); null = modo sem temperatura. */
    val tempRange: IntRange?
        get() = when (this) {
            COOL -> 18..32
            HEAT -> 10..30
            AUTO -> 18..30
            DRY, FAN -> null
        }

    companion object {
        // A integração oficial trata 0 e 7 como automático.
        fun fromCode(code: Int): AcMode = when (code) {
            0, 7 -> AUTO
            else -> entries.firstOrNull { it.code == code } ?: AUTO
        }
    }
}

enum class FanSpeed(val code: Int, val label: String, val short: String) {
    AUTO(17, "Automático", "Auto"),
    QUIET(18, "Silencioso", "Silenc."),
    L1(3, "Baixa", "1"),
    L2(4, "Média-baixa", "2"),
    L3(5, "Média", "3"),
    L4(6, "Média-alta", "4"),
    L5(7, "Alta", "5");

    companion object {
        fun fromCode(code: Int): FanSpeed = entries.firstOrNull { it.code == code } ?: AUTO

        /** Ordem do aro (horário = sobe): Silencioso, 1…5, Automático. */
        val BEZEL_ORDER = listOf(QUIET, L1, L2, L3, L4, L5, AUTO)
    }
}

data class AcStatus(
    val power: Boolean,
    val mode: AcMode,
    val temperature: Int,
    val fan: FanSpeed,
    val roomTemp: Double?,
    val outTemp: Double?,
    /** Oscilação vertical (v_swing) e horizontal (h_swing). */
    val vSwing: Boolean = false,
    val hSwing: Boolean = false,
    /** Modo econômico (econo). */
    val econo: Boolean = false,
) {
    /** Temperatura só é ajustável com o aparelho ligado e num modo que tenha faixa (não Seco/Ventilar). */
    val canAdjustTemperature: Boolean get() = power && mode.tempRange != null

    companion object {
        /** Lê {"port1": {...}}. Campos ausentes mantêm o valor anterior. */
        fun fromJson(root: JSONObject, previous: AcStatus? = null): AcStatus? {
            val p = root.optJSONObject("port1") ?: return previous
            val sensors = p.optJSONObject("sensors")
            return AcStatus(
                power = if (p.has("power")) p.optInt("power") == 1 else previous?.power ?: false,
                mode = if (p.has("mode")) AcMode.fromCode(p.optInt("mode")) else previous?.mode ?: AcMode.COOL,
                temperature = if (p.has("temperature")) p.optDouble("temperature").roundToInt()
                else previous?.temperature ?: 24,
                fan = if (p.has("fan")) FanSpeed.fromCode(p.optInt("fan")) else previous?.fan ?: FanSpeed.AUTO,
                roomTemp = sensors?.takeIf { it.has("room_temp") }?.optDouble("room_temp") ?: previous?.roomTemp,
                outTemp = sensors?.takeIf { it.has("out_temp") }?.optDouble("out_temp") ?: previous?.outTemp,
                vSwing = if (p.has("v_swing")) p.optInt("v_swing") == 1 else previous?.vSwing ?: false,
                hSwing = if (p.has("h_swing")) p.optInt("h_swing") == 1 else previous?.hSwing ?: false,
                econo = if (p.has("econo")) p.optInt("econo") == 1 else previous?.econo ?: false,
            )
        }
    }
}

/** Corpos de comando (o conteúdo de "port1"), iguais aos da integração oficial. */
object AcCommands {
    fun power(on: Boolean) = JSONObject().put("power", if (on) 1 else 0)

    fun mode(mode: AcMode) = JSONObject().put("mode", mode.code).put("power", 1).apply {
        if (mode == AcMode.DRY) put("fan", FanSpeed.AUTO.code) // no seco o ventilador fica no automático
    }

    fun temperature(value: Int) = JSONObject().put("temperature", value)

    fun fan(speed: FanSpeed) = JSONObject().put("fan", speed.code)

    fun vSwing(on: Boolean) = JSONObject().put("v_swing", if (on) 1 else 0)

    fun hSwing(on: Boolean) = JSONObject().put("h_swing", if (on) 1 else 0)

    /** Igual aos presets da integração oficial: ECO = {econo:1}; nenhum = {powerchill:0, econo:0}. */
    fun econo(on: Boolean) =
        if (on) JSONObject().put("econo", 1) else JSONObject().put("powerchill", 0).put("econo", 0)

    fun wrap(port1: JSONObject) = JSONObject().put("port1", port1)
}
