package com.aphrodite.feature.contacts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aphrodite.core.adaptive.AphroditeTwoPane
import com.aphrodite.core.database.entity.ContactEntity
import com.aphrodite.designsystem.components.AphroditeButton
import com.aphrodite.designsystem.components.AphroditeButtonSize
import com.aphrodite.designsystem.components.AphroditeButtonStyle
import com.aphrodite.designsystem.components.AphroditeDivider
import com.aphrodite.designsystem.components.AphroditeEmptyState
import com.aphrodite.designsystem.components.AphroditeIconButton
import com.aphrodite.designsystem.components.AphroditePasswordField
import com.aphrodite.designsystem.components.AphroditeSearchField
import com.aphrodite.designsystem.components.AphroditeSectionHeader
import com.aphrodite.designsystem.components.AphroditeSpinner
import com.aphrodite.designsystem.components.AphroditeTextField
import com.aphrodite.designsystem.icons.AphroditeIcons
import com.aphrodite.designsystem.theme.AphroditeRadius
import com.aphrodite.designsystem.theme.AphroditeSpacing
import com.aphrodite.designsystem.theme.aphroditeColors

/** Contacts: searchable address book with editor and direct CardDAV sync. */
@Composable
fun ContactsScreen(
    state: ContactsUiState,
    onQueryChange: (String) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDraftChange: (ContactDraft) -> Unit,
    onCancelEdit: () -> Unit,
    onSave: () -> Unit,
    onOpenCardDav: () -> Unit,
    onSyncCardDav: () -> Unit,
    onCardDavDraftChange: (CardDavDraft) -> Unit,
    onCancelCardDav: () -> Unit,
    onSaveCardDav: () -> Unit,
    onClearCardDav: () -> Unit,
    onImportVcf: () -> Unit = {},
    onExportVcf: () -> Unit = {},
    onDismissError: () -> Unit,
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
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                AphroditeIconButton(
                    icon = AphroditeIcons.Close,
                    contentDescription = "Dismiss",
                    onClick = onDismissError,
                    size = 22.dp,
                    tint = tint,
                )
            }
        }

        AphroditeTwoPane(
            showDetail = state.draft != null || state.cardDavDraft != null,
            modifier = Modifier.weight(1f),
            listWidth = 340.dp,
            list = {
                ContactList(
                    state = state,
                    onQueryChange = onQueryChange,
                    onAdd = onAdd,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    onOpenCardDav = onOpenCardDav,
                    onSyncCardDav = onSyncCardDav,
                )
            },
            emptyDetail = {
                AphroditeEmptyState(
                    title = "Pick a contact",
                    description = "Or add one, or connect a CardDAV server.",
                    icon = AphroditeIcons.Users,
                )
            },
            detail = {
                when {
                    state.cardDavDraft != null -> CardDavSettingsPane(
                        draft = state.cardDavDraft,
                        syncing = state.syncing,
                        hasConfigured = state.hasCardDav,
                        onChange = onCardDavDraftChange,
                        onSave = onSaveCardDav,
                        onCancel = onCancelCardDav,
                        onClear = onClearCardDav,
                        onImportVcf = onImportVcf,
                        onExportVcf = onExportVcf,
                    )

                    state.draft != null -> ContactEditor(
                        draft = state.draft,
                        onChange = onDraftChange,
                        onCancel = onCancelEdit,
                        onSave = onSave,
                    )
                }
            },
        )
    }
}

