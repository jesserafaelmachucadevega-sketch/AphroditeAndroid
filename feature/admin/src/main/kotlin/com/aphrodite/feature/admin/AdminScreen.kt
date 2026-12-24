package com.aphrodite.feature.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aphrodite.core.database.entity.UserProfileEntity
import com.aphrodite.core.database.entity.UserRole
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

/** Local workspace administration screen. */
@Composable
fun AdminScreen(
    state: AdminUiState,
    onRefresh: () -> Unit,
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    onStartAddProfile: () -> Unit,
    onNewProfileChange: (NewProfileDraft) -> Unit,
    onCancelAddProfile: () -> Unit,
    onCreateProfile: () -> Unit,
    onToggleRole: (UserProfileEntity) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onLockNow: () -> Unit,
    onRequestClearSecrets: () -> Unit,
    onCancelClearSecrets: () -> Unit,
    onConfirmClearSecrets: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = aphroditeColors
    Column(modifier = modifier.fillMaxSize()) {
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
                    onClick = onDismiss,
                    size = 22.dp,
                    tint = tint,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(AphroditeSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.lg),
        ) {
            // Diagnostics
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AphroditeSectionHeader(
                        title = "Workspace Diagnostics",
                        icon = AphroditeIcons.Database,
                        modifier = Modifier.weight(1f),
                    )
                    AphroditeIconButton(
                        icon = AphroditeIcons.Refresh,
                        contentDescription = "Refresh",
                        onClick = onRefresh,
                        size = 28.dp,
                    )
                }
                AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                    AphroditeKeyValueRow("Local profiles", state.profiles.size.toString())
                    AphroditeKeyValueRow("Model endpoints", state.diagnostics.endpointCount.toString())
                    AphroditeKeyValueRow("Discovered models", state.diagnostics.modelCount.toString())
                    AphroditeKeyValueRow("Active chats", state.diagnostics.sessionCount.toString())
                    AphroditeKeyValueRow("Active notes", state.diagnostics.noteCount.toString())
                    AphroditeKeyValueRow("Indexed corpus docs", state.diagnostics.documentCount.toString())
                    AphroditeKeyValueRow("Encrypted secrets", state.diagnostics.secretCount.toString())
                }
            }

            // Profiles
            Column(verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AphroditeSectionHeader(
                        title = "Local Profiles",
                        icon = AphroditeIcons.Users,
                        modifier = Modifier.weight(1f),
                    )
                    AphroditeButton(
                        text = "Add profile",
                        onClick = onStartAddProfile,
                        icon = AphroditeIcons.Plus,
                        size = AphroditeButtonSize.Small,
                    )
                }

                state.newProfile?.let { draft ->
                    AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                        AphroditeTextField(
                            value = draft.username,
                            onValueChange = { onNewProfileChange(draft.copy(username = it)) },
                            placeholder = "Username",
                            leadingIcon = AphroditeIcons.User,
                        )
                        AphroditeTextField(
                            value = draft.displayName,
                            onValueChange = { onNewProfileChange(draft.copy(displayName = it)) },
                            placeholder = "Display name (optional)",
                            leadingIcon = AphroditeIcons.Type,
                        )
                        AphroditePasswordField(
                            value = draft.password,
                            onValueChange = { onNewProfileChange(draft.copy(password = it)) },
                            placeholder = "Password (at least 8 characters)",
                            revealed = false,
                            onToggleReveal = {},
                        )
                        AphroditeSwitchRow(
                            label = "Owner privileges",
                            checked = draft.isOwner,
                            onCheckedChange = { onNewProfileChange(draft.copy(isOwner = it)) },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                            AphroditeButton(
                                text = "Create",
                                onClick = onCreateProfile,
                                icon = AphroditeIcons.Check,
                                size = AphroditeButtonSize.Small,
                            )
                            AphroditeButton(
                                text = "Cancel",
                                onClick = onCancelAddProfile,
                                style = AphroditeButtonStyle.Secondary,
                                size = AphroditeButtonSize.Small,
                            )
                        }
                    }
                }

                state.profiles.forEach { profile ->
                    val isCurrent = profile.id == state.activeUserId
                    AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.displayName + if (isCurrent) " (current)" else "",
                                    color = colors.fg,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                val meta = buildString {
                                    append("@").append(profile.username)
                                    append(" · ").append(profile.role.name)
                                    if (profile.totpEnabled) append(" · 2FA")
                                    if (profile.biometricEnabled) append(" · Biometric")
                                }
                                Text(
                                    text = meta,
                                    color = colors.colorMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            AphroditeButton(
                                text = if (profile.role == UserRole.Owner) "Demote" else "Make Owner",
                                onClick = { onToggleRole(profile) },
                                style = AphroditeButtonStyle.Secondary,
                                size = AphroditeButtonSize.Small,
                            )
                            Box(Modifier.size(AphroditeSpacing.xs))
                            AphroditeIconButton(
                                icon = AphroditeIcons.Trash,
                                contentDescription = "Delete profile",
                                onClick = { onDeleteProfile(profile.id) },
                                size = 26.dp,
                                tint = colors.colorError,
                            )
                        }
                    }
                }
            }

            AphroditeDivider()

            // Backup & Restore
            Column(verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                AphroditeSectionHeader(title = "Backup & Restore", icon = AphroditeIcons.Download)
                Text(
                    text = "Export or restore notes, tasks, contacts, calendars, documents, memories, skills, and presets as JSON. Keystore secrets are never included.",
                    color = colors.colorMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                    AphroditeButton(
                        text = "Export backup JSON",
                        onClick = onExportBackup,
                        icon = AphroditeIcons.Download,
                        style = AphroditeButtonStyle.Secondary,
                        size = AphroditeButtonSize.Small,
                    )
                    AphroditeButton(
                        text = "Import backup JSON",
                        onClick = onImportBackup,
                        icon = AphroditeIcons.Upload,
                        style = AphroditeButtonStyle.Secondary,
                        size = AphroditeButtonSize.Small,
                    )
                }
            }

            AphroditeDivider()

            // Session & Danger Zone
            Column(verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                AphroditeSectionHeader(title = "Session & Vault", icon = AphroditeIcons.Shield)
                Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                    AphroditeButton(
                        text = "Lock & sign out",
                        onClick = onLockNow,
                        icon = AphroditeIcons.LogOut,
                        style = AphroditeButtonStyle.Secondary,
                    )
                    if (!state.confirmClearSecrets) {
                        AphroditeButton(
                            text = "Clear stored secrets",
                            onClick = onRequestClearSecrets,
                            icon = AphroditeIcons.Trash,
                            style = AphroditeButtonStyle.Danger,
                        )
                    }
                }

                if (state.confirmClearSecrets) {
                    AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "This removes every encrypted API key, mail/CalDAV/CardDAV password, MCP bearer token, and TOTP secret from the Keystore vault.",
                            color = colors.colorError,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                            AphroditeButton(
                                text = "Confirm wipe",
                                onClick = onConfirmClearSecrets,
                                style = AphroditeButtonStyle.Danger,
                                size = AphroditeButtonSize.Small,
                            )
                            AphroditeButton(
                                text = "Cancel",
                                onClick = onCancelClearSecrets,
                                style = AphroditeButtonStyle.Secondary,
                                size = AphroditeButtonSize.Small,
                            )
                        }
                    }
                }
            }
        }
    }
}
