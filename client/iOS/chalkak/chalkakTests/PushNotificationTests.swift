import Foundation
import Testing
@testable import chalkak

struct PushNotificationTapTests {
    private static let notificationID = "019a0010-0000-7000-8000-000000000002"
    private static let postID = "019a0010-0000-7000-8000-000000000003"

    @Test("주제 푸시는 알림 ID 없이 오늘 주제로 이동하며 읽음 ID를 갖지 않는다")
    func parsesTopicWithoutNotificationID() {
        let tap = PushNotificationTap(userInfo: [
            "type": "TOPIC",
            "sourceType": "TOPIC",
            "sourceId": Self.postID,
        ])

        #expect(tap == .topic)
        #expect(tap?.notificationID == nil)
    }

    @Test("주제 푸시는 원래 주제나 알림 ID에 화면을 고정하지 않는다")
    func topicIgnoresIdentifiers() {
        let tap = PushNotificationTap(userInfo: [
            "type": "TOPIC",
            "notificationId": "not-an-inbox-id",
            "sourceId": "old-topic",
        ])

        #expect(tap == .topic)
        #expect(tap?.notificationID == nil)
    }

    @Test("승인 푸시는 sourceId의 게시물로 이동한다")
    func parsesApprovedPush() {
        let tap = PushNotificationTap(userInfo: Self.userInfo(type: "POST_APPROVED"))

        #expect(tap == .postApproved(postID: Self.postID, notificationID: Self.notificationID))
        #expect(tap?.notificationID == Self.notificationID)
    }

    @Test("좋아요 달성 푸시는 게시물로 이동하며 알림 ID는 읽음에 사용한다")
    func parsesLikeMilestonePush() {
        let tap = PushNotificationTap(userInfo: Self.userInfo(type: "POST_LIKE_MILESTONE"))
        #expect(tap == .likeMilestone(postID: Self.postID, notificationID: Self.notificationID))
        #expect(tap?.notificationID == Self.notificationID)
    }

    @Test("좋아요 달성 푸시는 유효한 게시물·알림 ID와 POST 종류가 필요하다")
    func rejectsInvalidLikeMilestonePush() {
        for (key, value) in [
            ("sourceId", "not-a-uuid"), ("notificationId", "not-a-uuid"),
            ("sourceType", "TOPIC")
        ] {
            var payload = Self.userInfo(type: "POST_LIKE_MILESTONE")
            payload[key] = value
            #expect(PushNotificationTap(userInfo: payload) == nil)
        }
    }

    @Test("AI 완료·실패 푸시는 게시물 피드로 이동하며 알림 ID는 읽음에 사용한다",
          arguments: ["AI_REVIEW_COMPLETED", "AI_REVIEW_FAILED"])
    func parsesAIReviewPush(type: String) {
        let tap = PushNotificationTap(userInfo: Self.userInfo(type: type))
        #expect(tap == .aiReview(postID: Self.postID, notificationID: Self.notificationID))
        #expect(tap?.notificationID == Self.notificationID)
    }

    @Test("AI 푸시는 유효한 게시물·알림 ID와 POST 종류가 필요하다",
          arguments: ["AI_REVIEW_COMPLETED", "AI_REVIEW_FAILED"])
    func rejectsInvalidAIReviewPush(type: String) {
        for (key, value) in [
            ("sourceId", "not-a-uuid"), ("notificationId", "not-a-uuid"),
            ("sourceType", "TOPIC")
        ] {
            var payload = Self.userInfo(type: type)
            payload[key] = value
            #expect(PushNotificationTap(userInfo: payload) == nil)
            payload[key] = nil
            #expect(PushNotificationTap(userInfo: payload) == nil)
        }
    }

    @Test("반려 푸시는 notificationId의 알림 상세로 이동한다")
    func parsesRejectedPush() {
        let tap = PushNotificationTap(userInfo: Self.userInfo(type: "POST_REJECTED"))

        #expect(tap == .postRejected(notificationID: Self.notificationID))
    }

    @Test("공지 푸시는 공지 sourceId가 아닌 회원 알림 notificationId로 상세를 연다")
    func parsesNoticePush() {
        var payload = Self.userInfo(type: "NOTICE")
        payload["sourceType"] = "NOTICE"
        let tap = PushNotificationTap(userInfo: payload)
        #expect(tap == .notice(notificationID: Self.notificationID))
        #expect(tap?.notificationID == Self.notificationID)
    }

