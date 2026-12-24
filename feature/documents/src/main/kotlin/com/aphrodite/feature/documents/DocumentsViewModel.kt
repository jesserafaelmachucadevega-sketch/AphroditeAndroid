package com.aphrodite.feature.documents

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.dao.DocumentDao
import com.aphrodite.core.database.entity.DocumentEntity
import com.aphrodite.core.database.entity.ModelEndpointEntity
import com.aphrodite.core.datastore.PreferencesRepository
import com.aphrodite.core.llm.EndpointRepository
import com.aphrodite.core.llm.rag.RagRepository
import com.aphrodite.core.media.DocumentTextExtractor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class DocumentDraft(
    val id: String? = null,
    val title: String = "",
    val body: String = "",
) {
    val isNew: Boolean get() = id == null
}

data class DocumentsUiState(
    val documents: List<DocumentEntity> = emptyList(),
    val selectedId: String? = null,
    val draft: DocumentDraft? = null,
    val indexingId: String? = null,
    val reindexingAll: Boolean = false,
    val importing: Boolean = false,
    val embeddingModel: String = "text-embedding-3-small",
    val embeddingEndpointId: String? = null,
    val compatibleEndpoints: List<ModelEndpointEntity> = emptyList(),
    val showEmbeddingSettings: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
) {
    val selectedDocument: DocumentEntity?
        get() = selectedId?.let { id -> documents.firstOrNull { it.id == id } }

    /** Documents indexed with a different embedding model than currently configured. */
    val staleCount: Int
        get() = documents.count { doc ->
            doc.indexedAt != null &&
                !doc.embeddingModel.isNullOrBlank() &&
                doc.embeddingModel != embeddingModel
        }
}

/**
 * Documents and their retrieval index.
 *
 * Supports pasting/typing text, importing files (TXT, Markdown, HTML, DOCX, ODT, EPUB, PDF),
 * inspecting/editing existing documents, and configuring the embedding model + provider with
 * stale-index detection and batch re-indexing.
 */
