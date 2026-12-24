package com.aphrodite.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.common.result.AppResult
import com.aphrodite.core.database.entity.UserProfileEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which surface the auth flow is showing. */
enum class AuthStage { Loading, Setup, Login, TotpChallenge, Unlocked }

data class AuthUiState(
    val stage: AuthStage = AuthStage.Loading,
    val username: String = "",
    val displayName: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val totpCode: String = "",
    val error: String? = null,
    val busy: Boolean = false,
    val profiles: List<UserProfileEntity> = emptyList(),
    val activeProfile: UserProfileEntity? = null,
    val showPassword: Boolean = false,
) {
    /** The profile currently selected on the Login screen, if any. */
    val selectedLoginProfile: UserProfileEntity?
        get() = profiles.firstOrNull { it.username.equals(username.trim(), ignoreCase = true) }

    /** True when the selected profile on the Login screen has biometric unlock turned on. */
    val biometricEnabledForSelected: Boolean
        get() = stage == AuthStage.Login && selectedLoginProfile?.biometricEnabled == true

    val canSubmit: Boolean
        get() = !busy && when (stage) {
            AuthStage.Setup -> username.isNotBlank() && password.length >= AuthRepository.MIN_PASSWORD_LENGTH
            AuthStage.Login -> username.isNotBlank() && password.isNotEmpty()
            AuthStage.TotpChallenge -> totpCode.length >= 6
            else -> false
        }
}

/** State for the in-app Account & Security settings panel. */
data class AccountSecurityUiState(
    val username: String = "",
    val displayName: String = "",
    val roleLabel: String = "",
    val totpEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val enrolmentSecret: String? = null,
    val enrolmentUri: String? = null,
    val enrolmentConfirmCode: String = "",
    val visibleBackupCodes: List<String> = emptyList(),
    val disableTotpPassword: String = "",
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmNewPassword: String = "",
    val error: String? = null,
    val notice: String? = null,
)

/**
 * Drives both the lock/sign-in flow and in-app security management (biometric unlock,
 * TOTP two-factor enrolment/confirmation/backup codes, and password changes).
 */
