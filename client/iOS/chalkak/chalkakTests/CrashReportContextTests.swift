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
            Report(userID: "u1", state: .authenticated),
            Report(userID: nil, state: .guest),
            Report(userID: nil, state: .signedOut),
        ])
    }
}

private struct Report: Equatable {
    let userID: String?
    let state: CrashSessionState
}

private final class RecordingCrashReporter: CrashReporting {
    private(set) var reports: [Report] = []
    private var userID: String?

    func setUserID(_ userID: String?) {
        self.userID = userID
    }

    func setSessionState(_ state: CrashSessionState) {
        reports.append(Report(userID: userID, state: state))
    }
}
