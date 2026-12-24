package com.aphrodite.feature.documents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aphrodite.core.adaptive.AphroditeTwoPane
import com.aphrodite.core.database.entity.DocumentEntity
import com.aphrodite.designsystem.components.AphroditeButton
import com.aphrodite.designsystem.components.AphroditeButtonSize
import com.aphrodite.designsystem.components.AphroditeButtonStyle
import com.aphrodite.designsystem.components.AphroditeCard
import com.aphrodite.designsystem.components.AphroditeDivider
import com.aphrodite.designsystem.components.AphroditeEmptyState
import com.aphrodite.designsystem.components.AphroditeIconButton
import com.aphrodite.designsystem.components.AphroditeSectionHeader
import com.aphrodite.designsystem.components.AphroditeSpinner
import com.aphrodite.designsystem.components.AphroditeTextField
import com.aphrodite.designsystem.icons.AphroditeIcons
import com.aphrodite.designsystem.theme.AphroditeSpacing
import com.aphrodite.designsystem.theme.aphroditeColors

private val SUGGESTED_EMBEDDING_MODELS = listOf(
    "text-embedding-3-small",
    "gemini-embedding-001",
    "nomic-embed-text",
    "bge-m3",
)

/**
 * Documents and their retrieval index.
 *
 * Supports manual text entry, importing files (TXT, Markdown, HTML, DOCX, ODT, EPUB, PDF),
 * inspecting/editing stored documents, and configuring the embedding model and provider.
 */
@Composable
fun DocumentsScreen(
    state: DocumentsUiState,
    onAdd: () -> Unit,
    onImport: () -> Unit,
    onSelect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onCloseDetail: () -> Unit,
    onDraftChange: (DocumentDraft) -> Unit,
    onCancelAdd: () -> Unit,
    onSave: () -> Unit,
    onReindex: (String) -> Unit,
    onReindexAll: () -> Unit,
    onDelete: (String) -> Unit,
    onToggleEmbeddingSettings: () -> Unit,
    onEmbeddingModelChange: (String) -> Unit,
    onEmbeddingEndpointChange: (String?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = aphroditeColors
    val showDetail = state.draft != null || state.selectedDocument != null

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
                    onClick = onDismiss,
                    size = 22.dp,
                    tint = tint,
                )
            }
        }

        AphroditeTwoPane(
            showDetail = showDetail,
            modifier = Modifier.weight(1f),
            listWidth = 360.dp,
            list = {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AphroditeSpacing.sm, vertical = AphroditeSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Documents",
                            color = colors.colorSubheader,
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        AphroditeIconButton(
                            icon = AphroditeIcons.Sliders,
                            contentDescription = "Embedding settings",
                            onClick = onToggleEmbeddingSettings,
                            size = 28.dp,
                            tint = if (state.showEmbeddingSettings) colors.accentPrimary else colors.colorMuted,
                        )
                        if (state.importing) {
                            AphroditeSpinner(size = 16.dp)
                        } else {
                            AphroditeIconButton(
                                icon = AphroditeIcons.Upload,
                                contentDescription = "Import file",
                                onClick = onImport,
                                size = 28.dp,
                            )
                        }
                        AphroditeIconButton(
                            icon = AphroditeIcons.Plus,
                            contentDescription = "Add document",
                            onClick = onAdd,
                            size = 28.dp,
                            tint = colors.accentPrimary,
                        )
                    }

                    if (state.showEmbeddingSettings) {
                        EmbeddingSettingsBar(
                            state = state,
                            onEmbeddingModelChange = onEmbeddingModelChange,
                            onEmbeddingEndpointChange = onEmbeddingEndpointChange,
                            onReindexAll = onReindexAll,
                        )
                    } else if (state.staleCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.colorWarning.copy(alpha = 0.14f))
                                .padding(horizontal = AphroditeSpacing.md, vertical = AphroditeSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm),
                        ) {
                            Text(
                                text = "${state.staleCount} doc(s) indexed with an older model.",
                                color = colors.colorWarning,
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f),
                            )
                            AphroditeButton(
                                text = "Re-index all",
                                onClick = onReindexAll,
                                enabled = !state.reindexingAll,
                                size = AphroditeButtonSize.Small,
                                style = AphroditeButtonStyle.Secondary,
                            )
                        }
                    }

                    AphroditeDivider()

                    if (state.documents.isEmpty()) {
                        AphroditeEmptyState(
                            title = "No documents",
                            description = "Add text or import TXT, Markdown, PDF, DOCX, HTML or EPUB files so the agent can search them.",
                            icon = AphroditeIcons.Library,
                            action = {
                                Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                                    AphroditeButton(
                                        text = "Import file",
                                        onClick = onImport,
                                        icon = AphroditeIcons.Upload,
                                        loading = state.importing,
                                    )
                                    AphroditeButton(
                                        text = "New text",
                                        onClick = onAdd,
                                        icon = AphroditeIcons.Plus,
                                        style = AphroditeButtonStyle.Secondary,
                                    )
                                }
                            },
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(state.documents, key = { it.id }) { document ->
                                DocumentRow(
                                    document = document,
                                    selected = document.id == state.selectedId,
                                    stale = document.indexedAt != null &&
                                        !document.embeddingModel.isNullOrBlank() &&
                                        document.embeddingModel != state.embeddingModel,
                                    indexing = state.indexingId == document.id,
                                    onClick = { onSelect(document.id) },
                                    onReindex = { onReindex(document.id) },
                                    onDelete = { onDelete(document.id) },
                                )
                            }
                        }
                    }
                }
            },
            emptyDetail = {
                AphroditeEmptyState(
                    title = "Searchable by the agent",
                    description = "Select a document to view it, or import a file. Everything here is available via search_documents.",
                    icon = AphroditeIcons.Library,
                )
            },
            detail = {
                val draft = state.draft
                val selected = state.selectedDocument
                when {
                    draft != null -> DocumentEditorPane(
                        draft = draft,
                        onDraftChange = onDraftChange,
                        onSave = onSave,
                        onCancel = onCancelAdd,
                    )

                    selected != null -> DocumentDetailPane(
                        document = selected,
                        indexing = state.indexingId == selected.id,
                        onEdit = { onEdit(selected.id) },
                        onReindex = { onReindex(selected.id) },
                        onDelete = { onDelete(selected.id) },
                        onClose = onCloseDetail,
                    )
                }
            },
        )
    }
}

