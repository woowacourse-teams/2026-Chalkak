package com.stonefive.chalkak.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.UserProfileLoadException
import com.stonefive.chalkak.domain.model.UserProfileLoadFailure
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.UserRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    versionName: String,
) : ViewModel() {
    @Inject
    constructor(
        authRepository: AuthRepository,
        userRepository: UserRepository,
    ) : this(
        authRepository = authRepository,
        userRepository = userRepository,
        versionName = BuildConfig.VERSION_NAME,
    )

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            isLoading = true,
            versionName = versionName,
        ),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()
    private var nextMessageId = 0L
    private var signatureLoadJob: Job? = null

    fun startLogin() {
        viewModelScope.launch {
            authRepository.logout()
        }
    }

    fun showLogoutDialog() {
        _uiState.update { it.copy(accountDialog = SettingsAccountDialog.LOGOUT) }
    }

    fun showWithdrawDialog() {
        _uiState.update { it.copy(accountDialog = SettingsAccountDialog.WITHDRAW) }
    }

    fun applySignatureUpdate(signatureUrl: String) {
        val pendingMessage = nextToast("사인 반영까지 시간이 좀 걸릴 수 있어요!")
        _uiState.update {
            it.copy(
                signatureUrl = signatureUrl,
                pendingMessage = pendingMessage,
            )
        }
    }

    fun dismissAccountDialog() {
        _uiState.update { it.copy(accountDialog = null) }
    }

    fun onMessageShown(messageId: Long) {
        _uiState.update { state ->
            if (state.pendingMessage?.id == messageId) {
                state.copy(pendingMessage = null)
            } else {
                state
            }
        }
    }

    fun confirmAccountAction() {
        val accountDialog = _uiState.value.accountDialog ?: return

        when (accountDialog) {
            SettingsAccountDialog.LOGOUT -> {
                dismissAccountDialog()
                clearProfile(authRepository::logout)
            }

            // 첫 확인에서는 탈퇴하지 않고 최종 확인 다이얼로그로 넘어간다.
            SettingsAccountDialog.WITHDRAW -> _uiState.update {
                it.copy(accountDialog = SettingsAccountDialog.WITHDRAW_FINAL)
            }

            SettingsAccountDialog.WITHDRAW_FINAL -> {
                dismissAccountDialog()
                clearProfile(userRepository::withdraw)
            }
        }
    }

    private fun clearProfile(block: suspend () -> Unit) {
        if (_uiState.value.isAccountActionInProgress) return

        _uiState.update { it.copy(isAccountActionInProgress = true) }

        viewModelScope.launch {
            try {
                block()
                _uiState.update {
                    it.copy(
                        isLoggedIn = false,
                        isAccountActionInProgress = false,
                        signatureUrl = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val pendingMessage = nextToast(ACCOUNT_ACTION_ERROR_MESSAGE)
                _uiState.update {
                    it.copy(
                        isAccountActionInProgress = false,
                        pendingMessage = pendingMessage,
                    )
                }
            }
        }
    }

    fun refreshSignature() {
        if (signatureLoadJob?.isActive == true) return

        signatureLoadJob = viewModelScope.launch {
            if (authRepository.sessionState.value !is UserSessionState.Authenticated) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoggedIn = false,
                        signatureUrl = null,
                    )
                }
                return@launch
            }

            try {
                val profile = userRepository.getMySignature()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoggedIn = true,
                        signatureUrl = profile.signatureThumbnailUrl,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: UserProfileLoadException) {
                if (error.reason == UserProfileLoadFailure.UNAUTHORIZED) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoggedIn = false,
                            signatureUrl = null,
                        )
                    }
                } else {
                    val pendingMessage = nextToast(SIGNATURE_LOAD_ERROR_MESSAGE)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoggedIn = true,
                            pendingMessage = pendingMessage,
                        )
                    }
                }
            } catch (error: Exception) {
                val pendingMessage = nextToast(SIGNATURE_LOAD_ERROR_MESSAGE)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoggedIn = true,
                        pendingMessage = pendingMessage,
                    )
                }
            }
        }
    }

    private fun nextToast(text: String): UiMessage.Toast = UiMessage.Toast(
        id = nextMessageId++,
        text = text,
    )
}

private const val SIGNATURE_LOAD_ERROR_MESSAGE = "사인을 불러오지 못했어요. 다시 시도해 주세요."
private const val ACCOUNT_ACTION_ERROR_MESSAGE = "요청을 처리하지 못했어요. 다시 시도해 주세요."
