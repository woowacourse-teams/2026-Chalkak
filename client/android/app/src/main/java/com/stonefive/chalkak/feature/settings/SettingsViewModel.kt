package com.stonefive.chalkak.feature.settings

import android.os.SystemClock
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
    // 다이얼로그가 뜬 뒤 지난 시간을 재는 시계. 기기 시간 변경에 흔들리지 않게 부팅 후 경과 시간을 쓴다.
    private val nowMillis: () -> Long,
) : ViewModel() {
    @Inject
    constructor(
        authRepository: AuthRepository,
        userRepository: UserRepository,
    ) : this(
        authRepository = authRepository,
        userRepository = userRepository,
        versionName = BuildConfig.VERSION_NAME,
        nowMillis = SystemClock::elapsedRealtime,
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
    private var withdrawFinalShownAtMillis = 0L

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
            SettingsAccountDialog.WITHDRAW -> {
                withdrawFinalShownAtMillis = nowMillis()
                _uiState.update { it.copy(accountDialog = SettingsAccountDialog.WITHDRAW_FINAL) }
            }

            SettingsAccountDialog.WITHDRAW_FINAL -> {
                // 최종 확인은 첫 확인과 같은 다이얼로그에서 문구만 바뀌어 확인 버튼 위치가 같다.
                // 첫 확인을 빠르게 두 번 누른 탭이 최종 확인으로 들어가지 않게, 뜬 직후의 확인은 무시한다(#1122).
                if (nowMillis() - withdrawFinalShownAtMillis < WITHDRAW_FINAL_CONFIRM_DELAY_MILLIS) return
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

// 최종 문구를 읽고 누르는 사람은 기다리지 않을 만큼 짧고, 연달아 두 번 누른 탭은 걸러낼 만큼 긴 시간.
private const val WITHDRAW_FINAL_CONFIRM_DELAY_MILLIS = 500L
