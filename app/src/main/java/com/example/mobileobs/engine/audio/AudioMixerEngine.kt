package com.example.mobileobs.engine.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.example.mobileobs.data.model.AudioLevels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Real-time 16-bit Stereo PCM audio mixer.
 *
 * Captures:
 *  - Video playback decoded PCM via Media3 [TeeAudioProcessor.AudioBufferSink]
 *  - Live microphone PCM via Android [AudioRecord] (only when enabled & RECORD_AUDIO granted)
 *
 * Mixes channels with independent volume & mute, computes live RMS dB levels for VU meters,
 * and outputs steady 1024-sample stereo PCM frames to the AAC hardware encoder with exact PTS sync.
 */
@OptIn(UnstableApi::class)
class AudioMixerEngine(private val context: Context) : TeeAudioProcessor.AudioBufferSink {

    companion object {
        private const val CHANNELS = 2
        private const val SAMPLES_PER_FRAME = 1024 // Standard AAC-LC frame size
        private const val FRAME_SHORTS = SAMPLES_PER_FRAME * CHANNELS
        private const val RING_CAPACITY_SHORTS = 48000 * 2 // ~1 sec ring buffer
    }

    private val _audioLevels = MutableStateFlow(AudioLevels())
    val audioLevels: StateFlow<AudioLevels> = _audioLevels.asStateFlow()

    @Volatile var videoVolume: Float = 1.0f
    @Volatile var videoMuted: Boolean = false
    @Volatile var micEnabled: Boolean = false
    @Volatile var micVolume: Float = 0.85f
    @Volatile var micMuted: Boolean = false

    @Volatile private var targetSampleRateHz: Int = 44100
    @Volatile private var videoSourceSampleRateHz: Int = 44100
    @Volatile private var videoSourceChannels: Int = 2

    private val videoRing = ShortRingBuffer(RING_CAPACITY_SHORTS)
    private val micRing = ShortRingBuffer(RING_CAPACITY_SHORTS)

    private val encodingActive = AtomicBoolean(false)
    private var mixerThread: Thread? = null
    private var micThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    @Volatile private var pcmFrameConsumer: ((ByteArray, Long) -> Unit)? = null

    // TeeAudioProcessor.AudioBufferSink callback from ExoPlayer
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        videoSourceSampleRateHz = sampleRateHz.coerceIn(8000, 96000)
        videoSourceChannels = channelCount.coerceIn(1, 8)
        videoRing.clear()
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val totalShorts = dup.remaining() / 2
        if (totalShorts <= 0) return

        val srcChannels = videoSourceChannels
        val frames = totalShorts / srcChannels
        if (frames <= 0) return

        val srcRate = videoSourceSampleRateHz
        val dstRate = targetSampleRateHz