    @Test("알림 ID가 없거나 올바르지 않은 공지는 상세를 열지 않는다", arguments: ["", "../notices/1", "not-a-uuid"])
    func rejectsInvalidNoticeID(value: String) {
        var payload = Self.userInfo(type: "NOTICE")
        payload["notificationId"] = value
        #expect(PushNotificationTap(userInfo: payload) == nil)
        payload["notificationId"] = nil
        #expect(PushNotificationTap(userInfo: payload) == nil)
    }

    @Test("알 수 없는 종류·누락된 필드·UUID가 아닌 식별자는 이동하지 않는다")
    func ignoresUnusablePayloads() {
        var missingNotificationID = Self.userInfo(type: "POST_REJECTED")
        missingNotificationID["notificationId"] = nil
        var missingPostID = Self.userInfo(type: "POST_APPROVED")
        missingPostID["sourceId"] = nil
        var malformedPostID = Self.userInfo(type: "POST_APPROVED")
        malformedPostID["sourceId"] = "../users/me"

        #expect(PushNotificationTap(userInfo: Self.userInfo(type: "ADMIN_NOTICE")) == nil)
        #expect(PushNotificationTap(userInfo: missingNotificationID) == nil)
        #expect(PushNotificationTap(userInfo: missingPostID) == nil)
        #expect(PushNotificationTap(userInfo: malformedPostID) == nil)
        #expect(PushNotificationTap(userInfo: [:]) == nil)
    }

    @Test("답변 푸시를 누르면 문의 ID와 알림 ID로 이동 대상을 만든다")
    func parsesFeedbackAnsweredPush() {
        // Given userInfo `type=FEEDBACK_ANSWERED`, `sourceType=FEEDBACK`, `sourceId`=UUID F, `notificationId`=UUID N
        // When  푸시를 해석한다
        // Then  이동 대상이 문의 상세(F), 읽음 처리 ID N
        var payload = Self.userInfo(type: "FEEDBACK_ANSWERED")
        payload["sourceType"] = "FEEDBACK"
        payload["sourceId"] = Self.feedbackID

        let tap = PushNotificationTap(userInfo: payload)

        #expect(tap == .feedbackAnswered(feedbackID: Self.feedbackID, notificationID: Self.notificationID))
        #expect(tap?.notificationID == Self.notificationID)
    }

    @Test("답변 푸시의 sourceType이 FEEDBACK이 아니거나 sourceId가 UUID가 아니면 이동하지 않는다")
    func rejectsInvalidFeedbackAnsweredPush() {
        // Given `sourceType=POST`, 또는 `sourceId`="abc"
        // When  푸시를 해석한다
        // Then  nil
        var postSource = Self.userInfo(type: "FEEDBACK_ANSWERED")
        postSource["sourceType"] = "POST"
        postSource["sourceId"] = Self.feedbackID
        var malformedSource = Self.userInfo(type: "FEEDBACK_ANSWERED")
        malformedSource["sourceType"] = "FEEDBACK"
        malformedSource["sourceId"] = "abc"

        #expect(PushNotificationTap(userInfo: postSource) == nil)
        #expect(PushNotificationTap(userInfo: malformedSource) == nil)
    }

    private static let feedbackID = "0198f6c1-62ba-7d30-8b12-0f733b6570d4"

    private static func userInfo(type: String) -> [AnyHashable: Any] {
        [
            "aps": ["alert": ["title": "제목", "body": "본문"], "sound": "default"],
            "eventId": "019a0010-0000-7000-8000-000000000001",
            "notificationId": notificationID,
            "type": type,
            "sourceType": "POST",
            "sourceId": postID,
        ]
    }
}

@Suite(.serialized)
struct PushDeviceAPIClientTests {
    @Test("로그인 ID가 있는 JWT는 갱신 없이 현재 기기를 등록한다")
    func registersWithSessionToken() async throws {
        let accessToken = Self.jwt(sessionID: "session-1")
        let sessionBox = PushSessionBox(accessToken: accessToken)
        let recorder = PushRequestRecorder()
        PushMockURLProtocol.install { request in
            await recorder.append(request)
            return Self.response(for: request, statusCode: 204)
        }
        defer { PushMockURLProtocol.uninstall() }

        try await Self.client(sessionBox: sessionBox).register(fcmToken: "fcm-token")

        let requests = await recorder.requests
        #expect(requests.count == 1)
        #expect(requests.first?.httpMethod == "PUT")
        #expect(requests.first?.url?.path == "/api/v1/push-devices/current")
        #expect(requests.first?.value(forHTTPHeaderField: "Authorization") == "Bearer \(accessToken)")
        #expect(Self.fcmToken(in: requests.first) == "fcm-token")
    }

