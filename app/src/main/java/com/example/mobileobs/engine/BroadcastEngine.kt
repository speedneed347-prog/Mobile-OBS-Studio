package com.example.mobileobs.engine

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.view.Surface
import com.example.mobileobs.data.local.OverlayConfigEntity
import com.example.mobileobs.data.local.RecordingEntity
import com.example.mobileobs.data.local.StreamSettingsEntity
import com.example.mobileobs.data.local.VideoAssetEntity
import com.example.mobileobs.data.model.AudioLevels
import com.example.mobileobs.data.model.BroadcastTelemetry
import com.example.mobileobs.data.model.DeviceCapabilities
import com.example.mobileobs.data.model.LogCategory
import com.example.mobileobs.data.model.LogLevel
import com.example.mobileobs.data.model.PlaybackStateSnapshot
import com.example.mobileobs.data.model.RecordingStatus
import com.example.mobileobs.data.model.StreamConnectionState
import com.example.mobileobs.data.model.StreamingPlatform
import com.example.mobileobs.data.model.VideoResolutionPreset
import com.example.mobileobs.data.repository.StudioRepository
import com.example.mobileobs.engine.audio.AudioMixerEngine
import com.example.mobileobs.engine.codec.HardwareEncoders
import com.example.mobileobs.engine.gl.GlStreamCompositor
import com.example.mobileobs.engine.hardware.DeviceCapabilityInspector
import com.example.mobileobs.engine.record.LocalMp4Recorder
import com.example.mobileobs.engine.rtmp.FlvPacketizer
import com.example.mobileobs.engine.rtmp.ParsedRtmpEndpoint
import com.example.mobileobs.engine.rtmp.RtmpClient
import com.example.mobileobs.engine.rtmp.RtmpUrlParser
import com.example.mobileobs.engine.source.MediaSourceManager
import com.example.mobileobs.service.StreamingForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Core native Android streaming and recording coordinator.
 *
 * Connects:
 *  MediaSourceManager (Media3 ExoPlayer / Camera2 / MediaProjection)
 *      -> GlStreamCompositor (OpenGL ES 2.0 video + logo + text watermark)
 *      -> HardwareEncoders (MediaCodec H.264 + AAC-LC fed by AudioMixerEngine)
 *      -> RtmpClient (TCP / TLS RTMPS publisher) AND/OR LocalMp4Recorder (MediaMuxer MP4)
 */
