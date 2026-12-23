import Foundation
import Testing
@testable import chalkak

struct CrashReportContextTests {
    @Test("세션 상태에 따라 사용자 ID와 세션 상태를 붙인다")
    func reportsUserIDAndSessionState() {
        let reporter = RecordingCrashReporter()

        CrashReportContext.update(userID: "u1", isGuest: false, reporter: reporter)
        CrashReportContext.update(userID: nil, isGuest: true, reporter: reporter)
        CrashReportContext.update(userID: nil, isGuest: false, reporter: reporter)

        #expect(reporter.reports == [
            CrashSessionReport(userID: "u1", state: .authenticated),
            CrashSessionReport(userID: nil, state: .guest),
            CrashSessionReport(userID: nil, state: .signedOut),
        ])
    }

    @Test("예상 못한 오류는 흐름과 함께 보낸다")
    func recordsUnexpectedError() {
        let reporter = RecordingCrashReporter()

        CrashReportContext.recordUnexpected(UnexpectedTestError(), flow: .photoUpload, reporter: reporter)

        #expect(reporter.nonFatalFlows == [.photoUpload])
        #expect(reporter.nonFatals.first?.error is UnexpectedTestError)
    }

    @Test(
        "취소, 네트워크 연결 실패, 서버 거절, 재인증 요구는 보내지 않는다",
        arguments: [
            CancellationError() as Error,
            SocialLoginError.cancelled,
            AuthRepositoryError.requestFailed,
            URLError(.notConnectedToInternet),
            PushDeviceAPIError.network,
            PhotoUploadAPIError.network,
            AuthenticatedHTTPClientError.reauthenticationRequired,
            AuthRepositoryError.server(statusCode: 401, errorCode: nil, message: nil),
        ]
    )
    func skipsExpectedError(error: Error) {
        let reporter = RecordingCrashReporter()

        CrashReportContext.recordUnexpected(error, flow: .login, reporter: reporter)

        #expect(reporter.nonFatals.isEmpty)
    }

    @Test("토큰 갱신 응답이 잘못되면 보낸다")
    func recordsInvalidRefreshResponse() {
        let reporter = RecordingCrashReporter()

        CrashReportContext.recordUnexpected(
            AuthenticatedHTTPClientError.invalidResponse,
            flow: .pushRegistration,
            reporter: reporter
        )

        #expect(reporter.nonFatalFlows == [.pushRegistration])
    }
}

struct UnexpectedTestError: Error {}

struct CrashSessionReport: Equatable {
    let userID: String?
    let state: CrashSessionState
}

final class RecordingCrashReporter: CrashReporting, @unchecked Sendable {
    private(set) var reports: [CrashSessionReport] = []
    private(set) var nonFatals: [(error: Error, flow: CrashFlow)] = []
    private var userID: String?

    var nonFatalFlows: [CrashFlow] {
        nonFatals.map(\.flow)
    }

    func setUserID(_ userID: String?) {
        self.userID = userID
    }

    func setSessionState(_ state: CrashSessionState) {
        reports.append(CrashSessionReport(userID: userID, state: state))
    }

    func recordNonFatal(_ error: Error, flow: CrashFlow) {
        nonFatals.append((error, flow))
    }
}
