package com.example.carwithin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EasyConnBleProtocolTest {
    private fun hex(s: String): ByteArray {
        val clean = s.replace(" ", "")
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    @Test
    fun encodesExactCapturedHandshakeAndBuildNetAndApFrames() {
        assertArrayEquals(
            hex("245004700A"),
            EasyConnBleProtocol.buildNetRequestFrame(),
        )
        assertArrayEquals(
            hex("2430447B2270686F6E6554797065223A302C2270686F6E654944223A2236323237653236382D353031372D343230622D613966612D363164613035626666356163227D7D0A"),
            EasyConnBleProtocol.handshakeFrame("6227e268-5017-420b-a9fa-61da05bff5ac"),
        )
        assertArrayEquals(
            hex("24524B7B2261757468223A2257504132222C226D6163223A22222C22707764223A226D31656F786C693435367071222C2273736964223A2245617379636F6E6E5F41502D39343434227D3B0A"),
            EasyConnBleProtocol.apInfoFrame("Easyconn_AP-9444", "m1eoxli456pq"),
        )
    }

    @Test
    fun reassemblesTenByteChunksAndParsesCapturedResponses() {
        val assembler = EasyConnBleProtocol.FrameAssembler()
        val statusMinus1 = hex("2450157B0A0922737461747573223A092D310A7D550A")
        val status2 = hex("2450147B0A0922737461747573223A09320A7D7A0A")
        val carNet = hex("24536C7B0A0922636E74223A09312C0A092264617461223A095B7B0A090909226E616D65223A0922776C616E30222C0A090909226970223A09223139322E3136382E34392E3635222C0A090909226D61736B223A09223235352E3235352E3235352E30220A09097D5D0A7D7E0A")

        val stream = byteArrayOf(0x00, 0xFF.toByte()) + statusMinus1 + status2 + carNet
        val decoded = mutableListOf<EasyConnBleProtocol.Frame>()
        for (chunk in EasyConnBleProtocol.chunks(stream, 10)) {
            decoded.addAll(assembler.append(chunk))
        }
        assertEquals(3, decoded.size)
        assertEquals(EasyConnBleProtocol.CMD_BUILD_NET, decoded[0].cmd)
        assertEquals(-1, EasyConnBleProtocol.parseBuildNetStatus(decoded[0].payload))
        assertEquals(EasyConnBleProtocol.CMD_BUILD_NET, decoded[1].cmd)
        assertEquals(2, EasyConnBleProtocol.parseBuildNetStatus(decoded[1].payload))
        assertEquals(EasyConnBleProtocol.CMD_CAR_NET_INFO, decoded[2].cmd)
        assertEquals("192.168.49.65", EasyConnBleProtocol.parseCarIpv4(decoded[2].payload))
    }

    @Test
    fun profileConfiguresKove450RREasyConnCorrectly() {
        val profile = StreamProfile.kove450RREasyConn()
        assertEquals(640, profile.width())
        assertEquals(352, profile.height())
        assertEquals(30, profile.fps())
        assertEquals(4194304, profile.bitrate())
        assertTrue(profile.easyConn())
        assertTrue(profile.easyConnBle())
        assertEquals("net.easyconn.carman.easyride", profile.pxcPackage("com.xmz28.carwithin"))
        assertEquals("凯越 450RR 曼岛一代（亿连仪表）", InstrumentModel.KOVE_450RR_MAN_ISLAND_1.title)
        assertEquals("凯越 450R 24 款（亿连仪表）", InstrumentModel.KOVE_450R_2024.title)
        assertTrue(InstrumentModel.KOVE_450R_2024.usesEasyConnBle)
        assertTrue(!InstrumentModel.KOVE_450R_2024.usesThinkerRide)
        assertTrue(!InstrumentModel.KOVE_450R_2024.matches("KY3589E4"))
    }

    @Test
    fun proportionalCarLifeCanvasAdaptsToInstrumentsAndPhones() {
        assertEquals(1920 to 1056, resolveCarLifeCanvas(
            CarLifeResolutionMode.INSTRUMENT_PROPORTIONAL, InstrumentModel.KOVE_450RR_MAN_ISLAND_1, 1220, 2656))
        assertEquals(1920 to 1056, resolveCarLifeCanvas(
            CarLifeResolutionMode.INSTRUMENT_PROPORTIONAL, InstrumentModel.KOVE_450R_2024, 1220, 2656))
        assertEquals(1800 to 1080, resolveCarLifeCanvas(
            CarLifeResolutionMode.INSTRUMENT_PROPORTIONAL, InstrumentModel.HONDA_NS125LA, 1220, 2656))
        assertEquals(1920 to 928, resolveCarLifeCanvas(
            CarLifeResolutionMode.INSTRUMENT_PROPORTIONAL, InstrumentModel.CFMOTO_5, 1220, 2656))
        assertEquals(1080 to 1624, resolveCarLifeCanvas(
            CarLifeResolutionMode.INSTRUMENT_PROPORTIONAL, InstrumentModel.ZONGSHEN_RT150E, 1220, 2656))
        assertEquals(1920 to 880, resolveCarLifeCanvas(
            CarLifeResolutionMode.PHONE_PROPORTIONAL, InstrumentModel.KOVE_450RR_MAN_ISLAND_1, 1220, 2656))
        assertEquals(1920 to 864, resolveCarLifeCanvas(
            CarLifeResolutionMode.PHONE_PROPORTIONAL, InstrumentModel.KOVE_450RR_MAN_ISLAND_1, 1080, 2400))
    }
}
