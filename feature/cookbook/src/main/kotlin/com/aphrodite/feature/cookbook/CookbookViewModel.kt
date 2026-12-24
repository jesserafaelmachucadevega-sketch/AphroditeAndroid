package com.aphrodite.feature.cookbook

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.dao.LocalModelDao
import com.aphrodite.core.database.entity.LocalModelEntity
import com.aphrodite.core.database.entity.LocalModelStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class CookbookUiState(
    val models: List<LocalModelEntity> = emptyList(),
    val storageUsed: Long = 0,
    val hardware: DeviceHardwareProfile = DeviceHardwareProfile(),
    val url: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
) {
    val readyCount: Int get() = models.count { it.status == LocalModelStatus.Ready }
}

/**
 * On-device GGUF model manager with hardware RAM/storage fit detection and live registration into
 * [com.aphrodite.core.llm.ondevice.OnDeviceLlmService] so downloaded models appear in Chat.
 */
@HiltViewModel
class CookbookViewModel @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val dao: LocalModelDao,
    private val repository: LocalModelRepository,
    private val onDevice: com.aphrodite.core.llm.ondevice.OnDeviceLlmService,
) : ViewModel() {

    private val _state = MutableStateFlow(CookbookUiState(hardware = DeviceHardwareProfile.detect(context)))
    val state: StateFlow<CookbookUiState> = _state.asStateFlow()

    private val downloads = mutableMapOf<String, Job>()

    init {
        viewModelScope.launch {
            dao.observeAll().collect { models ->
                _state.update { it.copy(models = models, hardware = DeviceHardwareProfile.detect(context)) }
                runCatching { onDevice.syncRegistry() }
            }
        }
        viewModelScope.launch {
            dao.observeTotalSize().collect { total -> _state.update { it.copy(storageUsed = total) } }
        }
        // A download cannot survive the process, so anything left mid-flight is stale. Saying so is
        // better than showing a progress bar that will never move.
        viewModelScope.launch {
            dao.failAllIncomplete(
                "Interrupted. Start it again to resume from where it stopped.",
                System.currentTimeMillis(),
            )
        }
    }

    fun onUrlChange(url: String) = _state.update { it.copy(url = url, error = null) }

    fun addFromUrl() {
        val url = _state.value.url.trim()
        if (url.isBlank()) {
            _state.update { it.copy(error = "Paste a link to a .gguf file.") }
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            _state.update { it.copy(error = "That does not look like a web address.") }
            return
        }

        val fileName = url.substringBefore('?').substringAfterLast('/')
        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            _state.update { it.copy(error = "The link must point at a .gguf file.") }
            return
        }

        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            dao.upsert(
                LocalModelEntity(
                    id = id,
                    name = fileName.removeSuffix(".gguf"),
                    fileName = fileName,
                    path = java.io.File(repository.modelsDirectory, fileName).absolutePath,
                    sizeBytes = 0,
                    status = LocalModelStatus.Downloading,
                    sourceUrl = url,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        _state.update { it.copy(url = "", busy = true) }

        downloads[id] = viewModelScope.launch {
            val result = repository.download(id, url)
            if (result.isSuccess) runCatching { onDevice.syncRegistry() }
            _state.update {
                it.copy(
                    busy = downloads.values.any { job -> job.isActive },
                    error = result.exceptionOrNull()?.message,
                    notice = if (result.isSuccess) "Downloaded and added to Chat's model picker." else null,
                )
            }
            downloads.remove(id)
        }
    }

    fun importFrom(uri: Uri, name: String?) {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = repository.import(uri, name)
            if (result.isSuccess) runCatching { onDevice.syncRegistry() }
            _state.update {
                it.copy(
                    busy = false,
                    error = result.exceptionOrNull()?.message,
                    notice = result.getOrNull()?.let { "Imported and added to Chat's model picker." },
                )
            }
        }
    }

    fun delete(model: LocalModelEntity) {
        downloads[model.id]?.cancel()
        downloads.remove(model.id)
        viewModelScope.launch {
            onDevice.unload()
            repository.delete(model)
            dao.delete(model.id)
            runCatching { onDevice.syncRegistry() }
            _state.update { it.copy(notice = "Removed ${model.name}.") }
        }
    }

    fun cancelDownload(model: LocalModelEntity) {
        downloads[model.id]?.cancel()
        downloads.remove(model.id)
        viewModelScope.launch {
            dao.finish(
                model.id,
                LocalModelStatus.Failed,
                model.sizeBytes,
                model.downloadedBytes,
                "Cancelled.",
                System.currentTimeMillis(),
            )
        }
        _state.update { it.copy(notice = "Download cancelled. Starting it again resumes.") }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }
}
