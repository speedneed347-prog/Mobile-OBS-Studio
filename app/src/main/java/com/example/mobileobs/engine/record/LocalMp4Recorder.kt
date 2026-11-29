package com.example.mobileobs.engine.record

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CompletedRecordingResult(
    val fileName: String,
    val contentUriString: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val wasInterrupted: Boolean
)

/**
 * Real MP4 local recorder using Android MediaMuxer & MediaStore Scoped Storage (no broad storage permissions).
 * Receives encoded H.264 video (already composited with logo & text watermarks) and mixed AAC audio.
 */
class LocalMp4Recorder(private val context: Context) {

    private val lock = Any()
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var mediaStoreUri: Uri? = null
    private var legacyFile: File? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var waitingForKeyFrame = true

    private var pendingVideoFormat: MediaFormat? = null
    private var pendingAudioFormat: MediaFormat? = null

    private var startWallMs = 0L
    private var baseVideoPtsUs = -1L
    private var baseAudioPtsUs = -1L
    private var lastVideoPtsUs = 0L
    private var lastAudioPtsUs = 0L
    private var writtenBytes = 0L

    private var currentFileName = ""
    private var recordWidth = 1280
    private var recordHeight = 720

    @Volatile
    var isRecording: Boolean = false
        private set

    fun start(
        width: Int,
        height: Int,
        existingVideoFormat: MediaFormat?,
        existingAudioFormat: MediaFormat?
    ): Result<String> = synchronized(lock) {
        runCatching {
            if (isRecording) stop(interrupted = false)

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "MobileOBS_$timestamp.mp4"
            currentFileName = fileName
            recordWidth = width
            recordHeight = height
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            waitingForKeyFrame = true
            baseVideoPtsUs = -1L
            baseAudioPtsUs = -1L
            lastVideoPtsUs = 0L
            lastAudioPtsUs = 0L
            writtenBytes = 0L
            pendingVideoFormat = existingVideoFormat
            pendingAudioFormat = existingAudioFormat

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/MobileOBSStudio")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Failed to create MediaStore recording entry")
                mediaStoreUri = uri
                val fd = context.contentResolver.openFileDescriptor(uri, "rw")
                    ?: error("Failed to open MediaStore file descriptor")
                pfd = fd
                muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "MobileOBSStudio").apply {
                    mkdirs()
                }
                val outFile = File(dir, fileName)
                legacyFile = outFile
                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }

            startWallMs = System.currentTimeMillis()
            isRecording = true
            tryStartMuxerIfReady()
            fileName
        }.onFailure {
            cleanupFailedStart()
        }
    }

    fun onVideoFormat(format: MediaFormat) = synchronized(lock) {
        pendingVideoFormat = format
        if (isRecording && !muxerStarted) {
            tryStartMuxerIfReady()
        }
    }

    fun onAudioFormat(format: MediaFormat) = synchronized(lock) {
        pendingAudioFormat = format
        if (isRecording && !muxerStarted) {
            tryStartMuxerIfReady()
        }
    }

    fun writeVideoSample(data: ByteArray, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!isRecording || !muxerStarted || videoTrackIndex < 0) return
            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
            if (waitingForKeyFrame) {
                if (!isKey) return
                waitingForKeyFrame = false
                baseVideoPtsUs = info.presentationTimeUs
            }

            val normalizedPts = (info.presentationTimeUs - baseVideoPtsUs).coerceAtLeast(lastVideoPtsUs + 1L)
            lastVideoPtsUs = normalizedPts

            val muxInfo = MediaCodec.BufferInfo().apply {
                set(0, data.size, normalizedPts, info.flags)
            }
            runCatching {
                muxer?.writeSampleData(videoTrackIndex, ByteBuffer.wrap(data), muxInfo)
                writtenBytes += data.size
            }
        }
    }

    fun writeAudioSample(data: ByteArray, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!isRecording || !muxerStarted || audioTrackIndex < 0 || waitingForKeyFrame) return
            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
            if (baseAudioPtsUs < 0L) {
                baseAudioPtsUs = info.presentationTimeUs
            }
            val normalizedPts = (info.presentationTimeUs - baseAudioPtsUs).coerceAtLeast(lastAudioPtsUs + 1L)
            lastAudioPtsUs = normalizedPts

            val muxInfo = MediaCodec.BufferInfo().apply {
                set(0, data.size, normalizedPts, info.flags)
            }
            runCatching {
                muxer?.writeSampleData(audioTrackIndex, ByteBuffer.wrap(data), muxInfo)
                writtenBytes += data.size
            }
        }
    }

    fun getCurrentProgress(): Triple<Long, Long, String> = synchronized(lock) {
        val dur = if (isRecording) (System.currentTimeMillis() - startWallMs).coerceAtLeast(0L) else 0L
        Triple(dur, writtenBytes, currentFileName)
    }

    fun stop(interrupted: Boolean = false): CompletedRecordingResult? = synchronized(lock) {
        if (!isRecording) return null
        isRecording = false
        val durationMs = (System.currentTimeMillis() - startWallMs).coerceAtLeast(0L)

        var finalizedOk = false
        if (muxerStarted) {
            finalizedOk = runCatching {
                muxer?.stop()
                true
            }.getOrDefault(false)
        }
        runCatching { muxer?.release() }
        muxer = null
        muxerStarted = false

        runCatching { pfd?.close() }
        pfd = null

        val uriStr: String
        var finalBytes = writtenBytes

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = mediaStoreUri
            mediaStoreUri = null
            if (uri != null && finalizedOk && writtenBytes > 0L) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    context.contentResolver.update(uri, values, null, null)
                }
                uriStr = uri.toString()
            } else {
                if (uri != null) {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
                return null
            }
        } else {
            val file = legacyFile
            legacyFile = null
            if (file != null && file.exists() && finalizedOk && file.length() > 0L) {
                finalBytes = file.length()
                uriStr = Uri.fromFile(file).toString()
            } else {
                file?.delete()
                return null
            }
        }

        CompletedRecordingResult(
            fileName = currentFileName,
            contentUriString = uriStr,
            durationMs = durationMs,
            fileSizeBytes = finalBytes,
            width = recordWidth,
            height = recordHeight,
            wasInterrupted = interrupted
        )
    }

    private fun tryStartMuxerIfReady() {
        val m = muxer ?: return
        val vFmt = pendingVideoFormat ?: return
        val aFmt = pendingAudioFormat ?: return
        if (muxerStarted) return

        runCatching {
            videoTrackIndex = m.addTrack(vFmt)
            audioTrackIndex = m.addTrack(aFmt)
            m.start()
            muxerStarted = true
        }
    }

    private fun cleanupFailedStart() {
        isRecording = false
        runCatching { muxer?.release() }
        muxer = null
        runCatching { pfd?.close() }
        pfd = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mediaStoreUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            mediaStoreUri = null
        }
        legacyFile?.delete()
        legacyFile = null
    }
}
