package br.com.ricardo.arcondicionado.cloud

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * SRP-6a do AWS Cognito (fluxo USER_SRP_AUTH), igual ao amazon-cognito-identity-js / pycognito.
 * A senha nunca sai do relógio: só vai a prova (PASSWORD_CLAIM_SIGNATURE).
 */
class CognitoSrp(
    private val poolName: String,
    random: SecureRandom = SecureRandom(),
    /** Só para testes: fixa o "a" secreto. */
    smallA: BigInteger? = null,
) {
    private val a: BigInteger = smallA ?: BigInteger(1, ByteArray(128).also { random.nextBytes(it) }).mod(N)
    val bigA: BigInteger = G.modPow(a, N)

    init {
        require(bigA.mod(N) != BigInteger.ZERO)
    }

    /** Valor de SRP_A para o InitiateAuth. */
    val srpA: String get() = bigA.toString(16)

    /** Chave de 16 bytes derivada (HKDF "Caldera Derived Key"). */
    fun passwordKey(userId: String, password: String, serverB: BigInteger, saltHex: String): ByteArray {
        require(serverB.mod(N) != BigInteger.ZERO) { "B inválido" }
        val u = hashHex(padHex(bigA) + padHex(serverB))
        require(u != BigInteger.ZERO) { "u inválido" }
        val userHash = sha256("$poolName$userId:$password".toByteArray(Charsets.UTF_8)).toHex()
        // O sal é usado como o texto que veio do servidor (zeros à esquerda contam).
        val x = hashHex(padHex(saltHex) + userHash)
        val gx = G.modPow(x, N)
        val s = serverB.subtract(K.multiply(gx)).mod(N).modPow(a.add(u.multiply(x)), N)
        return hkdf(hexToBytes(padHex(s)), hexToBytes(padHex(u)))
    }

    /** Monta as respostas do desafio PASSWORD_VERIFIER. */
    fun challengeResponse(
        userId: String,
        password: String,
        srpB: String,
        salt: String,
        secretBlock: String,
        now: Date = Date(),
    ): Map<String, String> {
        val key = passwordKey(userId, password, BigInteger(srpB, 16), salt)
        val timestamp = timestamp(now)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        mac.update(poolName.toByteArray(Charsets.UTF_8))
        mac.update(userId.toByteArray(Charsets.UTF_8))
        mac.update(Base64.getDecoder().decode(secretBlock))
        val signature = Base64.getEncoder().encodeToString(mac.doFinal(timestamp.toByteArray(Charsets.UTF_8)))
        return mapOf(
            "USERNAME" to userId,
            "PASSWORD_CLAIM_SECRET_BLOCK" to secretBlock,
            "PASSWORD_CLAIM_SIGNATURE" to signature,
            "TIMESTAMP" to timestamp,
        )
    }

    companion object {
        /** Primo seguro de 3072 bits (RFC 3526, grupo 15), o mesmo do Cognito. */
        val N = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DDE" +
                "F9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7EDEE3" +
                "86BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F8365" +
                "5D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E77" +
                "2C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA051015728E5A" +
                "8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7ABF5AE8CDB" +
                "0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200CBBE117577A61" +
                "5D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
            16,
        )
        val G: BigInteger = BigInteger.valueOf(2)
        val K: BigInteger = hashHex(padHex(N) + padHex(G))

        /** Hex com número par de dígitos e sem parecer negativo (como o Cognito espera). */
        fun padHex(value: BigInteger): String = padHex(value.toString(16))

        fun padHex(hex: String): String {
            return when {
                hex.length % 2 == 1 -> "0$hex"
                hex[0] in "89abcdefABCDEF" -> "00$hex"
                else -> hex
            }
        }

        fun hashHex(hex: String): BigInteger = BigInteger(1, sha256(hexToBytes(hex)))

        fun timestamp(now: Date): String =
            SimpleDateFormat("EEE MMM d HH:mm:ss 'UTC' yyyy", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .format(now)

        private fun hkdf(ikm: ByteArray, salt: ByteArray): ByteArray {
            val prk = hmac(salt, ikm)
            val info = "Caldera Derived Key".toByteArray(Charsets.UTF_8) + byteArrayOf(1)
            return hmac(prk, info).copyOf(16)
        }

        fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

        fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        fun hexToBytes(hex: String): ByteArray =
            ByteArray(hex.length / 2) { ((Character.digit(hex[it * 2], 16) shl 4) + Character.digit(hex[it * 2 + 1], 16)).toByte() }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
