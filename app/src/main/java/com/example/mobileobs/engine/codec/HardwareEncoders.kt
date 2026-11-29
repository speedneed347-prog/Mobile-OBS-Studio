package com.example.mobileobs.engine.codec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware H.264 (AVC) Surface-input encoder + AAC-LC PCM-input encoder built on Android MediaCodec.
 */
class HardwareEncoders(private val callback: Callback) {

    interface Callback {
        fun onVideoFormatChanged(format: MediaFormat, sps: ByteArray?, pps: ByteArray?)
        fun onVideoEncoded(data: ByteArray, info: MediaCodec.BufferInfo)
        fun onAudioFormatChanged(format: MediaFormat, audioSpecificConfig: ByteArray?)
        fun onAudioEncoded(data: ByteArray, info: MediaCodec.BufferInfo)
        fun onEncoderError(message: String)
    }

    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var videoInputSurface: Surface? = null

    private val running = AtomicBoolean(false)
    private var videoDrainThread: Thread? = null
    private var audioDrainThread: Thread? = null
    private val audioInputLock = Any()

    fun start(
        width: Int,
        height: Int,
        fps: Int,
        videoBitrateKbps: Int,
        audioBitrateKbps: Int,
        audioSampleRateHz: Int,
        preferredVideoEncoderName: String
    ): Result<Surface> = runCatching {
        stop()

        val alignedW = (width / 2) * 2
        val alignedH = (height / 2) * 2

        val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, alignedW, alignedH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, videoBitrateKbps * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2) // 2-sec GOP required by YouTube & Facebook Live
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }

        val vCodec = createAndConfigureVideoCodec(videoFormat, preferredVideoEncoderName)
        val inputSurface = vCodec.createInputSurface()
        vCodec.start()
        videoCodec = vCodec
        videoInputSurface = inputSurface

        val audioFormat = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            audioSampleRateHz,
            2
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, audioBitrateKbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        aCodec.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        aCodec.start()
        audioCodec = aCodec

        running.set(true)
        startVideoDrainLoop(vCodec)
        startAudioDrainLoop(aCodec)
        inputSurface
    }.onFailure { err ->
        stop()
        callback.onEncoderError("Encoder startup failed: ${err.message ?: "Unsupported codec settings"}")
    }

    fun requestKeyFrame() {
        runCatching {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            videoCodec?.setParameters(params)
        }
    }

    fun feedAudioPcm(pcmBytes: ByteArray, ptsUs: Long) {
        if (!running.get()) return
        val codec = audioCodec ?: return
        synchronized(audioInputLock) {
            if (!running.get()) return
            runCatching {
                val inputIndex = codec.dequeueInputBuffer(5_000L)
                if (inputIndex >= 0) {
                    val buf = codec.getInputBuffer(inputIndex) ?: return
                    buf.clear()
                    val len = pcmBytes.size.coerceAtMost(buf.capacity())
                    buf.put(pcmBytes, 0, len)
                    codec.queueInputBuffer(inputIndex, 0, len, ptsUs, 0)
                }
            }
        }
    }

    fun stop() {
        running.set(false)
        videoDrainThread?.interrupt()
        audioDrainThread?.interrupt()
        videoDrainThread = null
        audioDrainThread = null

        synchronized(audioInputLock) {
            runCatching { audioCodec?.stop() }
            runCatching { audioCodec?.release() }
            audioCodec = null
        }

        runCatching { videoCodec?.stop() }
        runCatching { videoCodec?.release() }
        videoCodec = null
        runCatching { videoInputSurface?.release() }
        videoInputSurface = null
    }

    private fun createAndConfigureVideoCodec(
        format: MediaFormat,
        preferredName: String
    ): MediaCodec {
        if (preferredName.isNotBlank()) {
            val preferred = runCatching {
                MediaCodec.createByCodecName(preferredName).apply {
                    configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }.getOrNull()
            if (preferred != null) return preferred
        }

        // Try default hardware encoder with CBR first, fallback to default bitrate mode if CBR rejected
        return runCatching {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }.getOrElse {
            format.setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            )
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private fun startVideoDrainLoop(codec: MediaCodec) {
        videoDrainThread = Thread({
            val info = MediaCodec.BufferInfo()
            while (running.get()) {
                try {
                    val outIndex = codec.dequeueOutputBuffer(info, 20_000L)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val fmt = codec.outputFormat
                            val sps = fmt.getByteBuffer("csd-0")?.toByteArray()
                            val pps = fmt.getByteBuffer("csd-1")?.toByteArray()
                            callback.onVideoFormatChanged(fmt, sps, pps)
                        }
                        outIndex >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIndex)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                outBuf.get(bytes)

                                val copyInfo = MediaCodec.BufferInfo().apply {
                                    set(0, info.size, info.presentationTimeUs, info.flags)
                                }
                                callback.onVideoEncoded(bytes, copyInfo)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                        }
                    }
                } catch (e: IllegalStateException) {
                    if (running.get()) {
                        callback.onEncoderError("Video encoder stopped unexpectedly: ${e.message}")
                    }
                    break
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "VideoEncoderDrain").apply {
            isDaemon = true
            start()
        }
    }

    private fun startAudioDrainLoop(codec: MediaCodec) {
        audioDrainThread = Thread({
            val info = MediaCodec.BufferInfo()
            while (running.get()) {
                try {
                    val outIndex = codec.dequeueOutputBuffer(info, 20_000L)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val fmt = codec.outputFormat
                            val asc = fmt.getByteBuffer("csd-0")?.toByteArray()
                            callback.onAudioFormatChanged(fmt, asc)
                        }
                        outIndex >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIndex)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                outBuf.get(bytes)

                                val copyInfo = MediaCodec.BufferInfo().apply {
                                    set(0, info.size, info.presentationTimeUs, info.flags)
                                }
                                callback.onAudioEncoded(bytes, copyInfo)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                        }
                    }
                } catch (e: IllegalStateException) {
                    if (running.get()) {
                        callback.onEncoderError("Audio encoder stopped unexpectedly: ${e.message}")
                    }
                    break
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "AudioEncoderDrain").apply {
            isDaemon = true
            start()
        }
    }

    private fun ByteBuffer.toByteArray(): ByteArray {
        val dup = duplicate()
        val arr = ByteArray(dup.remaining())
        dup.get(arr)
        return arr
    }
}
