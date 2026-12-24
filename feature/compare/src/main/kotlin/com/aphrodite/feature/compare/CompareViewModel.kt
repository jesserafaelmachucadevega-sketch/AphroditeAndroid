package com.aphrodite.feature.compare

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.dao.ModelDao
import com.aphrodite.core.database.entity.ModelEntity
import com.aphrodite.core.llm.EndpointRepository
import com.aphrodite.core.llm.LlmClient
import com.aphrodite.core.llm.model.LlmMessage
import com.aphrodite.core.llm.model.LlmRequest
import com.aphrodite.core.llm.model.LlmRole
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where one model's answer to the shared prompt has got to. */
enum class RunStatus { Running, Done, Failed }

data class CompareRun(
    val modelKey: String,
    val label: String,
    val blindAlias: String,
    val endpointName: String,
    val status: RunStatus = RunStatus.Running,
    val text: String = "",
    val error: String? = null,
    val elapsedMs: Long = 0,
    val tokens: Long = 0,
    val costUsd: Double = 0.0,
)

/** One selectable model, flattened for the picker. */
data class ModelChoice(
    val key: String,
    val label: String,
    val endpointName: String,
)

data class CompareUiState(
    val prompt: String = "",
    val choices: List<ModelChoice> = emptyList(),
    val selected: List<String> = emptyList(),
    val runs: List<CompareRun> = emptyList(),
    val blindMode: Boolean = false,
    val revealed: Boolean = true,
    val winnerKey: String? = null,
    /** Cumulative wins by model display label across this session's votes. */
    val scoreboard: Map<String, Int> = emptyMap(),
    val running: Boolean = false,
    val error: String? = null,
) {
    /** Three is the practical limit: past that the columns are too narrow to read. */
    val canRun: Boolean
        get() = !running && prompt.isNotBlank() && selected.size in 2..MAX_MODELS

    val canVote: Boolean
        get() = !running && winnerKey == null && runs.size >= 2 && runs.all { it.status != RunStatus.Running }

    companion object {
        const val MAX_MODELS = 3
    }
}

/**
 * Runs one prompt concurrently against 2–3 models with optional Blind Mode (shuffled anonymous
 * panes), winner voting, and a cumulative session scoreboard.
 */
@HiltViewModel
class CompareViewModel @Inject constructor(
    private val models: ModelDao,
    private val endpoints: EndpointRepository,
    private val client: LlmClient,
) : ViewModel() {

    private val _state = MutableStateFlow(CompareUiState())
    val state: StateFlow<CompareUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            models.observeAll().collect { list ->
                _state.update { current ->
                    val choices = list.map { it.toChoice() }
                    current.copy(
                        choices = choices,
                        selected = current.selected.filter { key -> choices.any { it.key == key } },
                    )
                }
            }
        }
    }

    private fun ModelEntity.toChoice() = ModelChoice(
        key = id,
        label = displayName ?: modelId,
        endpointName = endpointId,
    )

    fun onPromptChange(prompt: String) = _state.update { it.copy(prompt = prompt) }

    fun toggleBlindMode(enabled: Boolean) = _state.update {
        it.copy(blindMode = enabled, revealed = !enabled || it.winnerKey != null)
    }

    fun reveal() = _state.update { it.copy(revealed = true) }

    fun vote(modelKey: String) {
        val current = _state.value
        if (!current.canVote) return
        val winner = current.runs.firstOrNull { it.modelKey == modelKey } ?: return
        val updatedScore = current.scoreboard.toMutableMap().apply {
            put(winner.label, (get(winner.label) ?: 0) + 1)
        }
        _state.update {
            it.copy(
                winnerKey = modelKey,
                revealed = true,
                scoreboard = updatedScore,
            )
        }
    }

    fun resetScoreboard() = _state.update { it.copy(scoreboard = emptyMap()) }

    fun toggleModel(key: String) {
        _state.update { current ->
            val selected = when {
                key in current.selected -> current.selected - key
                current.selected.size >= CompareUiState.MAX_MODELS -> current.selected
                else -> current.selected + key
            }
            current.copy(selected = selected, error = null)
        }
    }

    fun clearResults() = _state.update {
        it.copy(runs = emptyList(), winnerKey = null, revealed = !it.blindMode, error = null)
    }

    fun run() {
        val current = _state.value
        if (!current.canRun) return
        val prompt = current.prompt.trim()

        val chosen = current.choices.filter { it.key in current.selected }
        val ordered = if (current.blindMode) chosen.shuffled() else chosen
        val aliases = listOf("Model A", "Model B", "Model C")

        _state.update { state ->
            state.copy(
                running = true,
                winnerKey = null,
                revealed = !state.blindMode,
                error = null,
                runs = ordered.mapIndexed { index, choice ->
                    CompareRun(
                        modelKey = choice.key,
                        label = choice.label,
                        blindAlias = aliases.getOrElse(index) { "Model ${index + 1}" },
                        endpointName = endpointOf(choice.key),
                    )
                },
            )
        }

        viewModelScope.launch {
            val rows = models.observeAll().first()
            ordered.forEach { choice ->
                val entity = rows.firstOrNull { it.id == choice.key }
                if (entity == null) {
                    finish(choice.key, error = "That model is no longer available.")
                    return@forEach
                }
                launch { runOne(entity, prompt) }
            }
        }
    }

    private fun endpointOf(modelId: String): String =
        _state.value.choices.firstOrNull { it.key == modelId }?.endpointName.orEmpty()

    private suspend fun runOne(entity: ModelEntity, prompt: String) {
        val started = System.currentTimeMillis()
        val endpoint = endpoints.observeEnabledEndpoints().first().firstOrNull { it.id == entity.endpointId }
        if (endpoint == null) {
            finish(entity.id, error = "The endpoint for this model is disabled or missing.")
            return
        }

        val request = LlmRequest(
            baseUrl = endpoint.baseUrl,
            apiKey = endpoint.apiKeyRef?.let { endpoints.resolve(endpoint.id)?.apiKey },
            model = entity.modelId,
            providerId = endpoint.kind.id,
            messages = listOf(LlmMessage(role = LlmRole.User, content = prompt)),
        )

        runCatching { client.complete(request) }
            .onSuccess { result ->
                _state.update { state ->
                    val updated = state.runs.map { run ->
                        if (run.modelKey != entity.id) {
                            run
                        } else {
                            run.copy(
                                status = RunStatus.Done,
                                text = result.content.ifBlank { "(empty reply)" },
                                elapsedMs = System.currentTimeMillis() - started,
                                tokens = result.usage.totalTokens.toLong(),
                                costUsd = result.estimatedCostUsd,
                            )
                        }
                    }
                    state.copy(
                        runs = updated,
                        running = updated.any { it.status == RunStatus.Running },
                    )
                }
            }
            .onFailure { error ->
                finish(entity.id, error = error.message ?: "The request failed.")
            }
    }

    private fun finish(modelKey: String, error: String?) {
        _state.update { state ->
            val runs = state.runs.map { run ->
                if (run.modelKey == modelKey && run.status == RunStatus.Running) {
                    run.copy(status = RunStatus.Failed, error = error)
                } else {
                    run
                }
            }
            state.copy(runs = runs, running = runs.any { it.status == RunStatus.Running })
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }
}
