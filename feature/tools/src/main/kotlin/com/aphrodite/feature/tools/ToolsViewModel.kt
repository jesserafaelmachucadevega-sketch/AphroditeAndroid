package com.aphrodite.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.llm.agent.Tool
import com.aphrodite.core.llm.agent.ToolOutcome
import com.aphrodite.core.llm.agent.ToolRegistry
import com.aphrodite.core.llm.tools.WebSearchService
import com.aphrodite.core.security.SecretStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject

/** Flattened descriptor of one tool registered in [ToolRegistry]. */
data class ToolItem(
    val name: String,
    val description: String,
    val whenToUse: String,
    val schemaJson: String,
    val sampleArgsJson: String,
    val isMcp: Boolean,
)

data class ToolsUiState(
    val tools: List<ToolItem> = emptyList(),
    val query: String = "",
    val selectedName: String? = null,
    val argumentsJson: String = "{}",
    val running: Boolean = false,
    val lastOutput: String? = null,
    val lastFailed: Boolean = false,
    val lastDurationMs: Long? = null,
    val hasBraveKey: Boolean = false,
    val braveKeyInput: String = "",
    val error: String? = null,
    val notice: String? = null,
) {
    val visible: List<ToolItem>
        get() = if (query.isBlank()) tools else tools.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.description.contains(query, ignoreCase = true)
        }

    val selectedTool: ToolItem?
        get() = selectedName?.let { name -> tools.firstOrNull { it.name == name } }
}

/**
 * Interactive tool inspector, runner, and Brave Search key manager.
 *
 * Exposes every built-in and MCP tool currently available in [ToolRegistry] so users can inspect
 * schemas, test invocations directly, and configure web search credentials.
 */
@HiltViewModel
class ToolsViewModel @Inject constructor(
    private val registry: ToolRegistry,
    private val secretStore: SecretStore,
) : ViewModel() {

    private val _state = MutableStateFlow(ToolsUiState())
    val state: StateFlow<ToolsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val builtInNames = setOf(
                "web_search", "fetch_url", "current_time", "calculate",
                "search_documents", "save_memory", "search_memory", "load_skill", "research",
                "list_notes", "create_note", "list_calendar_events", "create_calendar_event",
                "search_contacts", "create_contact", "list_tasks", "create_task", "youtube_transcript",
            )
            val items = registry.tools.map { tool ->
                ToolItem(
                    name = tool.name,
                    description = tool.description,
                    whenToUse = tool.whenToUse,
                    schemaJson = PRETTY_JSON.encodeToString(JsonObject.serializer(), tool.parameters),
                    sampleArgsJson = sampleArgsFor(tool),
                    isMcp = tool.name !in builtInNames,
                )
            }
            val hasKey = secretStore.contains(WebSearchService.BRAVE_KEY_REF)
            _state.update { current ->
                current.copy(
                    tools = items,
                    hasBraveKey = hasKey,
                )
            }
        }
    }

    fun onQueryChange(value: String) = _state.update { it.copy(query = value) }

    fun select(name: String) {
        val item = _state.value.tools.firstOrNull { it.name == name } ?: return
        _state.update {
            it.copy(
                selectedName = name,
                argumentsJson = item.sampleArgsJson,
                lastOutput = null,
                lastFailed = false,
                lastDurationMs = null,
                error = null,
            )
        }
    }

    fun clearSelection() = _state.update { it.copy(selectedName = null) }

    fun onArgumentsChange(value: String) = _state.update { it.copy(argumentsJson = value, error = null) }

    fun runSelected() {
        val name = _state.value.selectedName ?: return
        val tool = registry.find(name) ?: run {
            _state.update { it.copy(error = "Tool \"$name\" is no longer registered.") }
            return
        }
        val parsed = runCatching {
            JSON.parseToJsonElement(_state.value.argumentsJson.ifBlank { "{}" }).jsonObject
        }.getOrElse { error ->
            _state.update { it.copy(error = "Invalid JSON arguments: ${error.message}") }
            return
        }

        _state.update { it.copy(running = true, error = null, lastOutput = null) }
        viewModelScope.launch {
            val start = System.currentTimeMillis()
            val outcome = runCatching { tool.execute(parsed) }
                .getOrElse { ToolOutcome.Failure(it.message ?: "Execution failed.") }
            val elapsed = System.currentTimeMillis() - start

            when (outcome) {
                is ToolOutcome.Success -> _state.update {
                    it.copy(
                        running = false,
                        lastOutput = outcome.output,
                        lastFailed = false,
                        lastDurationMs = elapsed,
                    )
                }

                is ToolOutcome.Failure -> _state.update {
                    it.copy(
                        running = false,
                        lastOutput = buildString {
                            append(outcome.message)
                            outcome.hint?.let { hint -> append("\nHint: ").append(hint) }
                        },
                        lastFailed = true,
                        lastDurationMs = elapsed,
                    )
                }
            }
        }
    }

    fun onBraveKeyChange(value: String) = _state.update { it.copy(braveKeyInput = value) }

    fun saveBraveKey() {
        val key = _state.value.braveKeyInput.trim()
        if (key.isEmpty()) return
        viewModelScope.launch {
            secretStore.put(WebSearchService.BRAVE_KEY_REF, key)
            _state.update {
                it.copy(
                    hasBraveKey = true,
                    braveKeyInput = "",
                    notice = "Brave Search API key saved (encrypted).",
                    error = null,
                )
            }
        }
    }

    fun clearBraveKey() {
        viewModelScope.launch {
            secretStore.remove(WebSearchService.BRAVE_KEY_REF)
            _state.update {
                it.copy(
                    hasBraveKey = false,
                    braveKeyInput = "",
                    notice = "Brave key removed. Web search will use DuckDuckGo fallback.",
                )
            }
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }

    private fun sampleArgsFor(tool: Tool): String {
        val props = tool.parameters["properties"]?.jsonObject ?: return "{}"
        val template = buildJsonObject {
            for ((key, value) in props) {
                val type = runCatching { value.jsonObject["type"]?.jsonPrimitive?.content }.getOrNull()
                when (type) {
                    "integer" -> put(key, 5)
                    "number" -> put(key, 1.0)
                    "boolean" -> put(key, false)
                    else -> put(key, "")
                }
            }
        }
        return PRETTY_JSON.encodeToString(JsonObject.serializer(), template)
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
        val PRETTY_JSON = Json { prettyPrint = true; ignoreUnknownKeys = true }
    }
}
