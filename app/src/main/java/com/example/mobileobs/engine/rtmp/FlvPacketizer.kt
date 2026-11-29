package com.example.mobileobs.engine.rtmp

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * Converts Android MediaCodec H.264 Annex-B bitstreams and AAC frames into FLV video/audio tags
 * required by RTMP 1.0 ingest servers (YouTube Live, Facebook Live, Nginx-RTMP, SRS, etc.).
 */
object FlvPacketizer {

    /**
     * Splits an Annex-B byte array (containing 0x00000001 or 0x000001 start codes) into raw NAL units
     * without start codes.
     */
    fun extractAnnexBNalUnits(data: ByteArray, offset: Int = 0, length: Int = data.size): List<ByteArray> {
        val nalUnits = mutableListOf<ByteArray>()
        val end = (offset + length).coerceAtMost(data.size)
        var i = offset
        var nalStart = -1

        while (i < end) {
            val startCodeLen = matchStartCode(data, i, end)
            if (startCodeLen > 0) {
                if (nalStart >= 0 && i > nalStart) {
                    nalUnits.add(data.copyOfRange(nalStart, i))
                }
                i += startCodeLen
                nalStart = i
            } else {
                i++
            }
        }
        if (nalStart >= 0 && end > nalStart) {
            nalUnits.add(data.copyOfRange(nalStart, end))
        } else if (nalUnits.isEmpty() && end > offset) {
            // Buffer already stripped of start codes
            nalUnits.add(data.copyOfRange(offset, end))
        }
        return nalUnits
    }

    private fun matchStartCode(data: ByteArray, pos: Int, end: Int): Int {
        if (pos + 3 < end &&
            data[pos] == 0.toByte() &&
            data[pos + 1] == 0.toByte() &&
            data[pos + 2] == 0.toByte() &&
            data[pos + 3] == 1.toByte()
        ) {
            return 4
        }
        if (pos + 2 < end &&
            data[pos] == 0.toByte() &&
            data[pos + 1] == 0.toByte() &&
            data[pos + 2] == 1.toByte()
        ) {
            return 3
        }
        return 0
    }

    /**
     * Builds an FLV AVC Sequence Header (AVCDecoderConfigurationRecord) from SPS and PPS NAL units.
     */
    fun buildAvcSequenceHeader(sps: ByteArray, pps: ByteArray): ByteArray {
        val cleanSps = extractAnnexBNalUnits(sps).firstOrNull { (it[0].toInt() and 0x1F) == 7 } ?: sps
        val cleanPps = extractAnnexBNalUnits(pps).firstOrNull { (it[0].toInt() and 0x1F) == 8 } ?: pps

        val baos = ByteArrayOutputStream(16 + cleanSps.size + cleanPps.size)
        val out = DataOutputStream(baos)

        // FLV Video Tag Header: Keyframe (1) + CodecID AVC (7) => 0x17
        out.writeByte(0x17)
        // AVCPacketType: 0 = AVC sequence header
        out.writeByte(0x00)
        // CompositionTime: 0 (3 bytes)
        out.writeByte(0x00)
        out.writeByte(0x00)
        out.writeByte(0x00)

        // AVCDecoderConfigurationRecord (ISO/IEC 14496-15)
        out.writeByte(0x01) // configurationVersion
        out.writeByte(if (cleanSps.size > 1) cleanSps[1].toInt() and 0xFF else 0x42) // AVCProfileIndication
        out.writeByte(if (cleanSps.size > 2) cleanSps[2].toInt() and 0xFF else 0x00) // profile_compatibility
        out.writeByte(if (cleanSps.size > 3) cleanSps[3].toInt() and 0xFF else 0x1F) // AVCLevelIndication
        out.writeByte(0xFF) // 6 bits reserved (111111) + 2 bits lengthSizeMinusOne (11 -> 4 bytes)

        // SPS
        out.writeByte(0xE1) // 3 bits reserved (111) + 5 bits numOfSequenceParameterSets (1)
        out.writeShort(cleanSps.size)
        out.write(cleanSps)

        // PPS
        out.writeByte(0x01) // numOfPictureParameterSets (1)
        out.writeShort(cleanPps.size)
        out.write(cleanPps)

        out.flush()
        return baos.toByteArray()
    }