        val outFrames = if (srcRate == dstRate) {
            frames
        } else {
            ((frames.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        }
        val stereoShorts = ShortArray(outFrames * 2)

        var sumSq = 0.0
        for (i in 0 until outFrames) {
            val srcFrameIdx = if (srcRate == dstRate) i else ((i.toLong() * srcRate) / dstRate).toInt().coerceIn(0, frames - 1)
            val baseByte = dup.position() + srcFrameIdx * srcChannels * 2
            val left = dup.getShort(baseByte)
            val right = if (srcChannels >= 2) dup.getShort(baseByte + 2) else left
            stereoShorts[i * 2] = left
            stereoShorts[i * 2 + 1] = right
            val s = left.toDouble() / 32768.0
            sumSq += s * s
        }

        videoRing.write(stereoShorts)

        // Update live video VU meter even when not actively streaming
        if (!encodingActive.get()) {
            val rms = sqrt(sumSq / outFrames.coerceAtLeast(1))
            val scaledRms = if (videoMuted) 0.0 else rms * videoVolume
            val db = rmsToDb(scaledRms)
            _audioLevels.value = _audioLevels.value.copy(
                videoPeakDb = db,
                masterPeakDb = db
            )
        }
    }

    fun startMixing(
        sampleRateHz: Int,
        onPcmFrame: (pcmBytes: ByteArray, ptsUs: Long) -> Unit
    ) {
        stopMixing()
        targetSampleRateHz = sampleRateHz
        pcmFrameConsumer = onPcmFrame
        videoRing.clear()
        micRing.clear()
        encodingActive.set(true)

        startMicCaptureIfEnabled()

        mixerThread = Thread({
            val frameDurationUs = (SAMPLES_PER_FRAME * 1_000_000L) / sampleRateHz
            val videoBuf = ShortArray(FRAME_SHORTS)
            val micBuf = ShortArray(FRAME_SHORTS)
            val outBytes = ByteArray(FRAME_SHORTS * 2)
            val outByteBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)

            val startWallNs = System.nanoTime()
            var frameIndex = 0L

            while (encodingActive.get()) {
                val targetPtsUs = frameIndex * frameDurationUs
                val targetWallNs = startWallNs + targetPtsUs * 1000L
                val sleepMs = (targetWallNs - System.nanoTime()) / 1_000_000L
                if (sleepMs > 2L) {
                    try {
                        Thread.sleep(sleepMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                }

                // Dynamically start/stop mic capture if toggled live
                syncMicStateDuringMix()

                val vRead = videoRing.read(videoBuf)
                val mRead = if (micEnabled && !micMuted) micRing.read(micBuf) else 0

                val vGain = if (videoMuted) 0f else videoVolume.coerceIn(0f, 1.5f)
                val mGain = if (micEnabled && !micMuted) micVolume.coerceIn(0f, 1.5f) else 0f

                var vSumSq = 0.0
                var mSumSq = 0.0
                var outSumSq = 0.0

                outByteBuf.clear()
                for (i in 0 until FRAME_SHORTS) {
                    val vSample = if (i < vRead) videoBuf[i].toFloat() * vGain else 0f
                    val mSample = if (i < mRead) micBuf[i].toFloat() * mGain else 0f
                    val mixed = (vSample + mSample).coerceIn(-32768f, 32767f).toInt().toShort()
                    outByteBuf.putShort(mixed)

                    if (i % 2 == 0) {
                        val vn = vSample / 32768.0
                        val mn = mSample / 32768.0
                        val on = mixed / 32768.0
                        vSumSq += vn * vn
                        mSumSq += mn * mn
                        outSumSq += on * on
                    }
                }

                pcmFrameConsumer?.invoke(outBytes.copyOf(), targetPtsUs)
                frameIndex++

                if (frameIndex % 3L == 0L) {
                    val n = SAMPLES_PER_FRAME.toDouble()
                    _audioLevels.value = AudioLevels(
                        videoPeakDb = rmsToDb(sqrt(vSumSq / n)),
                        micPeakDb = rmsToDb(sqrt(mSumSq / n)),
                        masterPeakDb = rmsToDb(sqrt(outSumSq / n))
                    )
                }
            }
        }, "AudioMixerThread").apply {
            priority = Thread.MAX_PRIORITY - 1
            isDaemon = true
            start()
        }
    }

    fun stopMixing() {
        encodingActive.set(false)
        mixerThread?.interrupt()
        mixerThread = null
        stopMicCapture()
        pcmFrameConsumer = null
        videoRing.clear()
        micRing.clear()
        _audioLevels.value = AudioLevels()
    }

    fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun syncMicStateDuringMix() {
        val shouldRun = micEnabled && hasMicrophonePermission()
        if (shouldRun && micThread == null) {
            startMicCaptureIfEnabled()
        } else if (!shouldRun && micThread != null) {
            stopMicCapture()
        }
    }

    private fun startMicCaptureIfEnabled() {
        if (!micEnabled || !hasMicrophonePermission()) return
        if (micThread != null) return

        val rate = targetSampleRateHz
        val minBuf = AudioRecord.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull() ?: return

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return
        }

        audioRecord = recorder
        micThread = Thread({
            val monoBuf = ShortArray(SAMPLES_PER_FRAME)
            val stereoBuf = ShortArray(FRAME_SHORTS)
            runCatching {
                recorder.startRecording()
                while (encodingActive.get() && micEnabled) {
                    val read = recorder.read(monoBuf, 0, monoBuf.size)
                    if (read > 0) {
                        for (i in 0 until read) {
                            val s = monoBuf[i]
                            stereoBuf[i * 2] = s
                            stereoBuf[i * 2 + 1] = s
                        }
                        micRing.write(stereoBuf, read * 2)
                    }
                }
            }
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }, "MicCaptureThread").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopMicCapture() {
        micThread?.interrupt()
        micThread = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        micRing.clear()
    }

    private fun rmsToDb(rms: Double): Float {
        val clamped = abs(rms).coerceAtLeast(1e-5)
        return (20.0 * log10(clamped)).toFloat().coerceIn(-60f, 0f)
    }

    private class ShortRingBuffer(private val capacity: Int) {
        private val buffer = ShortArray(capacity)
        private var readPos = 0
        private var writePos = 0
        private var count = 0

        @Synchronized
        fun clear() {
            readPos = 0
            writePos = 0
            count = 0
        }

        @Synchronized
        fun write(src: ShortArray, length: Int = src.size) {
            val len = length.coerceAtMost(src.size)
            for (i in 0 until len) {
                if (count == capacity) {
                    // Drop oldest sample on overflow to keep low latency
                    readPos = (readPos + 1) % capacity
                    count--
                }
                buffer[writePos] = src[i]
                writePos = (writePos + 1) % capacity
                count++
            }
        }

        @Synchronized
        fun read(dst: ShortArray): Int {
            val toRead = dst.size.coerceAtMost(count)
            for (i in 0 until toRead) {
                dst[i] = buffer[readPos]
                readPos = (readPos + 1) % capacity
                count--
            }
            return toRead
        }
    }
}