@Composable
private fun EmbeddingSettingsBar(
    state: DocumentsUiState,
    onEmbeddingModelChange: (String) -> Unit,
    onEmbeddingEndpointChange: (String?) -> Unit,
    onReindexAll: () -> Unit,
) {
    val colors = aphroditeColors
    var modelInput by remember(state.embeddingModel) { mutableStateOf(state.embeddingModel) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.panel)
            .padding(AphroditeSpacing.md),
        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm),
    ) {
        Text(
            text = "Embedding settings",
            color = colors.colorSubheader,
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.xs),
        ) {
            AphroditeTextField(
                value = modelInput,
                onValueChange = { modelInput = it },
                placeholder = "Embedding model name",
                modifier = Modifier.weight(1f),
            )
            AphroditeButton(
                text = "Apply",
                onClick = { onEmbeddingModelChange(modelInput) },
                enabled = modelInput.isNotBlank() && modelInput.trim() != state.embeddingModel,
                size = AphroditeButtonSize.Small,
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.xs),
        ) {
            SUGGESTED_EMBEDDING_MODELS.forEach { preset ->
                val active = state.embeddingModel == preset
                AphroditeButton(
                    text = preset,
                    onClick = {
                        modelInput = preset
                        onEmbeddingModelChange(preset)
                    },
                    style = if (active) AphroditeButtonStyle.Primary else AphroditeButtonStyle.Secondary,
                    size = AphroditeButtonSize.Small,
                )
            }
        }
        if (state.compatibleEndpoints.isNotEmpty()) {
            Text(
                text = "Provider",
                color = colors.colorMuted,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.xs),
            ) {
                AphroditeButton(
                    text = "Auto",
                    onClick = { onEmbeddingEndpointChange(null) },
                    style = if (state.embeddingEndpointId == null) AphroditeButtonStyle.Primary else AphroditeButtonStyle.Secondary,
                    size = AphroditeButtonSize.Small,
                )
                state.compatibleEndpoints.forEach { endpoint ->
                    val active = state.embeddingEndpointId == endpoint.id
                    AphroditeButton(
                        text = endpoint.name,
                        onClick = { onEmbeddingEndpointChange(endpoint.id) },
                        style = if (active) AphroditeButtonStyle.Primary else AphroditeButtonStyle.Secondary,
                        size = AphroditeButtonSize.Small,
                    )
                }
            }
        } else {
            Text(
                text = "No enabled provider supports embeddings. Add OpenAI, Gemini, Ollama or compatible in Settings → Providers.",
                color = colors.colorWarning,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            )
        }
        if (state.documents.isNotEmpty()) {
            AphroditeButton(
                text = if (state.reindexingAll) "Re-indexing…" else "Re-index all (${state.documents.size})",
                onClick = onReindexAll,
                enabled = !state.reindexingAll,
                loading = state.reindexingAll,
                icon = AphroditeIcons.Refresh,
                style = AphroditeButtonStyle.Secondary,
                size = AphroditeButtonSize.Small,
            )
        }
    }
}

