import Foundation
import Observation

@MainActor
@Observable
final class HomeViewModel {
    private(set) var viewState: HomeViewState
    private(set) var scrollToTopRequestID = 0
    private(set) var scrollOffset: CGFloat = 0
    private let loader: HomeDataLoader
    private let uploadedPhotoStore: UploadedPhotoStore?
    private let dateProvider: @MainActor () -> Date
    private let isAuthenticated: @MainActor () -> Bool
    private var generation = 0
    private var loadTask: Task<Void, Never>?
    private var bannerLoadMoreTask: Task<Void, Never>?
    private static let bannerPageSize = 10
    private let aiReviewRepository: (any AIReviewRepository)?
    private let aiReviewNow: @MainActor () -> Date
    private let aiReviewSleep: @Sendable (Duration) async throws -> Void
    private var aiReviewTask: Task<Void, Never>?
    private var aiReviewPostID: String?
    private var aiReviewGeneration = 0
    private var aiReviewRevision = 0
    private var aiReviewDeadline: Date?
    private let loadIssueExperiment: @MainActor () async -> HomeIssueExperiment
    private let onIssueExperimentExposed: @MainActor (Bool) -> Void
    private var issueExperiment: HomeIssueExperiment?
    private var isResolvingIssueExperiment = false
    private var isPresented = false
    private var hasReportedIssueExposure = false

    var hasAIReviewRepository: Bool { aiReviewRepository != nil }

    /// AI 리뷰를 조회할 오늘 게시물 ID. 홈 화면은 이 값이 있을 때만 `observeAIReview(postID:)`를 부른다.
    /// 전제: AI 리뷰 기능이 켜져 있고(`aiReviewRepository` 있음), 로그인했고, 히어로가 승인된 사진(`.photo`, `isPending == false`)이다.
    var feedbackPostID: String? {
        guard hasAIReviewRepository,
              viewState.isAuthenticated,
              case let .photo(photo) = viewState.hero,
              !photo.isPending else { return nil }
        return photo.postID
    }

    /// 히어로 아래 피드백 카드가 지금 보여 줄 상태. `nil`이면 카드를 숨긴다.
    /// - 승인 전에는 AI 리뷰를 조회하지 않고 안내만 보여 준다.
    ///   오늘 사진 없음(`.empty`)은 `.beforeUpload`, 검사 중(`.processing`)·승인 대기(`isPending`)는 `.awaitingApproval`.
    /// - 승인된 사진은 AI 리뷰 조회 결과(`viewState.aiReview`)로 정한다.
    /// - AI 리뷰 꺼짐·비로그인·로딩·반려·열린 주제 없음·불러오기 실패에는 숨긴다.
    var feedbackPhase: HomeFeedbackPhase? {
        guard hasAIReviewRepository, viewState.isAuthenticated else { return nil }
        switch viewState.hero {
        case .empty:
            return .beforeUpload
        case .processing, .processingPhoto:
            return .awaitingApproval
        case let .photo(photo) where photo.isPending:
            return .awaitingApproval
        case .photo:
            guard feedbackPostID != nil else { return nil }
            return approvedFeedbackPhase
        case .loading, .loginRequired, .noOpenTopic, .error, .rejected:
            return nil
        }
    }

    /// 승인된 오늘 사진의 피드백 카드 상태. AI 리뷰 조회 결과에서 정한다.
    private var approvedFeedbackPhase: HomeFeedbackPhase {
        let state = viewState.aiReview
        if state.isUnavailable { return .unavailable }
        if state.isLoading { return .loading }
        guard let review = state.review else { return .loadError }
        switch review.status {
        case .none: return .ready
        case .processing: return .processing
        case .completed: return .completed
        case .failed: return .failed(canRequestAgain: review.canRequestAgain)
        }
    }

    /// 피드백 카드 아래에 "처리가 오래 걸리고 있어요"를 보여 줄지. 카드가 진행 중(`.processing`)일 때만 보여 준다.
    /// `pollingTimedOut`은 오늘 사진이 없어져 AI 리뷰 조회가 멈춰도 그대로 남는다.
    /// 예: 어제 리뷰가 시간 초과된 채 날짜가 바뀌어 업로드 전 안내가 되면, 안내 카드에 이 문구가 붙지 않아야 한다.
    var showsFeedbackPollingTimeout: Bool {
        feedbackPhase == .processing && viewState.aiReview.pollingTimedOut
    }

