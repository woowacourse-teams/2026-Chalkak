import FirebaseCore
import FirebaseCrashlytics

enum CrashSessionState: String {
    case authenticated
    case guest
    case signedOut = "signed_out"
}

/// 앱은 죽지 않았지만 예상하지 못한 실패가 난 흐름.
enum CrashFlow: String {
    case login
    case guestEntry = "guest_entry"
    case photoUpload = "photo_upload"
    case pushRegistration = "push_registration"
}

/// 크래시 리포트에 누가, 어떤 상태에서 겪었는지 붙인다.
protocol CrashReporting: Sendable {
    /// 내부 회원 ID만 넣는다. 이메일·닉네임 같은 개인정보는 넣지 않는다. nil이면 비운다.
    func setUserID(_ userID: String?)
    func setSessionState(_ state: CrashSessionState)
    func recordNonFatal(_ error: Error, flow: CrashFlow)
}

struct FirebaseCrashReporter: CrashReporting {
    func setUserID(_ userID: String?) {
        // FirebaseApp.configure() 전(단위 테스트 등)에는 Crashlytics를 부를 수 없다.
        guard FirebaseApp.app() != nil else { return }
        Crashlytics.crashlytics().setUserID(userID)
    }

    func setSessionState(_ state: CrashSessionState) {
        guard FirebaseApp.app() != nil else { return }
        Crashlytics.crashlytics().setCustomValue(state.rawValue, forKey: "session_state")
    }

    func recordNonFatal(_ error: Error, flow: CrashFlow) {
        guard FirebaseApp.app() != nil else { return }
        // Swift 오류는 타입·case로 묶인다(NSError 변환의 domain·code).
        Crashlytics.crashlytics().record(error: error, userInfo: ["flow": flow.rawValue])
    }
}

/// 크래시 리포트의 사용자 ID·세션 상태를 맞추고, 예상 못한 실패를 non-fatal로 보낸다.
enum CrashReportContext {
    static func update(
        userID: String?,
        isGuest: Bool,
        reporter: CrashReporting = FirebaseCrashReporter()
    ) {
        reporter.setUserID(userID)
        if userID != nil {
            reporter.setSessionState(.authenticated)
        } else {
            reporter.setSessionState(isGuest ? .guest : .signedOut)
        }
    }

    /// 취소·네트워크 연결 실패 같은 예상된 실패는 빼고 보낸다.
    static func recordUnexpected(
        _ error: Error,
        flow: CrashFlow,
        reporter: CrashReporting = FirebaseCrashReporter()
    ) {
        guard !isExpected(error) else { return }
        reporter.recordNonFatal(error, flow: flow)
    }

    private static func isExpected(_ error: Error) -> Bool {
        if error is CancellationError { return true }
        if case .cancelled? = error as? SocialLoginError { return true }
        // 서버가 응답한 거절(401 등)은 화면에서 처리하는 예상된 실패다.
        switch error as? AuthRepositoryError {
        case .requestFailed?, .server?: return true
        default: break
        }
        if case .reauthenticationRequired? = error as? AuthenticatedHTTPClientError { return true }
        if let error = error as? PushDeviceAPIError {
            return [.network, .notAuthenticated, .sessionUnavailable].contains(error)
        }
        if case .network? = error as? PhotoUploadAPIError { return true }
        if let error = error as? URLError {
            return [
                .cancelled, .notConnectedToInternet, .networkConnectionLost, .timedOut,
                .cannotFindHost, .cannotConnectToHost, .dataNotAllowed, .internationalRoamingOff,
            ].contains(error.code)
        }
        return false
    }

    static func updateFromStoredSession() {
        update(
            userID: KeychainSessionStore.userID(),
            isGuest: KeychainSessionStore.hasActiveSession()
        )
    }
}
