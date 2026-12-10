package br.com.ricardo.arcondicionado.cloud

import br.com.ricardo.arcondicionado.cloud.CognitoSrp.Companion.hmac
import br.com.ricardo.arcondicionado.cloud.CognitoSrp.Companion.sha256
import br.com.ricardo.arcondicionado.cloud.CognitoSrp.Companion.toHex
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class AwsCredentials(
    val accessKeyId: String,
    val secretKey: String,
    val sessionToken: String,
    /** Validade em epoch (ms). */
    val expiresAtMs: Long,
)

/** Assinatura AWS SigV4 por query string, usada para abrir o MQTT por WebSocket na AWS IoT. */
object SigV4 {
    fun presignMqttUrl(
        host: String,
        region: String,
        credentials: AwsCredentials,
        now: Date = Date(),
        service: String = "iotdevicegateway",
    ): String {
        val amzDate = format("yyyyMMdd'T'HHmmss'Z'", now)
        val date = amzDate.substring(0, 8)
        val scope = "$date/$region/$service/aws4_request"
        val params = sortedMapOf(
            "X-Amz-Algorithm" to "AWS4-HMAC-SHA256",
            "X-Amz-Credential" to "${credentials.accessKeyId}/$scope",
            "X-Amz-Date" to amzDate,
            "X-Amz-Expires" to "86400",
            "X-Amz-SignedHeaders" to "host",
        )
        val query = params.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
        val canonical = listOf("GET", "/mqtt", query, "host:$host", "", "host", sha256(ByteArray(0)).toHex())
            .joinToString("\n")
        val toSign = listOf("AWS4-HMAC-SHA256", amzDate, scope, sha256(canonical.toByteArray()).toHex())
            .joinToString("\n")
        var key = hmac("AWS4${credentials.secretKey}".toByteArray(), date.toByteArray())
        for (part in listOf(region, service, "aws4_request")) key = hmac(key, part.toByteArray())
        val signature = hmac(key, toSign.toByteArray()).toHex()
        // Na AWS IoT o token de sessão entra depois da assinatura.
        return "wss://$host/mqtt?$query&X-Amz-Signature=$signature" +
            "&X-Amz-Security-Token=${encode(credentials.sessionToken)}"
    }

    /** Codificação de URI da AWS (RFC 3986: só A-Z a-z 0-9 - _ . ~ ficam como estão). */
    fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

    private fun format(pattern: String, date: Date) =
        SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(date)
}
