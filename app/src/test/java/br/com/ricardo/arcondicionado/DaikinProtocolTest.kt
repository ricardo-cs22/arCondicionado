package br.com.ricardo.arcondicionado

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class DaikinProtocolTest {

    // Chave e IV fictícios, só para teste
    private val key = ByteArray(16) { (it * 7 + 3).toByte() }
    private val iv = ByteArray(16) { (0xA0 + it).toByte() }

    @Test
    fun crcMatchesCrc16GenibusCheckValue() {
        // Tabela 0x1021, início 0xFFFF, XOR final 0xFFFF = CRC-16/GENIBUS; valor de verificação 0xD64E
        assertEquals(0xD64E, DaikinProtocol.crc16("123456789".toByteArray()))
    }

    @Test
    fun cfbMatchesJceAesCfb128() {
        val data = "{\"port1\":{\"power\":1,\"mode\":3,\"temperature\":24}}BZ".toByteArray()
        val cipher = Cipher.getInstance("AES/CFB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val jce = cipher.doFinal(data)
        val ours = DaikinProtocol.cfb(key, iv, data, encrypt = true)
        assertArrayEquals(jce, ours)
        assertArrayEquals(data, DaikinProtocol.cfb(key, iv, ours, encrypt = false))
    }

    @Test
    fun commandBodyHasIvCipherAndCrc() {
        val json = "{\"port1\":{\"temperature\":23}}"
        val raw = Base64.getDecoder().decode(DaikinProtocol.buildCommandBody(json, key, iv))
        assertArrayEquals(iv, raw.copyOfRange(0, 16))
        val crc = (raw[raw.size - 2].toInt() and 0xFF) or ((raw[raw.size - 1].toInt() and 0xFF) shl 8)
        assertEquals(DaikinProtocol.crc16(raw, raw.size - 2), crc)
        val plain = DaikinProtocol.cfb(key, iv, raw.copyOfRange(16, raw.size - 2), encrypt = false)
        assertEquals(json + "BZ", String(plain))
    }

    @Test
    fun parsesDeviceResponseWithExtraByteAfterIv() {
        val json = "{\"port1\":{\"power\":1,\"mode\":3,\"temperature\":24.0,\"fan\":7," +
            "\"sensors\":{\"room_temp\":25.0,\"out_temp\":31.0}}}"
        val encrypted = DaikinProtocol.cfb(key, iv, json.toByteArray(), encrypt = true)
        val frame = DaikinProtocol.withCrc(iv + byteArrayOf(0x5E) + encrypted)
        val parsed = DaikinProtocol.parseBody(Base64.getEncoder().encodeToString(frame), key)
        assertEquals(24.0, parsed.getJSONObject("port1").getDouble("temperature"), 0.0)
    }

    @Test(expected = DaikinProtocolException::class)
    fun rejectsCorruptedCrc() {
        val encrypted = DaikinProtocol.cfb(key, iv, "{}".toByteArray(), encrypt = true)
        val frame = DaikinProtocol.withCrc(iv + byteArrayOf(0) + encrypted)
        frame[frame.size - 1] = (frame[frame.size - 1] + 1).toByte()
        DaikinProtocol.parseBody(Base64.getEncoder().encodeToString(frame), key)
    }

    @Test(expected = DaikinProtocolException::class)
    fun wrongKeyIsReported() {
        val encrypted = DaikinProtocol.cfb(key, iv, "{\"port1\":{\"power\":1}}".toByteArray(), encrypt = true)
        val frame = DaikinProtocol.withCrc(iv + byteArrayOf(0) + encrypted)
        DaikinProtocol.parseBody(Base64.getEncoder().encodeToString(frame), ByteArray(16) { 1 })
    }

    @Test
    fun statusFromRealResponseShape() {
        val root = JSONObject(
            "{\"port1\":{\"power\":1,\"mode\":3,\"temperature\":24.0,\"fan\":7,\"h_swing\":0,\"v_swing\":1," +
                "\"sensors\":{\"room_temp\":25.0,\"out_temp\":31.0},\"fw_ver\":\"p1.0.4.1\"},\"idu\":1}"
        )
        val s = AcStatus.fromJson(root)!!
        assertTrue(s.power)
        assertEquals(AcMode.COOL, s.mode)
        assertEquals(24, s.temperature)
        assertEquals(FanSpeed.L5, s.fan)
        assertEquals(25.0, s.roomTemp!!, 0.0)
        assertEquals(31.0, s.outTemp!!, 0.0)
        assertTrue(s.vSwing)
        assertFalse(s.hSwing)
    }

    @Test
    fun swingCommandsAndPartialUpdate() {
        assertEquals("{\"v_swing\":1}", AcCommands.vSwing(true).toString())
        assertEquals("{\"h_swing\":0}", AcCommands.hSwing(false).toString())
        val previous = AcStatus(true, AcMode.COOL, 22, FanSpeed.AUTO, 26.0, 30.0, vSwing = true)
        val s = AcStatus.fromJson(JSONObject("{\"port1\":{\"temperature\":23}}"), previous)!!
        assertTrue(s.vSwing)
    }

    @Test
    fun ecoFollowsOfficialPresets() {
        assertEquals("{\"econo\":1}", AcCommands.econo(true).toString())
        val off = AcCommands.econo(false)
        assertEquals(0, off.getInt("econo"))
        assertEquals(0, off.getInt("powerchill"))
        assertTrue(AcStatus.fromJson(JSONObject("{\"port1\":{\"econo\":1}}"))!!.econo)
    }

    @Test
    fun partialStatusKeepsPreviousValues() {
        val previous = AcStatus(true, AcMode.COOL, 22, FanSpeed.AUTO, 26.0, 30.0)
        val s = AcStatus.fromJson(JSONObject("{\"port1\":{\"power\":0}}"), previous)!!
        assertFalse(s.power)
        assertEquals(22, s.temperature)
        assertEquals(26.0, s.roomTemp!!, 0.0)
    }

    @Test
    fun modeCodesFollowOfficialMapping() {
        assertEquals(AcMode.AUTO, AcMode.fromCode(7))
        assertEquals(AcMode.AUTO, AcMode.fromCode(0))
        assertEquals(AcMode.FAN, AcMode.fromCode(6))
        assertEquals(17, AcCommands.mode(AcMode.DRY).getInt("fan"))
        assertEquals(1, AcCommands.mode(AcMode.COOL).getInt("power"))
        assertNull(AcMode.DRY.tempRange)
    }

    @Test
    fun parsesDeviceList() {
        val list = DeviceConfig.parse("Sala|abc==|192.168.0.5; Quarto|def==|;|ghi==;Sem chave||")
        assertEquals(3, list.size)
        assertEquals(AcConfig("Sala", "abc==", "192.168.0.5"), list[0])
        assertEquals("", list[1].ip)
        assertEquals("Ar-condicionado", list[2].name)
    }

    @Test
    fun httpFramingUsesContentLength() {
        val partial = "HTTP/1.1 200 OK\r\n\t\tContent-Length: 8\r\n\r\nabcd"
        assertFalse(DaikinClient.isComplete(partial))
        assertTrue(DaikinClient.isComplete(partial + "efgh"))
        assertEquals("abcdefgh", DaikinClient.extractBody(partial + "efgh"))
    }
}