    /// 피드백 카드를 눌렀을 때 홈 화면이 할 일. 카드 상태(`feedbackPhase`)로만 정한다.
    var feedbackTapAction: HomeFeedbackTapAction {
        switch feedbackPhase {
        case .loadError?: .retryStatus
        case .ready?: .presentStartSheet
        case .failed(canRequestAgain: true)?: .requestAgain
        default: .none
        }
    }

    init(
        initialState: HomeViewState? = nil,
        loader: HomeDataLoader,
        uploadedPhotoStore: UploadedPhotoStore? = nil,
        dateProvider: @escaping @MainActor () -> Date = { Date() },
        isAuthenticated: @escaping @MainActor () -> Bool = { KeychainSessionStore.hasAuthenticatedSession() },
        aiReviewRepository: (any AIReviewRepository)? = nil,
        aiReviewNow: @escaping @MainActor () -> Date = { Date() },
        aiReviewSleep: @escaping @Sendable (Duration) async throws -> Void = { try await Task.sleep(for: $0) },
        loadIssueExperiment: @escaping @MainActor () async -> HomeIssueExperiment = { HomeIssueExperiment() },
        onIssueExperimentExposed: @escaping @MainActor (Bool) -> Void = { _ in }
    ) {
        var state = initialState ?? HomeViewState(date: dateProvider())
        if initialState == nil {
            state.isIssueLayoutResolved = false
        }
        viewState = state
        self.loader = loader
        self.uploadedPhotoStore = uploadedPhotoStore
        self.dateProvider = dateProvider
        self.isAuthenticated = isAuthenticated
        self.aiReviewRepository = aiReviewRepository
        self.aiReviewNow = aiReviewNow
        self.aiReviewSleep = aiReviewSleep
        self.loadIssueExperiment = loadIssueExperiment
        self.onIssueExperimentExposed = onIssueExperimentExposed
    }

    /// 맨 위 사진 카드를 눌렀을 때 열 피드. 카드는 오늘 내가 올린 게시물이라 승인·검수 대기 모두 내 게시물로 연다.
    /// 사진 상태가 아니거나 게시물 ID를 모르면 nil이고, 이때 카드는 눌리지 않는다.
    /// 예: `.photo(postID: "post-1")` → 게시물 "post-1", 내 게시물, 카드 썸네일을 자리 표시로 한 피드.
    func heroFeedTarget() -> FeedTarget? {
        guard case let .photo(photo) = viewState.hero, let postID = photo.postID else { return nil }
        return FeedTarget(
            postID: postID,
            isOwnedByCurrentUser: true,
            zoomSource: .homeHero(postID),
            placeholder: FeedPhotoPlaceholder(
                imageSource: photo.thumbnailSource,
                signatureImageSource: photo.signatureSource
            )
        )
    }

    /// 피드에서 내 게시물을 지웠을 때 홈에서 그 게시물을 뺀다. `ContentView.handleDeletedPost`가 부른다.
    /// - 지운 게시물이 맨 위 카드(`viewState.hero`)면 AI 리뷰 조회를 멈추고 카드를 불러오는 중(`.loading`)으로 바꾼다.
    ///   이 변경은 돌려준 Task를 기다리기 전에 끝난다. 그래서 피드가 닫혀 홈이 먼저 다시 보여도 `feedbackPostID`가 nil이라
    ///   홈 화면이 지운 게시물의 AI 리뷰를 조회하지 않는다(조회하면 서버가 404를 돌려줘 안내창이 뜬다. 근거: 이슈 #1069).
    /// - 이번 주 기록(`viewState.week`)에서도 뺀다.
    /// - 맨 위 카드를 지웠으면 홈을 다시 불러와 맨 위 카드에 무엇을 보일지 서버 결과로 정한다. 돌려준 Task가 이 다시 불러오기다.
    /// - 다른 날 게시물이면 다시 불러오지 않는다. 다시 불러오다 캘린더 조회가 실패하면 멀쩡한 오늘 사진이 `.error`로 바뀌기 때문이다.
    ///   이때 돌려준 Task는 바로 끝난다. 단, 이미 불러오는 중이면 그 결과가 지운 게시물을 다시 넣을 수 있어 멈추고 새로 불러온다.
    /// 예: 맨 위 카드가 게시물 "10"일 때 `removeDeletedPost("10")` → 바로 `hero == .loading`,
    ///     다시 불러온 캘린더에 오늘 게시물이 없으면 `.empty`. 다른 날 게시물을 지우면 맨 위 카드와 AI 리뷰는 그대로다.
    @discardableResult
    func removeDeletedPost(_ postID: String) -> Task<Void, Never> {
        let removesHero: Bool
        if case let .photo(photo) = viewState.hero, photo.postID == postID {
            removesHero = true
            cancelAIReview()
            aiReviewPostID = nil
            viewState.aiReview = HomeAIReviewState()
            viewState.hero = .loading
        } else {
            removesHero = false
        }
        for index in viewState.week.indices where viewState.week[index].post?.postId == postID {
            viewState.week[index].post = nil
        }
        guard removesHero || loadTask != nil else { return Task {} }
        // 삭제 전에 시작한 불러오기는 지운 게시물을 다시 넣을 수 있어 멈추고 새로 불러온다.
        cancelHomeLoading()
        return Task { [weak self] in
            await self?.load(showRefreshIndicator: false)
        }
    }

