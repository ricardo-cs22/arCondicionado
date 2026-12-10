package br.com.ricardo.arcondicionado

import org.json.JSONException
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class DaikinProtocolException(message: String) : Exception(message)

/**
 * Protocolo local do Daikin Smart AC (Brasil), o mesmo da biblioteca oficial
 * github.com/daikin-br/pyiotdevice usada pela integração do Home Assistant.
 *
 * - Pedido de comando: base64( IV[16] + AES-CFB128(json + "BZ") + CRC16 little-endian )
 * - Resposta:          base64( IV[16] + 1 byte + AES-CFB128(json) + CRC16 little-endian )
 * - CRC: tabela CCITT (0x1021), início 0xFFFF, XOR final 0xFFFF.
 */
object DaikinProtocol {
    const val PORT = 15914
    private const val COMMAND_SUFFIX = "BZ"
    private val random = SecureRandom()

    private val CRC_TABLE = IntArray(256) { i ->
        var c = i shl 8
        repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1 }
        c and 0xFFFF
    }

    fun crc16(data: ByteArray, length: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            val index = ((crc shr 8) xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = (CRC_TABLE[index] xor (crc shl 8)) and 0xFFFF
        }
        return crc xor 0xFFFF
    }

    fun decodeKey(base64Key: String): ByteArray {
        val key = try {
            Base64.getDecoder().decode(base64Key.trim())
        } catch (e: IllegalArgumentException) {
            throw DaikinProtocolException("Chave inválida")
        }
        if (key.size != 16 && key.size != 24 && key.size != 32) throw DaikinProtocolException("Chave inválida")
        return key
    }

    /** AES-CFB com realimentação de 128 bits, feito sobre AES-ECB (disponível em qualquer Android). */
    internal fun cfb(key: ByteArray, iv: ByteArray, input: ByteArray, encrypt: Boolean): ByteArray {
        val ecb = Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        }
        val out = ByteArray(input.size)
        var feedback = iv.copyOf()
        var pos = 0
        while (pos < input.size) {
            val stream = ecb.doFinal(feedback)
            val n = minOf(16, input.size - pos)
            for (j in 0 until n) out[pos + j] = (input[pos + j].toInt() xor stream[j].toInt()).toByte()
            if (n == 16) feedback = (if (encrypt) out else input).copyOfRange(pos, pos + 16)
            pos += n
        }
        return out
    }

    internal fun withCrc(packet: ByteArray): ByteArray {
        val crc = crc16(packet)
        return packet + byteArrayOf((crc and 0xFF).toByte(), ((crc shr 8) and 0xFF).toByte())
    }

    fun buildCommandBody(
        json: String,
        key: ByteArray,
        iv: ByteArray = ByteArray(16).also(random::nextBytes),
    ): String {
        val encrypted = cfb(key, iv, (json + COMMAND_SUFFIX).toByteArray(Charsets.UTF_8), encrypt = true)
        return Base64.getEncoder().encodeToString(withCrc(iv + encrypted))
    }

    fun parseBody(body: String, key: ByteArray): JSONObject {
        val raw = try {
            Base64.getDecoder().decode(body.trim())
        } catch (e: IllegalArgumentException) {
            throw DaikinProtocolException("Resposta inválida")
        }
        if (raw.size < 19) throw DaikinProtocolException("Resposta curta")
        val received = (raw[raw.size - 2].toInt() and 0xFF) or ((raw[raw.size - 1].toInt() and 0xFF) shl 8)
        if (crc16(raw, raw.size - 2) != received) throw DaikinProtocolException("Resposta corrompida")
        val plain = cfb(key, raw.copyOfRange(0, 16), raw.copyOfRange(17, raw.size - 2), encrypt = false)
        return try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw DaikinProtocolException("Chave não confere com o aparelho")
        }
    }
}