    @Test("로그인 ID가 없는 이전 JWT는 먼저 갱신한 뒤 새 토큰으로 등록한다")
    func refreshesLegacyTokenBeforeRegistering() async throws {
        let refreshedToken = Self.jwt(sessionID: "session-1")
        let sessionBox = PushSessionBox(accessToken: Self.jwt(sessionID: nil))
        let recorder = PushRequestRecorder()
        PushMockURLProtocol.install { request in
            await recorder.append(request)
            if request.url?.path == "/api/v1/auth/refresh" {
                return Self.refreshResponse(for: request, accessToken: refreshedToken)
            }
            return Self.response(for: request, statusCode: 204)
        }
        defer { PushMockURLProtocol.uninstall() }

        try await Self.client(sessionBox: sessionBox).register(fcmToken: "fcm-token")

        let requests = await recorder.requests
        #expect(requests.map { $0.url?.path } == ["/api/v1/auth/refresh", "/api/v1/push-devices/current"])
        #expect(requests.last?.value(forHTTPHeaderField: "Authorization") == "Bearer \(refreshedToken)")
        #expect(await sessionBox.savedTokens.count == 1)
        #expect(await sessionBox.invalidateCount == 0)
    }

    @Test("갱신한 JWT에도 로그인 ID가 없으면 등록을 보내지 않고 로그인도 유지한다")
    func skipsRegistrationWhenSessionIsStillMissing() async {
        let sessionBox = PushSessionBox(accessToken: Self.jwt(sessionID: nil))
        let recorder = PushRequestRecorder()
        PushMockURLProtocol.install { request in
            await recorder.append(request)
            return Self.refreshResponse(for: request, accessToken: Self.jwt(sessionID: nil, subject: "rotated"))
        }
        defer { PushMockURLProtocol.uninstall() }

        await #expect(throws: PushDeviceAPIError.sessionUnavailable) {
            try await Self.client(sessionBox: sessionBox).register(fcmToken: "fcm-token")
        }

        #expect(await recorder.requests.map { $0.url?.path } == ["/api/v1/auth/refresh"])
        #expect(await sessionBox.invalidateCount == 0)
    }

    @Test("만료된 액세스 토큰의 401은 갱신 후 한 번 다시 등록한다")
    func retriesOnceAfterUnauthorized() async throws {
        let expiredToken = Self.jwt(sessionID: "session-1")
        let refreshedToken = Self.jwt(sessionID: "session-1", subject: "rotated")
        let sessionBox = PushSessionBox(accessToken: expiredToken)
        let recorder = PushRequestRecorder()
        PushMockURLProtocol.install { request in
            await recorder.append(request)
            if request.url?.path == "/api/v1/auth/refresh" {
                return Self.refreshResponse(for: request, accessToken: refreshedToken)
            }
            let isExpired = request.value(forHTTPHeaderField: "Authorization") == "Bearer \(expiredToken)"
            return Self.response(for: request, statusCode: isExpired ? 401 : 204)
        }
        defer { PushMockURLProtocol.uninstall() }

        try await Self.client(sessionBox: sessionBox).register(fcmToken: "fcm-token")

        #expect(await recorder.requests.map { $0.url?.path } == [
            "/api/v1/push-devices/current",
            "/api/v1/auth/refresh",
            "/api/v1/push-devices/current",
        ])
    }

    @Test("등록이 계속 거절돼도 기기 등록 실패만으로 로그인을 해제하지 않는다")
    func keepsSessionWhenRegistrationKeepsFailing() async {
        let sessionBox = PushSessionBox(accessToken: Self.jwt(sessionID: "session-1"))
        PushMockURLProtocol.install { request in
            if request.url?.path == "/api/v1/auth/refresh" {
                return Self.refreshResponse(
                    for: request,
                    accessToken: Self.jwt(sessionID: "session-1", subject: "rotated")
                )
            }
            return Self.response(
                for: request,
                statusCode: 401,
                body: #"{"errorCode":"REAUTHENTICATION_REQUIRED"}"#
            )
        }
        defer { PushMockURLProtocol.uninstall() }

        await #expect(throws: PushDeviceAPIError.http(401)) {
            try await Self.client(sessionBox: sessionBox).register(fcmToken: "fcm-token")
        }

        #expect(await sessionBox.invalidateCount == 0)
    }

    @Test("JWT의 session_id 유무를 구분한다")
    func detectsSessionIDClaim() {
        #expect(AccessTokenClaims.containsSessionID(Self.jwt(sessionID: "session-1")))
        #expect(!AccessTokenClaims.containsSessionID(Self.jwt(sessionID: nil)))
        #expect(!AccessTokenClaims.containsSessionID(Self.jwt(sessionID: "")))
        #expect(!AccessTokenClaims.containsSessionID("not-a-jwt"))
    }

    private static func client(sessionBox: PushSessionBox) -> PushDeviceAPIClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PushMockURLProtocol.self]
        return PushDeviceAPIClient(
            baseURL: URL(string: "https://example.com/api/v1/")!,
            session: URLSession(configuration: configuration),
            sessionStore: AuthSessionStore(
                accessToken: { await sessionBox.accessToken },
                refreshToken: { await sessionBox.refreshToken },
                updateTokens: { await sessionBox.save($0) },
                invalidate: { await sessionBox.invalidate() }
            ),
            refreshCoordinator: TokenRefreshCoordinator()
        )
    }

    private static func jwt(sessionID: String?, subject: String = "user-1") -> String {
        var claims: [String: Any] = ["sub": subject]
        if let sessionID {
            claims["session_id"] = sessionID
        }
        let payload = try! JSONSerialization.data(withJSONObject: claims, options: [.sortedKeys])
        return "header.\(base64URL(payload)).signature"
    }

    private static func base64URL(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    private static func fcmToken(in request: URLRequest?) -> String? {
        guard let body = request?.httpBody,
              let json = try? JSONSerialization.jsonObject(with: body) as? [String: String] else {
            return nil
        }
        return json["fcmToken"]
    }

    private static func refreshResponse(
        for request: URLRequest,
        accessToken: String
    ) -> (HTTPURLResponse, Data) {
        response(
            for: request,
            statusCode: 200,
            body: """
            {"accessToken":"\(accessToken)","expiresIn":900,\
            "refreshToken":"refresh-2","refreshTokenExpiresIn":2592000}
            """
        )
    }

    private static func response(
        for request: URLRequest,
        statusCode: Int,
        body: String = ""
    ) -> (HTTPURLResponse, Data) {
        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: statusCode,
            httpVersion: nil,
            headerFields: ["Content-Type": "application/json"]
        )!
        return (response, Data(body.utf8))
    }
}

