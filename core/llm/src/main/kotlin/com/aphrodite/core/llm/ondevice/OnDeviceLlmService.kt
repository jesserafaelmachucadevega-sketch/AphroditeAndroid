package com.aphrodite.core.llm.ondevice

import com.aphrodite.core.database.dao.LocalModelDao
import com.aphrodite.core.database.dao.ModelDao
import com.aphrodite.core.database.dao.ModelEndpointDao
import com.aphrodite.core.database.entity.LocalModelStatus
import com.aphrodite.core.database.entity.ModelEndpointEntity
import com.aphrodite.core.database.entity.ModelEntity
import com.aphrodite.core.database.entity.ProviderKind
import com.aphrodite.core.llm.model.LlmMessage
import com.aphrodite.core.llm.model.LlmRequest
import com.aphrodite.core.llm.model.LlmRole
import com.aphrodite.core.llm.stream.LlmEvent
import com.aphrodite.inference.llama.LlamaEngine
import com.aphrodite.inference.llama.LlamaInspector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges [LlamaEngine] into the app's [com.aphrodite.core.llm.LlmClient] and model registry.
 *
 * Manages a single active GGUF model in memory (switching models unloads the previous weights
 * cleanly) and mirrors ready [com.aphrodite.core.database.entity.LocalModelEntity] records into
 * the `on-device` [ModelEndpointEntity] so downloaded GGUFs appear directly in Chat, Compare,
 * Research, and Tasks.
 */
@Singleton
class OnDeviceLlmService @Inject constructor(
    private val localModelDao: LocalModelDao,
    private val endpointDao: ModelEndpointDao,
    private val modelDao: ModelDao,
) {
    private val mutex = Mutex()
    private val engine = LlamaEngine()
    private var loadedPath: String? = null

    val isNativeAvailable: Boolean get() = LlamaInspector.isAvailable

    /** Mirrors ready local GGUF models into the standard ModelEndpoint/Model tables. */
    suspend fun syncRegistry() = withContext(Dispatchers.IO) {
        val ready = localModelDao.observeAll().first()
            .filter { it.status == LocalModelStatus.Ready && File(it.path).exists() }

        if (ready.isEmpty()) {
            // Leave no orphan models if every GGUF was deleted.
            modelDao.deleteForEndpoint(ON_DEVICE_ENDPOINT_ID)
            return@withContext
        }

        val now = System.currentTimeMillis()
        val existingEndpoint = endpointDao.getById(ON_DEVICE_ENDPOINT_ID)
        if (existingEndpoint == null) {
            endpointDao.upsert(
                ModelEndpointEntity(
                    id = ON_DEVICE_ENDPOINT_ID,
                    name = "On this device (GGUF)",
                    kind = ProviderKind.OnDevice,
                    baseUrl = "local://gguf",
                    supportsTools = true,
                    supportsVision = false,
                    supportsReasoning = false,
                    supportsStreaming = true,
                    enabled = true,
                    sortOrder = -1,
                    createdAt = now,
                ),
            )
        }

        val entities = ready.map { local ->
            ModelEntity(
                id = "$ON_DEVICE_ENDPOINT_ID:${local.id}",
                endpointId = ON_DEVICE_ENDPOINT_ID,
                modelId = local.id,
                displayName = "${local.name} (On-Device)",
                contextLength = local.contextLength ?: DEFAULT_CONTEXT,
                tools = true,
                discoveredAt = local.updatedAt,
            )
        }
        modelDao.deleteForEndpoint(ON_DEVICE_ENDPOINT_ID)
        modelDao.upsertAll(entities)
    }

    /** Streams a completion from the requested local GGUF model. */
    fun stream(request: LlmRequest): Flow<LlmEvent> = channelFlow {
        val local = localModelDao.getById(request.model)
            ?: localModelDao.observeAll().first().firstOrNull {
                it.name.equals(request.model, ignoreCase = true) ||
                    it.fileName.equals(request.model, ignoreCase = true)
            }

        if (local == null || local.status != LocalModelStatus.Ready) {
            send(LlmEvent.Failed("On-device model \"${request.model}\" is not ready. Check Cookbook."))
            return@channelFlow
        }

        val file = File(local.path)
        if (!file.exists()) {
            send(LlmEvent.Failed("Model file is missing from device storage (${local.fileName})."))
            return@channelFlow
        }

        if (!LlamaInspector.isAvailable) {
            send(
                LlmEvent.Failed(
                    "The native llama.cpp engine is not packaged for this device ABI. " +
                        "Run scripts/fetch-llama.sh before building the APK, or connect Ollama/LM Studio in Settings → Providers.",
                ),
            )
            return@channelFlow
        }

        try {
            mutex.withLock {
                if (loadedPath != file.absolutePath || !engine.isLoaded) {
                    val ctx = (local.contextLength ?: DEFAULT_CONTEXT).coerceIn(1024, MAX_MOBILE_CONTEXT)
                    val loaded = engine.load(file.absolutePath, contextSize = ctx)
                    if (loaded.isFailure) {
                        send(LlmEvent.Failed(loaded.exceptionOrNull()?.message ?: "Failed to load GGUF model."))
                        return@withLock
                    }
                    loadedPath = file.absolutePath
                }

                val prompt = formatChatPrompt(request.messages)
                val maxTokens = (request.settings.maxOutputTokens ?: 768).coerceIn(32, 4096)
                val temperature = (request.settings.temperature ?: 0.7).toFloat().coerceIn(0f, 2f)
                val topP = (request.settings.topP ?: 0.95).toFloat().coerceIn(0.05f, 1f)

                engine.generate(
                    prompt = prompt,
                    maxTokens = maxTokens,
                    temperature = temperature,
                    topP = topP,
                    onToken = { piece ->
                        if (piece.isNotEmpty()) {
                            trySend(LlmEvent.Delta(piece))
                        }
                    },
                )
                send(LlmEvent.Completed)
            }
        } catch (e: CancellationException) {
            send(LlmEvent.Cancelled)
            throw e
        } catch (e: Exception) {
            send(LlmEvent.Failed(e.message ?: "On-device generation failed."))
        }
    }.flowOn(Dispatchers.IO)

    /** Releases the currently loaded native model & KV cache from RAM. */
    suspend fun unload() {
        mutex.withLock {
            engine.close()
            loadedPath = null
        }
    }

    companion object {
        const val ON_DEVICE_ENDPOINT_ID = "on-device-gguf"
        private const val DEFAULT_CONTEXT = 4096
        private const val MAX_MOBILE_CONTEXT = 8192

        /** Formats a multi-turn conversation using ChatML delimiters understood by modern GGUFs. */
        internal fun formatChatPrompt(messages: List<LlmMessage>): String = buildString {
            for (msg in messages) {
                val role = when (msg.role) {
                    LlmRole.System -> "system"
                    LlmRole.User -> "user"
                    LlmRole.Assistant -> "assistant"
                    LlmRole.Tool -> "tool"
                }
                val body = msg.text.ifBlank { msg.content }
                if (body.isBlank()) continue
                append("<|im_start|>").append(role).append('\n')
                append(body.trim()).append("\n<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }
    }
}