    func resume() async {
        await resolveIssueExperiment()
        await load(showRefreshIndicator: false)
    }

    /// 홈 ViewModel은 화면이 보이기 전에 미리 불러오므로 실제로 홈을 본 뒤에만 노출로 센다.
    func markPresented() {
        isPresented = true
        reportIssueExposureIfNeeded()
    }

    private func resolveIssueExperiment() async {
        guard issueExperiment == nil, !isResolvingIssueExperiment else { return }
        isResolvingIssueExperiment = true
        let experiment = await loadIssueExperiment()
        issueExperiment = experiment
        isResolvingIssueExperiment = false
        viewState.isIssueOnTop = experiment.isIssueOnTop
        viewState.isIssueLayoutResolved = true
        reportIssueExposureIfNeeded()
    }

    private func reportIssueExposureIfNeeded() {
        guard let issueExperiment, isPresented, !hasReportedIssueExposure, issueExperiment.isAssigned else { return }
        hasReportedIssueExposure = true
        onIssueExperimentExposed(issueExperiment.isIssueOnTop)
    }

    func refresh() async {
        guard loadTask == nil else { return }
        await load(showRefreshIndicator: true)
    }

    func saveScrollOffset(_ offset: CGFloat) {
        scrollOffset = max(0, offset)
    }

    func scrollToTop() {
        scrollOffset = 0
        scrollToTopRequestID += 1
    }

    func cancel() {
        cancelAIReview()
        cancelHomeLoading()
    }

    private func cancelHomeLoading() {
        generation += 1
        loadTask?.cancel()
        loadTask = nil
        bannerLoadMoreTask?.cancel()
        bannerLoadMoreTask = nil
        viewState.isLoadingMoreBanners = false
        viewState.isRefreshing = false
    }

    /// Kept alive by the screen's task so cancellation also ends polling.
    func observeAIReview(postID: String) async {
        guard let repository = aiReviewRepository else { return }
        let samePost = aiReviewPostID == postID
        cancelAIReview()
        aiReviewPostID = postID
        if !samePost { viewState.aiReview = HomeAIReviewState() }
        // Completed reviews remain valid for this post for the lifetime of the home model.
        if samePost, viewState.aiReview.review?.status == .completed { return }
        viewState.aiReview.isUnavailable = false
        viewState.aiReview.pollingTimedOut = false
        viewState.aiReview.isLoading = viewState.aiReview.review == nil
        aiReviewDeadline = aiReviewNow().addingTimeInterval(300)
        let session = aiReviewGeneration
        let task = Task { [weak self] in
            guard let self else { return }
            await self.fetchAIReview(repository: repository, postID: postID, session: session)
            while self.isCurrentAIReview(session) {
                do { try await self.aiReviewSleep(.seconds(5)) }
                catch { break }
                guard self.isCurrentAIReview(session) else { break }
                guard !self.viewState.aiReview.isUnavailable,
                      !self.viewState.aiReview.isSubmitting,
                      self.viewState.aiReview.review?.status == .processing else { continue }
                guard let deadline = self.aiReviewDeadline, self.aiReviewNow() < deadline else {
                    self.viewState.aiReview.pollingTimedOut = true
                    continue
                }
                await self.fetchAIReview(repository: repository, postID: postID, session: session, showsErrorMessage: false)
            }
        }
        aiReviewTask = task
        await withTaskCancellationHandler {
            await task.value
        } onCancel: {
            task.cancel()
        }
        if session == aiReviewGeneration {
            cancelAIReview()
        }
    }