@MainActor
struct PushDeviceRegistrarTests {
    @Test("로그인하지 않은 상태에서는 FCM 토큰이 있어도 등록하지 않는다")
    func skipsRegistrationWithoutAuthentication() async {
        let recorder = RegisteredTokenRecorder()
        let registrar = PushDeviceRegistrar(
            isAuthenticated: { false },
            currentFCMToken: { "fcm-token" },
            register: { recorder.tokens.append($0) }
        )

        registrar.updateFCMToken("fcm-token")
        await registrar.registerCurrentDevice().value

        #expect(recorder.tokens.isEmpty)
    }

    @Test("토큰이 바뀌면 마지막 토큰으로 다시 등록한다")
    func registersLatestToken() async {
        let recorder = RegisteredTokenRecorder()
        let registrar = PushDeviceRegistrar(
            isAuthenticated: { true },
            currentFCMToken: { nil },
            register: { recorder.tokens.append($0) }
        )

        registrar.updateFCMToken("fcm-token-1")
        registrar.updateFCMToken("fcm-token-2")
        await registrar.registerCurrentDevice().value

        #expect(recorder.tokens.last == "fcm-token-2")
    }

    @Test("전달받은 토큰이 없으면 현재 FCM 토큰을 조회해 등록한다")
    func fetchesCurrentTokenAfterLogin() async {
        let recorder = RegisteredTokenRecorder()
        let registrar = PushDeviceRegistrar(
            isAuthenticated: { true },
            currentFCMToken: { "fetched-token" },
            register: { recorder.tokens.append($0) }
        )

        await registrar.registerCurrentDevice().value

        #expect(recorder.tokens == ["fetched-token"])
    }

    @Test("기기 등록 요청이 예상 못한 오류로 실패하면 push_registration 흐름으로 보낸다")
    func reportsUnexpectedRegistrationError() async {
        let reporter = RecordingCrashReporter()
        let registrar = PushDeviceRegistrar(
            isAuthenticated: { true },
            currentFCMToken: { "fcm-token" },
            register: { _ in throw PushDeviceAPIError.http(500) },
            crashReporter: reporter
        )

        await registrar.registerCurrentDevice().value

        #expect(reporter.nonFatalFlows == [.pushRegistration])
    }

