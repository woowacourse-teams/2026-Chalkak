package com.stonefive.chalkak.feature.settings

import com.stonefive.chalkak.core.ui.UiMessage

data class SettingsUiState(
    val isLoading: Boolean = false,
    val isLoggedIn: Boolean = false,
    val isAccountActionInProgress: Boolean = false,
    val signatureUrl: String? = null,
    val versionName: String,
    val accountDialog: SettingsAccountDialog? = null,
    val pendingMessage: UiMessage? = null,
)

enum class SettingsAccountDialog {
    LOGOUT,
    WITHDRAW,

    /** 회원탈퇴 첫 확인 뒤에 한 번 더 묻는 최종 확인. 여기서 확인해야 탈퇴 API를 호출한다. */
    WITHDRAW_FINAL,
}