    /**
     * Converts an H.264 Annex-B encoded frame into an FLV AVC NALU tag with 4-byte length prefixes.
     * Skips inline SPS/PPS NAL units (types 7 & 8) since they are sent via sequence header.
     */
    fun buildAvcVideoTag(annexBFrame: ByteArray, isKeyFrame: Boolean): ByteArray? {
        val nalUnits = extractAnnexBNalUnits(annexBFrame)
            .filter { unit ->
                if (unit.isEmpty()) return@filter false
                val nalType = unit[0].toInt() and 0x1F
                nalType != 7 && nalType != 8 && nalType != 9
            }
        if (nalUnits.isEmpty()) return null

        val detectedKey = isKeyFrame || nalUnits.any { (it[0].toInt() and 0x1F) == 5 }
        val totalNaluBytes = nalUnits.sumOf { 4 + it.size }
        val baos = ByteArrayOutputStream(5 + totalNaluBytes)
        val out = DataOutputStream(baos)

        // FLV Video Tag Header: FrameType (1=keyframe, 2=inter) + CodecID (7=AVC)
        out.writeByte(if (detectedKey) 0x17 else 0x27)
        // AVCPacketType: 1 = AVC NALU
        out.writeByte(0x01)
        // CompositionTime = 0 (no B-frames in baseline/main live profile)
        out.writeByte(0x00)
        out.writeByte(0x00)
        out.writeByte(0x00)

        for (nalu in nalUnits) {
            out.writeInt(nalu.size)
            out.write(nalu)
        }
        out.flush()
        return baos.toByteArray()
    }

    /**
     * Builds an FLV AAC Sequence Header tag (AudioSpecificConfig from MediaCodec csd-0).
     */
    fun buildAacSequenceHeader(audioSpecificConfig: ByteArray): ByteArray {
        val out = ByteArray(2 + audioSpecificConfig.size)
        // SoundFormat=10 (AAC), SoundRate=3 (44kHz flag per FLV spec), SoundSize=1 (16-bit), SoundType=1 (Stereo) => 0xAF
        out[0] = 0xAF.toByte()
        out[1] = 0x00 // AACPacketType: 0 = AAC sequence header
        System.arraycopy(audioSpecificConfig, 0, out, 2, audioSpecificConfig.size)
        return out
    }

    /**
     * Builds an FLV AAC Raw Audio Frame tag.
     */
    fun buildAacAudioTag(rawAacFrame: ByteArray): ByteArray {
        val out = ByteArray(2 + rawAacFrame.size)
        out[0] = 0xAF.toByte()
        out[1] = 0x01 // AACPacketType: 1 = AAC raw
        System.arraycopy(rawAacFrame, 0, out, 2, rawAacFrame.size)
        return out
    }

    /**
     * Synthesizes a valid 2-byte ISO 14496-3 AudioSpecificConfig if encoder csd-0 is unavailable.
     */
    fun createFallbackAudioSpecificConfig(sampleRateHz: Int, channelCount: Int): ByteArray {
        val freqIndex = when (sampleRateHz) {
            96000 -> 0
            88200 -> 1
            64000 -> 2
            48000 -> 3
            44100 -> 4
            32000 -> 5
            24000 -> 6
            22050 -> 7
            16000 -> 8
            else -> 4
        }
        val audioObjectType = 2 // AAC-LC
        val b0 = ((audioObjectType shl 3) or (freqIndex ushr 1)) and 0xFF
        val b1 = (((freqIndex and 0x01) shl 7) or ((channelCount and 0x0F) shl 3)) and 0xFF
        return byteArrayOf(b0.toByte(), b1.toByte())
    }
}
