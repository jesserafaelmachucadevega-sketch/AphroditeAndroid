package com.aphrodite.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aphrodite.designsystem.components.AphroditeButton
import com.aphrodite.designsystem.components.AphroditeButtonSize
import com.aphrodite.designsystem.components.AphroditeButtonStyle
import com.aphrodite.designsystem.components.AphroditeCard
import com.aphrodite.designsystem.components.AphroditeDivider
import com.aphrodite.designsystem.components.AphroditeIconButton
import com.aphrodite.designsystem.components.AphroditeKeyValueRow
import com.aphrodite.designsystem.components.AphroditePasswordField
import com.aphrodite.designsystem.components.AphroditeSectionHeader
import com.aphrodite.designsystem.components.AphroditeSwitchRow
import com.aphrodite.designsystem.components.AphroditeTextField
import com.aphrodite.designsystem.icons.AphroditeIcons
import com.aphrodite.designsystem.theme.AphroditeSpacing
import com.aphrodite.designsystem.theme.aphroditeColors

/** State rendered by the Security settings panel. */
data class SecurityState(
    val username: String = "",
    val displayName: String = "",
    val roleLabel: String = "",
    val totpEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val biometricAvailable: Boolean = false,
    val enrolmentSecret: String? = null,
    val enrolmentUri: String? = null,
    val enrolmentConfirmCode: String = "",
    val visibleBackupCodes: List<String> = emptyList(),
    val disableTotpPassword: String = "",
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmNewPassword: String = "",
    val error: String? = null,
    val notice: String? = null,
)

/** Actions wired from the Security panel to [com.aphrodite.feature.auth.AuthViewModel]. */
data class SecurityHandlers(
    val onSetBiometric: (Boolean) -> Unit,
    val onStartTotpEnrolment: () -> Unit,
    val onEnrolmentCodeChange: (String) -> Unit,
    val onConfirmTotp: () -> Unit,
    val onCancelTotp: () -> Unit,
    val onRegenerateBackupCodes: () -> Unit,
    val onDisableTotpPasswordChange: (String) -> Unit,
    val onDisableTotp: () -> Unit,
    val onCurrentPasswordChange: (String) -> Unit,
    val onNewPasswordChange: (String) -> Unit,
    val onConfirmNewPasswordChange: (String) -> Unit,
    val onChangePassword: () -> Unit,
    val onSignOut: () -> Unit,
    val onDismiss: () -> Unit,
)