    @Test("기기 등록 요청이 네트워크 연결 실패면 보내지 않는다")
    func skipsNetworkRegistrationError() async {
        let reporter = RecordingCrashReporter()
        let registrar = PushDeviceRegistrar(
            isAuthenticated: { true },
            currentFCMToken: { "fcm-token" },
            register: { _ in throw PushDeviceAPIError.network },
            crashReporter: reporter
        )

        await registrar.registerCurrentDevice().value

        #expect(reporter.nonFatals.isEmpty)
    }

    @Test("FCM 토큰이 준비되지 않았으면 등록을 건너뛴다")
    func skipsRegistrationWithoutToken() async {
        let recorder = RegisteredTokenRecorder()
        let registrar = PushDeviceRegistrar(
            isAuthenticated: { true },
            currentFCMToken: { nil },
            register: { recorder.tokens.append($0) }
        )

        await registrar.registerCurrentDevice().value

        #expect(recorder.tokens.isEmpty)
    }
}

@MainActor
struct NotificationDetailViewModelTests {
    @Test("상세를 불러오면 사진과 반려 사유를 보여준다")
    func showsLoadedDetail() async {
        let detail = NotificationDetail(
            id: "019a0010-0000-7000-8000-000000000002",
            title: "게시물이 반려되었습니다.",
            body: "반려 사유를 확인해 주세요.",
            originalImageURL: URL(string: "https://example.com/original.webp"),
            rejectionReason: "주제와 맞지 않아요."
        )
        let viewModel = NotificationDetailViewModel(loadDetail: { detail })

        await viewModel.load()

        #expect(viewModel.viewState.status == .content)
        #expect(viewModel.viewState.detail == detail)
    }

    @Test("찾을 수 없는 알림은 이전 정보를 대신 보여주지 않는다")
    func showsNotFoundWithoutStaleDetail() async {
        let viewModel = NotificationDetailViewModel(
            loadDetail: { throw NotificationAPIError.notFound }
        )

        await viewModel.load()

        #expect(viewModel.viewState.status == .notFound)
        #expect(viewModel.viewState.detail == nil)
    }

    @Test("그 밖의 실패는 다시 시도할 수 있는 상태로 둔다")
    func showsFailure() async {
        let viewModel = NotificationDetailViewModel(
            loadDetail: { throw NotificationAPIError.network }
        )

        await viewModel.load()

        #expect(viewModel.viewState.status == .failed)
    }
}

@MainActor
private final class RegisteredTokenRecorder {
    var tokens: [String] = []
}

private actor PushSessionBox {
    private(set) var accessToken: String
    private(set) var refreshToken = "refresh-1"
    private(set) var savedTokens: [RefreshedTokens] = []
    private(set) var invalidateCount = 0

    init(accessToken: String) {
        self.accessToken = accessToken
    }

    func save(_ tokens: RefreshedTokens) {
        savedTokens.append(tokens)
        accessToken = tokens.accessToken
        refreshToken = tokens.refreshToken
    }

    func invalidate() {
        accessToken = ""
        refreshToken = ""
        invalidateCount += 1
    }
}

private actor PushRequestRecorder {
    private(set) var requests: [URLRequest] = []

    func append(_ request: URLRequest) {
        requests.append(request)
    }
}

private final class PushMockURLProtocol: URLProtocol, @unchecked Sendable {
    typealias Handler = @Sendable (URLRequest) async -> (HTTPURLResponse, Data)

    nonisolated(unsafe) private static var handler: Handler?

    static func install(handler: @escaping Handler) {
        self.handler = handler
    }

    static func uninstall() {
        handler = nil
    }

    override class func canInit(with request: URLRequest) -> Bool { true }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let handler = Self.handler else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }

        let request = Self.requestWithReadableBody(request)
        Task {
            let (response, data) = await handler(request)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    override func stopLoading() {}

    private static func requestWithReadableBody(_ request: URLRequest) -> URLRequest {
        guard request.httpBody == nil, let stream = request.httpBodyStream else {
            return request
        }

        var request = request
        var body = Data()
        stream.open()
        defer { stream.close() }

        var buffer = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            guard count > 0 else { break }
            body.append(buffer, count: count)
        }
        request.httpBody = body
        return request
    }
}

@MainActor
struct PushTapRouterTests {
    @Test("주제 푸시 클릭을 보관하고 한 번만 소비한다")
    func consumesTopicOnce() {
        let router = PushTapRouter()
        router.receive(.topic)

        #expect(router.pendingTap == .topic)
        #expect(router.consume() == .topic)
        #expect(router.pendingTap == nil)
        #expect(router.consume() == nil)
    }
}
