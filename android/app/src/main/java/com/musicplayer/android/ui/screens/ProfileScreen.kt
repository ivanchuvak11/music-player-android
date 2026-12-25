package com.musicplayer.android.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.AudioCacheManager
import com.musicplayer.android.core.audio.AudioEffectsState
import com.musicplayer.android.core.network.AppUpdateManager
import com.musicplayer.android.core.overlay.OverlayPillService
import com.musicplayer.android.ui.theme.AppAppearanceStore
import com.musicplayer.android.ui.theme.AppearanceSettings
import com.musicplayer.android.ui.theme.DarkRefTheme
import com.musicplayer.android.ui.theme.toHexString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfileScreen(
    currentUser: String?,
    isOnline: Boolean,
    serverHostLabel: String,
    favoritesCount: Int,
    playlistsCount: Int,
    downloadedCount: Int,
    localTracksCount: Int,
    audioEffectsState: AudioEffectsState,
    isSleepTimerActive: Boolean,
    sleepTimerRemainingSeconds: Long,
    contentPadding: PaddingValues,
    onOpenAccount: () -> Unit,
    onLogout: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onStartSleepTimer: (Int) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onGetAudioCacheSizeBytes: () -> Long,
    onClearAudioCache: () -> Long,
    onOpenFavorites: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenOnDeviceLibrary: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var cacheSizeBytes by remember { mutableStateOf(0L) }
    var offlineTracksSizeBytes by remember { mutableStateOf(0L) }
    var cacheLimitMb by remember { mutableIntStateOf(AudioCacheManager.getMaxCacheLimitMb(context)) }
    var isSleepExpanded by remember { mutableStateOf(false) }
    var selectedSleepPresetMinutes by remember { mutableStateOf<Int?>(null) }
    var showVersionChangelogDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isSleepTimerActive) {
        if (!isSleepTimerActive) {
            selectedSleepPresetMinutes = null
        }
    }
    var showColorPickerDialog by remember { mutableStateOf(false) }
    var colorEditTarget by remember { mutableStateOf(ColorEditTarget.BACKGROUND) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    val appearance = AppAppearanceStore.settings
    val appVersionName = remember { AppUpdateManager.getCurrentVersionName(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var overlayEnabled by remember {
        mutableStateOf(OverlayPillService.isEnabled(context) && OverlayPillService.canDrawOverlays(context))
    }
    var pendingOverlayEnable by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val hasPermission = OverlayPillService.canDrawOverlays(context)
                if (pendingOverlayEnable && hasPermission) {
                    OverlayPillService.setEnabled(context, true)
                    OverlayPillService.startIfEnabled(context)
                    overlayEnabled = true
                    pendingOverlayEnable = false
                    Toast.makeText(
                        context,
                        "Острівець увімкнено! Згорни застосунок, щоб побачити",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    overlayEnabled = OverlayPillService.isEnabled(context) && hasPermission
                    if (!hasPermission) {
                        pendingOverlayEnable = false
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val toggleOverlay: (Boolean) -> Unit = { wanted ->
        if (wanted) {
            if (OverlayPillService.canDrawOverlays(context)) {
                OverlayPillService.setEnabled(context, true)
                OverlayPillService.startIfEnabled(context)
                overlayEnabled = true
                Toast.makeText(
                    context,
                    "Острівець увімкнено! Згорни застосунок, щоб побачити",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                pendingOverlayEnable = true
                Toast.makeText(
                    context,
                    "Дозволь «Показувати поверх інших додатків» і повернись",
                    Toast.LENGTH_LONG
                ).show()
                context.startActivity(OverlayPillService.permissionIntent(context))
            }
        } else {
            pendingOverlayEnable = false
            OverlayPillService.setEnabled(context, false)
            OverlayPillService.stop(context)
            overlayEnabled = false
        }
    }

    LaunchedEffect(Unit) {
        cacheSizeBytes = withContext(Dispatchers.IO) { onGetAudioCacheSizeBytes() }
        offlineTracksSizeBytes = withContext(Dispatchers.IO) { AudioCacheManager.getOfflineTracksSizeBytes(context) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = contentPadding
    ) {
        // 1. MINIMAL ACCOUNT BAR
        item(key = "profile_account_row") {
            Surface(
                onClick = onOpenAccount,
                shape = RoundedCornerShape(18.dp),
                color = DarkRefTheme.SurfaceCard,
                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (currentUser != null) DarkRefTheme.AccentAmber.copy(alpha = 0.16f)
                                else DarkRefTheme.SurfaceCardElevated
                            )
                            .border(
                                1.dp,
                                if (currentUser != null) DarkRefTheme.AccentAmber.copy(alpha = 0.4f)
                                else DarkRefTheme.HairlineBorder,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!currentUser.isNullOrBlank()) {
                            Text(
                                text = currentUser.take(1).uppercase(),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = DarkRefTheme.AccentAmber
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = DarkRefTheme.TextSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentUser ?: "Гість",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.3).sp,
                            color = DarkRefTheme.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (currentUser != null) "Акаунт активний" else "Натисніть, щоб увійти",
                            fontSize = 12.sp,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    if (currentUser != null) {
                        IconButton(
                            onClick = { showLogoutConfirm = true },
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(DarkRefTheme.SurfaceCardElevated)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = stringResource(R.string.account_logout_btn),
                                tint = DarkRefTheme.AccentPink,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(DarkRefTheme.PrimaryCtaBg)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Увійти",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = DarkRefTheme.PrimaryCtaFg
                            )
                        }
                    }
                }
            }
        }

        // 2. COMPACT 4-COLUMN LIBRARY STRIP
        item(key = "profile_library_strip") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = DarkRefTheme.SurfaceCard,
                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StripStatCell(
                        value = favoritesCount,
                        label = "Улюблені",
                        accent = DarkRefTheme.AccentPink,
                        onClick = onOpenFavorites,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalStripDivider()
                    StripStatCell(
                        value = playlistsCount,
                        label = "Плейлісти",
                        accent = DarkRefTheme.AccentAmber,
                        onClick = onOpenPlaylists,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalStripDivider()
                    StripStatCell(
                        value = downloadedCount,
                        label = "Офлайн",
                        accent = DarkRefTheme.AccentCyan,
                        onClick = onOpenOnDeviceLibrary,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalStripDivider()
                    StripStatCell(
                        value = localTracksCount,
                        label = "Файли",
                        accent = DarkRefTheme.TextPrimary,
                        onClick = onOpenOnDeviceLibrary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 2.5. FULL COLOR APPEARANCE CARD (Background + Accent presets & dedicated HSV dialog)
        item(key = "profile_appearance_card") {
            val activeArgb = if (colorEditTarget == ColorEditTarget.BACKGROUND) {
                appearance.backgroundArgb
            } else {
                appearance.accentArgb
            }
            val swatches = if (colorEditTarget == ColorEditTarget.BACKGROUND) {
                AppearanceSettings.backgroundPresets
            } else {
                AppearanceSettings.accentPresets
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = DarkRefTheme.SurfaceCard,
                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                ) {
                    // Header row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(DarkRefTheme.AccentAmber.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Palette,
                                    contentDescription = null,
                                    tint = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Кольори теми",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DarkRefTheme.TextPrimary
                                )
                                Text(
                                    text = "Фон ${appearance.backgroundColor.toHexString()} • Акцент ${appearance.accentColor.toHexString()}",
                                    fontSize = 11.5.sp,
                                    color = DarkRefTheme.TextSecondary,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }

                        if (!appearance.isDefault) {
                            TextButton(
                                onClick = { AppAppearanceStore.reset(context) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(
                                    text = "Скинути",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DarkRefTheme.AccentAmber
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Target segmented switcher: Фон | Акцент
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ColorEditTarget.entries.forEach { target ->
                            val selected = colorEditTarget == target
                            val dotColor = if (target == ColorEditTarget.BACKGROUND) {
                                appearance.backgroundColor
                            } else {
                                appearance.accentColor
                            }
                            Surface(
                                onClick = { colorEditTarget = target },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCardElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) DarkRefTheme.AccentAmber.copy(alpha = 0.6f) else DarkRefTheme.HairlineBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                            .border(1.dp, DarkRefTheme.HairlineBorder, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(7.dp))
                                    Text(
                                        text = target.label,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) DarkRefTheme.TextPrimary else DarkRefTheme.TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Quick curated swatches (includes Beige for Background)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        swatches.forEach { swatch ->
                            val selected = activeArgb == swatch.argb
                            val swatchColor = Color(swatch.argb)
                            val checkTint = if (swatchColor.luminance() > 0.45f) Color(0xFF161412) else Color(0xFFFAF7F2)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) DarkRefTheme.TextPrimary else DarkRefTheme.HairlineBorder,
                                            shape = CircleShape
                                        )
                                        .padding(3.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                        .clickable {
                                            AppAppearanceStore.applyDynamicPalette(null)
                                            AppAppearanceStore.update(context) { curr ->
                                                if (colorEditTarget == ColorEditTarget.BACKGROUND) {
                                                    curr.copy(backgroundArgb = swatch.argb, dynamicArtworkAccent = false)
                                                } else {
                                                    curr.copy(accentArgb = swatch.argb, dynamicArtworkAccent = false)
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = swatch.label,
                                            tint = checkTint,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = swatch.label,
                                    fontSize = 9.5.sp,
                                    color = if (selected) DarkRefTheme.TextPrimary else DarkRefTheme.TextSecondary,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(0.75.dp)
                            .background(DarkRefTheme.DividerSubtle)
                    )

                    // Dynamic color from current track artwork toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                AppAppearanceStore.update(context) {
                                    it.copy(dynamicArtworkAccent = !it.dynamicArtworkAccent)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Колір з обкладинки",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.TextPrimary
                            )
                            Text(
                                text = "Акцент підлаштовується під трек",
                                fontSize = 11.sp,
                                color = DarkRefTheme.TextSecondary
                            )
                        }
                        Switch(
                            checked = appearance.dynamicArtworkAccent,
                            onCheckedChange = { enabled ->
                                AppAppearanceStore.update(context) { it.copy(dynamicArtworkAccent = enabled) }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = DarkRefTheme.PrimaryCtaFg,
                                checkedTrackColor = DarkRefTheme.AccentAmber,
                                uncheckedThumbColor = DarkRefTheme.TextSecondary,
                                uncheckedTrackColor = DarkRefTheme.SurfaceCardElevated,
                                uncheckedBorderColor = DarkRefTheme.HairlineBorder
                            )
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(0.75.dp)
                            .background(DarkRefTheme.DividerSubtle)
                    )

                    // Opens dedicated modal HSV color picker dialog (zero LazyColumn scroll conflict)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showColorPickerDialog = true }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Colorize,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = "Свій колір (палітра)",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DarkRefTheme.TextPrimary
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = DarkRefTheme.TextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // 3. SINGLE CLEAN TOOLS CARD (minimal, zero clutter, zero autoplay toggle)
        item(key = "profile_tools_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = DarkRefTheme.SurfaceCard,
                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Floating Overlay Pill (Dynamic Island)
                    MinimalMenuRow(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        iconTint = if (overlayEnabled) DarkRefTheme.AccentMint else DarkRefTheme.TextSecondary,
                        title = "Острівець",
                        subtitle = if (overlayEnabled) {
                            "Увімкнено • видно коли додаток згорнуто"
                        } else {
                            "Міні-плеєр поверх інших додатків"
                        },
                        subtitleColor = if (overlayEnabled) DarkRefTheme.AccentMint else DarkRefTheme.TextSecondary,
                        trailing = {
                            Switch(
                                checked = overlayEnabled,
                                onCheckedChange = toggleOverlay
                            )
                        },
                        onClick = { toggleOverlay(!overlayEnabled) }
                    )

                    MinimalRowDivider()

                    // Equalizer
                    val eqStatus = if (audioEffectsState.isEnabled) {
                        "Увімкнено • ${audioEffectsState.currentPreset}"
                    } else {
                        "Вимкнено"
                    }
                    MinimalMenuRow(
                        icon = Icons.Rounded.Equalizer,
                        iconTint = if (audioEffectsState.isEnabled) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        title = "Еквалайзер",
                        subtitle = eqStatus,
                        trailing = {
                            if (audioEffectsState.isEnabled) {
                                StatusPill(text = "ON", color = DarkRefTheme.AccentAmber)
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = DarkRefTheme.TextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        onClick = onOpenEqualizer
                    )

                    MinimalRowDivider()

                    // Sleep Timer (expandable inline)
                    val timerExpanded = isSleepExpanded || isSleepTimerActive
                    MinimalMenuRow(
                        icon = Icons.Rounded.Bedtime,
                        iconTint = if (isSleepTimerActive) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        title = stringResource(R.string.sleep_timer_title),
                        subtitle = if (isSleepTimerActive) {
                            val mins = sleepTimerRemainingSeconds / 60
                            val secs = sleepTimerRemainingSeconds % 60
                            "%02d:%02d".format(mins, secs)
                        } else {
                            "Вимкнено"
                        },
                        subtitleColor = if (isSleepTimerActive) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        trailing = {
                            if (isSleepTimerActive) {
                                TextButton(
                                    onClick = {
                                        onCancelSleepTimer()
                                        selectedSleepPresetMinutes = null
                                        isSleepExpanded = false
                                        Toast.makeText(context, "Таймер сну вимкнено", Toast.LENGTH_SHORT).show()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text(
                                        text = "Стоп",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.AccentPink
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (timerExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = DarkRefTheme.TextMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        onClick = { isSleepExpanded = !isSleepExpanded }
                    )

                    AnimatedVisibility(
                        visible = timerExpanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(15, 30, 45, 60).forEach { mins ->
                                val isPresetSelected = isSleepTimerActive && (
                                    if (selectedSleepPresetMinutes != null) {
                                        selectedSleepPresetMinutes == mins
                                    } else {
                                        sleepTimerRemainingSeconds <= mins * 60L &&
                                            sleepTimerRemainingSeconds > (mins - 15) * 60L
                                    }
                                )
                                Surface(
                                    onClick = {
                                        selectedSleepPresetMinutes = mins
                                        onStartSleepTimer(mins)
                                        Toast.makeText(context, "Таймер сну на $mins хв", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isPresetSelected) DarkRefTheme.AccentAmber.copy(alpha = 0.2f) else DarkRefTheme.SurfaceCardElevated,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isPresetSelected) DarkRefTheme.AccentAmber.copy(alpha = 0.55f) else DarkRefTheme.HairlineBorder
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "$mins хв",
                                            fontSize = 12.sp,
                                            fontWeight = if (isPresetSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isPresetSelected) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    MinimalRowDivider()

                    // Audio Cache + Limit selector (50 / 128 / 256 MB) + Offline size info
                    MinimalMenuRow(
                        icon = Icons.Rounded.Storage,
                        iconTint = DarkRefTheme.TextSecondary,
                        title = "Стрімінг-кеш",
                        subtitle = "${formatCacheSize(cacheSizeBytes)} • ліміт $cacheLimitMb МБ",
                        trailing = {
                            OutlinedButton(
                                enabled = cacheSizeBytes > 0L,
                                onClick = {
                                    scope.launch {
                                        cacheSizeBytes = withContext(Dispatchers.IO) { onClearAudioCache() }
                                        Toast.makeText(context, "Стрімінг-кеш очищено (скачані треки збережено)", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (cacheSizeBytes > 0L) DarkRefTheme.HairlineBorder else DarkRefTheme.DividerSubtle
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_clean_btn),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (cacheSizeBytes > 0L) DarkRefTheme.TextPrimary else DarkRefTheme.TextMuted
                                )
                            }
                        },
                        onClick = {
                            scope.launch {
                                cacheSizeBytes = withContext(Dispatchers.IO) { onGetAudioCacheSizeBytes() }
                                offlineTracksSizeBytes = withContext(Dispatchers.IO) { AudioCacheManager.getOfflineTracksSizeBytes(context) }
                            }
                        }
                    )

                    // Cache limit chips + offline downloaded tracks size
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AudioCacheManager.CACHE_LIMIT_OPTIONS_MB.forEach { limitMb ->
                            val selected = cacheLimitMb == limitMb
                            Surface(
                                onClick = {
                                    cacheLimitMb = limitMb
                                    AudioCacheManager.setMaxCacheLimitMb(context, limitMb)
                                    Toast.makeText(context, "Ліміт кешу: $limitMb МБ", Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) DarkRefTheme.AccentAmber.copy(alpha = 0.2f) else DarkRefTheme.SurfaceCardElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) DarkRefTheme.AccentAmber.copy(alpha = 0.55f) else DarkRefTheme.HairlineBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "$limitMb МБ",
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary
                                    )
                                }
                            }
                        }
                    }

                    if (offlineTracksSizeBytes > 0L) {
                        Text(
                            text = "Скачані офлайн-треки: ${formatCacheSize(offlineTracksSizeBytes)} (не очищуються)",
                            fontSize = 11.sp,
                            color = DarkRefTheme.TextMuted,
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
                        )
                    }
                }
            }
        }

        // 4. DISCREET SERVER + VERSION FOOTER (tap to view What's New & check for updates)
        item(key = "profile_server_footer") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showVersionChangelogDialog = true }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isOnline) DarkRefTheme.AccentCyan else DarkRefTheme.AccentPink)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "$serverHostLabel • v$appVersionName",
                    fontSize = 11.5.sp,
                    color = DarkRefTheme.TextMuted,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                )
            }
        }
    }

    if (showColorPickerDialog) {
        val initialArgb = remember(showColorPickerDialog, colorEditTarget) {
            if (colorEditTarget == ColorEditTarget.BACKGROUND) {
                appearance.backgroundArgb
            } else {
                appearance.accentArgb
            }
        }
        val initialDynamic = remember(showColorPickerDialog) { appearance.dynamicArtworkAccent }
        HsvColorPickerDialog(
            target = colorEditTarget,
            initialArgb = initialArgb,
            onLiveChange = { liveArgb ->
                AppAppearanceStore.updateLive { curr ->
                    if (colorEditTarget == ColorEditTarget.BACKGROUND) {
                        curr.copy(backgroundArgb = liveArgb, dynamicArtworkAccent = false)
                    } else {
                        curr.copy(accentArgb = liveArgb, dynamicArtworkAccent = false)
                    }
                }
            },
            onCancel = {
                AppAppearanceStore.update(context) { curr ->
                    if (colorEditTarget == ColorEditTarget.BACKGROUND) {
                        curr.copy(backgroundArgb = initialArgb, dynamicArtworkAccent = initialDynamic)
                    } else {
                        curr.copy(accentArgb = initialArgb, dynamicArtworkAccent = initialDynamic)
                    }
                }
                showColorPickerDialog = false
            },
            onDone = {
                AppAppearanceStore.applyDynamicPalette(null)
                AppAppearanceStore.persistCurrent(context)
                showColorPickerDialog = false
            }
        )
    }

    if (showVersionChangelogDialog) {
        AlertDialog(
            onDismissRequest = { showVersionChangelogDialog = false },
            containerColor = DarkRefTheme.SurfaceCard,
            shape = RoundedCornerShape(22.dp),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Що нового у v$appVersionName",
                        color = DarkRefTheme.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { showVersionChangelogDialog = false },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Закрити",
                            tint = DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppUpdateManager.CURRENT_CHANGELOG_ITEMS.forEach { item ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "•",
                                color = DarkRefTheme.AccentAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = item,
                                color = DarkRefTheme.TextSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            containerColor = DarkRefTheme.SurfaceCard,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "Вийти з акаунта?",
                    color = DarkRefTheme.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp
                )
            },
            text = {
                Text(
                    text = "Локальні треки та завантажена музика залишаться на пристрої.",
                    color = DarkRefTheme.TextSecondary,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutConfirm = false
                        onLogout()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.AccentPink)
                ) {
                    Text(
                        text = stringResource(R.string.account_logout_btn),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text(
                        text = stringResource(R.string.btn_close),
                        color = DarkRefTheme.TextSecondary
                    )
                }
            }
        )
    }
}

@Composable
private fun MinimalRowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 58.dp, end = 14.dp)
            .height(0.75.dp)
            .background(DarkRefTheme.DividerSubtle)
    )
}

@Composable
private fun VerticalStripDivider() {
    Box(
        modifier = Modifier
            .width(0.75.dp)
            .height(26.dp)
            .background(DarkRefTheme.HairlineBorder)
    )
}

@Composable
private fun StripStatCell(
    value: Int,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clickable { onClick() }
            .padding(vertical = 2.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value.toString(),
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            color = accent,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = DarkRefTheme.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MinimalMenuRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    subtitleColor: Color = DarkRefTheme.TextSecondary,
    trailing: @Composable RowScope.() -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(DarkRefTheme.SurfaceCardElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = DarkRefTheme.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.18f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

private enum class ColorEditTarget(val label: String) {
    BACKGROUND("Фон"),
    ACCENT("Акцент")
}

@Composable
private fun HsvColorPickerDialog(
    target: ColorEditTarget,
    initialArgb: Int,
    onLiveChange: (Int) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit
) {
    val initHsv = remember(initialArgb) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialArgb, it) }
    }
    var hue by remember { mutableFloatStateOf(initHsv[0]) }
    var sat by remember { mutableFloatStateOf(initHsv[1]) }
    var value by remember { mutableFloatStateOf(initHsv[2].coerceIn(0.04f, 0.98f)) }

    val previewArgb = remember(hue, sat, value) {
        android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
    }
    LaunchedEffect(previewArgb) {
        onLiveChange(previewArgb)
    }
    val previewColor = Color(previewArgb)
    val hueColor = remember(hue) {
        Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    }
    val rainbowColors = remember {
        listOf(
            Color(0xFFFF0000),
            Color(0xFFFFFF00),
            Color(0xFF00FF00),
            Color(0xFF00FFFF),
            Color(0xFF0000FF),
            Color(0xFFFF00FF),
            Color(0xFFFF0000)
        )
    }

    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = DarkRefTheme.SurfaceCardElevated,
            border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .wrapContentHeight()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Dialog title + live preview swatch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Колір: ${target.label}",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = DarkRefTheme.TextPrimary
                        )
                        Text(
                            text = "${previewColor.toHexString()} • " +
                                if (previewColor.luminance() > 0.42f) "Світлий тон" else "Темний тон",
                            fontSize = 12.sp,
                            color = DarkRefTheme.TextSecondary,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(previewColor)
                            .border(1.5.dp, DarkRefTheme.HairlineBorder, CircleShape)
                    )
                }

                // 2D Saturation x Value square — single stable pointerInput(Unit) prevents drag drops
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                fun updateFromPos(pos: Offset) {
                                    if (size.width <= 0 || size.height <= 0) return
                                    sat = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    value = (1f - pos.y / size.height.toFloat()).coerceIn(0.04f, 0.98f)
                                }
                                down.consume()
                                updateFromPos(down.position)
                                drag(down.id) { change ->
                                    change.consume()
                                    updateFromPos(change.position)
                                }
                            }
                        }
                ) {
                    if (size.width <= 2f || size.height <= 2f) return@Canvas
                    drawRect(brush = Brush.horizontalGradient(listOf(Color.White, hueColor)))
                    drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))

                    val pad = 10.dp.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
                    val cx = (sat * size.width).coerceIn(pad, (size.width - pad).coerceAtLeast(pad))
                    val cy = ((1f - value) * size.height).coerceIn(pad, (size.height - pad).coerceAtLeast(pad))
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.55f),
                        radius = 12.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 3.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 10.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = previewColor,
                        radius = 7.5.dp.toPx(),
                        center = Offset(cx, cy)
                    )
                }

                // Hue slider bar — stable pointerInput(Unit)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(15.dp))
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                fun updateHue(pos: Offset) {
                                    if (size.width <= 0) return
                                    hue = ((pos.x / size.width.toFloat()) * 360f).coerceIn(0f, 360f)
                                }
                                down.consume()
                                updateHue(down.position)
                                drag(down.id) { change ->
                                    change.consume()
                                    updateHue(change.position)
                                }
                            }
                        }
                ) {
                    if (size.width <= 2f || size.height <= 2f) return@Canvas
                    drawRoundRect(
                        brush = Brush.horizontalGradient(rainbowColors),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                    )
                    val pad = (size.height / 2f).coerceAtMost(size.width / 2f)
                    val hx = ((hue / 360f) * size.width).coerceIn(pad, (size.width - pad).coerceAtLeast(pad))
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.5f),
                        radius = 12.dp.toPx(),
                        center = Offset(hx, size.height / 2f),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 10.dp.toPx(),
                        center = Offset(hx, size.height / 2f),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    drawCircle(
                        color = hueColor,
                        radius = 7.5.dp.toPx(),
                        center = Offset(hx, size.height / 2f)
                    )
                }

                // Action buttons (color applies live as you drag; Cancel reverts, Done persists)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text(
                            text = "Скасувати",
                            fontWeight = FontWeight.SemiBold,
                            color = DarkRefTheme.TextPrimary
                        )
                    }
                    Button(
                        onClick = onDone,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DarkRefTheme.PrimaryCtaBg,
                            contentColor = DarkRefTheme.PrimaryCtaFg
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text(
                            text = "Готово",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

private fun formatCacheSize(bytes: Long): String {
    if (bytes <= 0L) return "Порожньо"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${kb.toInt().coerceAtLeast(1)} КБ"
    val mb = kb / 1024.0
    return if (mb < 10.0) "%.1f МБ".format(mb) else "${mb.toInt()} МБ"
}
