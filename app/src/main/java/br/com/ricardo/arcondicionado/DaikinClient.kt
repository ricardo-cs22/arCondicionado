package br.com.ricardo.arcondicionado

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import javax.net.SocketFactory

/** Fala com o aparelho por TCP na porta 15914, com pedidos HTTP montados à mão (como a biblioteca oficial). */
class DaikinClient(private val socketFactory: () -> SocketFactory = { SocketFactory.getDefault() }) {

    /** endpoint: "acstatus" (estado) ou "device" (capacidades: heat, v_sw, apn...). */
    suspend fun read(ip: String, key: ByteArray, endpoint: String, timeoutMs: Int = 8_000): JSONObject =
        withContext(Dispatchers.IO) {
            val body = exchange(ip, "GET /$endpoint HTTP/1.1\r\nhost: $ip\r\n\r\n", timeoutMs)
            DaikinProtocol.parseBody(body, key)
        }

    /** Envia {"port1": {...}} e devolve o estado que o aparelho responde. */
    suspend fun send(ip: String, key: ByteArray, payload: JSONObject, timeoutMs: Int = 10_000): JSONObject =
        withContext(Dispatchers.IO) {
            val body = DaikinProtocol.buildCommandBody(payload.toString(), key)
            val request = "POST /acstatus HTTP/1.1\r\nHost: $ip\r\nContent-Length: ${body.length}\r\n\r\n$body"
            DaikinProtocol.parseBody(exchange(ip, request, timeoutMs), key)
        }

    private fun exchange(ip: String, request: String, timeoutMs: Int): String {
        socketFactory().createSocket().use { socket ->
            socket.connect(InetSocketAddress(ip, DaikinProtocol.PORT), minOf(timeoutMs, 5_000))
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            val input = socket.getInputStream()
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(1024)
            while (true) {
                val n = try {
                    input.read(chunk)
                } catch (e: SocketTimeoutException) {
                    if (buffer.size() > 0) -1 else throw e
                }
                if (n < 0) break
                buffer.write(chunk, 0, n)
                if (isComplete(String(buffer.toByteArray(), Charsets.US_ASCII))) break
            }
            return extractBody(String(buffer.toByteArray(), Charsets.US_ASCII))
        }
    }

    companion object {
        private val CONTENT_LENGTH = Regex("""content-length:\s*(\d+)""", RegexOption.IGNORE_CASE)

        internal fun isComplete(response: String): Boolean {
            val split = response.indexOf("\r\n\r\n")
            if (split < 0) return false
            val length = CONTENT_LENGTH.find(response.substring(0, split))?.groupValues?.get(1)?.toIntOrNull()
                ?: return false
            return response.length - (split + 4) >= length
        }

        internal fun extractBody(response: String): String {
            if (response.contains("404 Not Found")) throw DaikinProtocolException("Aparelho não reconheceu o pedido")
            val split = response.indexOf("\r\n\r\n")
            if (split < 0) throw DaikinProtocolException("Resposta inválida")
            val body = response.substring(split + 4).trim()
            if (body.isEmpty()) throw DaikinProtocolException("Resposta vazia")
            return body
        }
    }
}
