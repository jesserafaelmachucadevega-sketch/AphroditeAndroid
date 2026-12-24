package com.aphrodite.feature.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.common.result.AppResult
import com.aphrodite.core.database.dao.DocumentDao
import com.aphrodite.core.database.dao.ModelDao
import com.aphrodite.core.database.dao.ModelEndpointDao
import com.aphrodite.core.database.dao.NoteDao
import com.aphrodite.core.database.dao.SessionDao
import com.aphrodite.core.database.entity.UserProfileEntity
import com.aphrodite.core.database.entity.UserRole
import com.aphrodite.core.security.SecretStore
import com.aphrodite.feature.auth.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NewProfileDraft(
    val username: String = "",
    val displayName: String = "",
    val password: String = "",
    val isOwner: Boolean = false,
)

data class AdminDiagnostics(
    val sessionCount: Int = 0,
    val noteCount: Int = 0,
    val documentCount: Int = 0,
    val endpointCount: Int = 0,
    val modelCount: Int = 0,
    val secretCount: Int = 0,
)

data class AdminUiState(
    val profiles: List<UserProfileEntity> = emptyList(),
    val activeUserId: String? = null,
    val diagnostics: AdminDiagnostics = AdminDiagnostics(),
    val newProfile: NewProfileDraft? = null,
    val confirmClearSecrets: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

/**
 * Local device administration: multi-profile management, workspace storage counts,
 * encrypted secret vault count & wipe, and session lock.
 */
@HiltViewModel
class AdminViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val secretStore: SecretStore,
    private val backupManager: WorkspaceBackupManager,
    private val sessionDao: SessionDao,
    private val noteDao: NoteDao,
    private val documentDao: DocumentDao,
    private val endpointDao: ModelEndpointDao,
    private val modelDao: ModelDao,
) : ViewModel() {

    private val _state = MutableStateFlow(AdminUiState())
    val state: StateFlow<AdminUiState> = _state.asStateFlow()

    fun exportBackup(uri: android.net.Uri) {
        viewModelScope.launch {
            backupManager.exportToUri(uri)
                .onSuccess { count ->
                    _state.update {
                        it.copy(notice = "Exported $count records to backup JSON (secrets excluded).", error = null)
                    }
                }
                .onFailure { err ->
                    _state.update { it.copy(error = err.message ?: "Backup export failed.") }
                }
        }
    }

    fun importBackup(uri: android.net.Uri) {
        viewModelScope.launch {
            backupManager.importFromUri(uri)
                .onSuccess { count ->
                    _state.update {
                        it.copy(notice = "Restored $count records from backup JSON.", error = null)
                    }
                    refreshDiagnostics()
                }
                .onFailure { err ->
                    _state.update { it.copy(error = err.message ?: "Backup import failed.") }
                }
        }
    }

    init {
        viewModelScope.launch {
            authRepository.observeProfiles().collect { profiles ->
                _state.update { it.copy(profiles = profiles) }
            }
        }
        viewModelScope.launch {
            authRepository.observeSession().collect { session ->
                _state.update { it.copy(activeUserId = session?.userId) }
            }
        }
        refreshDiagnostics()
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            val diag = AdminDiagnostics(
                sessionCount = runCatching { sessionDao.observeActive().first().size }.getOrDefault(0),
                noteCount = runCatching { noteDao.observeActive().first().size }.getOrDefault(0),
                documentCount = runCatching { documentDao.all().size }.getOrDefault(0),
                endpointCount = runCatching { endpointDao.observeAll().first().size }.getOrDefault(0),
                modelCount = runCatching { modelDao.observeAll().first().size }.getOrDefault(0),
                secretCount = runCatching { secretStore.references().size }.getOrDefault(0),
            )
            _state.update { it.copy(diagnostics = diag) }
        }
    }

    fun startAddProfile() = _state.update {
        it.copy(newProfile = NewProfileDraft(), error = null, notice = null)
    }

    fun onNewProfileChange(draft: NewProfileDraft) = _state.update { it.copy(newProfile = draft) }

    fun cancelAddProfile() = _state.update { it.copy(newProfile = null) }

    fun createProfile() {
        val draft = _state.value.newProfile ?: return
        viewModelScope.launch {
            val role = if (draft.isOwner) UserRole.Owner else UserRole.Member
            when (
                val result = authRepository.createProfile(
                    username = draft.username,
                    displayName = draft.displayName,
                    password = draft.password,
                    role = role,
                )
            ) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        newProfile = null,
                        notice = "Created profile \"${result.value.displayName}\".",
                        error = null,
                    )
                }

                is AppResult.Failure -> _state.update {
                    it.copy(error = result.error.message)
                }
            }
        }
    }

    fun toggleRole(profile: UserProfileEntity) {
        viewModelScope.launch {
            val next = if (profile.role == UserRole.Owner) UserRole.Member else UserRole.Owner
            if (profile.role == UserRole.Owner && _state.value.profiles.count { it.role == UserRole.Owner } <= 1) {
                _state.update { it.copy(error = "At least one owner profile must remain.") }
                return@launch
            }
            authRepository.renameProfile(profile.id, profile.displayName, next, profile.avatarColor)
            _state.update { it.copy(notice = "${profile.displayName} is now ${next.name}.", error = null) }
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            when (val result = authRepository.deleteProfile(profileId)) {
                is AppResult.Success -> _state.update { it.copy(notice = "Profile removed.", error = null) }
                is AppResult.Failure -> _state.update { it.copy(error = result.error.message) }
            }
        }
    }

    fun lockNow() {
        viewModelScope.launch { authRepository.logout() }
    }

    fun requestClearSecrets() = _state.update { it.copy(confirmClearSecrets = true) }

    fun cancelClearSecrets() = _state.update { it.copy(confirmClearSecrets = false) }

    fun confirmClearSecrets() {
        viewModelScope.launch {
            secretStore.clear()
            _state.update {
                it.copy(
                    confirmClearSecrets = false,
                    notice = "All encrypted credentials cleared from Keystore vault.",
                )
            }
            refreshDiagnostics()
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }
}
