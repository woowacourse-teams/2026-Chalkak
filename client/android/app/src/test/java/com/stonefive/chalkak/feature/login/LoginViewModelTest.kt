package com.stonefive.chalkak.feature.login

import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.RecordingCrashReporter
import com.stonefive.chalkak.core.notification.NotificationPushData
import com.stonefive.chalkak.core.notification.PendingNotificationNavigationStore
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.SocialAuthFailure
import com.stonefive.chalkak.domain.model.SocialLoginProvider
import com.stonefive.chalkak.domain.model.SocialLoginResult
import com.stonefive.chalkak.domain.model.SocialSignUpResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LoginViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeLoginRepository()
    private val pendingNotificationNavigation = PendingNotificationNavigationStore()
    private val crashReporter = RecordingCrashReporter()
    private val viewModel = LoginViewModel(
        authRepository = repository,
        pendingNotificationNavigation = pendingNotificationNavigation,
        crashReporter = crashReporter,
    )

    @Test
    fun `기존 회원 로그인 성공 시 인증 세션으로 전환한다`() = runTest {
        repository.loginResult = SocialLoginResult.LoginSuccess("user-id")

        viewModel.login(SocialLoginProvider.GOOGLE, "id-token", "raw-google-nonce")

        assertEquals(UserSessionState.Authenticated("user-id"), repository.sessionState.value)
        assertEquals("id-token", repository.idToken)
        assertEquals("raw-google-nonce", repository.rawNonce)
        assertEquals(LoginStatus.Authenticated, viewModel.uiState.value.status)
    }

    @Test
    fun `신규 회원이면 회원가입 필요 상태를 제공한다`() = runTest {
        repository.loginResult = SocialLoginResult.SignUpRequired

        viewModel.login(SocialLoginProvider.GOOGLE, "id-token", "raw-google-nonce")

        assertEquals(LoginStatus.SignUpRequired, viewModel.uiState.value.status)

        viewModel.signUpRequiredHandled()

        assertEquals(LoginStatus.Idle, viewModel.uiState.value.status)
    }

    @Test
    fun `Google 자격 증명 요청이 취소되면 재시도 가능한 상태로 돌아간다`() {
        assertTrue(viewModel.startCredentialRequest(SocialLoginProvider.GOOGLE))
        assertEquals(LoginStatus.Loading, viewModel.uiState.value.status)

        viewModel.credentialRequestCancelled()

        assertEquals(LoginStatus.Idle, viewModel.uiState.value.status)
        assertTrue(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `Kakao 자격 증명 요청이 취소되면 재시도 가능한 상태로 돌아간다`() {
        assertTrue(viewModel.startCredentialRequest(SocialLoginProvider.KAKAO))
        assertEquals(LoginStatus.Loading, viewModel.uiState.value.status)
        assertEquals(SocialLoginProvider.KAKAO, viewModel.uiState.value.activeProvider)

        viewModel.credentialRequestCancelled()

        assertEquals(LoginStatus.Idle, viewModel.uiState.value.status)
        assertEquals(null, viewModel.uiState.value.activeProvider)
        assertTrue(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `Kakao 로그인은 provider와 idToken을 repository로 전달한다`() = runTest {
        repository.loginResult = SocialLoginResult.LoginSuccess("user-id")

        viewModel.login(SocialLoginProvider.KAKAO, "kakao-id-token", "raw-kakao-nonce")

        assertEquals(SocialLoginProvider.KAKAO, repository.provider)
        assertEquals("kakao-id-token", repository.idToken)
        assertEquals("raw-kakao-nonce", repository.rawNonce)
        assertEquals(LoginStatus.Authenticated, viewModel.uiState.value.status)
    }

    @Test
    fun `백엔드 인증 실패를 사용자 메시지로 변환한다`() = runTest {
        repository.loginResult = SocialLoginResult.Failure(SocialAuthFailure.UNAUTHORIZED)

        viewModel.login(SocialLoginProvider.GOOGLE, "id-token", "raw-google-nonce")

        assertEquals(
            "Google 계정을 확인할 수 없어요. 다시 시도해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertEquals(LoginStatus.Idle, viewModel.uiState.value.status)
        assertTrue(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `로그인 중 예상 못한 오류는 login 흐름으로 보내고 메시지는 그대로 보여 준다`() = runTest {
        // Given  로그인 요청이 예상 못한 오류를 던진다
        // When   소셜 로그인을 한다
        // Then   오류 1건이 login으로 기록되고, 실패 메시지는 지금과 같다 (#1107 TC 1)
        val error = IllegalStateException("unexpected")
        repository.loginError = error

        viewModel.login(SocialLoginProvider.GOOGLE, "id-token", "raw-google-nonce")

        assertEquals(listOf(error to CrashFlow.Login), crashReporter.nonFatals)
        assertEquals(
            "로그인하지 못했어요. 다시 시도해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `비회원 진입 중 예상 못한 오류는 guest_entry 흐름으로 보낸다`() = runTest {
        // Given  비회원 진입이 예상 못한 오류를 던진다
        // When   비회원으로 계속한다
        // Then   오류 1건이 guest_entry로 기록된다 (#1107 TC 1)
        val error = IllegalStateException("unexpected")
        repository.guestError = error

        viewModel.continueAsGuest()

        assertEquals(listOf(error to CrashFlow.GuestEntry), crashReporter.nonFatals)
    }

    @Test
    fun `네트워크 없음으로 로그인이 실패하면 보내지 않는다`() = runTest {
        // Given  로그인 결과가 네트워크 없음 실패
        // When   소셜 로그인을 한다
        // Then   기록 0건 (#1107 TC 2)
        repository.loginResult = SocialLoginResult.Failure(SocialAuthFailure.NETWORK_UNAVAILABLE)

        viewModel.login(SocialLoginProvider.GOOGLE, "id-token", "raw-google-nonce")

        assertEquals(emptyList<Pair<Throwable, CrashFlow>>(), crashReporter.nonFatals)
    }

    @Test
    fun `Kakao 백엔드 인증 실패를 카카오 사용자 메시지로 변환한다`() = runTest {
        repository.loginResult = SocialLoginResult.Failure(SocialAuthFailure.UNAUTHORIZED)

        viewModel.login(SocialLoginProvider.KAKAO, "id-token", "raw-kakao-nonce")

        assertEquals(
            "카카오 계정을 확인할 수 없어요. 다시 시도해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertEquals(LoginStatus.Idle, viewModel.uiState.value.status)
    }

    @Test
    fun `같은 문구가 다시 발생해도 새 ID를 만들고 이전 consume은 최신 메시지를 지우지 않는다`() {
        viewModel.credentialRequestFailed("동일한 오류")
        val first = viewModel.uiState.value.pendingMessage as UiMessage.Toast

        viewModel.credentialRequestFailed("동일한 오류")
        val second = viewModel.uiState.value.pendingMessage as UiMessage.Toast

        assertTrue(first.id != second.id)

        viewModel.onMessageShown(first.id)
        assertEquals(second, viewModel.uiState.value.pendingMessage)

        viewModel.onMessageShown(second.id)
        assertEquals(null, viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `비회원으로 계속하면 게스트 세션으로 전환한다`() = runTest {
        viewModel.continueAsGuest()

        assertEquals(UserSessionState.Guest, repository.sessionState.value)
        assertEquals(LoginStatus.GuestAccessGranted, viewModel.uiState.value.status)
    }

    @Test
    fun `알림을 열려고 로그인 화면에 왔다가 비회원으로 계속하면 기다리던 알림을 버린다`() = runTest {
        // Given  로그인해야 열 수 있는 알림이 기다리고 있다
        pendingNotificationNavigation.enqueue(
            NotificationPushData("event", null, null, null, null, screen = "chalkak://screen/record"),
        )

        // When   비회원으로 계속한다
        viewModel.continueAsGuest()

        // Then   기다리던 알림이 없다(둘러보기 화면에서 다시 로그인 화면으로 보내지 않는다)
        assertNull(pendingNotificationNavigation.pending.value)
    }
}

private class FakeLoginRepository : AuthRepository {
    var loginResult: SocialLoginResult = SocialLoginResult.SignUpRequired
    var loginError: Throwable? = null
    var guestError: Throwable? = null
    var provider: SocialLoginProvider? = null
    var idToken: String? = null
    var rawNonce: String? = null

    private val mutableSessionState = MutableStateFlow<UserSessionState>(UserSessionState.SignedOut)
    override val sessionState: StateFlow<UserSessionState> = mutableSessionState

    override suspend fun login(
        provider: SocialLoginProvider,
        idToken: String,
        rawNonce: String,
    ): SocialLoginResult {
        this.provider = provider
        this.idToken = idToken
        this.rawNonce = rawNonce
        loginError?.let { throw it }
        if (loginResult is SocialLoginResult.LoginSuccess) {
            mutableSessionState.value = UserSessionState.Authenticated(
                (loginResult as SocialLoginResult.LoginSuccess).userId,
            )
        }
        return loginResult
    }

    override suspend fun completeSocialSignUp(signaturePng: ByteArray): SocialSignUpResult = error("Not used")

    override suspend fun continueAsGuest() {
        guestError?.let { throw it }
        mutableSessionState.value = UserSessionState.Guest
    }

    override suspend fun logout() = Unit
}
