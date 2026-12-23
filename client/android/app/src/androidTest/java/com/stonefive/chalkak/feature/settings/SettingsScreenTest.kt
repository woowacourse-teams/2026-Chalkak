package com.stonefive.chalkak.feature.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.R
import com.stonefive.chalkak.core.designsystem.component.dialog.CONFIRM_BUTTON_TEST_TAG
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun memberSeesSignatureAndAccountManagementOptions() {
        setSettingsContent(
            SettingsUiState(
                isLoggedIn = true,
                signatureUrl = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.preview_signature}",
                versionName = "1.0",
            ),
        )

        composeRule.onNodeWithText("사인 재설정").assertIsDisplayed()
        composeRule.onNodeWithText("로그아웃").assertIsDisplayed()
        composeRule.onNodeWithText("회원탈퇴").assertIsDisplayed()
        composeRule.onAllNodesWithText("로그인").assertCountEquals(0)
    }

    @Test
    fun memberOpensNotificationSettingsFromSingleEntry() {
        var clickCount = 0
        setSettingsContent(
            uiState = SettingsUiState(isLoggedIn = true, versionName = "1.0"),
            onNotificationSettingsClick = { clickCount++ },
        )

        composeRule.onAllNodesWithText("주제 알림").assertCountEquals(0)
        composeRule.onNodeWithText("알림 설정").performClick()

        assertEquals(1, clickCount)
    }

    @Test
    fun tappingChangeSignatureInvokesChangeCallback() {
        var changeClicked = false
        setSettingsContent(
            uiState = SettingsUiState(
                isLoggedIn = true,
                signatureUrl = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.preview_signature}",
                versionName = "1.0",
            ),
            onChangeSignatureClick = { changeClicked = true },
        )

        composeRule.onNodeWithText("변경하기").performClick()

        assertTrue(changeClicked)
    }

    @Test
    fun signatureLabelDoesNotInvokeChangeCallback() {
        var changeClickCount = 0
        setSettingsContent(
            uiState = SettingsUiState(isLoggedIn = true, versionName = "1.0"),
            onChangeSignatureClick = { changeClickCount++ },
        )

        composeRule
            .onNodeWithText("사인 재설정")
            .assertHasNoClickAction()
            .performTouchInput { click() }

        assertEquals(0, changeClickCount)
        composeRule
            .onNodeWithText("변경하기")
            .assertHasClickAction()
            .performTouchInput { click() }
        assertEquals(1, changeClickCount)
    }

    @Test
    fun guestSeesOnlyLoginButton() {
        var loginClicked = false
        setSettingsContent(
            uiState = SettingsUiState(
                versionName = "1.0",
            ),
            onLoginClick = { loginClicked = true },
        )

        composeRule.onNodeWithText("로그인").performClick()

        assertTrue(loginClicked)
        composeRule.onAllNodesWithText("사인 재설정").assertCountEquals(0)
        composeRule.onAllNodesWithText("로그아웃").assertCountEquals(0)
        composeRule.onAllNodesWithText("회원탈퇴").assertCountEquals(0)
        composeRule.onAllNodesWithText("기기 알림 설정").assertCountEquals(0)
        composeRule.onAllNodesWithText("알림 설정").assertCountEquals(0)
    }

    @Test
    fun tappingPrivacyPolicyRowInvokesPrivacyPolicyCallback() {
        var privacyPolicyClickCount = 0
        setSettingsContent(
            uiState = SettingsUiState(versionName = "1.0"),
            onPrivacyPolicyClick = { privacyPolicyClickCount++ },
        )

        composeRule.onNodeWithText("개인정보처리방침").performClick()

        assertEquals(1, privacyPolicyClickCount)
    }

    @Test
    fun tappingTermsRowInvokesTermsCallback() {
        var termsClickCount = 0
        setSettingsContent(
            uiState = SettingsUiState(versionName = "1.0"),
            onTermsClick = { termsClickCount++ },
        )

        composeRule.onNodeWithText("이용약관").performClick()

        assertEquals(1, termsClickCount)
    }

    @Test
    fun logoutConfirmationDialogCanBeConfirmed() {
        var confirmed = false
        setSettingsContent(
            uiState = SettingsUiState(
                isLoggedIn = true,
                versionName = "1.0",
                accountDialog = SettingsAccountDialog.LOGOUT,
            ),
            onAccountDialogConfirm = { confirmed = true },
        )

        composeRule.onNodeWithText("정말 로그아웃 하시겠습니까?").assertIsDisplayed()
        composeRule.onNodeWithTag(CONFIRM_BUTTON_TEST_TAG).performClick()

        assertTrue(confirmed)
    }

    @Test
    fun accountDeletionConfirmationDialogCanBeDismissed() {
        var dismissed = false
        setSettingsContent(
            uiState = SettingsUiState(
                isLoggedIn = true,
                versionName = "1.0",
                accountDialog = SettingsAccountDialog.WITHDRAW,
            ),
            onAccountDialogDismiss = { dismissed = true },
        )

        composeRule.onNodeWithText("계정과 게시물이 삭제되며, 삭제한 내용은 복구할 수 없어요.").assertIsDisplayed()
        composeRule.onNodeWithText("취소").performClick()

        assertTrue(dismissed)
    }

    @Test
    fun accountDeletionFinalConfirmationDialogAsksOnceMore() {
        var confirmed = false
        setSettingsContent(
            uiState = SettingsUiState(
                isLoggedIn = true,
                versionName = "1.0",
                accountDialog = SettingsAccountDialog.WITHDRAW_FINAL,
            ),
            onAccountDialogConfirm = { confirmed = true },
        )

        composeRule.onNodeWithText("정말 회원탈퇴 하시겠습니까?").assertIsDisplayed()
        composeRule.onNodeWithText("탈퇴하기").performClick()

        assertTrue(confirmed)
    }

    private fun setSettingsContent(
        uiState: SettingsUiState,
        onLoginClick: () -> Unit = {},
        onChangeSignatureClick: () -> Unit = {},
        onPrivacyPolicyClick: () -> Unit = {},
        onTermsClick: () -> Unit = {},
        onAccountDialogConfirm: () -> Unit = {},
        onAccountDialogDismiss: () -> Unit = {},
        onNotificationSettingsClick: () -> Unit = {},
    ) {
        composeRule.setContent {
            ChalkakTheme {
                SettingsScreen(
                    uiState = uiState,
                    onLoginClick = onLoginClick,
                    onChangeSignatureClick = onChangeSignatureClick,
                    onPrivacyPolicyClick = onPrivacyPolicyClick,
                    onTermsClick = onTermsClick,
                    onFeedbackClick = {},
                    onLogoutClick = {},
                    onWithdrawClick = {},
                    onAccountDialogConfirm = onAccountDialogConfirm,
                    onAccountDialogDismiss = onAccountDialogDismiss,
                    onNavigateToBottomBar = {},
                    onAddClick = {},
                    onNotificationSettingsClick = onNotificationSettingsClick,
                )
            }
        }
    }
}
