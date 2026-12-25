package com.musicplayer.android.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musicplayer.android.R
import com.musicplayer.android.core.overlay.OverlayPillService
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.rememberTactilePressScale
import com.musicplayer.android.ui.theme.DarkRefTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsDialog(
    viewModel: MainPlayerViewModel,
    isSleepTimerActive: Boolean,
    sleepTimerRemainingSeconds: Long,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var audioCacheSizeBytes by remember { mutableStateOf(0L) }
    var isClearingCache by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var serverCopied by remember { mutableStateOf(false) }
    var overlayEnabled by remember {
        mutableStateOf(
            OverlayPillService.isEnabled(context) && OverlayPillService.canDrawOverlays(context)
        )
    }

    LaunchedEffect(Unit) {
        visible = true
        audioCacheSizeBytes = withContext(Dispatchers.IO) { viewModel.getAudioCacheSizeBytes() }
    }

    LaunchedEffect(serverCopied) {
        if (serverCopied) {
            delay(1600L)
            serverCopied = false
        }
    }

    val (closeInteraction, closeScale) = rememberTactilePressScale(pressedScale = 0.92f)
    val (cleanInteraction, cleanScale) = rememberTactilePressScale(pressedScale = 0.95f)
    val (copyInteraction, copyScale) = rememberTactilePressScale(pressedScale = 0.92f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.95f,
                animationSpec = tween(220, easing = FastOutSlowInEasing)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(DarkRefTheme.SurfaceCardElevated)
                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                // Header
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
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                .border(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.30f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Column {
                            Text(
                                text = stringResource(R.string.settings_title),
                                letterSpacing = (-0.4).sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 19.sp,
                                color = DarkRefTheme.TextPrimary
                            )
                            Text(
                                text = "Відтворення та сховище",
                                fontSize = 12.sp,
                                color = DarkRefTheme.TextSecondary
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = closeScale
                                scaleY = closeScale
                            }
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCard)
                            .border(1.dp, DarkRefTheme.HairlineBorder, CircleShape)
                            .clickable(
                                interactionSource = closeInteraction,
                                indication = LocalIndication.current,
                                onClick = onDismiss
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.btn_close),
                            tint = DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Floating Overlay Pill Card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(DarkRefTheme.SurfaceCard)
                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Острівець",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkRefTheme.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "Міні-плеєр поверх інших додатків, коли цей закрито",
                            fontSize = 12.sp,
                            color = DarkRefTheme.TextSecondary
                        )
                    }
                    Switch(
                        checked = overlayEnabled,
                        onCheckedChange = { wanted ->
                            if (wanted) {
                                if (OverlayPillService.canDrawOverlays(context)) {
                                    OverlayPillService.setEnabled(context, true)
                                    OverlayPillService.startIfEnabled(context)
                                    overlayEnabled = true
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Дозволь «Показувати поверх інших додатків» і повернись сюди",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    context.startActivity(OverlayPillService.permissionIntent(context))
                                }
                            } else {
                                OverlayPillService.setEnabled(context, false)
                                OverlayPillService.stop(context)
                                overlayEnabled = false
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Sleep Timer Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(DarkRefTheme.SurfaceCard)
                        .border(
                            width = 1.dp,
                            color = if (isSleepTimerActive) {
                                DarkRefTheme.AccentAmber.copy(alpha = 0.42f)
                            } else {
                                DarkRefTheme.HairlineBorder
                            },
                            shape = RoundedCornerShape(18.dp)
                        )
                        .animateContentSize(animationSpec = tween(220, easing = FastOutSlowInEasing))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.sleep_timer_title),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = DarkRefTheme.TextPrimary
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isSleepTimerActive) {
                                    val pulse = rememberInfiniteTransition(label = "SleepPulse")
                                    val iconAlpha by pulse.animateFloat(
                                        initialValue = 0.55f,
                                        targetValue = 1f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(900, easing = FastOutSlowInEasing),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "SleepIconAlpha"
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.Bedtime,
                                        contentDescription = null,
                                        tint = DarkRefTheme.AccentAmber.copy(alpha = iconAlpha),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    val mins = sleepTimerRemainingSeconds / 60
                                    val secs = sleepTimerRemainingSeconds % 60
                                    Text(
                                        text = "Залишилось %02d:%02d".format(mins, secs),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DarkRefTheme.AccentAmber,
                                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.sleep_timer_choose),
                                        fontSize = 12.sp,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = isSleepTimerActive,
                            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.9f),
                            exit = fadeOut(tween(150))
                        ) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.cancelSleepTimer()
                                    Toast.makeText(context, "Таймер сну вимкнено", Toast.LENGTH_SHORT).show()
                                },
                                border = BorderStroke(1.dp, DarkRefTheme.AccentPink.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text(
                                    text = "Вимкнути",
                                    fontSize = 11.5.sp,
                                    color = DarkRefTheme.AccentPink,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(15, 30, 45, 60).forEach { mins ->
                            val isSelected = isSleepTimerActive &&
                                sleepTimerRemainingSeconds <= mins * 60L &&
                                sleepTimerRemainingSeconds > (mins - 15) * 60L

                            val bgColor by animateColorAsState(
                                targetValue = if (isSelected) {
                                    DarkRefTheme.AccentAmber.copy(alpha = 0.18f)
                                } else {
                                    DarkRefTheme.SurfaceCardElevated
                                },
                                animationSpec = tween(200),
                                label = "TimerBg"
                            )
                            val borderColor by animateColorAsState(
                                targetValue = if (isSelected) {
                                    DarkRefTheme.AccentAmber
                                } else {
                                    DarkRefTheme.HairlineBorder
                                },
                                animationSpec = tween(200),
                                label = "TimerBorder"
                            )
                            val textColor by animateColorAsState(
                                targetValue = if (isSelected) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                animationSpec = tween(200),
                                label = "TimerText"
                            )

                            val (chipInteraction, chipScale) = rememberTactilePressScale(pressedScale = 0.94f)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .graphicsLayer {
                                        scaleX = chipScale
                                        scaleY = chipScale
                                    }
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(bgColor)
                                    .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                    .clickable(
                                        interactionSource = chipInteraction,
                                        indication = LocalIndication.current
                                    ) {
                                        viewModel.startSleepTimer(mins)
                                        Toast.makeText(context, "Таймер сну: $mins хв", Toast.LENGTH_SHORT).show()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$mins хв",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = textColor,
                                    maxLines = 1,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Audio Cache Card
                val formattedCacheSize = remember(audioCacheSizeBytes) { formatCacheBytes(audioCacheSizeBytes) }
                val hasCache = audioCacheSizeBytes > 0L

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(DarkRefTheme.SurfaceCard)
                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(18.dp))
                        .animateContentSize()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_cache_label),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkRefTheme.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = "$formattedCacheSize — ${stringResource(R.string.settings_cache_desc)}",
                            fontSize = 12.sp,
                            color = if (hasCache) DarkRefTheme.TextSecondary else DarkRefTheme.TextMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isClearingCache = true
                                audioCacheSizeBytes = withContext(Dispatchers.IO) {
                                    viewModel.clearAudioCache()
                                    viewModel.getAudioCacheSizeBytes()
                                }
                                isClearingCache = false
                                Toast.makeText(context, "Кеш очищено", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = hasCache && !isClearingCache,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (hasCache) DarkRefTheme.AccentAmber.copy(alpha = 0.45f) else DarkRefTheme.HairlineBorder
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = DarkRefTheme.TextPrimary,
                            disabledContentColor = DarkRefTheme.TextMuted
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .graphicsLayer {
                                scaleX = if (hasCache) cleanScale else 1f
                                scaleY = if (hasCache) cleanScale else 1f
                            },
                        interactionSource = cleanInteraction
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.settings_clean_btn),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Compact Server Row with 1-click copy
                val cleanServerHost = remember(viewModel) {
                    viewModel.getBaseUrl().removePrefix("http://").removePrefix("https://").trimEnd('/')
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(DarkRefTheme.SurfaceCard)
                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = DarkRefTheme.AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Сервер синхронізації",
                                fontSize = 11.5.sp,
                                color = DarkRefTheme.TextSecondary
                            )
                            Text(
                                text = cleanServerHost,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = copyScale
                                scaleY = copyScale
                            }
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (serverCopied) DarkRefTheme.AccentCyan.copy(alpha = 0.16f)
                                else DarkRefTheme.SurfaceCardElevated
                            )
                            .border(
                                1.dp,
                                if (serverCopied) DarkRefTheme.AccentCyan.copy(alpha = 0.45f)
                                else DarkRefTheme.HairlineBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable(
                                interactionSource = copyInteraction,
                                indication = LocalIndication.current
                            ) {
                                clipboard.setText(AnnotatedString(viewModel.getBaseUrl()))
                                serverCopied = true
                                Toast.makeText(context, "Адресу сервера скопійовано", Toast.LENGTH_SHORT).show()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedContent(
                            targetState = serverCopied,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                            label = "CopyCheck"
                        ) { copied ->
                            Icon(
                                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = "Копіювати адресу",
                                tint = if (copied) DarkRefTheme.AccentCyan else DarkRefTheme.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatCacheBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.toInt().coerceAtLeast(1)} КБ"
    val mb = kb / 1024.0
    return if (mb >= 100.0) "${mb.toInt()} МБ" else String.format("%.1f МБ", mb)
}
