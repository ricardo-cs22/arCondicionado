package br.com.ricardo.arcondicionado

import br.com.ricardo.arcondicionado.cloud.AwsCredentials
import br.com.ricardo.arcondicionado.cloud.CognitoSrp
import br.com.ricardo.arcondicionado.cloud.MqttCodec
import br.com.ricardo.arcondicionado.cloud.SigV4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Date

class CloudTest {

    /** Simula o lado do Cognito: o cliente e o "servidor" precisam chegar à mesma chave. */
    @Test
    fun srpClientAndServerAgree() {
        val pool = "s6T1EfUgP"
        val user = "abc-123"
        val password = "senha de teste"
        val salt = BigInteger(1, ByteArray(16).also { SecureRandom().nextBytes(it) })

        val userHash = CognitoSrp.sha256("$pool$user:$password".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val x = CognitoSrp.hashHex(CognitoSrp.padHex(salt) + userHash)
        val v = CognitoSrp.G.modPow(x, CognitoSrp.N)
        val b = BigInteger(1, ByteArray(64).also { SecureRandom().nextBytes(it) })
        val bigB = CognitoSrp.K.multiply(v).add(CognitoSrp.G.modPow(b, CognitoSrp.N)).mod(CognitoSrp.N)

        val client = CognitoSrp(pool)
        val clientKey = client.passwordKey(user, password, bigB, salt.toString(16))

        val u = CognitoSrp.hashHex(CognitoSrp.padHex(client.bigA) + CognitoSrp.padHex(bigB))
        val serverS = client.bigA.multiply(v.modPow(u, CognitoSrp.N)).modPow(b, CognitoSrp.N)
        val prk = CognitoSrp.hmac(
            CognitoSrp.hexToBytes(CognitoSrp.padHex(u)),
            CognitoSrp.hexToBytes(CognitoSrp.padHex(serverS)),
        )
        val serverKey = CognitoSrp.hmac(prk, "Caldera Derived Key".toByteArray() + byteArrayOf(1)).copyOf(16)

        assertArrayEquals(serverKey, clientKey)
        assertFalse(client.passwordKey(user, "senha errada", bigB, salt.toString(16)).contentEquals(serverKey))
    }

    /** Valores de referência gerados com a pycognito (a mesma lógica do app oficial). */
    @Test
    fun srpMatchesPycognito() {
        val srp = CognitoSrp("s6T1EfUgP", smallA = BigInteger("1234567890abcdef1234567890abcdef", 16))
        val bigB = CognitoSrp.G.modPow(BigInteger.valueOf(987654321), CognitoSrp.N)
        fun key(salt: String) = srp.passwordKey("abc-123", "senha.10", bigB, salt).joinToString("") { "%02x".format(it) }
        assertEquals("9e186504cde45e1af7597b786a6ae00a", key("0a1b2c3d4e5f60718293a4b5c6d7e8f9"))
        assertEquals("80768703f2bbdd2754ae1cb4e6d0d43b", key("9a1b2c3d4e5f60718293a4b5c6d7e8f9"))
    }

    @Test
    fun srpPrimeAndPadding() {
        assertEquals(3072, CognitoSrp.N.bitLength())
        assertTrue(CognitoSrp.N.isProbablePrime(30))
        assertEquals("00ff", CognitoSrp.padHex(BigInteger.valueOf(255)))
        assertEquals("0f", CognitoSrp.padHex(BigInteger.valueOf(15)))
        assertEquals("7f", CognitoSrp.padHex(BigInteger.valueOf(127)))
    }

    @Test
    fun srpTimestampHasNoLeadingZeroOnDay() {
        // 5 de março de 2024, 09:07:03 UTC
        assertEquals("Tue Mar 5 09:07:03 UTC 2024", CognitoSrp.timestamp(Date(1709629623000L)))
    }

    @Test
    fun mqttPacketsRoundTrip() {
        val publish = MqttCodec.publish("\$aws/things/x/shadow/get/accepted", """{"a":1}""".toByteArray())
        val reader = MqttCodec.Reader()
        // Chega picado em dois pedaços, junto com um CONNACK.
        val all = byteArrayOf(0x20, 2, 0, 0) + publish
        val first = reader.feed(all.copyOfRange(0, 7))
        val rest = reader.feed(all.copyOfRange(7, all.size))
        assertEquals(listOf(MqttCodec.Packet.ConnAck(0)), first)
        val p = rest.single() as MqttCodec.Packet.Publish
        assertEquals("\$aws/things/x/shadow/get/accepted", p.topic)
        assertEquals("""{"a":1}""", String(p.payload))
    }

    @Test
    fun mqttLongRemainingLength() {
        val payload = ByteArray(300) { 'a'.code.toByte() }
        val packet = MqttCodec.publish("t", payload)
        assertEquals(0x30, packet[0].toInt())
        // 300 + 3 (tópico) = 303 → 0xAF 0x02
        assertEquals(0xAF, packet[1].toInt() and 0xFF)
        assertEquals(0x02, packet[2].toInt())
        val p = MqttCodec.Reader().feed(packet).single() as MqttCodec.Packet.Publish
        assertEquals(300, p.payload.size)
    }

    @Test
    fun presignedUrlHasSignatureAndTokenLast() {
        val url = SigV4.presignMqttUrl(
            host = "exemplo-ats.iot.us-east-1.amazonaws.com",
            region = "us-east-1",
            credentials = AwsCredentials("AKID", "SEGREDO", "tok/en+=", 0),
            now = Date(1709629623000L),
        )
        assertTrue(url.startsWith("wss://exemplo-ats.iot.us-east-1.amazonaws.com/mqtt?X-Amz-Algorithm=AWS4-HMAC-SHA256"))
        assertTrue(url.contains("X-Amz-Credential=AKID%2F20240305%2Fus-east-1%2Fiotdevicegateway%2Faws4_request"))
        assertTrue(Regex("X-Amz-Signature=[0-9a-f]{64}&X-Amz-Security-Token=tok%2Fen%2B%3D$").containsMatchIn(url))
    }

    @Test
    fun deviceUsesCloudOnlyWhenLocalIsMissing() {
        val config = AcConfig("Sala", "k", "")
        assertTrue(DeviceUi(config, cloudId = "t1").viaCloud)
        assertFalse(DeviceUi(config, ip = "1.2.3.4", cloudId = "t1").viaCloud)
        assertEquals(Connection.CONNECTED, DeviceUi(config, cloudId = "t1").connection(false))
        assertEquals(Connection.OFFLINE, DeviceUi(config).connection(false))
    }

    @Test
    fun shadowReportedParsesLikeLocal() {
        val reported = org.json.JSONObject(
            """{"port1":{"power":1,"mode":3,"temperature":23.0,"fan":17,"sensors":{"room_temp":26.0}},"connected":true,"ac_unit_type":"COOL_ONLY"}"""
        )
        val s = AcStatus.fromJson(reported)!!
        assertTrue(s.power)
        assertEquals(23, s.temperature)
        assertEquals(26.0, s.roomTemp!!, 0.0)
    }
}
