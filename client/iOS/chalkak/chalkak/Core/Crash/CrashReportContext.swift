import FirebaseCore
import FirebaseCrashlytics

enum CrashSessionState: String {
    case authenticated
    case guest
    case signedOut = "signed_out"
}

/// 크래시 리포트에 누가, 어떤 상태에서 겪었는지 붙인다.
protocol CrashReporting {
    /// 내부 회원 ID만 넣는다. 이메일·닉네임 같은 개인정보는 넣지 않는다. nil이면 비운다.
    func setUserID(_ userID: String?)
    func setSessionState(_ state: CrashSessionState)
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
}

/// 세션을 저장·삭제할 때와 앱 시작 때 크래시 리포트의 사용자 ID와 세션 상태를 맞춘다.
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

    static func updateFromStoredSession() {
        update(
            userID: KeychainSessionStore.userID(),
            isGuest: KeychainSessionStore.hasActiveSession()
        )
    }
}
