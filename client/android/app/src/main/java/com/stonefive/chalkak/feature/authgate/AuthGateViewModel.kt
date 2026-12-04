package com.stonefive.chalkak.feature.authgate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class AuthGateViewModel @Inject constructor(authRepository: AuthRepository) : ViewModel() {
    private val _uiState = MutableStateFlow<AuthGateUiState>(AuthGateUiState.Loading)
    val uiState: StateFlow<AuthGateUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            authRepository.sessionState
                .collect { sessionState ->
                    _uiState.value = when (sessionState) {
                        UserSessionState.Loading -> AuthGateUiState.Loading

                        UserSessionState.SignedOut -> AuthGateUiState.LoginRequired

                        UserSessionState.Guest -> AuthGateUiState.AppAccessible

                        is UserSessionState.Authenticated -> AuthGateUiState.Authenticated

                        is UserSessionState.ReauthenticationRequired ->
                            AuthGateUiState.ReauthenticationRequired(sessionState.userId)
                    }
                }
        }
    }
}

sealed interface AuthGateUiState {
    data object Loading : AuthGateUiState

    data object LoginRequired : AuthGateUiState

    data object AppAccessible : AuthGateUiState

    data object Authenticated : AuthGateUiState

    data class ReauthenticationRequired(val userId: String) : AuthGateUiState
}
