import Foundation
import Testing
@testable import chalkak

@MainActor
struct LoginViewModelTests {
    @Test("Google ID 토큰을 백엔드 로그인 요청으로 전달한다")
    func loginForwardsProviderAndToken() async throws {
        let repository = MockAuthRepository(loginResult: .authenticated(userID: "user-1"))
        let viewModel = LoginViewModel(
            authRepository: repository,
            googleLoginClient: MockSocialLoginClient(token: "google-token"),
            kakaoLoginClient: MockSocialLoginClient(token: "kakao-token")
        )

        viewModel.login(provider: .google)
        try await waitUntil { repository.loginProvider != nil }

        #expect(repository.loginProvider == .google)
        #expect(repository.loginToken == "google-token")
        #expect(repository.loginRawNonce == "raw-google-token")
        #expect(viewModel.state.status == .authenticated)
    }

    @Test("신규 사용자는 회원가입 필요 상태가 된다")
    func signupRequiredIsPublished() async throws {
        let repository = MockAuthRepository(loginResult: .signUpRequired)
        let viewModel = LoginViewModel(
            authRepository: repository,
            googleLoginClient: MockSocialLoginClient(token: "google-token"),
            kakaoLoginClient: MockSocialLoginClient(token: "kakao-token")
        )

        viewModel.login(provider: .kakao)
        try await waitUntil {
            if case .signUpRequired = viewModel.state.status { return true }
            return false
        }

        #expect(viewModel.state.status == .signUpRequired)
    }

    @Test("게스트 계속하기가 게스트 접근 허용 상태가 된다")
    func guestAccessIsPublished() async throws {
        let repository = MockAuthRepository(loginResult: .authenticated(userID: "unused"))
        let viewModel = LoginViewModel(
            authRepository: repository,
            googleLoginClient: MockSocialLoginClient(token: "google-token"),
            kakaoLoginClient: MockSocialLoginClient(token: "kakao-token")
        )

        viewModel.continueAsGuest()
        try await waitUntil { repository.didContinueAsGuest }

        #expect(repository.didContinueAsGuest)
        #expect(viewModel.state.status == .guestAccessGranted)
    }

    @Test("로그인 중 예상 못한 오류는 login 흐름으로 보낸다")
    func reportsUnexpectedLoginError() async throws {
        let repository = MockAuthRepository(loginResult: .signUpRequired)
        repository.loginError = UnexpectedTestError()
        let reporter = RecordingCrashReporter()
        let viewModel = LoginViewModel(
            authRepository: repository,
            googleLoginClient: MockSocialLoginClient(token: "google-token"),
            kakaoLoginClient: MockSocialLoginClient(token: "kakao-token"),
            crashReporter: reporter
        )

        viewModel.login(provider: .google)
        try await waitUntil { viewModel.state.errorMessage != nil }

        #expect(reporter.nonFatalFlows == [.login])
    }

    @Test("네트워크 연결 실패로 로그인이 안 되면 보내지 않는다")
    func skipsNetworkLoginError() async throws {
        let repository = MockAuthRepository(loginResult: .signUpRequired)
        repository.loginError = AuthRepositoryError.requestFailed
        let reporter = RecordingCrashReporter()
        let viewModel = LoginViewModel(
            authRepository: repository,
            googleLoginClient: MockSocialLoginClient(token: "google-token"),
            kakaoLoginClient: MockSocialLoginClient(token: "kakao-token"),
            crashReporter: reporter
        )

        viewModel.login(provider: .google)
        try await waitUntil { viewModel.state.errorMessage != nil }

        #expect(reporter.nonFatals.isEmpty)
    }

    @Test("navigation 완료 후 로그인 상태를 초기화하면 다시 제출할 수 있다")
    func resetAfterNavigationRestoresIdleState() async throws {
        let repository = MockAuthRepository(loginResult: .authenticated(userID: "unused"))
        let viewModel = LoginViewModel(
            authRepository: repository,
            googleLoginClient: MockSocialLoginClient(token: "google-token"),
            kakaoLoginClient: MockSocialLoginClient(token: "kakao-token")
        )

        viewModel.continueAsGuest()
        try await waitUntil { viewModel.state.status == .guestAccessGranted }
        #expect(viewModel.state.status == .guestAccessGranted)

        viewModel.resetAfterNavigation()

        #expect(viewModel.state.status == .idle)
        #expect(viewModel.state.canSubmit)
    }
}

@MainActor
private final class MockSocialLoginClient: SocialLoginClient {
    let token: String

    init(token: String) {
        self.token = token
    }

    func credential() async throws -> SocialLoginCredential {
        SocialLoginCredential(idToken: token, rawNonce: "raw-\(token)")
    }
}

private final class MockAuthRepository: AuthRepository {
    let loginResult: SocialLoginResult
    private(set) var loginProvider: SocialLoginProvider?
    private(set) var loginToken: String?
    private(set) var loginRawNonce: String?
    private(set) var didContinueAsGuest = false
    var loginError: Error?

    init(loginResult: SocialLoginResult) {
        self.loginResult = loginResult
    }

    func login(
        provider: SocialLoginProvider,
        idToken: String,
        rawNonce: String
    ) async throws -> SocialLoginResult {
        loginProvider = provider
        loginToken = idToken
        loginRawNonce = rawNonce
        if let loginError { throw loginError }
        return loginResult
    }

    func continueAsGuest() async throws {
        didContinueAsGuest = true
    }

    func completeSocialSignUp(signaturePNG: Data) async throws -> SocialSignUpResult {
        .failure(.unknown)
    }
}
