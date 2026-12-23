package com.musicplayer.android.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.musicplayer.android.R
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun AuthDialog(
    viewModel: MainPlayerViewModel,
    currentUser: String?,
    authStatus: String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    val isAuthBusy = authStatus == "Вхід..." ||
        authStatus == "Реєстрація..." ||
        authStatus == "Реєстрація успішна! Входимо..."

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(24.dp))
                .background(DarkRefTheme.SurfaceCard)
                .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(24.dp))
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                            .border(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.28f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!currentUser.isNullOrBlank()) {
                            Text(
                                text = currentUser.take(1).uppercase(),
                                fontSize = 18.sp,
                                color = DarkRefTheme.AccentAmber,
                                fontWeight = FontWeight.ExtraBold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = DarkRefTheme.AccentAmber,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Column {
                        Text(
                            text = stringResource(R.string.account_title),
                            letterSpacing = (-0.4).sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            color = DarkRefTheme.TextPrimary
                        )
                        Text(
                            text = if (currentUser != null) "Активний профіль" else "Хмарна синхронізація",
                            fontSize = 11.5.sp,
                            color = DarkRefTheme.TextSecondary
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.SurfaceCardElevated)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.btn_close),
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (currentUser != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(DarkRefTheme.SurfaceCardElevated)
                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.account_logged_in_as),
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = currentUser,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkRefTheme.TextPrimary
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))



                OutlinedButton(
                    onClick = {
                        viewModel.logout()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, DarkRefTheme.AccentPink.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Text(
                        text = stringResource(R.string.account_logout_btn),
                        color = DarkRefTheme.AccentPink,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                OutlinedTextField(
                    value = emailInput,
                    onValueChange = { emailInput = it },
                    enabled = !isAuthBusy,
                    label = { Text(stringResource(R.string.account_email_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = DarkRefTheme.TextPrimary,
                        unfocusedTextColor = DarkRefTheme.TextPrimary,
                        focusedBorderColor = DarkRefTheme.AccentAmber,
                        unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                        focusedLabelColor = DarkRefTheme.AccentAmber,
                        unfocusedLabelColor = DarkRefTheme.TextSecondary
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    enabled = !isAuthBusy,
                    label = { Text(stringResource(R.string.account_password_hint)) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = DarkRefTheme.TextPrimary,
                        unfocusedTextColor = DarkRefTheme.TextPrimary,
                        focusedBorderColor = DarkRefTheme.AccentAmber,
                        unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                        focusedLabelColor = DarkRefTheme.AccentAmber,
                        unfocusedLabelColor = DarkRefTheme.TextSecondary
                    )
                )

                Spacer(modifier = Modifier.height(16.dp))

                val emptyMsg = stringResource(R.string.account_credentials_empty)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        enabled = !isAuthBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        onClick = {
                            if (emailInput.isNotBlank() && passwordInput.isNotBlank()) {
                                viewModel.login(emailInput.trim(), passwordInput)
                            } else {
                                Toast.makeText(context, emptyMsg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.PrimaryCtaBg)
                    ) {
                        Text(
                            text = stringResource(R.string.account_login_btn),
                            color = DarkRefTheme.PrimaryCtaFg,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        enabled = !isAuthBusy,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                        onClick = {
                            val trimmedEmail = emailInput.trim()
                            val uname = trimmedEmail.substringBefore("@").trim()
                            if (trimmedEmail.isNotBlank() && uname.isNotBlank() && passwordInput.isNotBlank()) {
                                viewModel.register(uname, trimmedEmail, passwordInput)
                            } else {
                                Toast.makeText(context, emptyMsg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.account_register_btn),
                            color = DarkRefTheme.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        emailInput = "ivan@example.com"
                        passwordInput = "Test12345"
                    }
                ) {
                    Text(
                        text = stringResource(R.string.account_demo_btn),
                        fontSize = 12.sp,
                        color = DarkRefTheme.AccentAmber
                    )
                }
            }

            if (!authStatus.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = authStatus,
                    fontSize = 12.sp,
                    color = DarkRefTheme.TextSecondary
                )
            }
        }
    }
}
