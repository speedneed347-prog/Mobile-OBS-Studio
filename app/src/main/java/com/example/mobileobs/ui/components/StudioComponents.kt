package com.example.mobileobs.ui.components

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.mobileobs.data.model.RecordingStatus
import com.example.mobileobs.data.model.StreamConnectionState
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RackBorder
import com.example.ui.theme.RackSurface
import com.example.ui.theme.RackSurfaceElevated
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

/**
 * Live OpenGL ES composited preview surface bound directly to [BroadcastEngine].
 * Displays the exact outgoing stream frame including video/camera/screen + logo + text watermark.
 */
@Composable
fun LiveCompositorPreview(
    hasActiveSource: Boolean,
    onAttachSurface: (Surface, Int, Int) -> Unit,
    onSizeChanged: (Int, Int) -> Unit,
    onDetachSurface: () -> Unit,
    modifier: Modifier = Modifier,
    topStartOverlay: @Composable () -> Unit = {},
    topEndOverlay: @Composable () -> Unit = {},
    bottomOverlay: @Composable () -> Unit = {},
    standbyContent: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? = null
) {
    val activeSurfaceHolder = remember { arrayOfNulls<Surface>(1) }
    val previewCd = stringResource(R.string.cd_live_preview)

    DisposableEffect(hasActiveSource) {
        onDispose {
            if (hasActiveSource) {
                onDetachSurface()
                activeSurfaceHolder[0]?.release()
                activeSurfaceHolder[0] = null
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(ObsidianBg)
            .border(1.dp, RackBorder, RoundedCornerShape(12.dp))
            .semantics { contentDescription = previewCd }
            .testTag("live_compositor_preview")
    ) {
        if (hasActiveSource) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = true
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                st: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                activeSurfaceHolder[0]?.release()
                                val s = Surface(st)
                                activeSurfaceHolder[0] = s
                                onAttachSurface(s, width, height)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                st: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                onSizeChanged(width, height)
                            }

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                onDetachSurface()
                                activeSurfaceHolder[0]?.release()
                                activeSurfaceHolder[0] = null
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF151E2E), ObsidianBg)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (standbyContent != null) {
                    standbyContent()
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideocamOff,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "NO ACTIVE VIDEO SOURCE",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                        Text(
                            text = "Import a local video or select Camera / Screen Capture",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
        ) {
            topStartOverlay()
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        ) {
            topEndOverlay()
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            bottomOverlay()
        }
    }
}

@Composable
fun BroadcastStatusBadge(
    connectionState: StreamConnectionState,
    recordingStatus: RecordingStatus,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "tallyPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(650),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val (bg, fg, dotColor, shouldPulse) = when (connectionState) {
            StreamConnectionState.LIVE -> Quad(TallyRed.copy(alpha = 0.22f), TallyRed, TallyRed, true)
            StreamConnectionState.CONNECTING,
            StreamConnectionState.RECONNECTING -> Quad(StudioAmber.copy(alpha = 0.22f), StudioAmber, StudioAmber, true)
            StreamConnectionState.ERROR -> Quad(TallyRed.copy(alpha = 0.25f), TallyRed, TallyRed, false)
            StreamConnectionState.IDLE -> Quad(Color(0xCC0B0E14), TextSecondary, TextMuted, false)
        }

        Surface(
            color = bg,
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(1.dp, fg.copy(alpha = 0.55f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = if (shouldPulse) pulseAlpha else 1f))
                )
                Text(
                    text = connectionState.badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = fg,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (recordingStatus == RecordingStatus.RECORDING || recordingStatus == RecordingStatus.FINALIZING) {
            Surface(
                color = StudioAmber.copy(alpha = 0.22f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, StudioAmber.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(TallyRed.copy(alpha = pulseAlpha))
                    )
                    Text(
                        text = recordingStatus.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = StudioAmber,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

private data class Quad(val bg: Color, val fg: Color, val dot: Color, val pulse: Boolean)

@Composable
fun RackPanel(
    title: String,
    icon: ImageVector? = null,
    trailing: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = RackSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, RackBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = SignalCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (trailing != null) {
                    trailing()
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun AudioVuMeterBar(
    levelDb: Float,
    modifier: Modifier = Modifier
) {
    val normalized = ((levelDb + 60f) / 60f).coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
    ) {
        val segments = 24
        val gap = 2.dp.toPx()
        val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(1f)
        val activeSegments = (normalized * segments).toInt()
        for (i in 0 until segments) {
            val fraction = i.toFloat() / segments.toFloat()
            val activeColor = when {
                fraction >= 0.88f -> TallyRed
                fraction >= 0.72f -> StudioAmber
                else -> SignalGreen
            }
            val color = if (i < activeSegments) activeColor else RackSurfaceElevated
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (segWidth + gap), 0f),
                size = Size(segWidth, size.height),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

@Composable
fun BitrateSparklineChart(
    historyKbps: List<Int>,
    targetBitrateKbps: Int,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianBg)
            .border(1.dp, RackBorder, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        if (historyKbps.isEmpty()) {
            Text(
                text = "Start streaming to monitor real-time upload bitrate",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val maxVal = maxOf(
                    targetBitrateKbps * 1.25f,
                    (historyKbps.maxOrNull() ?: 1000).toFloat() * 1.15f,
                    500f
                )
                // Target bitrate horizontal reference line
                val targetY = size.height * (1f - (targetBitrateKbps / maxVal).coerceIn(0f, 1f))
                drawLine(
                    color = StudioAmber.copy(alpha = 0.45f),
                    start = Offset(0f, targetY),
                    end = Offset(size.width, targetY),
                    strokeWidth = 1.dp.toPx()
                )

                val stepX = if (historyKbps.size > 1) size.width / (historyKbps.size - 1) else size.width
                val linePath = Path()
                val fillPath = Path()
                historyKbps.forEachIndexed { idx, kbps ->
                    val x = idx * stepX
                    val y = size.height * (1f - (kbps / maxVal).coerceIn(0f, 1f))
                    if (idx == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, size.height)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == historyKbps.lastIndex) {
                        fillPath.lineTo(x, size.height)
                        fillPath.close()
                    }
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(SignalCyan.copy(alpha = 0.28f), Color.Transparent)
                    )
                )
                drawPath(
                    path = linePath,
                    color = SignalCyan,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }
}

fun formatTimecode(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

fun formatShortDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
