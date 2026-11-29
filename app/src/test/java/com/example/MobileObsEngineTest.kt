package com.example

import com.example.mobileobs.engine.rtmp.Amf0Codec
import com.example.mobileobs.engine.rtmp.FlvPacketizer
import com.example.mobileobs.engine.rtmp.RtmpUrlParser
import com.example.mobileobs.security.StreamKeyVault
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileObsEngineTest {

    @Test
    fun rtmpUrlParser_parsesFacebookRtmpsCorrectly() {
        val result = RtmpUrlParser.parse(
            serverUrl = "rtmps://live-api-s.facebook.com:443/rtmp/",
            rawStreamKey = "FB-secret-key-9999"
        )
        assertTrue(result.isSuccess)
        val ep = result.getOrThrow()
        assertTrue(ep.isSecure)
        assertEquals("live-api-s.facebook.com", ep.host)
        assertEquals(443, ep.port)
        assertEquals("rtmp", ep.app)
        assertEquals("FB-secret-key-9999", ep.streamKey)
        assertFalse(ep.safeDisplayUrl.contains("FB-secret-key-9999"))
    }

    @Test
    fun rtmpUrlParser_parsesYouTubeAndCustomPorts() {
        val yt = RtmpUrlParser.parse("rtmp://a.rtmp.youtube.com/live2", "abcd-1234-efgh").getOrThrow()
        assertFalse(yt.isSecure)
        assertEquals(1935, yt.port)
        assertEquals("live2", yt.app)

        val custom = RtmpUrlParser.parse("rtmp://ingest.example.org:1936/studio/live", "mykey").getOrThrow()
        assertEquals(1936, custom.port)
        assertEquals("studio/live", custom.app)
    }

    @Test
    fun rtmpUrlParser_rejectsInvalidSchemeOrBlankKey() {
        assertTrue(RtmpUrlParser.parse("https://example.com/live", "key").isFailure)
        assertTrue(RtmpUrlParser.parse("rtmp://example.com/live", "   ").isFailure)
    }

    @Test
    fun amf0Codec_roundTripsConnectAndStatusObjects() {
        val props = linkedMapOf<String, Any?>(
            "app" to "live2",
            "tcUrl" to "rtmps://a.rtmps.youtube.com/live2",
            "fpad" to false,
            "audioCodecs" to 1024.0
        )
        val encoded = Amf0Codec.encodeValues("connect", 1.0, props)
        val decoded = Amf0Codec.decodeAll(encoded)

        assertEquals(3, decoded.size)
        assertEquals("connect", decoded[0])
        assertEquals(1.0, decoded[1])
        val obj = decoded[2] as Map<*, *>
        assertEquals("live2", obj["app"])
        assertEquals(false, obj["fpad"])
        assertEquals(1024.0, obj["audioCodecs"])
    }

    @Test
    fun flvPacketizer_buildsValidAvcSequenceHeaderAndNaluTag() {
        val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F)
        val pps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())

        val seqHeader = FlvPacketizer.buildAvcSequenceHeader(sps, pps)
        assertEquals(0x17.toByte(), seqHeader[0]) // Keyframe + AVC
        assertEquals(0x00.toByte(), seqHeader[1]) // Sequence header
        assertEquals(0x01.toByte(), seqHeader[5]) // avcC config version
        assertEquals(0x42.toByte(), seqHeader[6]) // Baseline profile

        val idrAnnexB = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
        val videoTag = FlvPacketizer.buildAvcVideoTag(idrAnnexB, isKeyFrame = true)
        assertNotNull(videoTag)
        assertEquals(0x17.toByte(), videoTag!![0]) // Keyframe
        assertEquals(0x01.toByte(), videoTag[1])   // AVC NALU
        assertEquals(3, videoTag[8].toInt())       // 4-byte length prefix == 3 bytes NALU
    }

    @Test
    fun flvPacketizer_buildsValidAacTags() {
        val asc = FlvPacketizer.createFallbackAudioSpecificConfig(44100, 2)
        assertEquals(2, asc.size)
        val header = FlvPacketizer.buildAacSequenceHeader(asc)
        assertEquals(0xAF.toByte(), header[0])
        assertEquals(0x00.toByte(), header[1])
        assertArrayEquals(asc, header.copyOfRange(2, 4))
    }

    @Test
    fun streamKeyVault_masksAndRedactsKeysNeverExposingPlaintext() {
        val secret = "live_9876543210_supersecret"
        val masked = StreamKeyVault.maskKey(secret)
        assertFalse(masked.contains("super"))
        assertTrue(masked.endsWith("cret"))

        val redacted = StreamKeyVault.redactSensitive(
            "Error publishing key live_9876543210_supersecret?token=abc123",
            secret
        )
        assertFalse(redacted.contains(secret))
        assertFalse(redacted.contains("abc123"))
        assertTrue(redacted.contains("[REDACTED_KEY]"))
    }
}
