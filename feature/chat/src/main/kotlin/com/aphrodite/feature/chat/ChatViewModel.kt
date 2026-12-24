package com.aphrodite.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.entity.ChatMessageEntity
import com.aphrodite.core.database.entity.MessageRole
import com.aphrodite.core.database.entity.SessionEntity
import com.aphrodite.core.llm.LlmClient
import com.aphrodite.core.llm.ScratchpadExtractor
import com.aphrodite.core.llm.stream.LlmEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One tool invocation shown while a turn is running. */
data class ToolActivity(
    val id: String,
    val tool: String,
    val command: String,
    val output: String? = null,
    val isError: Boolean = false,
)

/** One file or image queued to go out with the next user turn. */
data class PendingAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val isImage: Boolean,
    val base64Image: String? = null,
    val extractedText: String? = null,
)

/** Everything the chat surface renders. */
data class ChatUiState(
    val sessions: List<SessionEntity> = emptyList(),
    val activeSession: SessionEntity? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val input: String = "",
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    val isDictating: Boolean = false,
    /** Answer text accumulated so far for the in-flight turn. */
    val streamingText: String = "",
    val streamingThinking: String = "",
    /** Tools the agent has called during this turn. */
    val toolActivity: List<ToolActivity> = emptyList(),
    val isStreaming: Boolean = false,
    val error: String? = null,
    val searchQuery: String = "",
    /** False until a provider is configured, so the empty state can point at Settings. */
    val hasProvider: Boolean = true,
    /** Every discovered model, free ones first. */
    val allModels: List<com.aphrodite.core.database.entity.ModelEntity> = emptyList(),
    val allEndpoints: List<com.aphrodite.core.database.entity.ModelEndpointEntity> = emptyList(),
    val showModelPicker: Boolean = false,
    val modelQuery: String = "",
) {
    val canSend: Boolean get() = !isStreaming && (input.isNotBlank() || pendingAttachments.isNotEmpty())

    /** The model the active session will use. */
    val currentModel: String? get() = activeSession?.model

    /** Models after applying the picker's filter. */
    val visibleModels: List<com.aphrodite.core.database.entity.ModelEntity>
        get() = if (modelQuery.isBlank()) {
            allModels
        } else {
            allModels.filter { it.modelId.contains(modelQuery, ignoreCase = true) }
        }

    /** Sessions after applying the search box, which filters locally. */
    val visibleSessions: List<SessionEntity>
        get() = if (searchQuery.isBlank()) {
            sessions
        } else {
            sessions.filter { session ->
                session.name.contains(searchQuery, ignoreCase = true) ||
                    session.folder?.contains(searchQuery, ignoreCase = true) == true
            }
        }
}

