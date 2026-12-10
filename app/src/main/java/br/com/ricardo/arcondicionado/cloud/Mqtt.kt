package br.com.ricardo.arcondicionado.cloud

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Pacotes MQTT 3.1.1 (só o necessário: CONNECT, SUBSCRIBE, PUBLISH QoS 0, PING). */
object MqttCodec {
    sealed interface Packet {
        data class ConnAck(val returnCode: Int) : Packet
        data class SubAck(val packetId: Int) : Packet
        data class Publish(val topic: String, val payload: ByteArray) : Packet
        data class Other(val type: Int) : Packet
    }

    fun connect(clientId: String, keepAliveSec: Int = 60): ByteArray {
        val body = ByteArrayOutputStream().apply {
            writeString("MQTT")
            write(4) // versão 3.1.1
            write(0x02) // clean session
            write(keepAliveSec shr 8); write(keepAliveSec and 0xFF)
            writeString(clientId)
        }.toByteArray()
        return packet(0x10, body)
    }

    fun subscribe(packetId: Int, topics: List<String>): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write(packetId shr 8); write(packetId and 0xFF)
            topics.forEach { writeString(it); write(0) }
        }.toByteArray()
        return packet(0x82, body)
    }

    fun publish(topic: String, payload: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().apply { writeString(topic); write(payload) }.toByteArray()
        return packet(0x30, body)
    }

    val PING = byteArrayOf(0xC0.toByte(), 0)
    val DISCONNECT = byteArrayOf(0xE0.toByte(), 0)

    fun packet(header: Int, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(header)
        var len = body.size
        do {
            var b = len % 128
            len /= 128
            if (len > 0) b = b or 0x80
            write(b)
        } while (len > 0)
        write(body)
    }.toByteArray()

    /** Junta os pedaços que chegam pelo WebSocket e separa os pacotes completos. */
    class Reader {
        private var buffer = ByteArray(0)

        fun feed(bytes: ByteArray): List<Packet> {
            buffer += bytes
            val out = mutableListOf<Packet>()
            while (true) {
                if (buffer.size < 2) break
                var len = 0
                var mult = 1
                var i = 1
                var complete = false
                while (i < buffer.size && i <= 4) {
                    val b = buffer[i].toInt() and 0xFF
                    len += (b and 0x7F) * mult
                    mult *= 128
                    i++
                    if (b and 0x80 == 0) { complete = true; break }
                }
                if (!complete || buffer.size < i + len) break
                out += decode(buffer[0].toInt() and 0xFF, buffer.copyOfRange(i, i + len))
                buffer = buffer.copyOfRange(i + len, buffer.size)
            }
            return out
        }

        private fun decode(header: Int, body: ByteArray): Packet = when (header shr 4) {
            2 -> Packet.ConnAck(body.getOrElse(1) { 0 }.toInt() and 0xFF)
            9 -> Packet.SubAck(((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF))
            3 -> {
                val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                val topic = String(body, 2, topicLen, Charsets.UTF_8)
                val qos = (header shr 1) and 0x03
                val start = 2 + topicLen + if (qos > 0) 2 else 0
                Packet.Publish(topic, body.copyOfRange(start, body.size))
            }
            else -> Packet.Other(header shr 4)
        }
    }

    private fun ByteArrayOutputStream.writeString(s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        write(bytes.size shr 8); write(bytes.size and 0xFF); write(bytes)
    }
}

/** Conexão MQTT sobre WebSocket (subprotocolo "mqtt"), como o app oficial faz na AWS IoT. */
class MqttWebSocket(private val http: OkHttpClient) {
    private var socket: WebSocket? = null
    private val connAck = CompletableDeferred<Int>()
    private val subAck = CompletableDeferred<Unit>()
    val messages = Channel<MqttCodec.Packet.Publish>(Channel.UNLIMITED)

    @Volatile
    var closed = false
        private set

    suspend fun open(url: String, clientId: String, topics: List<String>) {
        val reader = MqttCodec.Reader()
        val request = Request.Builder().url(url).header("Sec-WebSocket-Protocol", "mqtt").build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(MqttCodec.connect(clientId).toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                for (p in reader.feed(bytes.toByteArray())) when (p) {
                    is MqttCodec.Packet.ConnAck -> connAck.complete(p.returnCode)
                    is MqttCodec.Packet.SubAck -> subAck.complete(Unit)
                    is MqttCodec.Packet.Publish -> messages.trySend(p)
                    else -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                fail(IOException("Nuvem: ${response?.code ?: t.javaClass.simpleName}", t))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail(IOException("Nuvem fechou a conexão ($code)"))
            }
        })
        withTimeout(10_000) {
            val rc = connAck.await()
            if (rc != 0) throw IOException("Nuvem recusou a conexão ($rc)")
            socket!!.send(MqttCodec.subscribe(1, topics).toByteString())
            subAck.await()
        }
    }

    fun publish(topic: String, payload: String) {
        val ok = socket?.send(MqttCodec.publish(topic, payload.toByteArray(Charsets.UTF_8)).toByteString()) ?: false
        if (!ok) throw IOException("Conexão com a nuvem caiu")
    }

    fun ping() {
        socket?.send(MqttCodec.PING.toByteString())
    }

    fun close() {
        closed = true
        socket?.send(MqttCodec.DISCONNECT.toByteString())
        socket?.close(1000, null)
        messages.close()
    }

    private fun fail(e: Throwable) {
        closed = true
        connAck.completeExceptionally(e)
        subAck.completeExceptionally(e)
        messages.close(e)
    }
}
