package com.max.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxBackground
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxStatusPink
import com.max.assistant.ui.theme.MaxSurface
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Combined customization sheet for selecting MAX's three AI Personality Modes
 * and customizing AMOLED RGB Edge Lighting (ON/OFF, theme, speed, brightness, thickness).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PersonalityAndEdgeSheet(
    personalityMode: PersonalityMode,
    rgbSettings: RgbEdgeSettings,
    onSelectPersonality: (PersonalityMode) -> Unit,
    onPreviewPersonalityVoice: (PersonalityMode) -> Unit,
    onRgbEnabledChange: (Boolean) -> Unit,
    onRgbThemeChange: (RgbEdgeTheme) -> Unit,
    onRgbSpeedChange: (Float) -> Unit,
    onRgbBrightnessChange: (Float) -> Unit,
    onRgbThicknessChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val safeRgb = rgbSettings.sanitized()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("personality_rgb_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Psychology,
                    contentDescription = null,
                    tint = MaxStatusPink
                )
                Column {
                    Text(
                        text = stringResource(R.string.personality_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.personality_sheet_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Three Selectable Personality Cards
            PersonalityMode.entries.forEach { mode ->
                val isSelected = mode == personalityMode
                PersonalityModeCard(
                    mode = mode,
                    selected = isSelected,
                    onSelect = { onSelectPersonality(mode) },
                    onPreview = { onPreviewPersonalityVoice(mode) }
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // RGB Edge Lighting Section Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ColorLens,
                    contentDescription = null,
                    tint = safeRgb.theme.swatchColor
                )
                Column {
                    Text(
                        text = stringResource(R.string.rgb_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.rgb_section_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Live AMOLED Mini Edge-Light Preview Strip
            RgbMiniPreviewCard(settings = safeRgb)

            // RGB Master ON / OFF Switch
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.rgb_toggle_label),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (safeRgb.enabled) {
                                stringResource(R.string.rgb_toggle_on_desc)
                            } else {
                                stringResource(R.string.rgb_toggle_off_desc)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = safeRgb.enabled,
                        onCheckedChange = onRgbEnabledChange,
                        modifier = Modifier.testTag("rgb_enable_switch")
                    )
                }
            }

            // Color Theme Chips (Purple, Blue, Cyan, Pink, Rainbow)
            Text(
                text = stringResource(R.string.rgb_theme_label),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RgbEdgeTheme.entries.forEach { theme ->
                    val selected = safeRgb.theme == theme
                    FilterChip(
                        selected = selected,
                        onClick = { onRgbThemeChange(theme) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(theme.stops))
                            )
                        },
                        label = { Text(theme.displayName) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("rgb_theme_${theme.name}")
                    )
                }
            }

            // Animation Speed Slider
            Column {
                Text(
                    text = "${stringResource(R.string.rgb_speed_label)}: ${
                        String.format(Locale.ENGLISH, "%.2fx", safeRgb.speed)
                    }",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = safeRgb.speed,
                    onValueChange = onRgbSpeedChange,
                    valueRange = RgbEdgeSettings.MIN_SPEED..RgbEdgeSettings.MAX_SPEED,
                    modifier = Modifier.testTag("rgb_speed_slider")
                )
            }

            // Light Brightness Slider
            Column {
                Text(
                    text = "${stringResource(R.string.rgb_brightness_label)}: ${(safeRgb.brightness * 100).toInt()}%",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = safeRgb.brightness,
                    onValueChange = onRgbBrightnessChange,
                    valueRange = RgbEdgeSettings.MIN_BRIGHTNESS..RgbEdgeSettings.MAX_BRIGHTNESS,
                    modifier = Modifier.testTag("rgb_brightness_slider")
                )
            }

            // Edge-Light Thickness Slider
            Column {
                Text(
                    text = "${stringResource(R.string.rgb_thickness_label)}: ${
                        String.format(Locale.ENGLISH, "%.1f dp", safeRgb.thicknessDp)
                    }",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = safeRgb.thicknessDp,
                    onValueChange = onRgbThicknessChange,
                    valueRange = RgbEdgeSettings.MIN_THICKNESS_DP..RgbEdgeSettings.MAX_THICKNESS_DP,
                    modifier = Modifier.testTag("rgb_thickness_slider")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("personality_rgb_done_button")
                ) {
                    Text(stringResource(R.string.voice_close))
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonalityModeCard(
    mode: PersonalityMode,
    selected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit
) {
    Surface(
        onClick = onSelect,
        color = if (selected) {
            mode.accentColor.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        shape = RoundedCornerShape(16.dp),
        border = if (selected) {
            BorderStroke(1.5.dp, mode.accentColor)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("personality_card_${mode.name}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${mode.titleEn} · ${mode.titleHi}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) mode.accentColor else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = mode.taglineEn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = mode.taglineHi,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.cd_selected_personality),
                        tint = mode.accentColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PersonalityTraitChip(label = stringResource(R.string.trait_female_voice), accent = mode.accentColor)
                PersonalityTraitChip(label = stringResource(R.string.trait_bilingual), accent = mode.accentColor)
                if (mode == PersonalityMode.SWEET_AND_CARING) {
                    PersonalityTraitChip(
                        label = stringResource(R.string.trait_respectful_helper),
                        accent = mode.accentColor
                    )
                }
            }

            Surface(
                color = MaxSurface.copy(alpha = 0.72f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = mode.accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.personality_preview_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaxSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "\"${mode.previewSampleHi}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White
                    )
                    Text(
                        text = "\"${mode.previewSampleEn}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }

            OutlinedButton(
                onClick = onPreview,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("personality_preview_${mode.name}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.btn_hear_personality_preview))
            }
        }
    }
}

@Composable
private fun PersonalityTraitChip(label: String, accent: Color) {
    Surface(
        color = accent.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun RgbMiniPreviewCard(settings: RgbEdgeSettings) {
    val previewPhase = if (settings.enabled) {
        val durMs = (2200f / settings.speed).roundToInt().coerceIn(800, 6000)
        val inf = rememberInfiniteTransition(label = "rgbMiniPreviewTransition")
        val animatedPhase by inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = durMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "rgbMiniPreviewPhase"
        )
        animatedPhase
    } else {
        0f
    }

    Surface(
        color = MaxBackground,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .testTag("rgb_preview_strip")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (settings.enabled) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawEdgeLighting(
                        theme = settings.theme,
                        mode = EdgeLightMotionMode.LISTENING,
                        brightness = settings.brightness,
                        thicknessDp = settings.thicknessDp,
                        intensity = 1f,
                        phase = previewPhase,
                        speechAmplitude = 0.55f
                    )
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.GraphicEq,
                    contentDescription = null,
                    tint = if (settings.enabled) settings.theme.swatchColor else Color.Gray,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (settings.enabled) {
                        stringResource(R.string.rgb_preview_active, settings.theme.displayName)
                    } else {
                        stringResource(R.string.rgb_preview_off)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = if (settings.enabled) 0.92f else 0.5f)
                )
            }
        }
    }
}