/**
 * Drives one conversation at a time.
 *
 * The transcript shown while a reply streams is the accumulated text rather than the database
 * rows, so the partial answer appears immediately and is only committed once the provider
 * finishes.
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val repository: ChatRepository,
    private val agent: com.aphrodite.core.llm.agent.AgentLoop,
    private val speech: com.aphrodite.core.voice.TextToSpeechEngine,
    private val dictation: com.aphrodite.core.voice.DictationEngine,
    private val uploadDao: com.aphrodite.core.database.dao.UploadDao,
    private val preferences: com.aphrodite.core.datastore.PreferencesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var streamJob: Job? = null
    private var messagesJob: Job? = null
    private var dictationJob: Job? = null
    private var observedSessionId: String? = null

    init {
        viewModelScope.launch {
            repository.observeHasProvider().collect { hasProvider ->
                _state.update { it.copy(hasProvider = hasProvider) }
            }
        }
        viewModelScope.launch {
            repository.observeAllModels().collect { models ->
                _state.update { it.copy(allModels = models) }
            }
        }
        viewModelScope.launch {
            repository.observeEndpoints().collect { endpoints ->
                _state.update { it.copy(allEndpoints = endpoints) }
            }
        }
        viewModelScope.launch {
            repository.observeSessions().collect { sessions ->
                val previousActiveId = _state.value.activeSession?.id
                val active = sessions.firstOrNull { it.id == previousActiveId } ?: sessions.firstOrNull()
                _state.update { it.copy(sessions = sessions, activeSession = active) }

                // Follow the active session when the list changes underneath us, but do not
                // resubscribe when the same session is re-emitted.
                active?.let { session ->
                    if (observedSessionId != session.id) observeMessages(session.id)
                }
            }
        }
    }

    fun onInputChange(value: String) = _state.update { it.copy(input = value, error = null) }

    fun attachFile(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val meta = com.aphrodite.core.media.MediaImportHelper.inspect(context, uri)
            val mime = meta.mimeType.orEmpty()
            val name = meta.displayName ?: "attachment"

            if (mime.startsWith("image/")) {
                val copied = com.aphrodite.core.media.MediaImportHelper.copyToStorage(context, uri, "chat_uploads")
                copied.onFailure { err ->
                    _state.update { it.copy(error = err.message ?: "Could not attach image.") }
                }.onSuccess { file ->
                    val encoded = encodeImageForVision(file)
                    if (encoded == null) {
                        _state.update { it.copy(error = "Could not decode image $name.") }
                        return@onSuccess
                    }
                    val (b64, w, h) = encoded
                    val id = java.util.UUID.randomUUID().toString()
                    uploadDao.upsert(
                        com.aphrodite.core.database.entity.UploadEntity(
                            id = id,
                            name = name,
                            mime = "image/jpeg",
                            size = file.length(),
                            localPath = file.absolutePath,
                            sha256 = id,
                            width = w,
                            height = h,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    _state.update {
                        it.copy(
                            pendingAttachments = it.pendingAttachments + PendingAttachment(
                                id = id,
                                name = name,
                                mimeType = "image/jpeg",
                                isImage = true,
                                base64Image = b64,
                            ),
                            error = null,
                        )
                    }
                }
            } else {
                val extracted = com.aphrodite.core.media.DocumentTextExtractor.extractFromUri(context, uri)
                extracted.onFailure { err ->
                    _state.update { it.copy(error = err.message ?: "Could not extract text from $name.") }
                }.onSuccess { doc ->
                    _state.update {
                        it.copy(
                            pendingAttachments = it.pendingAttachments + PendingAttachment(
                                id = java.util.UUID.randomUUID().toString(),
                                name = doc.sourceFileName ?: doc.title,
                                mimeType = doc.mimeType,
                                isImage = false,
                                extractedText = doc.text.take(24_000),
                            ),
                            error = null,
                        )
                    }
                }
            }
        }
    }

    fun removeAttachment(id: String) = _state.update { current ->
        current.copy(pendingAttachments = current.pendingAttachments.filterNot { it.id == id })
    }

    fun toggleDictation() {
        if (_state.value.isDictating) {
            dictationJob?.cancel()
            dictationJob = null
            _state.update { it.copy(isDictating = false) }
            return
        }
        if (!dictation.available) {
            _state.update { it.copy(error = "Speech recognition is not available on this device.") }
            return
        }
        if (!dictation.hasPermission) {
            _state.update { it.copy(error = "Grant microphone permission in Speech or Android Settings to dictate.") }
            return
        }
        val baseInput = _state.value.input.trimEnd()
        _state.update { it.copy(isDictating = true, error = null) }
        dictationJob = viewModelScope.launch {
            val lang = preferences.preferences.first().dictationLanguage
            val locale = if (lang.isNotBlank()) java.util.Locale.forLanguageTag(lang) else java.util.Locale.getDefault()
            dictation.listen(locale).collect { event ->
                when (event) {
                    is com.aphrodite.core.voice.DictationEvent.Partial -> {
                        val combined = listOf(baseInput, event.text).filter { it.isNotBlank() }.joinToString(" ")
                        _state.update { it.copy(input = combined) }
                    }
                    is com.aphrodite.core.voice.DictationEvent.Final -> {
                        val combined = listOf(baseInput, event.text).filter { it.isNotBlank() }.joinToString(" ")
                        _state.update { it.copy(input = combined, isDictating = false) }
                    }
                    is com.aphrodite.core.voice.DictationEvent.Failed -> {
                        _state.update { it.copy(isDictating = false, error = event.message) }
                    }
                }
            }
            _state.update { it.copy(isDictating = false) }
        }
    }

    private fun encodeImageForVision(file: java.io.File): Triple<String, Int, Int>? = runCatching {
        val original = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: return@runCatching null
        val maxEdge = 1600
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(original.width, original.height).coerceAtLeast(1))
        val scaled = if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(
                original,
                (original.width * scale).toInt().coerceAtLeast(1),
                (original.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            original
        }
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
        val w = scaled.width
        val h = scaled.height
        if (scaled !== original) scaled.recycle()
        original.recycle()
        Triple(java.util.Base64.getEncoder().encodeToString(out.toByteArray()), w, h)
    }.getOrNull()

    fun onSearchChange(value: String) = _state.update { it.copy(searchQuery = value) }

    fun toggleModelPicker() = _state.update {
        it.copy(showModelPicker = !it.showModelPicker, modelQuery = "")
    }

    fun onModelQueryChange(value: String) = _state.update { it.copy(modelQuery = value) }

    /** Points the active session at a different model. */
    fun selectModel(endpointId: String, modelId: String) {
        val session = _state.value.activeSession ?: return
        viewModelScope.launch { repository.setSessionModel(session.id, modelId, endpointId) }
        _state.update { it.copy(showModelPicker = false, modelQuery = "", error = null) }
    }

    fun selectSession(sessionId: String) {
        if (_state.value.activeSession?.id == sessionId) return
        stopStreaming()
        val session = _state.value.sessions.firstOrNull { it.id == sessionId } ?: return
        _state.update { it.copy(activeSession = session, streamingText = "", streamingThinking = "", error = null) }
        observeMessages(sessionId)
    }

    fun newSession() {
        stopStreaming()
        viewModelScope.launch {
            val selection = repository.defaultSelection()
            val session = repository.createSession(
                model = selection?.second,
                endpointId = selection?.first,
            )
            _state.update { it.copy(activeSession = session, error = null) }
            observeMessages(session.id)
        }
    }

    fun renameSession(sessionId: String, name: String) {
        viewModelScope.launch { repository.renameSession(sessionId, name) }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            if (_state.value.activeSession?.id == sessionId) {
                stopStreaming()
                _state.update { it.copy(activeSession = null, messages = emptyList()) }
            }
            repository.deleteSession(sessionId)
        }
    }

    fun archiveSession(sessionId: String, archived: Boolean) {
        viewModelScope.launch { repository.setArchived(sessionId, archived) }
    }

    fun clearMessages() {
        val sessionId = _state.value.activeSession?.id ?: return
        viewModelScope.launch { repository.clearMessages(sessionId) }
    }

    /** Sends the composer contents and any attached files/images as the next turn. */
    fun send() {
        val session = _state.value.activeSession ?: return
        val rawText = _state.value.input.trim()
        val attachments = _state.value.pendingAttachments
        if ((rawText.isEmpty() && attachments.isEmpty()) || _state.value.isStreaming) return

        if (session.endpointId == null || session.model == null) {
            _state.update { it.copy(error = "Choose a model before sending. Add a provider in Settings.") }
            return
        }

        dictationJob?.cancel()
        dictationJob = null

        val composedText = buildString {
            if (rawText.isNotBlank()) append(rawText)
            val textFiles = attachments.filter { !it.isImage && !it.extractedText.isNullOrBlank() }
            textFiles.forEach { file ->
                if (isNotEmpty()) append("\n\n")
                append("[Attached file: ${file.name}]\n")
                append(file.extractedText)
            }
            val images = attachments.filter { it.isImage }
            if (images.isNotEmpty() && isBlank()) {
                append(images.joinToString(", ") { "[Image: ${it.name}]" })
            }
        }

        val imageBlocks = attachments
            .filter { it.isImage && !it.base64Image.isNullOrBlank() }
            .map {
                com.aphrodite.core.llm.model.ContentBlock.Image(
                    mimeType = it.mimeType,
                    base64 = it.base64Image,
                )
            }

        _state.update {
            it.copy(
                input = "",
                pendingAttachments = emptyList(),
                isDictating = false,
                isStreaming = true,
                streamingText = "",
                streamingThinking = "",
                toolActivity = emptyList(),
                error = null,
            )
        }

        streamJob = viewModelScope.launch {
            repository.append(session.id, MessageRole.User, composedText)

            val request = repository.buildRequest(
                sessionId = session.id,
                extraBlocksForLastUser = imageBlocks,
            )
            if (request == null) {
                _state.update { it.copy(isStreaming = false, error = "Could not build the request for this model") }
                return@launch
            }

            val answer = StringBuilder()
            val thinking = StringBuilder()
            var failure: String? = null

            // Read once, before the turn: a 401 later should say whether a key went out.
            val keyWasSent = repository.endpointHasKey(session.endpointId)

            agent.run(request).collect { event ->
                when (event) {
                    is LlmEvent.Delta -> {
                        answer.append(event.text)
                        _state.update {
                            it.copy(streamingText = ScratchpadExtractor.visibleOnly(answer.toString()))
                        }
                    }

                    is LlmEvent.Thinking -> {
                        thinking.append(event.text)
                        _state.update { it.copy(streamingThinking = thinking.toString()) }
                    }

                    is LlmEvent.FinalResponse -> {
                        // A complete replacement supersedes whatever was streamed.
                        answer.clear()
                        answer.append(event.content)
                        _state.update {
                            it.copy(streamingText = ScratchpadExtractor.visibleOnly(answer.toString()))
                        }
                    }

                    is LlmEvent.ToolStarted -> _state.update { current ->
                        current.copy(
                            toolActivity = current.toolActivity + ToolActivity(
                                id = event.callId,
                                tool = event.tool,
                                command = event.command,
                            ),
                        )
                    }

                    is LlmEvent.ToolOutput -> _state.update { current ->
                        current.copy(
                            toolActivity = current.toolActivity.map { activity ->
                                if (activity.id == event.callId) {
                                    activity.copy(
                                        output = event.output,
                                        isError = (event.exitCode ?: 0) != 0,
                                    )
                                } else {
                                    activity
                                }
                            },
                        )
                    }

                    is LlmEvent.AgentStep -> {
                        // A new round supersedes the previous one's prose. Without this the
                        // visible answer accumulates every round's text, so "I need to look this
                        // up" ends up prefixed onto the real answer.
                        answer.clear()
                        _state.update { it.copy(streamingText = "") }
                    }

                    is LlmEvent.Metrics -> {
                        val tokens = event.usage.totalTokens
                        if (tokens > 0) repository.recordUsage(session.id, tokens, 0.0)
                    }

                    is LlmEvent.Failed -> failure = describeFailure(event, keyWasSent)

                    LlmEvent.Cancelled -> failure = null

                    else -> Unit
                }
            }

            // The constitution asks the model to think in <scratchpad> and <reflection> tags.
            // Those are working notes, so they are lifted out of the reply and into the
            // collapsible reasoning panel rather than rendered as the answer.
            val parsed = ScratchpadExtractor.parse(answer.toString())
            val combinedThinking = listOfNotNull(
                thinking.toString().ifBlank { null },
                parsed.working.ifBlank { null },
            ).joinToString("\n\n")

            when {
                parsed.visible.isNotBlank() -> {
                    repository.append(
                        sessionId = session.id,
                        role = MessageRole.Assistant,
                        content = parsed.visible,
                        thinking = combinedThinking.ifBlank { null },
                        model = request.model,
                    )
                    speakIfEnabled(parsed.visible)
                }
                failure != null -> {
                    _state.update { it.copy(error = failure) }
                }
                else -> _state.update { it.copy(error = "The model returned nothing") }
            }

            _state.update { it.copy(isStreaming = false, streamingText = "", streamingThinking = "") }
        }
    }

    /**
     * Reads a finished answer aloud when the user has asked for it.
     *
     * Settings are re-read per answer rather than cached, so changing the voice or rate in the
     * speech screen applies to the next answer without restarting anything.
     */
    private fun speakIfEnabled(markdown: String) {
        viewModelScope.launch {
            val saved = preferences.preferences.first()
            if (!saved.speakReplies) return@launch
            speech.selectVoice(saved.speechVoice)
            speech.configure(saved.speechRate, saved.speechPitch)
            speech.speak(com.aphrodite.core.voice.SpeechText.forReading(markdown))
        }
    }

    /** Stops the in-flight turn, keeping whatever the model had produced so far. */
    fun stopStreaming() {
        streamJob?.cancel()
        streamJob = null
        val session = _state.value.activeSession
        val partial = _state.value.streamingText
        if (session != null && partial.isNotBlank()) {
            viewModelScope.launch {
                repository.append(session.id, MessageRole.Assistant, partial)
            }
        }
        _state.update { it.copy(isStreaming = false, streamingText = "", streamingThinking = "") }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    fun retryLast() {
        val messages = _state.value.messages
        val lastUser = messages.lastOrNull { it.role == MessageRole.User } ?: return
        val sessionId = _state.value.activeSession?.id ?: return
        viewModelScope.launch {
            repository.truncateFrom(sessionId, lastUser.id)
            _state.update { it.copy(input = lastUser.content) }
            send()
        }
    }

    /**
     * Turns a provider failure into something actionable.
     *
     * A 401 from a provider reads like a broken app. The app knows whether it actually sent a
     * key, so the message says which of the two situations this is: nothing was sent, or
     * something was sent and rejected.
     */
    private fun describeFailure(event: LlmEvent.Failed, keyWasSent: Boolean): String =
        when (event.status) {
            401, 403 -> if (keyWasSent) {
                "The provider rejected the API key that was sent. It is present on the device, " +
                    "so it is probably invalid, expired, or has no credit. Check it in " +
                    "Settings → Providers, or regenerate it on the provider's site."
            } else {
                "No API key is stored for this provider, so none was sent. Open " +
                    "Settings → Providers, edit the endpoint and paste the key — the row should " +
                    "then say \"Key stored\"."
            }
            404 -> "The provider has no such model or endpoint. Check the base URL and the model name."
            429 -> "The provider is rate limiting. Wait a moment and try again."
            in 500..599 -> "The provider is having trouble (HTTP ${event.status}). Try again shortly."
            else -> event.message
        }

    private fun observeMessages(sessionId: String) {
        messagesJob?.cancel()
        observedSessionId = sessionId
        messagesJob = viewModelScope.launch {
            repository.observeMessages(sessionId).collect { messages ->
                if (_state.value.activeSession?.id == sessionId) {
                    _state.update { it.copy(messages = messages) }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        streamJob?.cancel()
        messagesJob?.cancel()
    }
}
