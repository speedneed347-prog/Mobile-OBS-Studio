package com.example.mobileobs.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlin.math.roundToInt
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mobileobs.data.model.VideoSourceMode
import com.example.mobileobs.ui.StudioViewModel
import com.example.mobileobs.ui.components.LiveCompositorPreview
import com.example.mobileobs.ui.components.RackPanel
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RackBorder
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun OverlayEditorScreen(
    viewModel: StudioViewModel
) {
    val persistedOverlay by viewModel.overlayConfig.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()

    var draft by remember { mutableStateOf(persistedOverlay) }
    LaunchedEffect(persistedOverlay) {
        draft = persistedOverlay
    }

    // 0 = Drag Logo, 1 = Drag Text Watermark
    var dragTarget by remember { mutableIntStateOf(0) }

    // Android Zero-Permission Photo Picker for PNG/JPG/WebP logos (Google Play Policy compliant)
    val logoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importLogoImage(uri)
        }
    }

    val watermarkColors = remember {
        listOf(
            0xFFFFFFFF.toInt(),
            0xFF22D3EE.toInt(),
            0xFFFFB020.toInt(),
            0xFFFF3B4E.toInt(),
            0xFF22C55E.toInt(),
            0xFF0B0E14.toInt()
        )
    }

    fun applyLive(next: com.example.mobileobs.data.local.OverlayConfigEntity, persist: Boolean = false) {
        draft = next
        viewModel.updateOverlay(next, persist = persist)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Interactive Drag-to-Position OpenGL Live Canvas
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val canvasWidthDp = maxWidth
            val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val heightPx = (widthPx * 9f / 16f).coerceAtLeast(1f)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dragTarget) {
                        detectDragGestures(
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val dx = dragAmount.x / widthPx
                                val dy = dragAmount.y / heightPx
                                val next = if (dragTarget == 0) {
                                    draft.copy(
                                        logoX = (draft.logoX + dx).coerceIn(0f, 0.90f),
                                        logoY = (draft.logoY + dy).coerceIn(0f, 0.90f)
                                    )
                                } else {
                                    draft.copy(
                                        textX = (draft.textX + dx).coerceIn(0f, 0.85f),
                                        textY = (draft.textY + dy).coerceIn(0f, 0.90f)
                                    )
                                }
                                applyLive(next, persist = false)
                            },
                            onDragEnd = {
                                viewModel.updateOverlay(draft, persist = true)
                            }
                        )
                    }
            ) {
                LiveCompositorPreview(
                    hasActiveSource = playback.currentVideoId != null || playback.sourceMode != VideoSourceMode.VIDEO_PLAYLIST,
                    onAttachSurface = { s, w, h -> viewModel.attachPreviewSurface(s, w, h) },
                    onSizeChanged = { w, h -> viewModel.updatePreviewSize(w, h) },
                    onDetachSurface = { viewModel.detachPreviewSurface() },
                    standbyContent = {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (!draft.logoEnabled && !draft.textEnabled) {
                                Text(
                                    text = "Enable Logo or Watermark below to preview",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                            if (draft.logoEnabled && draft.logoUriString.isNotBlank()) {
                                val logoWidthDp = (canvasWidthDp * draft.logoScale.coerceIn(0.06f, 0.65f))
                                AsyncImage(
                                    model = draft.logoUriString,
                                    contentDescription = "Brand logo preview",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = (draft.logoX * widthPx).roundToInt(),
                                                y = (draft.logoY * heightPx).roundToInt()
                                            )
                                        }
                                        .width(logoWidthDp)
                                        .alpha(draft.logoAlpha.coerceIn(0.1f, 1f))
                                )
                            }
                            if (draft.textEnabled && draft.watermarkText.isNotBlank()) {
                                Surface(
                                    color = if (draft.textBgEnabled) Color(0xB00B0E14) else Color.Transparent,
                                    shape = RoundedCornerShape(6.dp),
                                    border = if (draft.textBgEnabled) BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)) else null,
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = (draft.textX * widthPx).roundToInt(),
                                                y = (draft.textY * heightPx).roundToInt()
                                            )
                                        }
                                        .alpha(draft.textAlpha.coerceIn(0.1f, 1f))
                                ) {
                                    Text(
                                        text = draft.watermarkText,
                                        color = Color(draft.textColorArgb),
                                        fontSize = (draft.textSizeSp * 0.55f).coerceIn(10f, 26f).sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    },
                    topStartOverlay = {
                        Surface(
                            color = Color(0xCC0B0E14),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, SignalCyan.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.DragIndicator, contentDescription = null, tint = SignalCyan, modifier = Modifier.size(14.dp))
                                Text(
                                    text = if (dragTarget == 0) "DRAG PREVIEW TO MOVE LOGO" else "DRAG PREVIEW TO MOVE TEXT",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SignalCyan
                                )
                            }
                        }
                    }
                )
            }
        }

        // Active Drag Layer & Corner Snap Presets
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = dragTarget == 0,
                onClick = { dragTarget = 0 },
                label = { Text("Drag Logo") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                    selectedLabelColor = SignalCyan
                ),
                modifier = Modifier.testTag("drag_logo_target_chip")
            )
            FilterChip(
                selected = dragTarget == 1,
                onClick = { dragTarget = 1 },
                label = { Text("Drag Text") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                    selectedLabelColor = SignalCyan
                ),
                modifier = Modifier.testTag("drag_text_target_chip")
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "Baked into stream",
                style = MaterialTheme.typography.labelSmall,
                color = SignalGreen
            )
        }

        // Quick Corner Alignment Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val snap: (Float, Float) -> Unit = { x, y ->
                val next = if (dragTarget == 0) draft.copy(logoX = x, logoY = y) else draft.copy(textX = x, textY = y)
                applyLive(next, persist = true)
            }
            OutlinedButton(onClick = { snap(0.04f, 0.05f) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                Text("Top-L", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = { snap(0.75f, 0.05f) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                Text("Top-R", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = { snap(0.04f, 0.80f) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                Text("Bot-L", style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = { snap(0.75f, 0.80f) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                Text("Bot-R", style = MaterialTheme.typography.labelSmall)
            }
        }

        // Brand Logo Panel
        RackPanel(
            title = "Brand Logo Overlay",
            icon = Icons.Default.Image,
            trailing = {
                Switch(
                    checked = draft.logoEnabled,
                    onCheckedChange = { applyLive(draft.copy(logoEnabled = it), persist = true) },
                    modifier = Modifier.testTag("logo_enable_switch")
                )
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        logoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("import_logo_button")
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (draft.logoUriString.isBlank()) "Import PNG/JPG Logo" else "Replace Logo", fontWeight = FontWeight.Bold)
                }
                if (draft.logoUriString.isNotBlank()) {
                    OutlinedButton(
                        onClick = { viewModel.clearLogo() },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, TallyRed.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Clear logo", tint = TallyRed, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            LabeledSliderRow(
                label = "Logo Size",
                valueLabel = "${(draft.logoScale * 100).toInt()}%",
                value = draft.logoScale,
                range = 0.06f..0.60f,
                onValueChange = { applyLive(draft.copy(logoScale = it), persist = false) },
                onValueChangeFinished = { viewModel.updateOverlay(draft, persist = true) }
            )
            LabeledSliderRow(
                label = "Logo Opacity",
                valueLabel = "${(draft.logoAlpha * 100).toInt()}%",
                value = draft.logoAlpha,
                range = 0.10f..1.0f,
                onValueChange = { applyLive(draft.copy(logoAlpha = it), persist = false) },
                onValueChangeFinished = { viewModel.updateOverlay(draft, persist = true) }
            )
        }

        // Custom Text Watermark Panel
        RackPanel(
            title = "Text Watermark Overlay",
            icon = Icons.Default.TextFields,
            trailing = {
                Switch(
                    checked = draft.textEnabled,
                    onCheckedChange = { applyLive(draft.copy(textEnabled = it), persist = true) },
                    modifier = Modifier.testTag("text_watermark_switch")
                )
            }
        ) {
            OutlinedTextField(
                value = draft.watermarkText,
                onValueChange = { applyLive(draft.copy(watermarkText = it), persist = false) },
                label = { Text("Watermark Text (e.g. @ChannelLive • 24/7)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("watermark_text_input")
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Dark Translucent Pill Backdrop", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(
                    checked = draft.textBgEnabled,
                    onCheckedChange = { applyLive(draft.copy(textBgEnabled = it), persist = true) }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text("Text Color", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                watermarkColors.forEach { argb ->
                    val selected = draft.textColorArgb == argb
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) SignalCyan else RackBorder,
                                shape = CircleShape
                            )
                            .clickable { applyLive(draft.copy(textColorArgb = argb), persist = true) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            LabeledSliderRow(
                label = "Text Scale",
                valueLabel = "${draft.textSizeSp.toInt()} pt",
                value = draft.textSizeSp,
                range = 14f..42f,
                onValueChange = { applyLive(draft.copy(textSizeSp = it), persist = false) },
                onValueChangeFinished = { viewModel.updateOverlay(draft, persist = true) }
            )
            LabeledSliderRow(
                label = "Text Opacity",
                valueLabel = "${(draft.textAlpha * 100).toInt()}%",
                value = draft.textAlpha,
                range = 0.15f..1.0f,
                onValueChange = { applyLive(draft.copy(textAlpha = it), persist = false) },
                onValueChangeFinished = { viewModel.updateOverlay(draft, persist = true) }
            )
        }

        Button(
            onClick = { viewModel.updateOverlay(draft, persist = true) },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("save_overlay_preset_button"),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SignalGreen, contentColor = ObsidianBg)
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Save Overlay Settings", fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun LabeledSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = SignalCyan)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = SignalCyan, activeTrackColor = SignalCyan)
        )
    }
}
