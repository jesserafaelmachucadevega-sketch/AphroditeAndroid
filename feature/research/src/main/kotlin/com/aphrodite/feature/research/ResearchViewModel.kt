package com.aphrodite.feature.research

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.dao.DocumentDao
import com.aphrodite.core.database.dao.ModelDao
import com.aphrodite.core.database.dao.NoteDao
import com.aphrodite.core.database.entity.DocumentEntity
import com.aphrodite.core.database.entity.ModelEntity
import com.aphrodite.core.database.entity.NoteEntity
import com.aphrodite.core.database.entity.NoteKind
import com.aphrodite.core.llm.EndpointRepository
import com.aphrodite.core.llm.LlmClient
import com.aphrodite.core.llm.agent.ToolOutcome
import com.aphrodite.core.llm.model.LlmMessage
import com.aphrodite.core.llm.model.LlmRequest
import com.aphrodite.core.llm.model.LlmRole
import com.aphrodite.core.llm.rag.RagRepository
import com.aphrodite.core.llm.stream.LlmEvent
import com.aphrodite.core.llm.tools.ResearchTool
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject

enum class ResearchPhase { Idle, GatheringSources, Synthesizing, Done }

data class ResearchUiState(
    val query: String = "",
    val sourceCount: Int = 5,
    val models: List<ModelEntity> = emptyList(),
    val selectedModelId: String? = null,
    val phase: ResearchPhase = ResearchPhase.Idle,
    val rawSources: String = "",
    val report: String = "",
    val error: String? = null,
    val notice: String? = null,
) {
    val isBusy: Boolean get() = phase == ResearchPhase.GatheringSources || phase == ResearchPhase.Synthesizing
    val canRun: Boolean get() = !isBusy && query.isNotBlank()
    val hasOutput: Boolean get() = report.isNotBlank() || rawSources.isNotBlank()
}

/**
 * Dedicated multi-source web research workflow.
 *
 * Fetches full text from multiple sources via [ResearchTool], then streams a cited synthesis
 * report with the selected LLM (or displays the gathered extracts directly if no provider is
 * configured yet). Completed reports can be saved into Documents (with RAG indexing) or Notes.
 */