/** Account & Security panel: biometric unlock, TOTP 2FA enrolment/backup codes, password change, sign-out. */
@Composable
fun SecuritySettingsPanel(
    state: SecurityState,
    handlers: SecurityHandlers,
    modifier: Modifier = Modifier,
) {
    val colors = aphroditeColors
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AphroditeSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.lg),
    ) {
        if (state.error != null || state.notice != null) {
            val tint = if (state.error != null) colors.colorError else colors.colorSuccess
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tint.copy(alpha = 0.14f))
                    .padding(horizontal = AphroditeSpacing.md, vertical = AphroditeSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.error ?: state.notice.orEmpty(),
                    color = tint,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                AphroditeIconButton(
                    icon = AphroditeIcons.Close,
                    contentDescription = "Dismiss",
                    onClick = handlers.onDismiss,
                    size = 22.dp,
                    tint = tint,
                )
            }
        }

        // Active profile
        Column {
            AphroditeSectionHeader(title = "Active Profile", icon = AphroditeIcons.User)
            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                AphroditeKeyValueRow("Display name", state.displayName.ifBlank { "—" })
                AphroditeKeyValueRow("Username", if (state.username.isNotBlank()) "@${state.username}" else "—")
                AphroditeKeyValueRow("Role", state.roleLabel.ifBlank { "—" })
                AphroditeButton(
                    text = "Lock & sign out",
                    onClick = handlers.onSignOut,
                    icon = AphroditeIcons.LogOut,
                    style = AphroditeButtonStyle.Secondary,
                    size = AphroditeButtonSize.Small,
                )
            }
        }

        // Biometric unlock
        Column {
            AphroditeSectionHeader(title = "Biometric Unlock", icon = AphroditeIcons.Lock)
            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                AphroditeSwitchRow(
                    label = "Unlock with fingerprint or face",
                    description = if (state.biometricAvailable) {
                        "Use Android BiometricPrompt on the sign-in screen."
                    } else {
                        "No enrolled biometric hardware detected on this device."
                    },
                    checked = state.biometricEnabled,
                    onCheckedChange = handlers.onSetBiometric,
                    enabled = state.biometricAvailable || state.biometricEnabled,
                )
            }
        }

        // Two-factor authentication (TOTP)
        Column(verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
            AphroditeSectionHeader(title = "Two-Factor Authentication (TOTP)", icon = AphroditeIcons.Shield)
            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (state.totpEnabled) "Enabled for this profile." else "Not enabled.",
                    color = if (state.totpEnabled) colors.colorSuccess else colors.colorMuted,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                )

                when {
                    state.enrolmentSecret != null -> {
                        Text(
                            text = "1. Copy this secret or URI into your authenticator app:",
                            color = colors.fg,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = state.enrolmentSecret,
                                color = colors.accentPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                            )
                            AphroditeIconButton(
                                icon = AphroditeIcons.Copy,
                                contentDescription = "Copy secret",
                                onClick = { clipboard.setText(AnnotatedString(state.enrolmentSecret)) },
                                size = 26.dp,
                            )
                        }
                        state.enrolmentUri?.let { uri ->
                            AphroditeButton(
                                text = "Copy otpauth:// URI",
                                onClick = { clipboard.setText(AnnotatedString(uri)) },
                                icon = AphroditeIcons.Copy,
                                style = AphroditeButtonStyle.Secondary,
                                size = AphroditeButtonSize.Small,
                            )
                        }
                        Text(
                            text = "2. Enter the 6-digit code from your authenticator app to confirm:",
                            color = colors.fg,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        AphroditeTextField(
                            value = state.enrolmentConfirmCode,
                            onValueChange = handlers.onEnrolmentCodeChange,
                            placeholder = "000000",
                            leadingIcon = AphroditeIcons.Shield,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                            AphroditeButton(
                                text = "Verify & enable",
                                onClick = handlers.onConfirmTotp,
                                enabled = state.enrolmentConfirmCode.length == 6,
                                icon = AphroditeIcons.Check,
                                size = AphroditeButtonSize.Small,
                            )
                            AphroditeButton(
                                text = "Cancel",
                                onClick = handlers.onCancelTotp,
                                style = AphroditeButtonStyle.Secondary,
                                size = AphroditeButtonSize.Small,
                            )
                        }
                    }

                    state.totpEnabled -> {
                        AphroditeButton(
                            text = "Regenerate backup codes",
                            onClick = handlers.onRegenerateBackupCodes,
                            icon = AphroditeIcons.Refresh,
                            style = AphroditeButtonStyle.Secondary,
                            size = AphroditeButtonSize.Small,
                        )
                        AphroditeDivider()
                        AphroditePasswordField(
                            value = state.disableTotpPassword,
                            onValueChange = handlers.onDisableTotpPasswordChange,
                            placeholder = "Current password to disable 2FA",
                            revealed = false,
                            onToggleReveal = {},
                        )
                        AphroditeButton(
                            text = "Disable 2FA",
                            onClick = handlers.onDisableTotp,
                            enabled = state.disableTotpPassword.isNotBlank(),
                            style = AphroditeButtonStyle.Danger,
                            size = AphroditeButtonSize.Small,
                        )
                    }

                    else -> {
                        AphroditeButton(
                            text = "Set up two-factor authentication",
                            onClick = handlers.onStartTotpEnrolment,
                            icon = AphroditeIcons.Shield,
                            size = AphroditeButtonSize.Small,
                        )
                    }
                }

                if (state.visibleBackupCodes.isNotEmpty()) {
                    AphroditeDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Single-use backup codes (save these now):",
                            color = colors.colorWarning,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        AphroditeIconButton(
                            icon = AphroditeIcons.Copy,
                            contentDescription = "Copy backup codes",
                            onClick = {
                                clipboard.setText(AnnotatedString(state.visibleBackupCodes.joinToString("\n")))
                            },
                            size = 24.dp,
                        )
                    }
                    Text(
                        text = state.visibleBackupCodes.chunked(2).joinToString("\n") { it.joinToString("   ") },
                        color = colors.fg,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        // Change password
        Column {
            AphroditeSectionHeader(title = "Change Password", icon = AphroditeIcons.Key)
            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                AphroditePasswordField(
                    value = state.currentPassword,
                    onValueChange = handlers.onCurrentPasswordChange,
                    placeholder = "Current password",
                    revealed = false,
                    onToggleReveal = {},
                )
                AphroditePasswordField(
                    value = state.newPassword,
                    onValueChange = handlers.onNewPasswordChange,
                    placeholder = "New password (at least 8 characters)",
                    revealed = false,
                    onToggleReveal = {},
                )
                AphroditePasswordField(
                    value = state.confirmNewPassword,
                    onValueChange = handlers.onConfirmNewPasswordChange,
                    placeholder = "Confirm new password",
                    revealed = false,
                    onToggleReveal = {},
                )
                AphroditeButton(
                    text = "Update password",
                    onClick = handlers.onChangePassword,
                    enabled = state.currentPassword.isNotEmpty() && state.newPassword.length >= 8,
                    icon = AphroditeIcons.Check,
                    size = AphroditeButtonSize.Small,
                )
            }
        }
    }
}
