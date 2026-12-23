package com.musicplayer.android.ui.screens

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musicplayer.android.core.audio.AudioEffectsState
import com.musicplayer.android.core.audio.PlaybackSettingsStore
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.rememberTactilePressScale
import com.musicplayer.android.ui.theme.DarkRefTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerDialog(
    viewModel: MainPlayerViewModel,
    audioEffectsState: AudioEffectsState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val (closeInteraction, closeScale) = rememberTactilePressScale(pressedScale = 0.96f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 650.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(DarkRefTheme.SurfaceCard)
                .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(24.dp))
                .padding(18.dp)
        ) {
            // Заголовок і перемикач живлення еквалайзера
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                            .border(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.28f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Column {
                        Text(
                            text = "Еквалайзер",
                            letterSpacing = (-0.4).sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp,
                            color = DarkRefTheme.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (audioEffectsState.isHeadphonesConnected) {
                                    Icons.Rounded.Headphones
                                } else {
                                    Icons.AutoMirrored.Rounded.VolumeUp
                                },
                                contentDescription = null,
                                tint = if (audioEffectsState.isHeadphonesConnected) {
                                    DarkRefTheme.AccentAmber
                                } else {
                                    DarkRefTheme.TextSecondary
                                },
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (audioEffectsState.isHeadphonesConnected) {
                                    "Навушники / Bluetooth"
                                } else {
                                    "Динамік пристрою"
                                },
                                fontSize = 11.sp,
                                color = if (audioEffectsState.isHeadphonesConnected) {
                                    DarkRefTheme.AccentAmber
                                } else {
                                    DarkRefTheme.TextSecondary
                                }
                            )
                        }
                    }
                }

                Switch(
                    checked = audioEffectsState.isEnabled,
                    onCheckedChange = { desired ->
                        viewModel.setEqualizerEnabled(desired)
                        Toast.makeText(
                            context,
                            if (desired) "Еквалайзер увімкнено" else "Еквалайзер вимкнено",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DarkRefTheme.BackgroundDark,
                        checkedTrackColor = DarkRefTheme.AccentAmber,
                        uncheckedThumbColor = DarkRefTheme.TextSecondary,
                        uncheckedTrackColor = DarkRefTheme.SurfaceCardElevated
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (audioEffectsState.isEnabled) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Пресети звучання",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.TextPrimary
                            )
                        }

                        OutlinedButton(
                            onClick = { viewModel.resetEqualizer() },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = DarkRefTheme.SurfaceCardElevated
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                tint = DarkRefTheme.TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Скинути 0 dB",
                                fontSize = 11.sp,
                                color = DarkRefTheme.TextPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = 3
                    ) {
                        AudioEffectsState.AVAILABLE_PRESETS.forEach { preset ->
                            val isSelected = audioEffectsState.currentPreset == preset
                            val chipBg by animateColorAsState(
                                targetValue = if (isSelected) {
                                    DarkRefTheme.AccentAmber.copy(alpha = 0.18f)
                                } else {
                                    DarkRefTheme.SurfaceCardElevated
                                },
                                animationSpec = tween(durationMillis = 160),
                                label = "eqPresetBg"
                            )
                            val chipBorder by animateColorAsState(
                                targetValue = if (isSelected) {
                                    DarkRefTheme.AccentAmber.copy(alpha = 0.65f)
                                } else {
                                    DarkRefTheme.HairlineBorder
                                },
                                animationSpec = tween(durationMillis = 160),
                                label = "eqPresetBorder"
                            )

                            Surface(
                                onClick = { viewModel.setEqualizerPreset(preset) },
                                shape = RoundedCornerShape(12.dp),
                                color = chipBg,
                                border = BorderStroke(1.dp, chipBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = when (preset) {
                                            AudioEffectsState.PRESET_FLAT -> Icons.Rounded.GraphicEq
                                            AudioEffectsState.PRESET_BASS -> Icons.Rounded.Speaker
                                            AudioEffectsState.PRESET_ROCK -> Icons.Rounded.ElectricBolt
                                            AudioEffectsState.PRESET_POP -> Icons.Rounded.Audiotrack
                                            AudioEffectsState.PRESET_JAZZ -> Icons.Rounded.Piano
                                            AudioEffectsState.PRESET_CLASSICAL -> Icons.Rounded.LibraryMusic
                                            else -> Icons.Rounded.Tune
                                        },
                                        contentDescription = null,
                                        tint = if (isSelected) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = preset,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Bass Boost
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Підсилення басу",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.TextPrimary
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = DarkRefTheme.AccentAmber.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = "${audioEffectsState.bassBoostStrength / 10}%",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = DarkRefTheme.AccentAmber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Slider(
                        value = audioEffectsState.bassBoostStrength.toFloat(),
                        onValueChange = { viewModel.setBassBoostStrength(it.toInt().toShort()) },
                        valueRange = 0f..1000f,
                        modifier = Modifier.fillMaxWidth(),
                        colors = SliderDefaults.colors(
                            thumbColor = DarkRefTheme.AccentAmber,
                            activeTrackColor = DarkRefTheme.AccentAmber,
                            inactiveTrackColor = DarkRefTheme.TextPrimary.copy(alpha = 0.14f)
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Unified Volume Normalization / Loudness Enhancer (single clean control, zero duplication)
                    val playbackPrefs = PlaybackSettingsStore.prefsState
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Вирівнювання гучності",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val isAutoNorm = playbackPrefs.volumeNormalization && audioEffectsState.loudnessEnhancerGainMb > 0
                            Surface(
                                onClick = {
                                    PlaybackSettingsStore.setVolumeNormalization(context, !isAutoNorm)
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isAutoNorm) DarkRefTheme.AccentAmber.copy(alpha = 0.22f) else DarkRefTheme.SurfaceCardElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (isAutoNorm) DarkRefTheme.AccentAmber.copy(alpha = 0.6f) else DarkRefTheme.HairlineBorder
                                )
                            ) {
                                Text(
                                    text = if (isAutoNorm) "Авто ON" else "Авто",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isAutoNorm) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = DarkRefTheme.AccentAmber.copy(alpha = 0.15f)
                            ) {
                                val boostDb = audioEffectsState.loudnessEnhancerGainMb / 100f
                                Text(
                                    text = if (audioEffectsState.loudnessEnhancerGainMb > 0) {
                                        "+${String.format(java.util.Locale.US, "%.1f", boostDb)} дБ"
                                    } else {
                                        "0.0 дБ"
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Slider(
                        value = audioEffectsState.loudnessEnhancerGainMb.toFloat(),
                        onValueChange = { viewModel.setLoudnessEnhancerGain(it.toInt()) },
                        valueRange = 0f..1000f,
                        modifier = Modifier.fillMaxWidth(),
                        colors = SliderDefaults.colors(
                            thumbColor = DarkRefTheme.AccentAmber,
                            activeTrackColor = DarkRefTheme.AccentAmber,
                            inactiveTrackColor = DarkRefTheme.TextPrimary.copy(alpha = 0.14f)
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Equalizer,
                            contentDescription = null,
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Смуги частот (5-смуговий EQ)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DarkRefTheme.TextPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))

                    for (i in 0 until audioEffectsState.numberOfBands) {
                        val band = i.toShort()
                        val level = audioEffectsState.bandLevels[band] ?: 0.toShort()
                        val label = AudioEffectsState.BAND_LABELS[band] ?: "Смуга ${i + 1}"
                        val dbValue = level.toFloat() / 100f
                        val dbText = if (dbValue >= 0f) "+${"%.1f".format(dbValue)} dB" else "${"%.1f".format(dbValue)} dB"

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(label, fontSize = 11.sp, color = DarkRefTheme.TextSecondary)
                                Text(
                                    text = dbText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (level != 0.toShort()) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary
                                )
                            }
                            Slider(
                                value = level.toFloat().coerceIn(
                                    audioEffectsState.minBandLevel.toFloat(),
                                    audioEffectsState.maxBandLevel.toFloat()
                                ),
                                onValueChange = { newLevel ->
                                    viewModel.setEqualizerBandLevel(band, newLevel.toInt().toShort())
                                },
                                valueRange = audioEffectsState.minBandLevel.toFloat()..audioEffectsState.maxBandLevel.toFloat(),
                                modifier = Modifier.fillMaxWidth(),
                                colors = SliderDefaults.colors(
                                    thumbColor = DarkRefTheme.AccentAmber,
                                    activeTrackColor = DarkRefTheme.AccentAmber,
                                    inactiveTrackColor = DarkRefTheme.TextPrimary.copy(alpha = 0.14f)
                                )
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DarkRefTheme.BackgroundDark.copy(alpha = 0.55f))
                        .border(1.dp, DarkRefTheme.DividerSubtle, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = DarkRefTheme.TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Увімкніть перемикач угорі, щоб обрати пресет або налаштувати частоти.",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = DarkRefTheme.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                onClick = onDismiss,
                interactionSource = closeInteraction,
                shape = RoundedCornerShape(14.dp),
                color = DarkRefTheme.PrimaryCtaBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .graphicsLayer {
                        scaleX = closeScale
                        scaleY = closeScale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Закрити",
                        color = DarkRefTheme.PrimaryCtaFg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