    func requestAIReview() async {
        guard let repository = aiReviewRepository,
              let postID = aiReviewPostID,
              !viewState.aiReview.isLoading,
              !viewState.aiReview.isSubmitting,
              !viewState.aiReview.isUnavailable,
              let review = viewState.aiReview.review,
              review.status == .none || (review.status == .failed && review.canRequestAgain) else { return }
        let session = aiReviewGeneration
        aiReviewRevision += 1
        viewState.aiReview.isSubmitting = true
        viewState.aiReview.message = nil
        viewState.aiReview.pollingTimedOut = false
        aiReviewDeadline = aiReviewNow().addingTimeInterval(300)
        do {
            let response = try await repository.requestReview(postID: postID)
            guard isCurrentAIReview(session) else { return }
            viewState.aiReview.review = response
            updateAIReviewTimeout()
        } catch {
            guard isCurrentAIReview(session) else { return }
            handleAIReviewError(error)
            // A lost POST response can still mean the server accepted it.
            // Resolve uncertainty with GET; never send another POST automatically.
            let needsStatusCheck: Bool
            switch error as? AIReviewError {
            case .network?, .invalidResponse?: needsStatusCheck = true
            default: needsStatusCheck = false
            }
            if needsStatusCheck {
                await fetchAIReview(repository: repository, postID: postID, session: session, preserveMessage: true)
            }
        }
        guard isCurrentAIReview(session) else { return }
        viewState.aiReview.isSubmitting = false
    }

    func dismissAIReviewMessage() {
        viewState.aiReview.message = nil
    }

    private func cancelAIReview() {
        aiReviewGeneration += 1
        aiReviewRevision += 1
        aiReviewTask?.cancel()
        aiReviewTask = nil
        viewState.aiReview.isLoading = false
        viewState.aiReview.isSubmitting = false
    }

    private func isCurrentAIReview(_ session: Int) -> Bool {
        session == aiReviewGeneration && !Task.isCancelled && aiReviewTask?.isCancelled != true
    }

    private func fetchAIReview(
        repository: any AIReviewRepository,
        postID: String,
        session: Int,
        preserveMessage: Bool = false,
        showsErrorMessage: Bool = true
    ) async {
        let revision = aiReviewRevision
        do {
            let review = try await repository.fetchReview(postID: postID)
            guard isCurrentAIReview(session), revision == aiReviewRevision else { return }
            viewState.aiReview.review = review
            updateAIReviewTimeout()
            if !preserveMessage { viewState.aiReview.message = nil }
        } catch {
            guard isCurrentAIReview(session), revision == aiReviewRevision else { return }
            handleAIReviewError(error, showsMessage: showsErrorMessage)
        }
        guard isCurrentAIReview(session), revision == aiReviewRevision else { return }
        viewState.aiReview.isLoading = false
    }

    private func updateAIReviewTimeout() {
        viewState.aiReview.pollingTimedOut = viewState.aiReview.review?.status == .processing
            && aiReviewDeadline.map { aiReviewNow() >= $0 } == true
    }

    private func handleAIReviewError(_ error: Error, showsMessage: Bool = true) {
        guard !(error is CancellationError) else { return }
        if case .http(404, _) = error as? AIReviewError {
            viewState.aiReview.isUnavailable = true
        }
        guard showsMessage else { return }
        if let error = error as? AIReviewError {
            switch error {
            case .http(let statusCode, let message):
                if statusCode == 404 {
                    viewState.aiReview.message = "AI 리뷰를 확인할 수 없는 게시물입니다."
                } else {
                    viewState.aiReview.message = message ?? "AI 리뷰를 불러오지 못했어요. 잠시 후 다시 시도해 주세요."
                }
            case .unauthorized:
                viewState.aiReview.message = "로그인이 필요합니다."
            case .network, .invalidResponse:
                viewState.aiReview.message = "AI 리뷰를 불러오지 못했어요. 잠시 후 다시 시도해 주세요."
            }
        } else {
            viewState.aiReview.message = "AI 리뷰를 불러오지 못했어요. 잠시 후 다시 시도해 주세요."
        }
    }

