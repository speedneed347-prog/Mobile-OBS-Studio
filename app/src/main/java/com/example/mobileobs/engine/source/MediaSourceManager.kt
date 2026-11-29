package com.example.mobileobs.engine.source

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.example.mobileobs.data.local.VideoAssetEntity
import com.example.mobileobs.data.model.PlaybackStateSnapshot
import com.example.mobileobs.data.model.VideoSourceMode
import com.example.mobileobs.engine.audio.AudioMixerEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages the active video input source feeding the OpenGL ES compositor Surface:
 *  - Primary: Media3 ExoPlayer (local video file with infinite loop OR multi-video sequential playlist)
 *  - Optional: Camera2 live hardware camera input
 *  - Optional: MediaProjection screen capture VirtualDisplay
 */
@OptIn(UnstableApi::class)
class MediaSourceManager(
    private val context: Context,
    private val audioMixerEngine: AudioMixerEngine,
    private val onVideoSizeChanged: (width: Int, height: Int) -> Unit,
    private val onSourceLog: (String) -> Unit,
    private val onSourceError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _playbackState = MutableStateFlow(PlaybackStateSnapshot())
    val playbackState: StateFlow<PlaybackStateSnapshot> = _playbackState.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var compositorSurface: Surface? = null

    private var activeQueue: List<VideoAssetEntity> = emptyList()
    private var activePlaylistId: Long? = null
    private var activePlaylistName: String? = null
    private var loopSingleVideo: Boolean = true
    private var repeatPlaylist: Boolean = true
    private var monitorAudioEnabled: Boolean = true
    private var monitorVolume: Float = 1.0f
    private var monitorMuted: Boolean = false

    // Camera2 state
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var cameraSession: CameraCaptureSession? = null
    private var useFrontCamera: Boolean = false

    // MediaProjection state
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null

    val isCameraActive: Boolean
        get() = _playbackState.value.sourceMode == VideoSourceMode.CAMERA && cameraDevice != null

    val isScreenCaptureActive: Boolean
        get() = _playbackState.value.sourceMode == VideoSourceMode.SCREEN_CAPTURE && mediaProjection != null

    private val positionTicker = object : Runnable {
        override fun run() {
            val player = exoPlayer
            if (player != null && _playbackState.value.sourceMode == VideoSourceMode.VIDEO_PLAYLIST) {
                val idx = player.currentMediaItemIndex
                val currentVideo = activeQueue.getOrNull(idx)
                _playbackState.value = _playbackState.value.copy(
                    isPlaying = player.isPlaying,
                    isBuffering = player.playbackState == Player.STATE_BUFFERING,
                    currentVideoId = currentVideo?.id,
                    currentVideoTitle = currentVideo?.title ?: _playbackState.value.currentVideoTitle,
                    currentQueueIndex = idx.coerceAtLeast(0),
                    queueSize = activeQueue.size,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = player.duration.takeIf { it > 0L } ?: (currentVideo?.durationMs ?: 0L)
                )
            }
            mainHandler.postDelayed(this, 400L)
        }
    }

    fun initialize(targetSurface: Surface?) {
        compositorSurface = targetSurface
        mainHandler.post {
            ensureExoPlayer()
            mainHandler.removeCallbacks(positionTicker)
            mainHandler.post(positionTicker)
        }
    }

    private fun ensureExoPlayer(): ExoPlayer {
        exoPlayer?.let { return it }

        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(TeeAudioProcessor(audioMixerEngine)))
                    .build()
            }
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)

        val player = ExoPlayer.Builder(context, renderersFactory).build()
        compositorSurface?.let { player.setVideoSurface(it) }
        applyMonitorVolumeToPlayer(player)

        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    onVideoSizeChanged(videoSize.width, videoSize.height)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // Explicit safety net for infinite loop when user has loop enabled
                    if (activePlaylistId == null && loopSingleVideo && activeQueue.isNotEmpty()) {
                        player.seekTo(0L)
                        player.playWhenReady = true
                    } else if (activePlaylistId != null && repeatPlaylist && activeQueue.isNotEmpty()) {
                        player.seekTo(0, 0L)
                        player.playWhenReady = true
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = player.currentMediaItemIndex
                val current = activeQueue.getOrNull(idx)
                if (current != null) {
                    onSourceLog("Playing '${current.title}' (${idx + 1}/${activeQueue.size})")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onSourceError("Video playback error: ${error.errorCodeName} — ${error.message ?: "Unsupported media"}")
                // If in a multi-item playlist, automatically advance past a bad file
                if (activeQueue.size > 1 && player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.playWhenReady = true
                }
            }
        })

        exoPlayer = player
        return player
    }

    fun playSingleVideo(video: VideoAssetEntity, autoPlay: Boolean = true) {
        mainHandler.post {
            stopCameraInternal()
            stopScreenCaptureInternal()

            activeQueue = listOf(video)
            activePlaylistId = null
            activePlaylistName = null

            val player = ensureExoPlayer()
            compositorSurface?.let { player.setVideoSurface(it) }
            player.setMediaItem(MediaItem.fromUri(Uri.parse(video.uriString)))
            player.repeatMode = if (loopSingleVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.prepare()
            player.playWhenReady = autoPlay

            _playbackState.value = _playbackState.value.copy(
                sourceMode = VideoSourceMode.VIDEO_PLAYLIST,
                currentVideoId = video.id,
                currentVideoTitle = video.title,
                currentPlaylistId = null,
                currentPlaylistName = null,
                currentQueueIndex = 0,
                queueSize = 1,
                durationMs = video.durationMs,
                loopSingleVideo = loopSingleVideo
            )
            onSourceLog("Loaded local video '${video.title}' (loop=${if (loopSingleVideo) "ON" else "OFF"})")
        }
    }

    fun playPlaylist(
        playlistId: Long,
        playlistName: String,
        videos: List<VideoAssetEntity>,
        repeatAll: Boolean,
        startIndex: Int = 0
    ) {
        if (videos.isEmpty()) {
            onSourceError("Playlist '$playlistName' has no videos")
            return
        }
        mainHandler.post {
            stopCameraInternal()
            stopScreenCaptureInternal()

            activeQueue = videos
            activePlaylistId = playlistId
            activePlaylistName = playlistName
            repeatPlaylist = repeatAll

            val player = ensureExoPlayer()
            compositorSurface?.let { player.setVideoSurface(it) }
            val mediaItems = videos.map { MediaItem.fromUri(Uri.parse(it.uriString)) }
            val safeIndex = startIndex.coerceIn(0, videos.lastIndex)
            player.setMediaItems(mediaItems, safeIndex, 0L)
            player.repeatMode = if (repeatAll) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            player.prepare()
            player.playWhenReady = true

            val first = videos[safeIndex]
            _playbackState.value = _playbackState.value.copy(
                sourceMode = VideoSourceMode.VIDEO_PLAYLIST,
                currentVideoId = first.id,
                currentVideoTitle = first.title,
                currentPlaylistId = playlistId,
                currentPlaylistName = playlistName,
                currentQueueIndex = safeIndex,
                queueSize = videos.size,
                durationMs = first.durationMs,
                repeatPlaylist = repeatAll
            )
            onSourceLog("Started playlist '$playlistName' (${videos.size} videos, repeat=${if (repeatAll) "ON" else "OFF"})")
        }
    }

    fun setLoopSingleVideo(enabled: Boolean) {
        loopSingleVideo = enabled
        mainHandler.post {
            if (activePlaylistId == null) {
                exoPlayer?.repeatMode = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            }
            _playbackState.value = _playbackState.value.copy(loopSingleVideo = enabled)
        }
    }

    fun setRepeatPlaylist(enabled: Boolean) {
        repeatPlaylist = enabled
        mainHandler.post {
            if (activePlaylistId != null) {
                exoPlayer?.repeatMode = if (enabled) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            }
            _playbackState.value = _playbackState.value.copy(repeatPlaylist = enabled)
        }
    }

    fun togglePlayPause() {
        mainHandler.post {
            val player = exoPlayer ?: return@post
            if (_playbackState.value.sourceMode != VideoSourceMode.VIDEO_PLAYLIST) return@post
            if (player.isPlaying) {
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                    if (player.playbackState == Player.STATE_ENDED) {
                        player.seekTo(0L)
                    }
                }
                player.play()
            }
        }
    }

    fun pausePlayback() {
        mainHandler.post { exoPlayer?.pause() }
    }

    fun resumePlayback() {
        mainHandler.post {
            val player = exoPlayer ?: return@post
            if (_playbackState.value.sourceMode == VideoSourceMode.VIDEO_PLAYLIST && activeQueue.isNotEmpty()) {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    fun stopPlayback() {
        mainHandler.post {
            exoPlayer?.pause()
            exoPlayer?.seekTo(0L)
        }
    }

    fun skipNext() {
        mainHandler.post {
            val player = exoPlayer ?: return@post
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.play()
            } else if (activeQueue.size > 1 && repeatPlaylist) {
                player.seekTo(0, 0L)
                player.play()
            }
        }
    }

    fun skipPrevious() {
        mainHandler.post {
            val player = exoPlayer ?: return@post
            if (player.hasPreviousMediaItem()) {
                player.seekToPreviousMediaItem()
                player.play()
            } else {
                player.seekTo(0L)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        mainHandler.post {
            exoPlayer?.seekTo(positionMs.coerceAtLeast(0L))
        }
    }

    fun updateSpeakerMonitor(monitorEnabled: Boolean, volume: Float, muted: Boolean) {
        monitorAudioEnabled = monitorEnabled
        monitorVolume = volume
        monitorMuted = muted
        mainHandler.post {
            exoPlayer?.let { applyMonitorVolumeToPlayer(it) }
        }
    }

    private fun applyMonitorVolumeToPlayer(player: ExoPlayer) {
        // Note: ExoPlayer TeeAudioProcessor receives decoded PCM BEFORE AudioTrack speaker gain,
        // so muting the phone speaker monitor still streams full video audio cleanly!
        val speakerGain = if (!monitorAudioEnabled || monitorMuted) 0f else monitorVolume.coerceIn(0f, 1f)
        player.volume = speakerGain
    }

    @SuppressLint("MissingPermission")
    fun startCameraSource(frontCamera: Boolean = false) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onSourceError("Camera permission is required for Camera2 source")
            return
        }
        useFrontCamera = frontCamera
        mainHandler.post {
            exoPlayer?.pause()
            exoPlayer?.clearVideoSurface()
            stopScreenCaptureInternal()
            stopCameraInternal()

            val targetSurface = compositorSurface
            if (targetSurface == null || !targetSurface.isValid) {
                onSourceError("Compositor input surface not ready")
                return@post
            }

            val thread = HandlerThread("Camera2SourceThread").apply { start() }
            cameraThread = thread
            val handler = Handler(thread.looper)
            cameraHandler = handler

            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val desiredFacing = if (frontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            val cameraId = runCatching {
                manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.LENS_FACING) == desiredFacing
                } ?: manager.cameraIdList.firstOrNull()
            }.getOrNull()

            if (cameraId == null) {
                onSourceError("No hardware camera available on this device")
                return@post
            }

            runCatching {
                onVideoSizeChanged(1280, 720)
                manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        runCatching {
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                addTarget(targetSurface)
                            }
                            @Suppress("DEPRECATION")
                            camera.createCaptureSession(
                                listOf(targetSurface),
                                object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(session: CameraCaptureSession) {
                                        cameraSession = session
                                        runCatching {
                                            session.setRepeatingRequest(request.build(), null, handler)
                                            _playbackState.value = _playbackState.value.copy(
                                                sourceMode = VideoSourceMode.CAMERA,
                                                isPlaying = true,
                                                currentVideoTitle = if (frontCamera) "Front Camera (Camera2)" else "Rear Camera (Camera2)"
                                            )
                                            onSourceLog("Camera2 source active (${if (frontCamera) "Front" else "Rear"})")
                                        }
                                    }

                                    override fun onConfigureFailed(session: CameraCaptureSession) {
                                        onSourceError("Camera2 capture session configuration failed")
                                    }
                                },
                                handler
                            )
                        }.onFailure { err ->
                            onSourceError("Failed to start Camera2 stream: ${err.message}")
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        onSourceError("Camera2 hardware error (code $error)")
                    }
                }, handler)
            }.onFailure { err ->
                onSourceError("Unable to open camera: ${err.message}")
            }
        }
    }

    fun startScreenCaptureSource(resultCode: Int, data: Intent, width: Int, height: Int, densityDpi: Int) {
        mainHandler.post {
            exoPlayer?.pause()
            exoPlayer?.clearVideoSurface()
            stopCameraInternal()
            stopScreenCaptureInternal()

            val targetSurface = compositorSurface
            if (targetSurface == null || !targetSurface.isValid) {
                onSourceError("Compositor input surface not ready for screen capture")
                return@post
            }

            runCatching {
                val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = projectionManager.getMediaProjection(resultCode, data)
                    ?: error("MediaProjection session returned null")
                projection.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        stopScreenCaptureInternal()
                        switchBackToVideoSource()
                    }
                }, mainHandler)

                onVideoSizeChanged(width, height)
                val vd = projection.createVirtualDisplay(
                    "MobileObsScreenCapture",
                    width,
                    height,
                    densityDpi.coerceAtLeast(160),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    targetSurface,
                    null,
                    mainHandler
                )
                mediaProjection = projection
                virtualDisplay = vd
                _playbackState.value = _playbackState.value.copy(
                    sourceMode = VideoSourceMode.SCREEN_CAPTURE,
                    isPlaying = true,
                    currentVideoTitle = "Screen Capture (${width}×${height})"
                )
                onSourceLog("MediaProjection screen capture active (${width}×${height})")
            }.onFailure { err ->
                onSourceError("Screen capture failed: ${err.message}")
            }
        }
    }

    fun switchBackToVideoSource() {
        mainHandler.post {
            stopCameraInternal()
            stopScreenCaptureInternal()
            val player = ensureExoPlayer()
            compositorSurface?.let { player.setVideoSurface(it) }
            val current = activeQueue.getOrNull(player.currentMediaItemIndex)
            _playbackState.value = _playbackState.value.copy(
                sourceMode = VideoSourceMode.VIDEO_PLAYLIST,
                currentVideoTitle = current?.title ?: "No video selected"
            )
            if (activeQueue.isNotEmpty()) {
                player.play()
            }
        }
    }

    private fun stopCameraInternal() {
        runCatching { cameraSession?.close() }
        cameraSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    private fun stopScreenCaptureInternal() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
    }

    fun release() {
        mainHandler.removeCallbacks(positionTicker)
        mainHandler.post {
            stopCameraInternal()
            stopScreenCaptureInternal()
            runCatching { exoPlayer?.release() }
            exoPlayer = null
        }
    }
}