class BroadcastEngine(
    private val context: Context,
    private val repository: StudioRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val capabilityInspector = DeviceCapabilityInspector(context)
    private val compositor = GlStreamCompositor(context)
    private val audioMixer = AudioMixerEngine(context)
    private val mp4Recorder = LocalMp4Recorder(context)

    private val _capabilities = MutableStateFlow(DeviceCapabilities())
    val capabilities: StateFlow<DeviceCapabilities> = _capabilities.asStateFlow()

    private val _telemetry = MutableStateFlow(BroadcastTelemetry())
    val telemetry: StateFlow<BroadcastTelemetry> = _telemetry.asStateFlow()

    val audioLevels: StateFlow<AudioLevels> = audioMixer.audioLevels

    private val sourceManager = MediaSourceManager(
        context = context,
        audioMixerEngine = audioMixer,
        onVideoSizeChanged = { w, h -> compositor.setSourceVideoSize(w, h) },
        onSourceLog = { msg -> log(LogLevel.INFO, LogCategory.PLAYBACK, msg) },
        onSourceError = { msg ->
            log(LogLevel.ERROR, LogCategory.PLAYBACK, msg)
            _telemetry.value = _telemetry.value.copy(lastErrorMessage = msg)
        }
    )

    val playbackState: StateFlow<PlaybackStateSnapshot> = sourceManager.playbackState

    private val pipelineLock = Any()
    private val encodersRunning = AtomicBoolean(false)
    private val streamRequested = AtomicBoolean(false)

    private var activeVideoFormat: MediaFormat? = null
    private var activeAudioFormat: MediaFormat? = null
    private var activeSps: ByteArray? = null
    private var activePps: ByteArray? = null
    private var activeAsc: ByteArray? = null

    private var activeEncodeWidth = 1280
    private var activeEncodeHeight = 720
    private var activeEncodeFps = 30
    private var activeVideoBitrateKbps = 2800
    private var activeAudioBitrateKbps = 128
    private var activeAudioSampleRateHz = 44100

    private var streamStartWallMs = 0L
    private var videoBasePtsUs = -1L
    private var audioBasePtsUs = -1L
    private var lastVideoTimestampMs = 0L
    private var lastAudioTimestampMs = 0L

    private val totalEncodedVideoFrames = AtomicLong(0L)
    private val framesInCurrentWindow = AtomicInteger(0)
    private var fpsWindowStartMs = System.currentTimeMillis()

    private var activeEndpoint: ParsedRtmpEndpoint? = null
    private var activePlatform: StreamingPlatform? = null
    private var activeDestinationLabel: String = ""
    private var reconnectJob: Job? = null
    private var telemetryJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val rtmpClient: RtmpClient = RtmpClient(object : RtmpClient.Listener {
        override fun onConnected(safeUrl: String) {
            streamStartWallMs = System.currentTimeMillis()
            _telemetry.value = _telemetry.value.copy(
                connectionState = StreamConnectionState.LIVE,
                reconnectAttempt = 0,
                lastErrorMessage = null
            )
            log(LogLevel.INFO, LogCategory.RTMP, "LIVE on $safeUrl")
            // Request an immediate keyframe so ingest viewers start cleanly
            encoders.requestKeyFrame()
            StreamingForegroundService.syncNotification(context)
        }

        override fun onDisconnected(reason: String) {
            log(LogLevel.INFO, LogCategory.RTMP, "Disconnected: $reason")
            if (!streamRequested.get()) {
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.IDLE,
                    currentBitrateKbps = 0,
                    streamDurationMs = 0L
                )
                StreamingForegroundService.syncNotification(context)
            }
        }

        override fun onError(message: String) {
            log(LogLevel.ERROR, LogCategory.RTMP, message, activeEndpoint?.streamKey)
            if (streamRequested.get()) {
                scheduleReconnect(message)
            } else {
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.ERROR,
                    lastErrorMessage = message
                )
            }
            StreamingForegroundService.syncNotification(context)
        }

        override fun onStatsUpdated(bitrateKbps: Int, totalBytesSent: Long, droppedFrames: Long) {
            val current = _telemetry.value
            val history = (current.bitrateHistoryKbps + bitrateKbps).takeLast(40)
            _telemetry.value = current.copy(
                currentBitrateKbps = bitrateKbps,
                bitrateHistoryKbps = history,
                totalBytesSent = totalBytesSent,
                droppedFrames = droppedFrames
            )
        }

        override fun onLog(message: String) {
            log(LogLevel.INFO, LogCategory.RTMP, message, activeEndpoint?.streamKey)
        }
    })

    private val encoders: HardwareEncoders = HardwareEncoders(object : HardwareEncoders.Callback {
        override fun onVideoFormatChanged(format: MediaFormat, sps: ByteArray?, pps: ByteArray?) {
            activeVideoFormat = format
            val parsedSps = sps ?: format.getByteBuffer("csd-0")?.let { buf ->
                ByteArray(buf.remaining()).also { buf.duplicate().get(it) }
            }
            val parsedPps = pps ?: format.getByteBuffer("csd-1")?.let { buf ->
                ByteArray(buf.remaining()).also { buf.duplicate().get(it) }
            }
            if (parsedSps != null) {
                val nals = FlvPacketizer.extractAnnexBNalUnits(parsedSps)
                val spsUnit = nals.firstOrNull { (it[0].toInt() and 0x1F) == 7 } ?: parsedSps
                val ppsUnit = parsedPps ?: nals.firstOrNull { (it[0].toInt() and 0x1F) == 8 }
                activeSps = spsUnit
                activePps = ppsUnit
                if (ppsUnit != null) {
                    val seqHeader = FlvPacketizer.buildAvcSequenceHeader(spsUnit, ppsUnit)
                    rtmpClient.sendAvcSequenceHeader(seqHeader, 0L)
                }
            }
            mp4Recorder.onVideoFormat(format)
            log(LogLevel.INFO, LogCategory.ENCODER, "H.264 encoder configured (${activeEncodeWidth}×${activeEncodeHeight} @ ${activeEncodeFps} FPS)")
        }

        override fun onVideoEncoded(data: ByteArray, info: MediaCodec.BufferInfo) {
            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
            if (isConfig) {
                val nals = FlvPacketizer.extractAnnexBNalUnits(data)
                val sps = nals.firstOrNull { (it[0].toInt() and 0x1F) == 7 }
                val pps = nals.firstOrNull { (it[0].toInt() and 0x1F) == 8 }
                if (sps != null && pps != null) {
                    activeSps = sps
                    activePps = pps
                    rtmpClient.sendAvcSequenceHeader(FlvPacketizer.buildAvcSequenceHeader(sps, pps), 0L)
                }
                return
            }

            if (videoBasePtsUs < 0L) {
                videoBasePtsUs = info.presentationTimeUs
            }
            val tsMs = ((info.presentationTimeUs - videoBasePtsUs) / 1000L).coerceAtLeast(0L)
            lastVideoTimestampMs = tsMs

            val isKeyFrame = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
            if (rtmpClient.isPublishing) {
                FlvPacketizer.buildAvcVideoTag(data, isKeyFrame)?.let { flvTag ->
                    rtmpClient.sendVideoTag(flvTag, tsMs, isKeyFrame)
                }
            }
            if (mp4Recorder.isRecording) {
                mp4Recorder.writeVideoSample(data, info)
            }

            totalEncodedVideoFrames.incrementAndGet()
            framesInCurrentWindow.incrementAndGet()
        }

        override fun onAudioFormatChanged(format: MediaFormat, audioSpecificConfig: ByteArray?) {
            activeAudioFormat = format
            val asc = audioSpecificConfig
                ?: FlvPacketizer.createFallbackAudioSpecificConfig(activeAudioSampleRateHz, 2)
            activeAsc = asc
            rtmpClient.sendAacSequenceHeader(FlvPacketizer.buildAacSequenceHeader(asc), 0L)
            mp4Recorder.onAudioFormat(format)
            log(LogLevel.INFO, LogCategory.AUDIO, "AAC-LC encoder configured (${activeAudioSampleRateHz} Hz, ${activeAudioBitrateKbps} kbps)")
        }

        override fun onAudioEncoded(data: ByteArray, info: MediaCodec.BufferInfo) {
            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                activeAsc = data
                rtmpClient.sendAacSequenceHeader(FlvPacketizer.buildAacSequenceHeader(data), 0L)
                return
            }
            if (audioBasePtsUs < 0L) {
                audioBasePtsUs = info.presentationTimeUs
            }
            val tsMs = ((info.presentationTimeUs - audioBasePtsUs) / 1000L).coerceAtLeast(0L)
            lastAudioTimestampMs = tsMs

            if (rtmpClient.isPublishing) {
                rtmpClient.sendAudioTag(FlvPacketizer.buildAacAudioTag(data), tsMs)
            }
            if (mp4Recorder.isRecording) {
                mp4Recorder.writeAudioSample(data, info)
            }
        }

        override fun onEncoderError(message: String) {
            log(LogLevel.ERROR, LogCategory.ENCODER, message)
            _telemetry.value = _telemetry.value.copy(lastErrorMessage = message)
            if (mp4Recorder.isRecording) {
                stopRecording(interrupted = true)
            }
            if (streamRequested.get()) {
                stopStreaming()
            }
        }
    })

    private val compositorInitialized = AtomicBoolean(false)

    fun initialize() {
        refreshDeviceCapabilities()
        registerNetworkMonitor()
        startTelemetryLoop()

        scope.launch {
            repository.ensureDefaultsInitialized()
            val overlay = repository.getOverlayConfig()
            compositor.updateOverlayConfig(overlay)
            val settings = repository.getStreamSettings()
            applySettingsLive(settings)
            val activeDest = repository.getActiveDestinationCredentials()
            if (activeDest != null) {
                _telemetry.value = _telemetry.value.copy(
                    activeDestinationLabel = activeDest.first.label,
                    activePlatform = activeDest.second
                )
            }
        }
    }

    private fun ensureCompositorInitialized() {
        if (compositorInitialized.compareAndSet(false, true)) {
            val surface = compositor.initialize()
            sourceManager.initialize(surface)
        }
    }

    fun refreshDeviceCapabilities(): DeviceCapabilities {
        val caps = capabilityInspector.inspect()
        _capabilities.value = caps
        return caps
    }

    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        ensureCompositorInitialized()
        compositor.attachPreviewSurface(surface, width, height)
    }

    fun updatePreviewSize(width: Int, height: Int) {
        compositor.updatePreviewSize(width, height)
    }

    fun detachPreviewSurface() {
        compositor.detachPreviewSurface()
    }

    fun applyOverlayConfig(config: OverlayConfigEntity) {
        compositor.updateOverlayConfig(config)
    }

    fun applySettingsLive(settings: StreamSettingsEntity) {
        audioMixer.videoVolume = settings.videoVolume
        audioMixer.videoMuted = settings.videoMuted
        audioMixer.micEnabled = settings.micEnabled
        audioMixer.micVolume = settings.micVolume
        audioMixer.micMuted = settings.micMuted
        sourceManager.setLoopSingleVideo(settings.loopSingleVideo)
        sourceManager.updateSpeakerMonitor(
            monitorEnabled = settings.monitorAudioEnabled,
            volume = settings.videoVolume,
            muted = settings.videoMuted
        )
    }

    fun playSingleVideo(video: VideoAssetEntity) {
        ensureCompositorInitialized()
        sourceManager.playSingleVideo(video, autoPlay = true)
    }

    fun playPlaylist(playlistId: Long, name: String, videos: List<VideoAssetEntity>, repeatAll: Boolean) {
        ensureCompositorInitialized()
        sourceManager.playPlaylist(playlistId, name, videos, repeatAll)
    }

    fun togglePlayPause() = sourceManager.togglePlayPause()
    fun pausePlayback() = sourceManager.pausePlayback()
    fun resumePlayback() = sourceManager.resumePlayback()
    fun stopPlayback() = sourceManager.stopPlayback()
    fun skipNext() = sourceManager.skipNext()
    fun skipPrevious() = sourceManager.skipPrevious()
    fun seekTo(posMs: Long) = sourceManager.seekTo(posMs)
    fun setRepeatPlaylist(enabled: Boolean) = sourceManager.setRepeatPlaylist(enabled)

    fun startCameraSource(frontCamera: Boolean) {
        ensureCompositorInitialized()
        sourceManager.startCameraSource(frontCamera)
    }

    fun startScreenCaptureSource(resultCode: Int, data: Intent, width: Int, height: Int, densityDpi: Int) {
        ensureCompositorInitialized()
        // Android 14+ requires foreground service with mediaProjection type running before getMediaProjection
        StreamingForegroundService.startOrUpdate(
            context = context,
            includeMic = audioMixer.micEnabled && audioMixer.hasMicrophonePermission(),
            includeCamera = false,
            includeScreenCapture = true
        )
        sourceManager.startScreenCaptureSource(resultCode, data, width, height, densityDpi)
    }

    fun switchToVideoSource() = sourceManager.switchBackToVideoSource()

    fun hasActiveForegroundRequirements(): Triple<Boolean, Boolean, Boolean> = Triple(
        audioMixer.micEnabled && audioMixer.hasMicrophonePermission(),
        sourceManager.isCameraActive,
        sourceManager.isScreenCaptureActive
    )

    fun startStreaming() {
        if (streamRequested.get()) return
        scope.launch {
            val activeDest = repository.getActiveDestinationCredentials()
            if (activeDest == null) {
                val msg = "No streaming destination selected. Configure Facebook Live, YouTube Live, or Custom RTMP first."
                log(LogLevel.WARN, LogCategory.RTMP, msg)
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.ERROR,
                    lastErrorMessage = msg
                )
                return@launch
            }

            val (destEntity, platform, rawStreamKey) = activeDest
            val parsedResult = RtmpUrlParser.parse(destEntity.serverUrl, rawStreamKey)
            val parsed = parsedResult.getOrElse { err ->
                val msg = err.message ?: "Invalid RTMP server URL or missing stream key"
                log(LogLevel.ERROR, LogCategory.RTMP, msg)
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.ERROR,
                    lastErrorMessage = msg
                )
                return@launch
            }

            val caps = refreshDeviceCapabilities()
            if (!caps.isNetworkConnected) {
                val msg = "No internet connection available for live streaming"
                log(LogLevel.ERROR, LogCategory.RTMP, msg)
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.ERROR,
                    lastErrorMessage = msg
                )
                return@launch
            }
            if (caps.thermalSeverity >= 4) {
                val msg = "Device thermal level is Critical (${caps.batteryTempC}°C). Let device cool before streaming."
                log(LogLevel.ERROR, LogCategory.SYSTEM, msg)
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.ERROR,
                    lastErrorMessage = msg
                )
                return@launch
            }

            val settings = repository.getStreamSettings()
            applySettingsLive(settings)

            val resolved = resolveEncodingProfile(settings, caps, forRecordingOnly = false)
            activeEndpoint = parsed
            activePlatform = platform
            activeDestinationLabel = destEntity.label
            streamRequested.set(true)

            _telemetry.value = _telemetry.value.copy(
                connectionState = StreamConnectionState.CONNECTING,
                activeDestinationLabel = destEntity.label,
                activePlatform = platform,
                targetBitrateKbps = resolved.videoBitrateKbps,
                targetFps = resolved.fps,
                activeWidth = resolved.width,
                activeHeight = resolved.height,
                maxReconnectAttempts = settings.maxReconnectAttempts,
                reconnectAttempt = 0,
                lastErrorMessage = null,
                bitrateHistoryKbps = emptyList()
            )

            // Launch foreground service so streaming persists reliably in background
            StreamingForegroundService.startOrUpdate(
                context = context,
                includeMic = audioMixer.micEnabled && audioMixer.hasMicrophonePermission(),
                includeCamera = sourceManager.isCameraActive,
                includeScreenCapture = sourceManager.isScreenCaptureActive
            )

            val startedEncoders = ensureEncodersStarted(resolved)
            if (!startedEncoders) {
                streamRequested.set(false)
                _telemetry.value = _telemetry.value.copy(connectionState = StreamConnectionState.ERROR)
                stopServiceIfCompletelyIdle()
                return@launch
            }

            // Ensure video is actively playing if user loaded a video and hit Go Live
            if (playbackState.value.queueSize > 0 && !playbackState.value.isPlaying) {
                sourceManager.resumePlayback()
            }

            val connectRes = rtmpClient.connectAndPublish(
                parsedEndpoint = parsed,
                width = resolved.width,
                height = resolved.height,
                fps = resolved.fps,
                videoBitrateKbps = resolved.videoBitrateKbps,
                audioBitrateKbps = resolved.audioBitrateKbps,
                audioSampleRateHz = resolved.audioSampleRateHz
            )
            if (connectRes.isFailure && streamRequested.get()) {
                val errMsg = connectRes.exceptionOrNull()?.message ?: "RTMP ingest connection failed"
                scheduleReconnect(errMsg)
            }
        }
    }

    fun stopStreaming() {
        streamRequested.set(false)
        reconnectJob?.cancel()
        reconnectJob = null
        scope.launch {
            rtmpClient.disconnect("Stream stopped by user")
            _telemetry.value = _telemetry.value.copy(
                connectionState = StreamConnectionState.IDLE,
                currentBitrateKbps = 0,
                streamDurationMs = 0L,
                reconnectAttempt = 0
            )
            stopEncodersIfUnused()
            stopServiceIfCompletelyIdle()
            StreamingForegroundService.syncNotification(context)
        }
    }

    fun startRecording() {
        if (mp4Recorder.isRecording) return
        scope.launch {
            val caps = refreshDeviceCapabilities()
            val settings = repository.getStreamSettings()
            applySettingsLive(settings)

            // If already streaming, reuse the live encoder output; otherwise start encoder at selected recording quality
            val resolved = if (encodersRunning.get()) {
                ResolvedEncodeProfile(
                    width = activeEncodeWidth,
                    height = activeEncodeHeight,
                    fps = activeEncodeFps,
                    videoBitrateKbps = activeVideoBitrateKbps,
                    audioBitrateKbps = activeAudioBitrateKbps,
                    audioSampleRateHz = activeAudioSampleRateHz,
                    encoderName = settings.preferredEncoderName
                )
            } else {
                resolveEncodingProfile(settings, caps, forRecordingOnly = true)
            }

            StreamingForegroundService.startOrUpdate(
                context = context,
                includeMic = audioMixer.micEnabled && audioMixer.hasMicrophonePermission(),
                includeCamera = sourceManager.isCameraActive,
                includeScreenCapture = sourceManager.isScreenCaptureActive
            )

            if (!ensureEncodersStarted(resolved)) {
                _telemetry.value = _telemetry.value.copy(
                    recordingStatus = RecordingStatus.ERROR,
                    lastErrorMessage = "Failed to initialize encoder for local recording"
                )
                stopServiceIfCompletelyIdle()
                return@launch
            }

            val startRes = mp4Recorder.start(
                width = activeEncodeWidth,
                height = activeEncodeHeight,
                existingVideoFormat = activeVideoFormat,
                existingAudioFormat = activeAudioFormat
            )

            startRes.onSuccess { fileName ->
                encoders.requestKeyFrame()
                _telemetry.value = _telemetry.value.copy(
                    recordingStatus = RecordingStatus.RECORDING,
                    recordingDurationMs = 0L,
                    recordingFileSizeBytes = 0L,
                    recordingFileName = fileName,
                    lastErrorMessage = null
                )
                log(LogLevel.INFO, LogCategory.RECORDING, "Recording started: $fileName (${activeEncodeWidth}×${activeEncodeHeight})")
                StreamingForegroundService.syncNotification(context)
            }.onFailure { err ->
                val msg = "Storage error starting recording: ${err.message}"
                log(LogLevel.ERROR, LogCategory.RECORDING, msg)
                _telemetry.value = _telemetry.value.copy(
                    recordingStatus = RecordingStatus.ERROR,
                    lastErrorMessage = msg
                )
                stopEncodersIfUnused()
                stopServiceIfCompletelyIdle()
            }
        }
    }

    fun stopRecording(interrupted: Boolean = false) {
        if (!mp4Recorder.isRecording) return
        scope.launch {
            _telemetry.value = _telemetry.value.copy(recordingStatus = RecordingStatus.FINALIZING)
            val result = mp4Recorder.stop(interrupted = interrupted)
            if (result != null) {
                repository.addRecording(
                    RecordingEntity(
                        fileName = result.fileName,
                        contentUriString = result.contentUriString,
                        durationMs = result.durationMs,
                        fileSizeBytes = result.fileSizeBytes,
                        width = result.width,
                        height = result.height,
                        status = if (result.wasInterrupted) "INTERRUPTED" else "COMPLETED"
                    )
                )
                log(
                    LogLevel.INFO,
                    LogCategory.RECORDING,
                    "Saved recording '${result.fileName}' (${result.fileSizeBytes / 1024} KB)"
                )
            } else {
                log(LogLevel.WARN, LogCategory.RECORDING, "Recording stopped before frames could be written")
            }
            _telemetry.value = _telemetry.value.copy(
                recordingStatus = RecordingStatus.IDLE,
                recordingDurationMs = 0L,
                recordingFileSizeBytes = 0L,
                recordingFileName = null
            )
            stopEncodersIfUnused()
            stopServiceIfCompletelyIdle()
            StreamingForegroundService.syncNotification(context)
        }
    }

    fun stopAllSafely() {
        if (mp4Recorder.isRecording) {
            stopRecording(interrupted = true)
        }
        if (streamRequested.get() || rtmpClient.isPublishing) {
            stopStreaming()
        }
    }

    fun markServiceForegroundState(isForeground: Boolean) {
        _telemetry.value = _telemetry.value.copy(isServiceForeground = isForeground)
    }

    private data class ResolvedEncodeProfile(
        val width: Int,
        val height: Int,
        val fps: Int,
        val videoBitrateKbps: Int,
        val audioBitrateKbps: Int,
        val audioSampleRateHz: Int,
        val encoderName: String
    )

    private fun resolveEncodingProfile(
        settings: StreamSettingsEntity,
        caps: DeviceCapabilities,
        forRecordingOnly: Boolean
    ): ResolvedEncodeProfile {
        val targetHeight = when {
            forRecordingOnly -> settings.recordingQualityHeight
            settings.autoQuality -> caps.recommendedResolutionHeight
            else -> settings.resolutionHeight
        }
        val preset = VideoResolutionPreset.forHeight(targetHeight)
        val fps = if (settings.autoQuality && !forRecordingOnly) {
            caps.recommendedFps
        } else {
            settings.fps.coerceIn(24, 60)
        }
        val vBitrate = when {
            forRecordingOnly -> settings.recordingBitrateKbps.coerceIn(800, 20_000)
            settings.autoQuality -> caps.recommendedBitrateKbps
            else -> settings.videoBitrateKbps.coerceIn(400, 15_000)
        }
        val encoderName = settings.preferredEncoderName.ifBlank { caps.recommendedEncoderName }
        return ResolvedEncodeProfile(
            width = preset.width,
            height = preset.height,
            fps = fps,
            videoBitrateKbps = vBitrate,
            audioBitrateKbps = settings.audioBitrateKbps.coerceIn(64, 320),
            audioSampleRateHz = if (settings.audioSampleRateHz == 48000) 48000 else 44100,
            encoderName = encoderName
        )
    }

    private fun ensureEncodersStarted(profile: ResolvedEncodeProfile): Boolean = synchronized(pipelineLock) {
        if (encodersRunning.get()) return true
        ensureCompositorInitialized()

        activeEncodeWidth = profile.width
        activeEncodeHeight = profile.height
        activeEncodeFps = profile.fps
        activeVideoBitrateKbps = profile.videoBitrateKbps
        activeAudioBitrateKbps = profile.audioBitrateKbps
        activeAudioSampleRateHz = profile.audioSampleRateHz
        activeVideoFormat = null
        activeAudioFormat = null
        activeSps = null
        activePps = null
        activeAsc = null
        videoBasePtsUs = -1L
        audioBasePtsUs = -1L
        totalEncodedVideoFrames.set(0L)
        framesInCurrentWindow.set(0)
        fpsWindowStartMs = System.currentTimeMillis()

        val result = encoders.start(
            width = profile.width,
            height = profile.height,
            fps = profile.fps,
            videoBitrateKbps = profile.videoBitrateKbps,
            audioBitrateKbps = profile.audioBitrateKbps,
            audioSampleRateHz = profile.audioSampleRateHz,
            preferredVideoEncoderName = profile.encoderName
        )
        val inputSurface = result.getOrNull() ?: return false
        compositor.attachEncoderSurface(inputSurface, profile.width, profile.height, profile.fps)
        audioMixer.startMixing(profile.audioSampleRateHz) { pcmBytes, ptsUs ->
            encoders.feedAudioPcm(pcmBytes, ptsUs)
        }
        encodersRunning.set(true)
        true
    }

    private fun stopEncodersIfUnused() = synchronized(pipelineLock) {
        if (streamRequested.get() || mp4Recorder.isRecording) return
        if (!encodersRunning.getAndSet(false)) return
        audioMixer.stopMixing()
        compositor.detachEncoderSurface()
        encoders.stop()
        activeVideoFormat = null
        activeAudioFormat = null
    }

    private fun stopServiceIfCompletelyIdle() {
        if (!streamRequested.get() && !mp4Recorder.isRecording && !sourceManager.isScreenCaptureActive) {
            StreamingForegroundService.stop(context)
        }
    }

    private fun scheduleReconnect(errorReason: String) {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            val settings = repository.getStreamSettings()
            val maxAttempts = settings.maxReconnectAttempts.coerceIn(0, 20)
            if (!settings.autoReconnectEnabled || maxAttempts == 0) {
                streamRequested.set(false)
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.ERROR,
                    lastErrorMessage = errorReason
                )
                stopEncodersIfUnused()
                stopServiceIfCompletelyIdle()
                return@launch
            }

            val ep = activeEndpoint ?: return@launch
            for (attempt in 1..maxAttempts) {
                if (!streamRequested.get() || !isActive) return@launch
                val backoffMs = (attempt * 2500L).coerceAtMost(15_000L)
                _telemetry.value = _telemetry.value.copy(
                    connectionState = StreamConnectionState.RECONNECTING,
                    reconnectAttempt = attempt,
                    maxReconnectAttempts = maxAttempts,
                    lastErrorMessage = "$errorReason — Retrying ($attempt/$maxAttempts)..."
                )
                log(LogLevel.WARN, LogCategory.RTMP, "Reconnect attempt $attempt/$maxAttempts in ${backoffMs / 1000}s")
                StreamingForegroundService.syncNotification(context)
                delay(backoffMs)
                if (!streamRequested.get() || !isActive) return@launch

                val caps = refreshDeviceCapabilities()
                if (!caps.isNetworkConnected) {
                    continue
                }

                val res = rtmpClient.connectAndPublish(
                    parsedEndpoint = ep,
                    width = activeEncodeWidth,
                    height = activeEncodeHeight,
                    fps = activeEncodeFps,
                    videoBitrateKbps = activeVideoBitrateKbps,
                    audioBitrateKbps = activeAudioBitrateKbps,
                    audioSampleRateHz = activeAudioSampleRateHz
                )
                if (res.isSuccess) {
                    // Re-send codec headers immediately after reconnect
                    val sps = activeSps
                    val pps = activePps
                    if (sps != null && pps != null) {
                        rtmpClient.sendAvcSequenceHeader(FlvPacketizer.buildAvcSequenceHeader(sps, pps), 0L)
                    }
                    activeAsc?.let {
                        rtmpClient.sendAacSequenceHeader(FlvPacketizer.buildAacSequenceHeader(it), 0L)
                    }
                    encoders.requestKeyFrame()
                    return@launch
                }
            }

            // Exhausted reconnection budget
            streamRequested.set(false)
            val failMsg = "Reconnect failed after $maxAttempts attempts: $errorReason"
            log(LogLevel.ERROR, LogCategory.RTMP, failMsg)
            _telemetry.value = _telemetry.value.copy(
                connectionState = StreamConnectionState.ERROR,
                lastErrorMessage = failMsg
            )
            stopEncodersIfUnused()
            stopServiceIfCompletelyIdle()
            StreamingForegroundService.syncNotification(context)
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            var tickCounter = 0
            while (isActive) {
                delay(1000L)
                tickCounter++

                val now = System.currentTimeMillis()
                val elapsedFpsMs = (now - fpsWindowStartMs).coerceAtLeast(1L)
                val framesCount = framesInCurrentWindow.getAndSet(0)
                val measuredFps = if (encodersRunning.get()) {
                    (framesCount * 1000f) / elapsedFpsMs.toFloat()
                } else 0f
                fpsWindowStartMs = now

                val streamDur = if (rtmpClient.isPublishing && streamStartWallMs > 0L) {
                    (now - streamStartWallMs).coerceAtLeast(0L)
                } else 0L

                val (recDur, recBytes, recName) = mp4Recorder.getCurrentProgress()
                val avSync = if (encodersRunning.get()) {
                    (lastVideoTimestampMs - lastAudioTimestampMs).coerceIn(-2000L, 2000L)
                } else 0L

                _telemetry.value = _telemetry.value.copy(
                    streamDurationMs = streamDur,
                    actualFps = measuredFps,
                    totalVideoFrames = totalEncodedVideoFrames.get(),
                    recordingDurationMs = recDur,
                    recordingFileSizeBytes = recBytes,
                    recordingFileName = if (mp4Recorder.isRecording) recName else null,
                    avSyncOffsetMs = avSync
                )

                // Refresh thermal / RAM / network capabilities every 5 seconds
                if (tickCounter % 5 == 0) {
                    val caps = refreshDeviceCapabilities()
                    if (caps.thermalSeverity >= 4 && (streamRequested.get() || mp4Recorder.isRecording)) {
                        log(
                            LogLevel.ERROR,
                            LogCategory.SYSTEM,
                            "Thermal safety trigger (${caps.thermalStatusLabel}, ${caps.batteryTempC}°C): stopping broadcast safely"
                        )
                        _telemetry.value = _telemetry.value.copy(
                            lastErrorMessage = "Stopped safely due to high device temperature (${caps.batteryTempC}°C)"
                        )
                        stopAllSafely()
                    }
                }

                if (rtmpClient.isPublishing || mp4Recorder.isRecording) {
                    StreamingForegroundService.syncNotification(context)
                }
            }
        }
    }

    private fun registerNetworkMonitor() {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshDeviceCapabilities()
                    log(LogLevel.INFO, LogCategory.SYSTEM, "Network connectivity available")
                }

                override fun onLost(network: Network) {
                    refreshDeviceCapabilities()
                    log(LogLevel.WARN, LogCategory.SYSTEM, "Network connection lost")
                    if (streamRequested.get() && rtmpClient.isPublishing) {
                        rtmpClient.disconnect("Network lost")
                        scheduleReconnect("Network connection lost")
                    }
                }
            }
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        }
    }

    private fun log(level: LogLevel, category: LogCategory, message: String, keyToRedact: String? = null) {
        scope.launch {
            repository.addLog(level, category, message, keyToRedact)
        }
    }
}
