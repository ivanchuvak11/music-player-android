package com.musicplayer.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.R
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun AppTopBar(
    currentUser: String?,
    isOnline: Boolean,
    onAccountClick: () -> Unit,
    tabTitle: String = "Для тебе",
    subtitle: String? = null,
    showSubtitle: Boolean = true,
    isSearchExpanded: Boolean = false,
    onSearchToggleClick: (() -> Unit)? = null,
    onEqualizerClick: (() -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // TOP-LEFT: Editorial Serif Page Title + Clean Subtitle
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable { onAccountClick() }
                .padding(vertical = 2.dp, horizontal = 2.dp)
        ) {
            Text(
                text = tabTitle,
                fontSize = 26.sp,
                letterSpacing = (-0.7).sp,
                fontWeight = FontWeight.ExtraBold,
                color = DarkRefTheme.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showSubtitle) {
                Spacer(modifier = Modifier.height(2.dp))
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = currentUser ?: stringResource(R.string.account_guest),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(DarkRefTheme.SurfaceCard)
                                .border(0.75.dp, DarkRefTheme.HairlineBorder, CircleShape)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) DarkRefTheme.AccentAmber else DarkRefTheme.AccentPink)
                            )
                            Text(
                                text = if (isOnline) "Онлайн" else "Офлайн",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isOnline) DarkRefTheme.TextSecondary else DarkRefTheme.AccentPink
                            )
                        }
                    }
                }
            }
        }

        // TOP-RIGHT: Search Toggle Pill + Profile Avatar Monogram
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onSearchToggleClick != null) {
                val searchBg by animateColorAsState(
                    targetValue = if (isSearchExpanded) DarkRefTheme.PrimaryCtaBg else DarkRefTheme.SurfaceCardElevated,
                    animationSpec = tween(durationMillis = 180),
                    label = "SearchToggleBg"
                )
                val (searchInteraction, searchScale) = rememberTactilePressScale(pressedScale = 0.91f)
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = searchScale
                            scaleY = searchScale
                        }
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(searchBg)
                        .border(0.75.dp, DarkRefTheme.HairlineBorder, CircleShape)
                        .clickable(
                            interactionSource = searchInteraction,
                            indication = LocalIndication.current
                        ) { onSearchToggleClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSearchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Пошук",
                        tint = if (isSearchExpanded) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (onEqualizerClick != null) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCardElevated)
                        .clickable { onEqualizerClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Equalizer",
                        tint = DarkRefTheme.TextPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            if (onSettingsClick != null) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCardElevated)
                        .clickable { onSettingsClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = DarkRefTheme.TextPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            // Profile Monogram Button
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(DarkRefTheme.SurfaceCard)
                    .border(0.75.dp, DarkRefTheme.HairlineBorder, CircleShape)
                    .clickable { onAccountClick() },
                contentAlignment = Alignment.Center
            ) {
                val initial = currentUser?.trim()?.firstOrNull()?.uppercaseChar()
                if (initial != null) {
                    Text(
                        text = initial.toString(),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkRefTheme.AccentAmber
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PersonOutline,
                        contentDescription = "Профіль",
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