@HiltViewModel
class ResearchViewModel @Inject constructor(
    private val researchTool: ResearchTool,
    private val llmClient: LlmClient,
    private val endpoints: EndpointRepository,
    private val modelDao: ModelDao,
    private val documentDao: DocumentDao,
    private val noteDao: NoteDao,
    private val rag: RagRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ResearchUiState())
    val state: StateFlow<ResearchUiState> = _state.asStateFlow()

    private var runJob: Job? = null

    init {
        viewModelScope.launch {
            modelDao.observeAll().collect { models ->
                _state.update { current ->
                    val chosen = current.selectedModelId?.takeIf { id -> models.any { it.id == id } }
                        ?: models.firstOrNull { it.isFavourite }?.id
                        ?: models.firstOrNull()?.id
                    current.copy(models = models, selectedModelId = chosen)
                }
            }
        }
    }

    fun onQueryChange(value: String) = _state.update { it.copy(query = value, error = null) }

    fun onSourceCountChange(count: Int) = _state.update {
        it.copy(sourceCount = count.coerceIn(2, 8))
    }

    fun selectModel(id: String) = _state.update { it.copy(selectedModelId = id) }

    fun stop() {
        runJob?.cancel()
        runJob = null
        _state.update {
            it.copy(
                phase = if (it.hasOutput) ResearchPhase.Done else ResearchPhase.Idle,
                notice = "Research stopped.",
            )
        }
    }

    fun run() {
        val snapshot = _state.value
        val topic = snapshot.query.trim()
        if (topic.isEmpty() || snapshot.isBusy) return

        runJob?.cancel()
        _state.update {
            it.copy(
                phase = ResearchPhase.GatheringSources,
                rawSources = "",
                report = "",
                error = null,
                notice = null,
            )
        }

        runJob = viewModelScope.launch {
            val args = buildJsonObject {
                put("query", topic)
                put("sources", snapshot.sourceCount)
            }
            val outcome = runCatching { researchTool.execute(args) }
                .getOrElse { ToolOutcome.Failure(it.message ?: "Research failed.") }

            when (outcome) {
                is ToolOutcome.Failure -> {
                    _state.update {
                        it.copy(
                            phase = ResearchPhase.Idle,
                            error = outcome.message,
                        )
                    }
                    return@launch
                }

                is ToolOutcome.Success -> {
                    _state.update { it.copy(rawSources = outcome.output) }
                }
            }

            val gathered = _state.value.rawSources
            val model = snapshot.models.firstOrNull { it.id == snapshot.selectedModelId }
            val resolved = model?.let { endpoints.resolve(it.endpointId) }
            if (model == null || resolved == null) {
                _state.update {
                    it.copy(
                        phase = ResearchPhase.Done,
                        report = gathered,
                        notice = "No LLM configured — showing raw source extracts.",
                    )
                }
                return@launch
            }

            _state.update { it.copy(phase = ResearchPhase.Synthesizing) }

            val request = LlmRequest(
                baseUrl = resolved.endpoint.baseUrl,
                apiKey = resolved.apiKey,
                model = model.modelId,
                providerId = resolved.endpoint.kind.id,
                messages = listOf(
                    LlmMessage(
                        role = LlmRole.System,
                        content = "You are a thorough research analyst. Synthesize a clear, structured " +
                            "Markdown report answering the user's question based strictly on the provided " +
                            "sources. Cite claims inline as [1], [2], etc., note disagreements between " +
                            "sources, and end with a Sources section listing the URLs.",
                    ),
                    LlmMessage(
                        role = LlmRole.User,
                        content = "Question: $topic\n\nSources:\n$gathered",
                    ),
                ),
            )

            val buffer = StringBuilder()
            var failure: String? = null
            llmClient.stream(request).collect { event ->
                when (event) {
                    is LlmEvent.Delta -> {
                        buffer.append(event.text)
                        _state.update { it.copy(report = buffer.toString()) }
                    }
                    is LlmEvent.FinalResponse -> {
                        buffer.clear()
                        buffer.append(event.content)
                        _state.update { it.copy(report = buffer.toString()) }
                    }
                    is LlmEvent.Failed -> failure = event.message
                    else -> Unit
                }
            }

            _state.update {
                it.copy(
                    phase = ResearchPhase.Done,
                    report = buffer.toString().ifBlank { gathered },
                    error = failure,
                )
            }
        }
    }

    fun saveToDocuments() {
        val snapshot = _state.value
        val content = snapshot.report.ifBlank { snapshot.rawSources }
        if (content.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            documentDao.upsert(
                DocumentEntity(
                    id = id,
                    title = "Research: ${snapshot.query.trim().take(80)}",
                    body = content,
                    mime = "text/markdown",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val indexed = rag.index(id)
            _state.update {
                it.copy(
                    notice = if (indexed.isSuccess) {
                        "Saved to Documents and indexed (${indexed.getOrDefault(0)} passages)."
                    } else {
                        "Saved to Documents (not indexed: ${indexed.exceptionOrNull()?.message})."
                    },
                )
            }
        }
    }

    fun saveToNotes() {
        val snapshot = _state.value
        val content = snapshot.report.ifBlank { snapshot.rawSources }
        if (content.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            noteDao.upsert(
                NoteEntity(
                    id = UUID.randomUUID().toString(),
                    title = "Research: ${snapshot.query.trim().take(80)}",
                    body = content,
                    kind = NoteKind.Text,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            _state.update { it.copy(notice = "Saved to Notes.") }
        }
    }

    fun dismissNotice() = _state.update { it.copy(error = null, notice = null) }

    override fun onCleared() {
        super.onCleared()
        runJob?.cancel()
    }
}