@HiltViewModel
class DocumentsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DocumentDao,
    private val rag: RagRepository,
    private val endpoints: EndpointRepository,
    private val preferences: PreferencesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(DocumentsUiState())
    val state: StateFlow<DocumentsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            dao.observeAll().collect { documents ->
                _state.update { current ->
                    val validSelection = current.selectedId?.takeIf { id -> documents.any { it.id == id } }
                    current.copy(documents = documents, selectedId = validSelection)
                }
            }
        }
        viewModelScope.launch {
            preferences.preferences.collect { prefs ->
                _state.update {
                    it.copy(
                        embeddingModel = prefs.embeddingModel,
                        embeddingEndpointId = prefs.embeddingEndpointId,
                    )
                }
            }
        }
        viewModelScope.launch {
            endpoints.observeEnabledEndpoints().collect { list ->
                _state.update {
                    it.copy(compatibleEndpoints = list.filter { ep -> RagRepository.supportsEmbeddings(ep.kind) })
                }
            }
        }
    }

    fun select(id: String) {
        _state.update { it.copy(selectedId = id, draft = null, error = null) }
    }

    fun clearSelection() = _state.update { it.copy(selectedId = null) }

    fun startAdd() = _state.update {
        it.copy(draft = DocumentDraft(), selectedId = null, error = null, notice = null)
    }

    fun startEdit(id: String) {
        val doc = _state.value.documents.firstOrNull { it.id == id } ?: return
        _state.update {
            it.copy(
                draft = DocumentDraft(id = doc.id, title = doc.title, body = doc.body),
                selectedId = id,
                error = null,
                notice = null,
            )
        }
    }

    fun onDraftChange(draft: DocumentDraft) = _state.update { it.copy(draft = draft) }

    fun cancelAdd() = _state.update { it.copy(draft = null) }

    fun toggleEmbeddingSettings() = _state.update {
        it.copy(showEmbeddingSettings = !it.showEmbeddingSettings)
    }

    fun setEmbeddingModel(model: String) {
        viewModelScope.launch {
            preferences.setEmbeddingModel(model)
            _state.update {
                it.copy(
                    notice = if (it.documents.any { doc -> doc.indexedAt != null }) {
                        "Embedding model updated to ${model.trim()}. Re-index documents so vectors stay comparable."
                    } else {
                        "Embedding model set to ${model.trim()}."
                    },
                    error = null,
                )
            }
        }
    }

    fun setEmbeddingEndpoint(endpointId: String?) {
        viewModelScope.launch {
            preferences.setEmbeddingEndpointId(endpointId)
            val chosen = _state.value.compatibleEndpoints.firstOrNull { it.id == endpointId }
            if (chosen != null) {
                val suggested = RagRepository.defaultModelFor(chosen.kind)
                if (_state.value.embeddingModel.isBlank()) {
                    preferences.setEmbeddingModel(suggested)
                }
            }
        }
    }

    /** Imports a file from Android's document picker, extracts its text, saves and indexes it. */
    fun importFile(uri: Uri) {
        _state.update { it.copy(importing = true, error = null, notice = "Extracting text…") }
        viewModelScope.launch {
            val extracted = DocumentTextExtractor.extractFromUri(context, uri)
            extracted.onFailure { error ->
                _state.update {
                    it.copy(
                        importing = false,
                        notice = null,
                        error = error.message ?: "Could not import that file.",
                    )
                }
            }.onSuccess { doc ->
                val now = System.currentTimeMillis()
                val id = UUID.randomUUID().toString()
                dao.upsert(
                    DocumentEntity(
                        id = id,
                        title = doc.title,
                        body = doc.text,
                        mime = doc.mimeType,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                _state.update {
                    it.copy(
                        importing = false,
                        selectedId = id,
                        draft = null,
                        indexingId = id,
                        notice = "Imported \"${doc.title}\". Indexing…",
                    )
                }
                index(id)
            }
        }
    }

    fun save() {
        val draft = _state.value.draft ?: return
        if (draft.title.isBlank() || draft.body.isBlank()) {
            _state.update { it.copy(error = "A document needs a title and some text.") }
            return
        }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = draft.id?.let { dao.get(it) }
            val id = existing?.id ?: UUID.randomUUID().toString()
            dao.upsert(
                DocumentEntity(
                    id = id,
                    title = draft.title.trim(),
                    body = draft.body,
                    mime = existing?.mime ?: "text/plain",
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
            _state.update {
                it.copy(draft = null, selectedId = id, indexingId = id, notice = "Indexing…")
            }
            index(id)
        }
    }

    fun reindex(id: String) {
        _state.update { it.copy(indexingId = id, error = null, notice = "Indexing…") }
        viewModelScope.launch { index(id) }
    }

    /** Re-indexes every document sequentially, reporting progress and per-document failures. */
    fun reindexAll() {
        val docs = _state.value.documents
        if (docs.isEmpty() || _state.value.reindexingAll) return
        viewModelScope.launch {
            _state.update { it.copy(reindexingAll = true, error = null) }
            var succeeded = 0
            val failures = mutableListOf<String>()
            docs.forEachIndexed { idx, doc ->
                _state.update {
                    it.copy(
                        indexingId = doc.id,
                        notice = "Indexing ${idx + 1} of ${docs.size}: ${doc.title}…",
                    )
                }
                val result = rag.index(doc.id)
                if (result.isSuccess) {
                    succeeded++
                } else {
                    failures += "${doc.title}: ${result.exceptionOrNull()?.message ?: "failed"}"
                }
            }
            _state.update {
                it.copy(
                    indexingId = null,
                    reindexingAll = false,
                    notice = if (succeeded > 0) "Indexed $succeeded of ${docs.size} documents." else null,
                    error = failures.takeIf { f -> f.isNotEmpty() }?.joinToString("\n"),
                )
            }
        }
    }

    private suspend fun index(id: String) {
        val result = rag.index(id)
        _state.update {
            it.copy(
                indexingId = null,
                notice = result.getOrNull()?.let { count -> "Indexed $count passages." },
                error = result.exceptionOrNull()?.message,
            )
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            dao.delete(id)
            _state.update {
                it.copy(
                    selectedId = if (it.selectedId == id) null else it.selectedId,
                    draft = if (it.draft?.id == id) null else it.draft,
                    notice = "Document removed.",
                )
            }
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }
}
