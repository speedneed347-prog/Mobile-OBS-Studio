package com.example.mobileobs.engine.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.example.mobileobs.data.local.OverlayConfigEntity
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real-time OpenGL ES 2.0 compositor backed by EGL14.
 *
 * Composites:
 *  1. External video frames (ExoPlayer / Camera2 / MediaProjection) via GL_TEXTURE_EXTERNAL_OES
 *  2. Brand logo PNG/JPG bitmap via GL_TEXTURE_2D with full alpha blending, drag position & scale
 *  3. Custom text watermark rasterized to ARGB_8888 GL_TEXTURE_2D with optional backdrop pill
 *
 * Renders the exact same composited frame to BOTH:
 *  - The live UI preview Surface (when attached and visible)
 *  - The hardware H.264 MediaCodec encoder Surface (at constant target FPS with EGL presentation timestamps)
 */
class GlStreamCompositor(private val context: Context) {

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uMvpMatrix;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uMvpMatrix * aPosition;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER_OES = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """

        private const val FRAGMENT_SHADER_2D = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D sTexture;
            uniform float uAlpha;
            void main() {
                vec4 c = texture2D(sTexture, vTexCoord);
                gl_FragColor = vec4(c.rgb, c.a * uAlpha);
            }
        """

        private val FULL_QUAD_VERTICES = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )

        private val FULL_QUAD_TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )

        private val OVERLAY_TEX_COORDS = floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f
        )
    }

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay? = null
    private var eglContext: EGLContext? = null
    private var eglConfig: EGLConfig? = null
    private var dummySurface: EGLSurface? = null

    private var previewEglSurface: EGLSurface? = null
    private var previewWidth = 0
    private var previewHeight = 0

    private var encoderEglSurface: EGLSurface? = null
    private var encoderWidth = 1280
    private var encoderHeight = 720

    private var oesProgram = 0
    private var overlayProgram = 0
    private var oesTextureId = 0
    private var logoTextureId = 0
    private var textTextureId = 0

    private var logoAspect = 1f
    private var textAspect = 3f
    private var hasLogoTexture = false
    private var hasTextTexture = false

    private var sourceSurfaceTexture: SurfaceTexture? = null
    private var sourceInputSurface: Surface? = null

    @Volatile
    private var sourceVideoWidth = 1280
    @Volatile
    private var sourceVideoHeight = 720
    @Volatile
    private var hasReceivedVideoFrame = false

    @Volatile
    private var overlayConfig = OverlayConfigEntity()
    private var lastLoadedLogoUri = ""
    private var lastTextSignature = ""

    private val isInitialized = AtomicBoolean(false)
    private val isEncodingPacerRunning = AtomicBoolean(false)
    @Volatile
    private var targetFps = 30
    @Volatile
    private var encodeStartTimeNs = 0L

    private val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val mvpMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    private val vertexBuffer: FloatBuffer = createFloatBuffer(FULL_QUAD_VERTICES)
    private val oesTexBuffer: FloatBuffer = createFloatBuffer(FULL_QUAD_TEX_COORDS)
    private val overlayTexBuffer: FloatBuffer = createFloatBuffer(OVERLAY_TEX_COORDS)

    private var frameCountCallback: (() -> Unit)? = null

    fun setOnEncodedFrameRendered(callback: (() -> Unit)?) {
        frameCountCallback = callback
    }

    fun initialize(): Surface? {
        if (isInitialized.get()) return sourceInputSurface
        val thread = HandlerThread("GlStreamCompositor").apply { start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        val latch = CountDownLatch(1)
        handler.post {
            runCatching {
                initEgl()
                initShadersAndTextures()
                val st = SurfaceTexture(oesTextureId).apply {
                    setDefaultBufferSize(1280, 720)
                    setOnFrameAvailableListener({
                        hasReceivedVideoFrame = true
                        glHandler?.post { onVideoFrameAvailable() }
                    }, handler)
                }
                sourceSurfaceTexture = st
                sourceInputSurface = Surface(st)
                isInitialized.set(true)
            }
            latch.countDown()
        }
        latch.await(4, TimeUnit.SECONDS)
        return sourceInputSurface
    }

    fun getInputSurface(): Surface? = sourceInputSurface ?: initialize()

    fun setSourceVideoSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            sourceVideoWidth = width
            sourceVideoHeight = height
            glHandler?.post {
                sourceSurfaceTexture?.setDefaultBufferSize(width, height)
                renderToPreviewIfAttached()
            }
        }
    }

    fun updateOverlayConfig(config: OverlayConfigEntity) {
        overlayConfig = config
        glHandler?.post {
            if (!isInitialized.get()) return@post
            makeDummyCurrent()
            syncOverlayTextures()
            renderToPreviewIfAttached()
        }
    }

    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        glHandler?.post {
            if (!isInitialized.get()) return@post
            detachPreviewSurfaceInternal()
            val disp = eglDisplay ?: return@post
            val cfg = eglConfig ?: return@post
            if (surface.isValid && width > 0 && height > 0) {
                runCatching {
                    val attribs = intArrayOf(EGL14.EGL_NONE)
                    val created = EGL14.eglCreateWindowSurface(
                        disp,
                        cfg,
                        surface,
                        attribs,
                        0
                    )
                    if (created != null && created != EGL14.EGL_NO_SURFACE) {
                        previewEglSurface = created
                        previewWidth = width
                        previewHeight = height
                        syncOverlayTextures()
                        renderToPreviewIfAttached()
                    }
                }
            }
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        glHandler?.post {
            if (width > 0 && height > 0) {
                previewWidth = width
                previewHeight = height
                renderToPreviewIfAttached()
            }
        }
    }

    fun detachPreviewSurface() {
        val latch = CountDownLatch(1)
        val posted = glHandler?.post {
            detachPreviewSurfaceInternal()
            latch.countDown()
        } ?: false
        if (posted) {
            latch.await(500, TimeUnit.MILLISECONDS)
        }
    }

    fun attachEncoderSurface(surface: Surface, width: Int, height: Int, fps: Int) {
        val latch = CountDownLatch(1)
        glHandler?.post {
            if (isInitialized.get()) {
                detachEncoderSurfaceInternal()
                val disp = eglDisplay
                val cfg = eglConfig
                if (disp != null && cfg != null && surface.isValid) {
                    runCatching {
                        val attribs = intArrayOf(EGL14.EGL_NONE)
                        val created = EGL14.eglCreateWindowSurface(
                            disp,
                            cfg,
                            surface,
                            attribs,
                            0
                        )
                        if (created != null && created != EGL14.EGL_NO_SURFACE) {
                            encoderEglSurface = created
                            encoderWidth = width
                            encoderHeight = height
                            targetFps = fps.coerceIn(15, 60)
                            encodeStartTimeNs = System.nanoTime()
                            syncOverlayTextures()
                            startEncodeFramePacer()
                        }
                    }
                }
            }
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    fun detachEncoderSurface() {
        isEncodingPacerRunning.set(false)
        val latch = CountDownLatch(1)
        val posted = glHandler?.post {
            glHandler?.removeCallbacks(encodeTickRunnable)
            detachEncoderSurfaceInternal()
            latch.countDown()
        } ?: false
        if (posted) {
            latch.await(1, TimeUnit.SECONDS)
        }
    }

    fun release() {
        isEncodingPacerRunning.set(false)
        if (!isInitialized.getAndSet(false)) return
        val latch = CountDownLatch(1)
        glHandler?.post {
            glHandler?.removeCallbacks(encodeTickRunnable)
            detachPreviewSurfaceInternal()
            detachEncoderSurfaceInternal()
            runCatching { sourceInputSurface?.release() }
            runCatching { sourceSurfaceTexture?.release() }
            sourceInputSurface = null
            sourceSurfaceTexture = null

            val disp = eglDisplay
            if (disp != null && disp != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    disp,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                val dummy = dummySurface
                if (dummy != null && dummy != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(disp, dummy)
                    dummySurface = null
                }
                val ctx = eglContext
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(disp, ctx)
                    eglContext = null
                }
                EGL14.eglTerminate(disp)
                eglDisplay = null
            }
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        glThread?.quitSafely()
        glThread = null
        glHandler = null
    }

    private val encodeTickRunnable = object : Runnable {
        override fun run() {
            if (!isEncodingPacerRunning.get() || !isInitialized.get()) return
            renderToEncoderIfAttached()
            val frameIntervalMs = (1000L / targetFps.coerceIn(15, 60)).coerceAtLeast(15L)
            glHandler?.postDelayed(this, frameIntervalMs)
        }
    }

    private fun startEncodeFramePacer() {
        glHandler?.removeCallbacks(encodeTickRunnable)
        isEncodingPacerRunning.set(true)
        glHandler?.post(encodeTickRunnable)
    }

    private fun onVideoFrameAvailable() {
        if (!isInitialized.get()) return
        makeDummyCurrent()
        runCatching {
            sourceSurfaceTexture?.updateTexImage()
            sourceSurfaceTexture?.getTransformMatrix(texMatrix)
        }
        renderToPreviewIfAttached()
    }

    private fun renderToPreviewIfAttached() {
        val disp = eglDisplay ?: return
        val surf = previewEglSurface ?: return
        val ctx = eglContext ?: return
        if (surf == EGL14.EGL_NO_SURFACE || previewWidth <= 0 || previewHeight <= 0) return
        if (!EGL14.eglMakeCurrent(disp, surf, surf, ctx)) return
        drawScene(previewWidth, previewHeight)
        EGL14.eglSwapBuffers(disp, surf)
    }

    private fun renderToEncoderIfAttached() {
        val disp = eglDisplay ?: return
        val surf = encoderEglSurface ?: return
        val ctx = eglContext ?: return
        if (surf == EGL14.EGL_NO_SURFACE || encoderWidth <= 0 || encoderHeight <= 0) return
        if (!EGL14.eglMakeCurrent(disp, surf, surf, ctx)) return
        drawScene(encoderWidth, encoderHeight)
        val ptsNs = (System.nanoTime() - encodeStartTimeNs).coerceAtLeast(0L)
        runCatching { EGLExt.eglPresentationTimeANDROID(disp, surf, ptsNs) }
        EGL14.eglSwapBuffers(disp, surf)
        frameCountCallback?.invoke()
    }

    private fun drawScene(viewportW: Int, viewportH: Int) {
        GLES20.glViewport(0, 0, viewportW, viewportH)
        // Obsidian studio canvas clear color (#0B0E14)
        GLES20.glClearColor(0.043f, 0.055f, 0.078f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        // 1. Draw live video / camera / screen frame preserving aspect ratio (letterbox fit)
        if (hasReceivedVideoFrame) {
            GLES20.glDisable(GLES20.GL_BLEND)
            val viewAspect = viewportW.toFloat() / viewportH.toFloat()
            val videoAspect = (sourceVideoWidth.toFloat() / sourceVideoHeight.coerceAtLeast(1).toFloat())
                .coerceIn(0.25f, 4f)
            var scaleX = 1f
            var scaleY = 1f
            if (videoAspect > viewAspect) {
                scaleY = viewAspect / videoAspect
            } else {
                scaleX = videoAspect / viewAspect
            }
            Matrix.setIdentityM(mvpMatrix, 0)
            Matrix.scaleM(mvpMatrix, 0, scaleX, scaleY, 1f)

            GLES20.glUseProgram(oesProgram)
            val posLoc = GLES20.glGetAttribLocation(oesProgram, "aPosition")
            val texLoc = GLES20.glGetAttribLocation(oesProgram, "aTexCoord")
            val mvpLoc = GLES20.glGetUniformLocation(oesProgram, "uMvpMatrix")
            val texMatLoc = GLES20.glGetUniformLocation(oesProgram, "uTexMatrix")

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)

            GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(texMatLoc, 1, false, texMatrix, 0)

            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glEnableVertexAttribArray(texLoc)
            GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, oesTexBuffer)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(posLoc)
            GLES20.glDisableVertexAttribArray(texLoc)
        }

        val cfg = overlayConfig
        val canvasAspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()

        // 2. Draw brand logo overlay with alpha blending
        if (cfg.logoEnabled && hasLogoTexture && cfg.logoAlpha > 0.01f) {
            val normW = cfg.logoScale.coerceIn(0.05f, 0.70f)
            val normH = (normW * canvasAspect / logoAspect.coerceIn(0.15f, 6f)).coerceIn(0.04f, 0.70f)
            drawOverlayTexture(
                textureId = logoTextureId,
                normX = cfg.logoX.coerceIn(0f, (1f - normW).coerceAtLeast(0f)),
                normY = cfg.logoY.coerceIn(0f, (1f - normH).coerceAtLeast(0f)),
                normW = normW,
                normH = normH,
                alpha = cfg.logoAlpha.coerceIn(0f, 1f)
            )
        }

        // 3. Draw custom text watermark overlay with alpha blending
        if (cfg.textEnabled && hasTextTexture && cfg.watermarkText.isNotBlank() && cfg.textAlpha > 0.01f) {
            val baseHeightFraction = (cfg.textSizeSp / 220f).coerceIn(0.05f, 0.22f)
            val normH = baseHeightFraction
            val normW = (normH * textAspect / canvasAspect).coerceIn(0.08f, 0.90f)
            drawOverlayTexture(
                textureId = textTextureId,
                normX = cfg.textX.coerceIn(0f, (1f - normW).coerceAtLeast(0f)),
                normY = cfg.textY.coerceIn(0f, (1f - normH).coerceAtLeast(0f)),
                normW = normW,
                normH = normH,
                alpha = cfg.textAlpha.coerceIn(0f, 1f)
            )
        }
    }

    private fun drawOverlayTexture(
        textureId: Int,
        normX: Float,
        normY: Float,
        normW: Float,
        normH: Float,
        alpha: Float
    ) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        // Convert top-left normalized coordinates (0..1) into OpenGL NDC (-1..+1)
        val centerX = -1f + (normX + normW * 0.5f) * 2f
        val centerY = 1f - (normY + normH * 0.5f) * 2f
        Matrix.setIdentityM(mvpMatrix, 0)
        Matrix.translateM(mvpMatrix, 0, centerX, centerY, 0f)
        Matrix.scaleM(mvpMatrix, 0, normW, normH, 1f)

        GLES20.glUseProgram(overlayProgram)
        val posLoc = GLES20.glGetAttribLocation(overlayProgram, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(overlayProgram, "aTexCoord")
        val mvpLoc = GLES20.glGetUniformLocation(overlayProgram, "uMvpMatrix")
        val texMatLoc = GLES20.glGetUniformLocation(overlayProgram, "uTexMatrix")
        val alphaLoc = GLES20.glGetUniformLocation(overlayProgram, "uAlpha")

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)

        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(texMatLoc, 1, false, identityMatrix, 0)
        GLES20.glUniform1f(alphaLoc, alpha)

        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, overlayTexBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun syncOverlayTextures() {
        val cfg = overlayConfig
        // Sync logo texture
        if (cfg.logoUriString != lastLoadedLogoUri) {
            lastLoadedLogoUri = cfg.logoUriString
            if (cfg.logoUriString.isBlank()) {
                hasLogoTexture = false
            } else {
                val bmp = decodeLogoBitmap(cfg.logoUriString)
                if (bmp != null) {
                    logoAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                    uploadBitmapToTexture(logoTextureId, bmp)
                    bmp.recycle()
                    hasLogoTexture = true
                } else {
                    hasLogoTexture = false
                }
            }
        }

        // Sync text watermark texture
        val textSig = "${cfg.watermarkText}|${cfg.textSizeSp}|${cfg.textColorArgb}|${cfg.textBgEnabled}"
        if (textSig != lastTextSignature) {
            lastTextSignature = textSig
            if (cfg.watermarkText.isBlank()) {
                hasTextTexture = false
            } else {
                val bmp = renderWatermarkBitmap(
                    text = cfg.watermarkText,
                    textColorArgb = cfg.textColorArgb,
                    withBackground = cfg.textBgEnabled
                )
                textAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                uploadBitmapToTexture(textTextureId, bmp)
                bmp.recycle()
                hasTextTexture = true
            }
        }
    }

    private fun decodeLogoBitmap(uriString: String): Bitmap? {
        return runCatching {
            val uri = Uri.parse(uriString)
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            var sampleSize = 1
            val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
            while (maxDim / sampleSize > 512) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            }
        }.getOrNull()
    }

    private fun renderWatermarkBitmap(text: String, textColorArgb: Int, withBackground: Boolean): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColorArgb
            textSize = 56f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            if (!withBackground) {
                setShadowLayer(6f, 2f, 2f, Color.argb(200, 0, 0, 0))
            }
        }
        val padH = 30f
        val padV = 18f
        val fm = paint.fontMetrics
        val textW = paint.measureText(text).coerceAtLeast(32f)
        val textH = (fm.descent - fm.ascent).coerceAtLeast(32f)
        val bmpW = (textW + padH * 2).toInt().coerceIn(64, 1400)
        val bmpH = (textH + padV * 2).toInt().coerceIn(48, 240)

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (withBackground) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 11, 14, 20)
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val rect = RectF(2f, 2f, bmpW - 2f, bmpH - 2f)
            canvas.drawRoundRect(rect, 16f, 16f, bgPaint)
            canvas.drawRoundRect(rect, 16f, 16f, borderPaint)
        }
        canvas.drawText(text, padH, padV - fm.ascent, paint)
        return bitmap
    }

    private fun uploadBitmapToTexture(textureId: Int, bitmap: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
    }

    private fun initEgl() {
        val disp = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            ?: error("EGL display unavailable")
        if (disp == EGL14.EGL_NO_DISPLAY) error("EGL_NO_DISPLAY")
        eglDisplay = disp
        val version = IntArray(2)
        if (!EGL14.eglInitialize(disp, version, 0, version, 1)) {
            error("EGL initialize failed")
        }

        val recordableAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val fallbackAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(disp, recordableAttribs, 0, configs, 0, 1, numConfigs, 0)
        if (numConfigs[0] <= 0 || configs[0] == null) {
            EGL14.eglChooseConfig(disp, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0)
        }
        val chosenConfig = configs[0] ?: error("Unable to find RGB8888 EGLConfig")
        eglConfig = chosenConfig

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        val createdContext = EGL14.eglCreateContext(disp, chosenConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (createdContext == null || createdContext == EGL14.EGL_NO_CONTEXT) {
            error("Unable to create OpenGL ES 2.0 EGLContext")
        }
        eglContext = createdContext

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE
        )
        val createdDummy = EGL14.eglCreatePbufferSurface(disp, chosenConfig, pbufferAttribs, 0)
        if (createdDummy == null || createdDummy == EGL14.EGL_NO_SURFACE) {
            error("Unable to create EGL Pbuffer surface")
        }
        dummySurface = createdDummy
        makeDummyCurrent()
    }

    private fun makeDummyCurrent() {
        val disp = eglDisplay ?: return
        val dummy = dummySurface ?: return
        val ctx = eglContext ?: return
        if (disp != EGL14.EGL_NO_DISPLAY && dummy != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(disp, dummy, dummy, ctx)
        }
    }

    private fun initShadersAndTextures() {
        oesProgram = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER_OES)
        overlayProgram = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER_2D)

        val texIds = IntArray(3)
        GLES20.glGenTextures(3, texIds, 0)
        oesTextureId = texIds[0]
        logoTextureId = texIds[1]
        textTextureId = texIds[2]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vShader)
        GLES20.glAttachShader(prog, fShader)
        GLES20.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun detachPreviewSurfaceInternal() {
        val disp = eglDisplay
        val surf = previewEglSurface
        if (disp != null && surf != null && surf != EGL14.EGL_NO_SURFACE) {
            makeDummyCurrent()
            EGL14.eglDestroySurface(disp, surf)
            previewEglSurface = null
        }
        previewWidth = 0
        previewHeight = 0
    }

    private fun detachEncoderSurfaceInternal() {
        val disp = eglDisplay
        val surf = encoderEglSurface
        if (disp != null && surf != null && surf != EGL14.EGL_NO_SURFACE) {
            makeDummyCurrent()
            EGL14.eglDestroySurface(disp, surf)
            encoderEglSurface = null
        }
    }

    private fun createFloatBuffer(coords: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(coords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(coords)
                position(0)
            }
}