    private func load(showRefreshIndicator: Bool) async {
        let date = RecordMonth.calendar.startOfDay(for: dateProvider())
        let authenticated = isAuthenticated()
        if loadTask != nil, date == viewState.date, authenticated == viewState.isAuthenticated { return }
        cancelHomeLoading()
        let request = generation
        if date != viewState.date || authenticated != viewState.isAuthenticated {
            cancelAIReview()
            let previous = viewState
            viewState = HomeViewState(date: date)
            viewState.isIssueOnTop = previous.isIssueOnTop
            viewState.isIssueLayoutResolved = previous.isIssueLayoutResolved
        }
        viewState.isAuthenticated = authenticated
        viewState.isRefreshing = showRefreshIndicator
        viewState.bannerStatus = .loading
        viewState.bannerLoadMoreError = false
        let task = Task { [weak self] in
            guard let self else { return }
            async let today: Void = self.loadToday(date, request: request)
            async let yesterday: Void = self.loadYesterday(date, request: request)
            async let personal: Void = self.loadPersonal(date, authenticated: authenticated, request: request)
            async let banner: Void = self.loadBanner(request: request)
            _ = await (today, yesterday, personal, banner)
            guard self.isCurrent(request) else { return }
            self.viewState.isRefreshing = false
            self.loadTask = nil
        }
        loadTask = task
        await withTaskCancellationHandler {
            await task.value
        } onCancel: {
            task.cancel()
        }
        if generation == request, task.isCancelled {
            loadTask = nil
            viewState.isRefreshing = false
        }
    }

    private func isCurrent(_ request: Int) -> Bool {
        request == generation && !Task.isCancelled
    }

    private func loadBanner(request: Int) async {
        do {
            let page = try await loader.banners(1, Self.bannerPageSize)
            guard isCurrent(request) else { return }
            viewState.banners = uniqueBanners(page.banners)
            viewState.bannerStatus = .ready
            viewState.bannerCurrentPage = page.currentPage
            viewState.bannerHasNext = page.hasNext && !page.banners.isEmpty
        } catch {
            guard isCurrent(request) else { return }
            viewState.bannerStatus = .error
        }
    }

    func loadMoreBanners() async {
        guard viewState.bannerStatus == .ready,
              viewState.bannerHasNext,
              !viewState.isRefreshing,
              !viewState.isLoadingMoreBanners else { return }
        let request = generation
        let nextPage = viewState.bannerCurrentPage + 1
        viewState.isLoadingMoreBanners = true
        viewState.bannerLoadMoreError = false
        let task = Task { [weak self] in
            guard let self else { return }
            do {
                let page = try await self.loader.banners(nextPage, Self.bannerPageSize)
                guard self.isCurrent(request) else { return }
                self.viewState.banners = self.uniqueBanners(self.viewState.banners + page.banners)
                self.viewState.bannerCurrentPage = page.currentPage
                self.viewState.bannerHasNext = page.hasNext && !page.banners.isEmpty && page.currentPage >= nextPage
            } catch {
                guard self.isCurrent(request) else { return }
                self.viewState.bannerLoadMoreError = true
            }
            self.viewState.isLoadingMoreBanners = false
            self.bannerLoadMoreTask = nil
        }
        bannerLoadMoreTask = task
        await withTaskCancellationHandler {
            await task.value
        } onCancel: {
            task.cancel()
        }
        if generation == request, task.isCancelled {
            bannerLoadMoreTask = nil
            viewState.isLoadingMoreBanners = false
        }
    }

    private func uniqueBanners(_ banners: [Banner]) -> [Banner] {
        var ids = Set<String>()
        return banners.filter { ids.insert($0.id).inserted }
    }

    private func loadToday(_ date: Date, request: Int) async {
        do {
            let content = try await loader.today(date)
            guard isCurrent(request) else { return }
            viewState.topic = content.topic
            viewState.topicStatus = .ready
            viewState.trending = HomeRankingState(status: .ready, photos: Array(content.page.photos.prefix(5)))
        } catch {
            guard isCurrent(request) else { return }
            let missing = (error as? DisplayAPIError)?.displayError == .topicNotFound
            viewState.topic = ""
            viewState.topicStatus = missing ? .ready : .error
            viewState.trending = HomeRankingState(status: missing ? .ready : .error)
        }
    }