@HiltViewModel
class AuthViewModel @Inject constructor(
    private val repository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    private val _security = MutableStateFlow(AccountSecurityUiState())
    val security: StateFlow<AccountSecurityUiState> = _security.asStateFlow()

    private var pendingTotpProfileId: String? = null

    init {
        viewModelScope.launch {
            repository.observeNeedsSetup().collect { needsSetup ->
                if (_state.value.stage == AuthStage.Unlocked) return@collect
                if (needsSetup) {
                    _state.update { it.copy(stage = AuthStage.Setup) }
                } else {
                    val profiles = repository.profiles()
                    _state.update { current ->
                        current.copy(
                            stage = AuthStage.Login,
                            profiles = profiles,
                            username = current.username.ifEmpty { profiles.firstOrNull()?.username.orEmpty() },
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.observeProfiles().collect { profiles ->
                val activeId = _state.value.activeProfile?.id
                val updatedActive = activeId?.let { id -> profiles.firstOrNull { it.id == id } }
                _state.update { current ->
                    current.copy(
                        profiles = profiles,
                        activeProfile = updatedActive ?: current.activeProfile,
                    )
                }
                updatedActive?.let(::syncSecurityProfile)
            }
        }
        viewModelScope.launch {
            repository.observeSession().collect { session ->
                if (session == null) {
                    if (_state.value.stage == AuthStage.Unlocked) {
                        val profiles = repository.profiles()
                        _state.update {
                            it.copy(
                                stage = AuthStage.Login,
                                profiles = profiles,
                                password = "",
                                totpCode = "",
                                busy = false,
                            )
                        }
                    }
                    return@collect
                }
                val expiresAt = session.expiresAt
                val expired = expiresAt != null && expiresAt <= System.currentTimeMillis()
                if (!expired) {
                    val profile = repository.profile(session.userId)
                    _state.update { it.copy(stage = AuthStage.Unlocked, activeProfile = profile, busy = false) }
                    profile?.let(::syncSecurityProfile)
                } else if (_state.value.stage == AuthStage.Unlocked) {
                    _state.update { it.copy(stage = AuthStage.Login, password = "", totpCode = "", busy = false) }
                }
            }
        }
    }

    private fun syncSecurityProfile(profile: UserProfileEntity) {
        _security.update {
            it.copy(
                username = profile.username,
                displayName = profile.displayName,
                roleLabel = profile.role.name,
                totpEnabled = profile.totpEnabled,
                biometricEnabled = profile.biometricEnabled,
            )
        }
    }

    fun onUsernameChange(value: String) = _state.update { it.copy(username = value, error = null) }

    fun onDisplayNameChange(value: String) = _state.update { it.copy(displayName = value, error = null) }

    fun onPasswordChange(value: String) = _state.update { it.copy(password = value, error = null) }

    fun onConfirmPasswordChange(value: String) = _state.update { it.copy(confirmPassword = value, error = null) }

    fun onTotpCodeChange(value: String) =
        _state.update { it.copy(totpCode = value.filter { c -> c.isLetterOrDigit() || c == '-' }.take(12), error = null) }

    fun togglePasswordVisibility() = _state.update { it.copy(showPassword = !it.showPassword) }

    fun switchToSetup() = _state.update { it.copy(stage = AuthStage.Setup, error = null) }

    fun switchToLogin() = _state.update {
        it.copy(stage = AuthStage.Login, error = null, password = "", confirmPassword = "", totpCode = "")
    }

    fun selectProfile(username: String) = _state.update { it.copy(username = username, error = null) }

    /** Unlocks the currently selected profile after a successful hardware [BiometricPrompt]. */
    fun unlockWithBiometric() {
        val profile = _state.value.selectedLoginProfile ?: return
        if (!profile.biometricEnabled) return
        viewModelScope.launch { repository.openSession(profile.id) }
    }

    fun onBiometricError(message: String) = _state.update { it.copy(error = message) }

    /** Runs whichever action the current stage calls for. */
    fun submit() {
        when (_state.value.stage) {
            AuthStage.Setup -> createProfile()
            AuthStage.Login -> signIn()
            AuthStage.TotpChallenge -> submitTotp()
            else -> Unit
        }
    }

    private fun createProfile() {
        val snapshot = _state.value
        if (snapshot.password != snapshot.confirmPassword) {
            _state.update { it.copy(error = "The two passwords do not match") }
            return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.createProfile(snapshot.username, snapshot.displayName, snapshot.password)) {
                is AppResult.Success -> repository.openSession(result.value.id)
                is AppResult.Failure ->
                    _state.update { it.copy(busy = false, error = result.error.message) }
            }
        }
    }

    private fun signIn() {
        val snapshot = _state.value
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.login(snapshot.username, snapshot.password)) {
                is AppResult.Success -> when (val outcome = result.value) {
                    is LoginOutcome.Success -> repository.openSession(outcome.profile.id)
                    is LoginOutcome.RequiresTotp -> {
                        pendingTotpProfileId = outcome.profile.id
                        _state.update {
                            it.copy(
                                busy = false,
                                stage = AuthStage.TotpChallenge,
                                totpCode = "",
                                password = "",
                                activeProfile = outcome.profile,
                            )
                        }
                    }
                }
                is AppResult.Failure ->
                    _state.update { it.copy(busy = false, error = result.error.message) }
            }
        }
    }

    private fun submitTotp() {
        val profileId = pendingTotpProfileId ?: return
        val code = _state.value.totpCode
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.completeTotp(profileId, code)) {
                is AppResult.Success -> {
                    pendingTotpProfileId = null
                    repository.openSession(profileId)
                }
                is AppResult.Failure -> _state.update {
                    it.copy(busy = false, totpCode = "", error = result.error.message)
                }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch { repository.logout() }
    }

    // ── Account & Security management (wired into Settings → Security) ───────

    fun setBiometricEnabled(enabled: Boolean) {
        val profileId = _state.value.activeProfile?.id ?: return
        viewModelScope.launch {
            repository.setBiometricEnabled(profileId, enabled)
            _security.update {
                it.copy(
                    biometricEnabled = enabled,
                    notice = if (enabled) "Biometric unlock enabled for this profile." else "Biometric unlock disabled.",
                    error = null,
                )
            }
        }
    }

    fun startTotpEnrolment() {
        val profileId = _state.value.activeProfile?.id ?: return
        viewModelScope.launch {
            when (val result = repository.beginTotpEnrolment(profileId)) {
                is AppResult.Success -> _security.update {
                    it.copy(
                        enrolmentSecret = result.value.secret,
                        enrolmentUri = result.value.provisioningUri,
                        enrolmentConfirmCode = "",
                        visibleBackupCodes = result.value.backupCodes,
                        notice = "Add the secret to your authenticator app, save the backup codes, then enter the 6-digit code to activate 2FA.",
                        error = null,
                    )
                }
                is AppResult.Failure -> _security.update { it.copy(error = result.error.message) }
            }
        }
    }

    fun onEnrolmentCodeChange(value: String) = _security.update {
        it.copy(enrolmentConfirmCode = value.filter(Char::isDigit).take(6), error = null)
    }

    fun confirmTotpEnrolment() {
        val profileId = _state.value.activeProfile?.id ?: return
        val code = _security.value.enrolmentConfirmCode
        viewModelScope.launch {
            when (val result = repository.confirmTotp(profileId, code)) {
                is AppResult.Success -> _security.update {
                    it.copy(
                        totpEnabled = true,
                        enrolmentSecret = null,
                        enrolmentUri = null,
                        enrolmentConfirmCode = "",
                        notice = "Two-factor authentication is now enabled.",
                        error = null,
                    )
                }
                is AppResult.Failure -> _security.update { it.copy(error = result.error.message) }
            }
        }
    }

    fun cancelTotpEnrolment() = _security.update {
        it.copy(enrolmentSecret = null, enrolmentUri = null, enrolmentConfirmCode = "", error = null)
    }

    fun regenerateBackupCodes() {
        val profileId = _state.value.activeProfile?.id ?: return
        viewModelScope.launch {
            when (val result = repository.regenerateBackupCodes(profileId)) {
                is AppResult.Success -> _security.update {
                    it.copy(
                        visibleBackupCodes = result.value,
                        notice = "Generated ${result.value.size} new backup codes. Previous codes are invalidated.",
                        error = null,
                    )
                }
                is AppResult.Failure -> _security.update { it.copy(error = result.error.message) }
            }
        }
    }

    fun onDisableTotpPasswordChange(value: String) = _security.update {
        it.copy(disableTotpPassword = value, error = null)
    }

    fun disableTotp() {
        val profileId = _state.value.activeProfile?.id ?: return
        val password = _security.value.disableTotpPassword
        viewModelScope.launch {
            when (val result = repository.disableTotp(profileId, password)) {
                is AppResult.Success -> _security.update {
                    it.copy(
                        totpEnabled = false,
                        disableTotpPassword = "",
                        visibleBackupCodes = emptyList(),
                        notice = "Two-factor authentication disabled.",
                        error = null,
                    )
                }
                is AppResult.Failure -> _security.update { it.copy(error = result.error.message) }
            }
        }
    }

    fun onCurrentPasswordChange(value: String) = _security.update { it.copy(currentPassword = value, error = null) }
    fun onNewPasswordChange(value: String) = _security.update { it.copy(newPassword = value, error = null) }
    fun onConfirmNewPasswordChange(value: String) = _security.update { it.copy(confirmNewPassword = value, error = null) }

    fun changePassword() {
        val profileId = _state.value.activeProfile?.id ?: return
        val s = _security.value
        if (s.newPassword != s.confirmNewPassword) {
            _security.update { it.copy(error = "The new passwords do not match.") }
            return
        }
        viewModelScope.launch {
            when (val result = repository.changePassword(profileId, s.currentPassword, s.newPassword)) {
                is AppResult.Success -> _security.update {
                    it.copy(
                        currentPassword = "",
                        newPassword = "",
                        confirmNewPassword = "",
                        notice = "Password updated.",
                        error = null,
                    )
                }
                is AppResult.Failure -> _security.update { it.copy(error = result.error.message) }
            }
        }
    }

    fun dismissSecurityMessage() = _security.update { it.copy(error = null, notice = null) }
}