@Composable
private fun DocumentEditorPane(
    draft: DocumentDraft,
    onDraftChange: (DocumentDraft) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AphroditeSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
    ) {
        AphroditeSectionHeader(
            title = if (draft.isNew) "Add document" else "Edit document",
            icon = AphroditeIcons.Library,
        )
        AphroditeTextField(
            value = draft.title,
            onValueChange = { onDraftChange(draft.copy(title = it)) },
            placeholder = "Title",
            leadingIcon = AphroditeIcons.Type,
        )
        AphroditeTextField(
            value = draft.body,
            onValueChange = { onDraftChange(draft.copy(body = it)) },
            placeholder = "Paste or type the text",
            leadingIcon = AphroditeIcons.Notes,
            singleLine = false,
            minHeight = 320.dp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
            AphroditeButton(
                text = "Save and index",
                onClick = onSave,
                icon = AphroditeIcons.Check,
                enabled = draft.title.isNotBlank() && draft.body.isNotBlank(),
            )
            AphroditeButton(
                text = "Cancel",
                onClick = onCancel,
                style = AphroditeButtonStyle.Secondary,
            )
        }
    }
}

@Composable
private fun DocumentDetailPane(
    document: DocumentEntity,
    indexing: Boolean,
    onEdit: () -> Unit,
    onReindex: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = aphroditeColors
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.panel)
                .padding(horizontal = AphroditeSpacing.sm, vertical = AphroditeSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.xs),
        ) {
            AphroditeIconButton(
                icon = AphroditeIcons.Close,
                contentDescription = "Close",
                onClick = onClose,
                size = 28.dp,
            )
            Text(
                text = document.title,
                color = colors.fg,
                style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AphroditeIconButton(
                icon = AphroditeIcons.Edit,
                contentDescription = "Edit",
                onClick = onEdit,
                size = 28.dp,
            )
            if (indexing) {
                AphroditeSpinner(size = 16.dp)
            } else {
                AphroditeIconButton(
                    icon = AphroditeIcons.Refresh,
                    contentDescription = "Re-index",
                    onClick = onReindex,
                    size = 28.dp,
                )
            }
            AphroditeIconButton(
                icon = AphroditeIcons.Trash,
                contentDescription = "Delete",
                onClick = onDelete,
                size = 28.dp,
                tint = colors.colorError,
            )
        }
        AphroditeDivider()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(AphroditeSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
        ) {
            val status = buildString {
                append(document.mime)
                append(" · ")
                if (document.indexedAt != null) {
                    append("${document.chunkCount} passages")
                    document.embeddingModel?.let { append(" ($it)") }
                } else {
                    append("Not indexed")
                }
            }
            Text(
                text = status,
                color = colors.colorMuted,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            )
            document.lastError?.let { error ->
                Text(
                    text = error,
                    color = colors.colorError,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                )
            }
            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = document.body,
                    color = colors.fg,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun DocumentRow(
    document: DocumentEntity,
    selected: Boolean,
    stale: Boolean,
    indexing: Boolean,
    onClick: () -> Unit,
    onReindex: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = aphroditeColors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .background(if (selected) colors.accentPrimary.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent)
            .padding(AphroditeSpacing.sm),
    ) {
        AphroditeCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = document.title,
                        color = colors.fg,
                        style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            indexing -> "Indexing…"
                            stale -> "Needs re-index (${document.embeddingModel})"
                            document.indexedAt != null -> "${document.chunkCount} passages indexed"
                            else -> "Not indexed"
                        },
                        color = when {
                            indexing -> colors.accentPrimary
                            stale -> colors.colorWarning
                            document.indexedAt != null -> colors.colorSuccess
                            else -> colors.colorWarning
                        },
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    )
                    document.lastError?.let {
                        Text(
                            text = it,
                            color = colors.colorError,
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (indexing) {
                    AphroditeSpinner(size = 14.dp)
                } else {
                    AphroditeIconButton(
                        icon = AphroditeIcons.Refresh,
                        contentDescription = "Re-index",
                        onClick = onReindex,
                        size = 26.dp,
                    )
                    AphroditeIconButton(
                        icon = AphroditeIcons.Trash,
                        contentDescription = "Delete",
                        onClick = onDelete,
                        size = 26.dp,
                        tint = colors.colorError,
                    )
                }
            }
        }
    }
}