    private func loadYesterday(_ date: Date, request: Int) async {
        let yesterday = RecordMonth.calendar.date(byAdding: .day, value: -1, to: date)!
        do {
            let photos = try await loader.ranking(yesterday)
            guard isCurrent(request) else { return }
            viewState.yesterday = HomeRankingState(status: .ready, photos: Array(photos.prefix(5)))
        } catch {
            guard isCurrent(request) else { return }
            let missing = (error as? DisplayAPIError)?.displayError == .topicNotFound
            viewState.yesterday = HomeRankingState(status: missing ? .ready : .error)
        }
    }

    private func loadPersonal(_ date: Date, authenticated: Bool, request: Int) async {
        guard authenticated else {
            guard isCurrent(request) else { return }
            viewState.hero = .loginRequired
            viewState.recordsStatus = .ready
            return
        }
        let dates = HomeViewState.weekDates(date)
        let months = Set(dates.map { RecordMonth.current(now: $0) })
        let loader = loader
        let results = await withTaskGroup(of: RecordCalendar?.self) { group in
            for month in months {
                group.addTask { try? await loader.calendar(month) }
            }
            var results: [RecordCalendar?] = []
            for await result in group { results.append(result) }
            return results
        }
        guard isCurrent(request) else { return }
        let posts = results.compactMap { $0 }.flatMap(\.posts)
        let failed = results.contains { $0 == nil }
        viewState.week = dates.map { day in
            HomeWeekDay(date: day, post: posts.first { RecordMonth.calendar.isDate($0.topicDate, inSameDayAs: day) })
        }
        viewState.recordsStatus = failed ? .error : .ready
        let record = posts.first { RecordMonth.calendar.isDate($0.topicDate, inSameDayAs: date) }
        let hero: HomeHeroState
        if let record {
            // 서버 처리가 끝나 캘린더에 오면 서버 이미지를 쓰므로 보관한 업로드 사진은 필요 없다.
            uploadedPhotoStore?.removeAll()
            hero = await loadHero(record)
        } else if failed {
            hero = .error
        } else {
            hero = await loadMissingHero(date, request: request)
        }
        guard isCurrent(request) else { return }
        viewState.hero = hero
    }

    private func loadHero(_ record: RecordPost) async -> HomeHeroState {
        let fallback = HomeHeroPhoto(imageSource: record.thumbnailImageSource, thumbnailSource: record.thumbnailImageSource, signatureSource: nil, isPending: record.status == .pending, postID: record.postId)
        if record.status == .pending { return .photo(fallback) }
        guard record.status == .approved else { return .error }
        do {
            let detail = try await loader.detail(record.postId)
            return .photo(HomeHeroPhoto(imageSource: detail.post.originalImageSource, thumbnailSource: record.thumbnailImageSource, signatureSource: detail.post.signatureImageSource, isPending: false, postID: record.postId))
        } catch {
            return .photo(fallback)
        }
    }

    private func loadMissingHero(_ date: Date, request: Int) async -> HomeHeroState {
        do {
            let status = try await loader.postStatus()
            // 취소된 요청이 그 뒤 새로 보관한 사진을 지우지 않도록 삭제 전에 세대를 확인한다.
            guard isCurrent(request) else { return .empty }
            guard RecordMonth.calendar.isDate(status.topicDate, inSameDayAs: date), status.isPosted else {
                uploadedPhotoStore?.removeAll()
                return .empty
            }
            guard status.moderationStatus == .validating else {
                // 처리가 끝났으면(VALIDATING 종료) 캘린더에 아직 없어도 보관 사진은 더 필요 없다.
                uploadedPhotoStore?.removeAll()
                return .error
            }
            guard let postID = status.postID, let photoURL = uploadedPhotoStore?.url(for: postID) else { return .processing }
            // 파일 주소를 `.remote`로 넘긴다. RemoteImageCache는 URLSession으로 받아 file URL도 읽고,
            // 응답 상태는 HTTPURLResponse일 때만 검사하므로 기기 파일도 원격 사진과 같은 길로 줄여 그린다.
            // 근거: 이슈 #1049
            return .processingPhoto(.remote(photoURL))
        } catch let error as PhotoUploadAPIError {
            if case .http(404, _) = error { return .noOpenTopic }
            return .error
        } catch {
            return .error
        }
    }
}