@Composable
private fun ContactList(
    state: ContactsUiState,
    onQueryChange: (String) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenCardDav: () -> Unit,
    onSyncCardDav: () -> Unit,
) {
    val colors = aphroditeColors
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AphroditeSpacing.sm, vertical = AphroditeSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Contacts",
                color = colors.colorSubheader,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (state.syncing) {
                AphroditeSpinner(size = 16.dp)
            } else if (state.hasCardDav) {
                AphroditeIconButton(
                    icon = AphroditeIcons.Refresh,
                    contentDescription = "Sync CardDAV",
                    onClick = onSyncCardDav,
                    size = 28.dp,
                )
            }
            AphroditeIconButton(
                icon = AphroditeIcons.Cloud,
                contentDescription = "CardDAV settings",
                onClick = onOpenCardDav,
                size = 28.dp,
                tint = if (state.cardDavDraft != null || state.hasCardDav) colors.accentPrimary else colors.colorMuted,
            )
            AphroditeIconButton(
                icon = AphroditeIcons.Plus,
                contentDescription = "New contact",
                onClick = onAdd,
                size = 28.dp,
                tint = colors.accentPrimary,
            )
        }
        Box(Modifier.padding(horizontal = AphroditeSpacing.sm)) {
            AphroditeSearchField(
                value = state.query,
                onValueChange = onQueryChange,
                placeholder = "Search contacts",
            )
        }
        Box(Modifier.size(AphroditeSpacing.sm))
        AphroditeDivider()

        if (state.visible.isEmpty()) {
            AphroditeEmptyState(
                title = if (state.query.isBlank()) "No contacts yet" else "No matches",
                description = if (state.query.isBlank()) "Tap + to add one, or tap the cloud icon for CardDAV." else null,
                icon = AphroditeIcons.Users,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(AphroditeSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.xs),
            ) {
                items(state.visible, key = { it.id }) { contact ->
                    ContactRow(
                        contact = contact,
                        onClick = { onEdit(contact.id) },
                        onDelete = { onDelete(contact.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactRow(contact: ContactEntity, onClick: () -> Unit, onDelete: () -> Unit) {
    val colors = aphroditeColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AphroditeRadius.xs))
            .clickable(onClick = onClick)
            .padding(vertical = AphroditeSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(AphroditeRadius.pill))
                .background(colors.accentPrimary.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = contact.displayName.take(1).uppercase(),
                color = colors.accentPrimary,
                style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
            )
        }
        Box(Modifier.size(AphroditeSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = contact.displayName,
                color = colors.fg,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = contact.email ?: contact.organization ?: contact.phone
            if (secondary != null) {
                Text(
                    text = secondary,
                    color = colors.colorMuted,
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AphroditeIconButton(
            icon = AphroditeIcons.Trash,
            contentDescription = "Delete",
            onClick = onDelete,
            size = 24.dp,
            tint = colors.colorMuted,
        )
    }
}

@Composable
private fun ContactEditor(
    draft: ContactDraft,
    onChange: (ContactDraft) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = aphroditeColors
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.panel)
                .padding(horizontal = AphroditeSpacing.sm, vertical = AphroditeSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AphroditeIconButton(
                icon = AphroditeIcons.Close,
                contentDescription = "Close",
                onClick = onCancel,
                size = 30.dp,
            )
            Box(Modifier.weight(1f))
            AphroditeButton(
                text = "Save",
                onClick = onSave,
                icon = AphroditeIcons.Check,
                size = AphroditeButtonSize.Small,
            )
        }
        AphroditeDivider()

        Column(
            modifier = Modifier.fillMaxWidth().padding(AphroditeSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
        ) {
            AphroditeSectionHeader(
                title = if (draft.isNew) "New contact" else "Edit contact",
                icon = AphroditeIcons.User,
            )
            AphroditeTextField(
                value = draft.displayName,
                onValueChange = { onChange(draft.copy(displayName = it)) },
                placeholder = "Name",
                leadingIcon = AphroditeIcons.User,
            )
            AphroditeTextField(
                value = draft.email,
                onValueChange = { onChange(draft.copy(email = it)) },
                placeholder = "Email",
                leadingIcon = AphroditeIcons.Mail,
            )
            AphroditeTextField(
                value = draft.phone,
                onValueChange = { onChange(draft.copy(phone = it)) },
                placeholder = "Phone",
                leadingIcon = AphroditeIcons.Smartphone,
            )
            AphroditeTextField(
                value = draft.organization,
                onValueChange = { onChange(draft.copy(organization = it)) },
                placeholder = "Organisation",
                leadingIcon = AphroditeIcons.Users,
            )
            AphroditeTextField(
                value = draft.title,
                onValueChange = { onChange(draft.copy(title = it)) },
                placeholder = "Job title",
                leadingIcon = AphroditeIcons.Tag,
            )
            AphroditeTextField(
                value = draft.notes,
                onValueChange = { onChange(draft.copy(notes = it)) },
                placeholder = "Notes",
                leadingIcon = AphroditeIcons.Notes,
                singleLine = false,
                minHeight = 120.dp,
            )
        }
    }
}

@Composable
private fun CardDavSettingsPane(
    draft: CardDavDraft,
    syncing: Boolean,
    hasConfigured: Boolean,
    onChange: (CardDavDraft) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
    onImportVcf: () -> Unit,
    onExportVcf: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AphroditeSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
    ) {
        AphroditeSectionHeader(title = "CardDAV Sync & vCard", icon = AphroditeIcons.Cloud)
        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
            AphroditeButton(
                text = "Import .vcf",
                onClick = onImportVcf,
                icon = AphroditeIcons.Upload,
                style = AphroditeButtonStyle.Secondary,
                size = AphroditeButtonSize.Small,
            )
            AphroditeButton(
                text = "Export .vcf",
                onClick = onExportVcf,
                icon = AphroditeIcons.Download,
                style = AphroditeButtonStyle.Secondary,
                size = AphroditeButtonSize.Small,
            )
        }
        AphroditeDivider()
        AphroditeTextField(
            value = draft.serverUrl,
            onValueChange = { onChange(draft.copy(serverUrl = it)) },
            placeholder = "https://cloud.example.com/remote.php/dav/addressbooks/users/user/",
            leadingIcon = AphroditeIcons.Server,
        )
        AphroditeTextField(
            value = draft.username,
            onValueChange = { onChange(draft.copy(username = it)) },
            placeholder = "Username",
            leadingIcon = AphroditeIcons.User,
        )
        AphroditePasswordField(
            value = draft.password,
            onValueChange = { onChange(draft.copy(password = it)) },
            placeholder = if (draft.hasStoredPassword) "Leave blank to keep stored password" else "Password or app password",
            revealed = false,
            onToggleReveal = {},
        )
        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
            AphroditeButton(
                text = "Save & sync",
                onClick = onSave,
                icon = AphroditeIcons.Check,
                loading = syncing,
            )
            AphroditeButton(
                text = "Cancel",
                onClick = onCancel,
                style = AphroditeButtonStyle.Secondary,
            )
            if (hasConfigured) {
                AphroditeButton(
                    text = "Disconnect",
                    onClick = onClear,
                    style = AphroditeButtonStyle.Danger,
                )
            }
        }
    }
}
