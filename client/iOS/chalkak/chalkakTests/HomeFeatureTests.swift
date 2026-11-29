import Foundation
import Testing
@testable import chalkak

@MainActor
struct HomeViewStateTests {
    @Test("ISSUE는 불러오는 중이거나 배너가 있을 때만 보인다")
    func showsIssueOnlyWhileLoadingOrWithBanners() {
        var state = HomeViewState()
        #expect(state.showsIssue)

        state.bannerStatus = .ready
        #expect(!state.showsIssue)

        state.banners = [HomePreviewData.banner]
        #expect(state.showsIssue)

        state.banners = []
        state.bannerStatus = .error
        #expect(!state.showsIssue)
    }

    @Test("배치가 정해지기 전에는 ISSUE를 숨긴다")
    func hidesIssueUntilLayoutResolved() {
        var state = HomeViewState()
        state.isIssueLayoutResolved = false
        state.banners = [HomePreviewData.banner]
        #expect(!state.showsIssue)

        state.isIssueLayoutResolved = true
        #expect(state.showsIssue)
    }

    @Test("ISSUE 실험 값은 재개와 날짜 변경 초기화 뒤에도 유지된다")
    func issueExperimentSurvivesStateReset() async {
        var today = Self.date(year: 2026, month: 8, day: 3)
        var loadCount = 0
        let viewModel = HomeViewModel(
            loader: HomePreviewData.loader,
            dateProvider: { today },
            isAuthenticated: { false },
            loadIssueExperiment: {
                loadCount += 1
                return HomeIssueExperiment(isIssueOnTop: true, isAssigned: true)
            }
        )
        #expect(!viewModel.viewState.isIssueLayoutResolved)

        await viewModel.resume()
        #expect(viewModel.viewState.isIssueOnTop)
        #expect(viewModel.viewState.isIssueLayoutResolved)

        today = Self.date(year: 2026, month: 8, day: 4)
        await viewModel.resume()
        #expect(viewModel.viewState.isIssueOnTop)
        #expect(viewModel.viewState.isIssueLayoutResolved)
        #expect(loadCount == 1)
    }

    @Test("ISSUE 노출은 홈을 본 뒤 한 번만 기록한다", arguments: [true, false])
    func reportsIssueExposureOnceAfterPresentation(presentsFirst: Bool) async {
        var exposures: [Bool] = []
        let viewModel = HomeViewModel(
            loader: HomePreviewData.loader,
            isAuthenticated: { false },
            loadIssueExperiment: { HomeIssueExperiment(isIssueOnTop: false, isAssigned: true) },
            onIssueExperimentExposed: { exposures.append($0) }
        )

        if presentsFirst {
            viewModel.markPresented()
            #expect(exposures.isEmpty)
            await viewModel.resume()
        } else {
            await viewModel.resume()
            #expect(exposures.isEmpty)
            viewModel.markPresented()
        }
        viewModel.markPresented()

        #expect(exposures == [false])
    }

    @Test("기본값만 쓰는 사용자는 ISSUE 노출로 기록하지 않는다")
    func doesNotReportDefaultConfigExposure() async {
        var exposures: [Bool] = []
        let viewModel = HomeViewModel(
            loader: HomePreviewData.loader,
            isAuthenticated: { false },
            onIssueExperimentExposed: { exposures.append($0) }
        )

        viewModel.markPresented()
        await viewModel.resume()

        #expect(viewModel.viewState.isIssueLayoutResolved)
        #expect(exposures.isEmpty)
    }

    @Test("홈 행동은 이벤트 이름과 파라미터로 나뉜다")
    func homeInteractionMapsToEvents() {
        let issue = HomeInteraction.issue(bannerID: "banner-1", position: 2)
        #expect(issue.eventName == "home_issue_clicked")
        #expect(issue.parameters["banner_id"] as? String == "banner-1")
        #expect(issue.parameters["position"] as? Int == 2)

        let ranking = HomeInteraction.ranking(section: .yesterday, action: .more)
        #expect(ranking.eventName == "home_ranking_clicked")
        #expect(ranking.parameters["section"] as? String == "yesterday")
        #expect(ranking.parameters["action"] as? String == "more")

        #expect(HomeInteraction.upload(source: .weeklyRecord).parameters["source"] as? String == "weekly_record")
        #expect(HomeInteraction.login.eventName == "home_login_clicked")
        #expect(HomeInteraction.login.parameters.isEmpty)
    }

    @Test("주는 일요일부터 토요일까지 계산하며 연말 경계를 넘는다")
    func weekDatesCrossYearBoundaryFromSunday() {
        let dates = HomeViewState.weekDates(Self.date(year: 2027, month: 1, day: 1))

        #expect(dates.map(Self.dayKey) == [
            "2026-12-27",
            "2026-12-28",
            "2026-12-29",
            "2026-12-30",
            "2026-12-31",
            "2027-01-01",
            "2027-01-02"
        ])
        #expect(dates.map(\.homeWeekdayText) == ["일", "월", "화", "수", "목", "금", "토"])
    }

    @Test("서울 자정의 요일은 UTC 전날이 아닌 주제 날짜와 일치한다")
    func weekdayLabelUsesKSTAtMidnight() {
        let friday = Self.date(year: 2027, month: 1, day: 1)
        var utcCalendar = Calendar(identifier: .gregorian)
        utcCalendar.timeZone = TimeZone(secondsFromGMT: 0)!

        #expect(utcCalendar.component(.weekday, from: friday) == 5)
        #expect(friday.homeWeekdayText == "금")
        #expect(friday.homeFullDateText == "2027년 1월 1일")
        #expect(friday.addingTimeInterval(-1).homeWeekdayText == "목")
    }

    @Test("Asia Seoul 기준 날짜 변경은 홈 상태 날짜를 바꾼다")
    func usesKSTStartOfDayForStateDate() {
        let beforeMidnightKST = RecordMonth.calendar.date(
            from: DateComponents(
                year: 2026,
                month: 12,
                day: 16,
                hour: 23,
                minute: 59,
                second: 59
            )
        )!
        let afterMidnightKST = RecordMonth.calendar.date(byAdding: .second, value: 1, to: beforeMidnightKST)!

        #expect(Self.dayKey(HomeViewState(date: beforeMidnightKST).date) == "2026-12-16")
        #expect(Self.dayKey(HomeViewState(date: afterMidnightKST).date) == "2026-12-17")
    }

    private static func date(year: Int, month: Int, day: Int) -> Date {
        RecordMonth.calendar.date(from: DateComponents(year: year, month: month, day: day))!
    }

    private static func dayKey(_ date: Date) -> String {
        let components = RecordMonth.calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", components.year!, components.month!, components.day!)
    }
}

@MainActor
struct HomeViewModelTests {
    @Test("인기 섹션은 서버 순서를 유지하며 상위 5개만 노출한다")
    func keepsServerOrderAndLimitsPopularSections() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today, photoIDs: ["t1", "t2", "t3", "t4", "t5", "t6"])),
            rankingResult: .success(["y1", "y2", "y3", "y4", "y5", "y6"].map(Self.displayPhoto))
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.trending.status == .ready)
        #expect(viewModel.viewState.trending.photos.map(\.id) == ["t1", "t2", "t3", "t4", "t5"])
        #expect(viewModel.viewState.yesterday.status == .ready)
        #expect(viewModel.viewState.yesterday.photos.map(\.id) == ["y1", "y2", "y3", "y4", "y5"])
    }

    @Test("비로그인 사용자는 개인 기록 API를 호출하지 않는다")
    func guestDoesNotCallPrivateAPIs() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([])
        )
        let viewModel = Self.viewModel(date: today, isAuthenticated: false, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.isAuthenticated == false)
        #expect(viewModel.viewState.hero == .loginRequired)
        #expect(viewModel.viewState.recordsStatus == .ready)
        #expect(loader.calendarRequests.isEmpty)
        #expect(loader.detailRequests.isEmpty)
        #expect(loader.postStatusCallCount == 0)
    }

    @Test("PENDING 기록은 상세 API 없이 썸네일과 대기 상태로 표시한다")
    func pendingRecordSkipsDetail() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let record = Self.record(id: "pending-post", date: today, status: .pending)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [record])]
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)

        await viewModel.resume()

        guard case let .photo(photo) = viewModel.viewState.hero else {
            Issue.record("PENDING 기록이 사진 히어로로 표시되지 않았습니다")
            return
        }
        #expect(photo.isPending)
        #expect(photo.imageSource == record.thumbnailImageSource)
        #expect(photo.signatureSource == nil)
        #expect(loader.detailRequests.isEmpty)
    }

    @Test("APPROVED 상세 조회 실패는 달력 썸네일로 폴백한다")
    func approvedDetailFailureFallsBackToCalendarThumbnail() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let record = Self.record(id: "approved-post", date: today, status: .approved)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [record])],
            detailResult: .failure(TestError.expected)
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)

        await viewModel.resume()

        guard case let .photo(photo) = viewModel.viewState.hero else {
            Issue.record("APPROVED 기록이 사진 히어로로 표시되지 않았습니다")
            return
        }
        #expect(photo.isPending == false)
        #expect(photo.imageSource == record.thumbnailImageSource)
        #expect(photo.signatureSource == nil)
        #expect(loader.detailRequests == ["approved-post"])
    }

    @Test("승인된 사진 카드를 누르면 그 게시물을 내 게시물로 연다")
    func approvedHeroOpensOwnFeed() async throws {
        // Given 맨 위 카드가 승인된 사진(게시물 ID "post-1", 썸네일 "https://cdn.example.com/thumb.webp")
        // When  맨 위 사진 카드를 누른다
        // Then  피드 화면을 게시물 ID "post-1", 내 게시물, 자리 표시 이미지 썸네일로 연다
        let today = Self.date(year: 2026, month: 9, day: 7)
        let thumbnail = ChalkakImageSource.remote(URL(string: "https://cdn.example.com/thumb.webp")!)
        let record = RecordPost(postId: "post-1", topicDate: today, thumbnailImageSource: thumbnail, status: .approved)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [record])],
            detailResult: .success(Self.feedContent(postID: "post-1", date: today))
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)
        await viewModel.resume()

        let target = try #require(viewModel.heroFeedTarget())

        #expect(target.id == "post-1")
        #expect(target.isOwnedByCurrentUser)
        #expect(target.placeholder?.imageSource == thumbnail)
    }

    @Test("검수 대기 사진 카드는 눌러도 피드를 열지 않는다")
    func pendingHeroOpensNothing() async {
        // Given 맨 위 카드가 검수 대기 사진(게시물 ID "post-2", 달력 상태 PENDING)
        // When  맨 위 사진 카드를 누른다
        // Then  피드 화면을 열지 않는다(열 대상 없음)
        let today = Self.date(year: 2026, month: 9, day: 7)
        let record = Self.record(id: "post-2", date: today, status: .pending)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [record])]
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)
        await viewModel.resume()
        guard case let .photo(photo) = viewModel.viewState.hero, photo.isPending, photo.postID == "post-2" else {
            Issue.record("PENDING 기록이 게시물 ID를 가진 검수 대기 카드로 표시되지 않았습니다")
            return
        }

        #expect(viewModel.heroFeedTarget() == nil)
    }

    @Test("검수 대기였던 사진이 승인된 뒤 다시 불러오면 카드를 눌러 피드를 연다")
    func pendingHeroOpensOwnFeedAfterApproval() async throws {
        // Given 맨 위 카드가 검수 대기 사진 "post-2"였다가, 다시 불러온 달력에서 "post-2"가 APPROVED
        // When  맨 위 사진 카드를 누른다
        // Then  피드 화면을 게시물 ID "post-2", 내 게시물로 연다
        let today = Self.date(year: 2026, month: 9, day: 7)
        let month = RecordMonth.current(now: today)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [month: RecordCalendar(month: month, posts: [Self.record(id: "post-2", date: today, status: .pending)])],
            detailResult: .success(Self.feedContent(postID: "post-2", date: today))
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)
        await viewModel.resume()
        guard case let .photo(pendingPhoto) = viewModel.viewState.hero, pendingPhoto.isPending else {
            Issue.record("처음 불러온 카드가 검수 대기 사진으로 표시되지 않았습니다")
            return
        }
        loader.calendars = [month: RecordCalendar(month: month, posts: [Self.record(id: "post-2", date: today, status: .approved)])]
        await viewModel.refresh()

        let target = try #require(viewModel.heroFeedTarget())

        #expect(target.id == "post-2")
        #expect(target.isOwnedByCurrentUser)
    }

    @Test("상세 조회가 실패해 사인 없이 보이는 사진 카드도 그 게시물을 연다")
    func detailFailureHeroOpensOwnFeed() async throws {
        // Given 승인된 오늘 게시물 "post-3"의 상세 조회가 실패해 맨 위 카드가 사인 없이 썸네일만 보임
        // When  맨 위 사진 카드를 누른다
        // Then  피드 화면을 게시물 ID "post-3", 내 게시물로 연다
        let today = Self.date(year: 2026, month: 9, day: 7)
        let record = Self.record(id: "post-3", date: today, status: .approved)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [record])],
            detailResult: .failure(TestError.expected)
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)
        await viewModel.resume()
        guard case let .photo(photo) = viewModel.viewState.hero, photo.signatureSource == nil else {
            Issue.record("상세 조회 실패가 사인 없는 사진 카드로 표시되지 않았습니다")
            return
        }

        let target = try #require(viewModel.heroFeedTarget())

        #expect(target.id == "post-3")
        #expect(target.isOwnedByCurrentUser)
    }

    @Test("게시물 ID를 모르는 사진 카드는 눌러도 아무 화면도 열지 않는다")
    func heroWithoutPostIDOpensNothing() {
        // Given 맨 위 카드가 사진 상태지만 게시물 ID가 없음
        // When  맨 위 사진 카드를 누른다
        // Then  피드 화면을 열지 않는다(열 게시물 없음)
        let today = Self.date(year: 2026, month: 9, day: 7)
        let thumbnail = ChalkakImageSource.remote(URL(string: "https://cdn.example.com/thumb.webp")!)
        var state = HomeViewState(date: today)
        state.hero = .photo(HomeHeroPhoto(imageSource: thumbnail, thumbnailSource: thumbnail, signatureSource: nil, isPending: false, postID: nil))
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: today)), rankingResult: .success([]))
        let viewModel = Self.viewModel(date: today, initialState: state, loader: loader.loader)

        #expect(viewModel.heroFeedTarget() == nil)
    }

    @Test("달력에 없지만 오늘 업로드가 VALIDATING이면 처리 중으로 표시한다")
    func validatingTodayPostStatusShowsProcessing() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [])],
            postStatusResult: .success(
                PhotoUploadTodayPostStatus(
                    topicDate: today,
                    isPosted: true,
                    postID: "validating-post",
                    moderationStatus: .validating
                )
            )
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.hero == .processing)
        #expect(loader.postStatusCallCount == 1)
    }

    @Test("오늘 게시물이 처리 중이고 보관 사진이 그 게시물 것이면 홈 맨 위에 그 사진을 처리 중으로 보여 준다")
    func validatingPostShowsStoredUploadedPhoto() async throws {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 VALIDATING·"p1"
        let today = Self.date(year: 2026, month: 9, day: 7)
        let store = Self.uploadedPhotoStore(storing: "p1")
        let storedURL = try #require(store.url(for: "p1"))
        let loader = Self.loaderWithoutTodayRecord(today: today, postStatusResult: .success(Self.validatingStatus(today: today, postID: "p1")))
        let viewModel = Self.viewModel(date: today, loader: loader.loader, uploadedPhotoStore: store)

        // When  홈을 불러온다
        await viewModel.resume()

        // Then  맨 위 카드가 처리 중이고, 보여 줄 사진이 "p1"의 보관 사진
        #expect(viewModel.viewState.hero == .processingPhoto(.remote(storedURL)))
    }

    @Test("보관 사진이 다른 게시물 것이면 사진 없이 처리 중 문구를 보여 준다")
    func validatingPostWithOtherStoredPhotoShowsProcessingText() async {
        // Given 보관 사진 "p0", 오늘 게시물 상태 VALIDATING·"p1"
        let today = Self.date(year: 2026, month: 9, day: 7)
        let store = Self.uploadedPhotoStore(storing: "p0")
        let loader = Self.loaderWithoutTodayRecord(today: today, postStatusResult: .success(Self.validatingStatus(today: today, postID: "p1")))
        let viewModel = Self.viewModel(date: today, loader: loader.loader, uploadedPhotoStore: store)

        // When  홈을 불러온다
        await viewModel.resume()

        // Then  맨 위 카드가 처리 중이고, 보여 줄 사진이 없다
        #expect(viewModel.viewState.hero == .processing)
    }

    @Test("처리가 끝나 캘린더에 검수 대기로 오면 서버 썸네일을 쓰고 보관 사진을 버린다")
    func pendingRecordUsesServerThumbnailAndDropsStoredPhoto() async {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 "p1" PENDING
        let today = Self.date(year: 2026, month: 9, day: 7)
        let store = Self.uploadedPhotoStore(storing: "p1")
        let record = Self.record(id: "p1", date: today, status: .pending)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [record])]
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader, uploadedPhotoStore: store)

        // When  홈을 불러온다
        await viewModel.resume()

        // Then  맨 위 카드가 서버 썸네일 + 검수 대기이고, "p1"의 보관 사진이 없다
        guard case let .photo(photo) = viewModel.viewState.hero else {
            Issue.record("PENDING 기록이 사진 히어로로 표시되지 않았습니다: \(viewModel.viewState.hero)")
            return
        }
        #expect(photo.isPending)
        #expect(photo.imageSource == .remote(URL(string: "https://example.com/p1-thumb.webp")!))
        #expect(store.url(for: "p1") == nil)
    }

    @Test("처리에 실패해 오늘 게시물이 없어지면 보관 사진을 버린다")
    func processingFailureDropsStoredPhoto() async {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 isPosted=false(처리 실패로 REJECTED)
        let today = Self.date(year: 2026, month: 9, day: 7)
        let store = Self.uploadedPhotoStore(storing: "p1")
        let loader = Self.loaderWithoutTodayRecord(
            today: today,
            postStatusResult: .success(PhotoUploadTodayPostStatus(topicDate: today, isPosted: false, postID: nil, moderationStatus: nil))
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader, uploadedPhotoStore: store)

        // When  홈을 불러온다
        await viewModel.resume()

        // Then  맨 위 카드에 사진이 없고(지금과 같은 상태), "p1"의 보관 사진이 없다
        #expect(viewModel.viewState.hero == .empty)
        #expect(store.url(for: "p1") == nil)
    }

    @Test("캘린더에 아직 없어도 오늘 게시물 처리가 끝났으면 보관 사진을 버린다")
    func finishedProcessingWithoutRecordDropsStoredPhoto() async {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 PENDING·"p1"
        let today = Self.date(year: 2026, month: 9, day: 7)
        let store = Self.uploadedPhotoStore(storing: "p1")
        let loader = Self.loaderWithoutTodayRecord(
            today: today,
            postStatusResult: .success(PhotoUploadTodayPostStatus(topicDate: today, isPosted: true, postID: "p1", moderationStatus: .pending))
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader, uploadedPhotoStore: store)

        // When  홈을 불러온다
        await viewModel.resume()

        // Then  맨 위 카드는 지금처럼 오류이고, "p1"의 보관 사진이 없다
        #expect(viewModel.viewState.hero == .error)
        #expect(store.url(for: "p1") == nil)
    }

    @Test("오늘 게시물 상태를 못 불러오면 보관 사진을 버리지 않는다")
    func postStatusFailureKeepsStoredPhoto() async {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 요청이 네트워크 오류
        let today = Self.date(year: 2026, month: 9, day: 7)
        let store = Self.uploadedPhotoStore(storing: "p1")
        let loader = Self.loaderWithoutTodayRecord(today: today, postStatusResult: .failure(PhotoUploadAPIError.network))
        let viewModel = Self.viewModel(date: today, loader: loader.loader, uploadedPhotoStore: store)

        // When  홈을 불러온다
        await viewModel.resume()

        // Then  맨 위 카드는 지금처럼 오류이고, "p1"의 보관 사진은 남아 있다
        #expect(viewModel.viewState.hero == .error)
        #expect(store.url(for: "p1") != nil)
    }

    private static func uploadedPhotoStore(storing postID: String) -> UploadedPhotoStore {
        let store = UploadedPhotoStore(
            directory: FileManager.default.temporaryDirectory
                .appendingPathComponent("HomeUploadedPhotoTests-\(UUID().uuidString)", isDirectory: true)
        )
        store.save(Data([0x52, 0x49, 0x46, 0x46]), postID: postID)
        return store
    }

    private static func loaderWithoutTodayRecord(
        today: Date,
        postStatusResult: Result<PhotoUploadTodayPostStatus, Error>
    ) -> HomeLoaderProbe {
        HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [])],
            postStatusResult: postStatusResult
        )
    }

    private static func validatingStatus(today: Date, postID: String) -> PhotoUploadTodayPostStatus {
        PhotoUploadTodayPostStatus(topicDate: today, isPosted: true, postID: postID, moderationStatus: .validating)
    }

    @Test("오늘 주제가 없다는 404는 참여 불가 상태로 표시하고 일반 오류와 구분한다")
    func postStatus404ShowsNoOpenTopic() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today)),
            rankingResult: .success([]),
            calendars: [RecordMonth.current(now: today): RecordCalendar(month: RecordMonth.current(now: today), posts: [])],
            postStatusResult: .failure(PhotoUploadAPIError.http(statusCode: 404, message: nil))
        )
        let viewModel = Self.viewModel(date: today, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.hero == .noOpenTopic)
    }

    @Test("오늘 주제 조회 404는 주제와 오늘 인기 섹션을 빈 ready 상태로 둔다")
    func todayTopic404KeepsPublicSectionsReady() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let loader = HomeLoaderProbe(
            todayResult: .failure(DisplayAPIError.http(404)),
            rankingResult: .success([])
        )
        let viewModel = Self.viewModel(date: today, isAuthenticated: false, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.topic == "")
        #expect(viewModel.viewState.topicStatus == .ready)
        #expect(viewModel.viewState.trending.status == .ready)
        #expect(viewModel.viewState.trending.photos.isEmpty)
    }

    @Test("랭킹 실패는 다른 섹션 로딩 결과를 유지한다")
    func rankingFailureDoesNotClearOtherSections() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let loader = HomeLoaderProbe(
            todayResult: .success(Self.displayContent(date: today, photoIDs: ["today-popular"])),
            rankingResult: .failure(TestError.expected)
        )
        let viewModel = Self.viewModel(date: today, isAuthenticated: false, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.topic == "오늘의 주제")
        #expect(viewModel.viewState.topicStatus == .ready)
        #expect(viewModel.viewState.trending.photos.map(\.id) == ["today-popular"])
        #expect(viewModel.viewState.yesterday.status == .error)
    }

    @Test("취소된 로딩 결과는 현재 상태를 덮어쓰지 않는다")
    func cancelledLoadDoesNotApplyStaleResult() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let gate = SuspendedTodayResult()
        let loader = HomeLoaderProbe(
            todayHandler: { _ in try await gate.load() },
            rankingResult: .success([])
        )
        let initialState = HomeViewState(date: today)
        let viewModel = Self.viewModel(date: today, initialState: initialState, isAuthenticated: false, loader: loader.loader)

        let loadTask = Task { await viewModel.resume() }
        await gate.waitUntilStarted()
        viewModel.cancel()
        await gate.complete(with: .success(Self.displayContent(date: today, topic: "늦은 주제", photoIDs: ["late"])))
        await loadTask.value

        #expect(viewModel.viewState.topic == "")
        #expect(viewModel.viewState.trending.photos.isEmpty)
        #expect(viewModel.viewState.isRefreshing == false)
    }

    @Test("게스트도 최신 배너를 조회하며 랭킹 실패와 독립적으로 표시한다")
    func guestLoadsBannerWhenRankingFails() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .failure(TestError.expected))
        loader.bannerResult = .success(Self.bannerPage())
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.banners == Self.bannerPage().banners)
        #expect(viewModel.viewState.bannerStatus == .ready)
        #expect(viewModel.viewState.yesterday.status == .error)
        #expect(loader.bannerCallCount == 1)
        #expect(loader.calendarRequests.isEmpty)
    }

    @Test("최초 배너 조회 실패는 다른 홈 섹션에 영향을 주지 않는다")
    func initialBannerFailureIsIsolated() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        loader.bannerResult = .failure(TestError.expected)
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)

        await viewModel.resume()

        #expect(viewModel.viewState.banners.isEmpty)
        #expect(viewModel.viewState.bannerStatus == .error)
        #expect(viewModel.viewState.trending.status == .ready)
        #expect(!viewModel.viewState.isRefreshing)
    }

    @Test("새로고침 실패는 기존 배너를 유지하며 빈 성공 응답은 기존 배너를 제거한다")
    func refreshPreservesBannerOnFailureAndClearsOnEmptySuccess() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        loader.bannerResult = .success(Self.bannerPage())
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()

        loader.bannerResult = .failure(TestError.expected)
        await viewModel.refresh()
        #expect(viewModel.viewState.banners == Self.bannerPage().banners)
        #expect(viewModel.viewState.bannerStatus == .error)
        #expect(!viewModel.viewState.isRefreshing)

        loader.bannerResult = .success(BannerPage(currentPage: 1, pageSize: 1, hasNext: false, banners: []))
        await viewModel.refresh()
        #expect(viewModel.viewState.banners.isEmpty)
        #expect(viewModel.viewState.bannerStatus == .ready)
    }

    @Test("취소 이후 도착한 배너 응답은 상태를 덮어쓰지 않는다")
    func cancelledBannerDoesNotApplyStaleResult() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let gate = SuspendedBannerResult()
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        loader.bannerHandler = { try await gate.load() }
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        let task = Task { await viewModel.resume() }
        await gate.waitUntilStarted()
        viewModel.cancel()
        await gate.complete(with: Self.bannerPage())
        await task.value
        #expect(viewModel.viewState.banners.isEmpty)
        #expect(!viewModel.viewState.isRefreshing)
    }

    @Test("배너는 10개씩 누적하며 마지막 페이지 이후와 로딩 중에는 중복 요청하지 않는다")
    func bannerPaginationAppendsAndStops() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        let first = Self.bannerPage(page: 1, hasNext: true, ids: (0..<10).map { "first-\($0)" })
        let second = Self.bannerPage(page: 2, hasNext: false, ids: (0..<10).map { "second-\($0)" })
        loader.bannerResult = .success(first)
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()
        #expect(viewModel.viewState.banners == first.banners)
        let gate = SuspendedBannerResult()
        loader.bannerHandler = { try await gate.load() }
        let task = Task { await viewModel.loadMoreBanners() }
        await gate.waitUntilStarted()
        await viewModel.loadMoreBanners()
        #expect(viewModel.viewState.isLoadingMoreBanners)
        await gate.complete(with: second)
        await task.value
        await viewModel.loadMoreBanners()
        #expect(loader.bannerRequests == [[1, 10], [2, 10]])
        #expect(viewModel.viewState.banners == first.banners + second.banners)
        #expect(!viewModel.viewState.bannerHasNext)
        #expect(!viewModel.viewState.isLoadingMoreBanners)
    }

    @Test("배너 추가 조회 실패 후 같은 페이지를 재시도하고 중복 항목을 제거한다")
    func bannerPaginationRetriesSamePage() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        let first = Self.bannerPage(page: 1, hasNext: true, ids: ["first"])
        loader.bannerResult = .success(first)
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()
        loader.bannerResult = .failure(TestError.expected)
        await viewModel.loadMoreBanners()
        #expect(viewModel.viewState.banners == first.banners)
        #expect(viewModel.viewState.bannerLoadMoreError)
        #expect(viewModel.viewState.bannerHasNext)
        let second = Self.bannerPage(page: 2, hasNext: false, ids: ["first", "next"])
        loader.bannerResult = .success(second)
        await viewModel.loadMoreBanners()
        #expect(loader.bannerRequests == [[1, 10], [2, 10], [2, 10]])
        #expect(viewModel.viewState.banners.map(\.id) == ["first", "next"])
        #expect(!viewModel.viewState.bannerLoadMoreError)
    }

    @Test("hasNext가 false이거나 빈 목록이면 다음 페이지를 요청하지 않는다")
    func bannerPaginationStopsForEmptyOrLastPage() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        for page in [
            Self.bannerPage(page: 1, hasNext: false, ids: ["first"]),
            Self.bannerPage(page: 1, hasNext: true, ids: [])
        ] {
            let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
            loader.bannerResult = .success(page)
            let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
            await viewModel.resume()
            await viewModel.loadMoreBanners()
            #expect(loader.bannerRequests == [[1, 10]])
            #expect(!viewModel.viewState.bannerHasNext)
        }
    }

    @Test("빈 추가 페이지는 기존 목록을 유지하고 페이지 조회를 종료한다")
    func emptyNextBannerPageStops() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        let first = Self.bannerPage(page: 1, hasNext: true, ids: ["first"])
        loader.bannerResult = .success(first)
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()
        loader.bannerResult = .success(Self.bannerPage(page: 2, hasNext: true, ids: []))
        await viewModel.loadMoreBanners()
        await viewModel.loadMoreBanners()
        #expect(loader.bannerRequests == [[1, 10], [2, 10]])
        #expect(viewModel.viewState.banners == first.banners)
        #expect(!viewModel.viewState.bannerHasNext)
    }

    @Test("새로고침은 누적 배너를 교체하고 다음 페이지를 2부터 다시 조회한다")
    func bannerRefreshRestartsPagination() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        loader.bannerResult = .success(Self.bannerPage(page: 1, hasNext: true, ids: ["old"]))
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()
        loader.bannerResult = .success(Self.bannerPage(page: 2, hasNext: false, ids: ["older"]))
        await viewModel.loadMoreBanners()
        loader.bannerResult = .success(Self.bannerPage(page: 1, hasNext: true, ids: ["fresh"]))
        await viewModel.refresh()
        #expect(viewModel.viewState.banners.map(\.id) == ["fresh"])
        loader.bannerResult = .success(Self.bannerPage(page: 2, hasNext: false, ids: ["next"]))
        await viewModel.loadMoreBanners()
        #expect(loader.bannerRequests == [[1, 10], [2, 10], [1, 10], [2, 10]])
        #expect(viewModel.viewState.banners.map(\.id) == ["fresh", "next"])
    }

    @Test("취소 후 늦게 도착한 추가 배너는 적용하지 않는다")
    func cancelledBannerPaginationDoesNotApply() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        loader.bannerResult = .success(Self.bannerPage(page: 1, hasNext: true, ids: ["first"]))
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()
        let gate = SuspendedBannerResult()
        loader.bannerHandler = { try await gate.load() }
        let task = Task { await viewModel.loadMoreBanners() }
        await gate.waitUntilStarted()
        viewModel.cancel()
        await gate.complete(with: Self.bannerPage(page: 2, hasNext: false, ids: ["late"]))
        await task.value
        #expect(viewModel.viewState.banners.map(\.id) == ["first"])
        #expect(!viewModel.viewState.isLoadingMoreBanners)
    }

    @Test("새로고침 후 도착한 이전 추가 배너는 새 목록을 덮어쓰지 않는다")
    func refreshIgnoresStaleBannerPagination() async {
        let date = Self.date(year: 2026, month: 10, day: 20)
        let loader = HomeLoaderProbe(todayResult: .success(Self.displayContent(date: date)), rankingResult: .success([]))
        loader.bannerResult = .success(Self.bannerPage(page: 1, hasNext: true, ids: ["first"]))
        let viewModel = Self.viewModel(date: date, isAuthenticated: false, loader: loader.loader)
        await viewModel.resume()
        let gate = SuspendedBannerResult()
        loader.bannerHandler = { try await gate.load() }
        let task = Task { await viewModel.loadMoreBanners() }
        await gate.waitUntilStarted()
        loader.bannerHandler = nil
        loader.bannerResult = .success(Self.bannerPage(page: 1, hasNext: false, ids: ["fresh"]))
        await viewModel.refresh()
        await gate.complete(with: Self.bannerPage(page: 2, hasNext: false, ids: ["late"]))
        await task.value
        #expect(viewModel.viewState.banners.map(\.id) == ["fresh"])
        #expect(viewModel.viewState.bannerCurrentPage == 1)
        #expect(!viewModel.viewState.isLoadingMoreBanners)
    }

    private static func bannerPage(page: Int, hasNext: Bool, ids: [String]) -> BannerPage {
        let template = bannerPage().banners[0]
        return BannerPage(currentPage: page, pageSize: 10, hasNext: hasNext, banners: ids.map { id in
            Banner(id: id, title: template.title, subtitle: template.subtitle,
                   webViewURL: template.webViewURL, thumbnailURL: template.thumbnailURL, createdAt: template.createdAt)
        })
    }

    private static func bannerPage() -> BannerPage {
        BannerPage(currentPage: 1, pageSize: 1, hasNext: true, banners: [Banner(
            id: "banner-id", title: "서버 배너 제목", subtitle: "서버 배너 설명",
            webViewURL: URL(string: "https://example.com/issue")!,
            thumbnailURL: URL(string: "https://example.com/banner.jpg")!,
            createdAt: "2026-10-20T08:08:11.001Z"
        )])
    }

    private static func viewModel(
        date: Date,
        initialState: HomeViewState? = nil,
        isAuthenticated: Bool = true,
        loader: HomeDataLoader,
        uploadedPhotoStore: UploadedPhotoStore? = nil
    ) -> HomeViewModel {
        HomeViewModel(
            initialState: initialState ?? HomeViewState(),
            loader: loader,
            uploadedPhotoStore: uploadedPhotoStore,
            dateProvider: { date },
            isAuthenticated: { isAuthenticated }
        )
    }

    private static func date(year: Int, month: Int, day: Int) -> Date {
        RecordMonth.calendar.date(from: DateComponents(year: year, month: month, day: day))!
    }

    fileprivate static func displayContent(
        date: Date,
        topic: String = "오늘의 주제",
        photoIDs: [String] = []
    ) -> DisplayContent {
        DisplayContent(
            topicDate: date,
            topic: topic,
            page: DisplayPage(
                photos: photoIDs.map(displayPhoto),
                currentPage: 1,
                hasNext: false,
                randomSeed: nil
            )
        )
    }

    private static func displayPhoto(id: String) -> DisplayPhoto {
        DisplayPhoto(
            id: id,
            originalImageSource: .remote(URL(string: "https://example.com/\(id).webp")!),
            thumbnailImageSource: .remote(URL(string: "https://example.com/\(id)-thumb.webp")!),
            signatureOriginalImageSource: .remote(URL(string: "https://example.com/\(id)-signature.png")!),
            signatureThumbnailImageSource: .remote(URL(string: "https://example.com/\(id)-signature-thumb.png")!),
            contentDescription: "테스트 사진 \(id)",
            title: id,
            likeCount: 1,
            isLiked: false,
            isOwnedByCurrentUser: false
        )
    }

    private static func feedContent(postID: String, date: Date) -> FeedContent {
        FeedContent(
            dateLabel: FeedDateLabel.make(from: date),
            topicDate: date,
            topic: "오늘의 주제",
            post: FeedPost(
                id: postID,
                originalImageSource: .remote(URL(string: "https://cdn.example.com/original.webp")!),
                signatureImageSource: .remote(URL(string: "https://cdn.example.com/signature.png")!),
                contentDescription: "내 사진",
                likeCount: 0,
                isLiked: false,
                isOwnedByCurrentUser: true
            )
        )
    }

    private static func record(id: String, date: Date, status: RecordPostStatus) -> RecordPost {
        RecordPost(
            postId: id,
            topicDate: date,
            thumbnailImageSource: .remote(URL(string: "https://example.com/\(id)-thumb.webp")!),
            status: status
        )
    }
}

@MainActor
struct DisplayViewModelHomeRoutingTests {
    @Test("홈에서 인기 더보기로 진입하면 첫 페이지를 popular 정렬로 요청한다")
    func initialPopularSortIsUsedForFirstPageLoad() async {
        let today = Self.date(year: 2026, month: 9, day: 7)
        let recorder = DisplayFirstPageRecorder(content: HomeViewModelTests.displayContent(date: today))
        let viewModel = DisplayViewModel(
            initialDate: today,
            initialSort: .popular,
            dateProvider: { today },
            firstPageHandler: { date, sort, _ in
                await recorder.load(date: date, sort: sort)
            }
        )

        await viewModel.load()

        #expect(await recorder.requests == [
            DisplayFirstPageRequest(date: today, sort: "popular")
        ])
        #expect(Self.sortKey(viewModel.viewState.selectedSort) == "popular")
    }

    private static func date(year: Int, month: Int, day: Int) -> Date {
        RecordMonth.calendar.date(from: DateComponents(year: year, month: month, day: day))!
    }

    nonisolated fileprivate static func sortKey(_ sort: DisplaySort) -> String {
        switch sort {
        case .latest:
            "latest"
        case .popular:
            "popular"
        case .random:
            "random"
        }
    }
}

private enum TestError: Error {
    case expected
}

private struct DisplayFirstPageRequest: Equatable, Sendable {
    let date: Date
    let sort: String
}

private actor DisplayFirstPageRecorder {
    private(set) var requests: [DisplayFirstPageRequest] = []
    private let content: DisplayContent

    init(content: DisplayContent) {
        self.content = content
    }

    func load(date: Date, sort: DisplaySort) -> Result<DisplayContent, DisplayError> {
        requests.append(DisplayFirstPageRequest(date: date, sort: DisplayViewModelHomeRoutingTests.sortKey(sort)))
        return .success(content)
    }
}

@MainActor
private final class HomeLoaderProbe {
    private var todayHandler: @Sendable (Date) async throws -> DisplayContent
    private var rankingResult: Result<[DisplayPhoto], Error>
    // 테스트 중간에 바꿔 "다시 불러오기" 결과를 바꿀 수 있다.
    var calendars: [RecordMonth: RecordCalendar]
    private var detailResult: Result<FeedContent, Error>
    private var postStatusResult: Result<PhotoUploadTodayPostStatus, Error>
    private(set) var calendarRequests: [RecordMonth] = []
    private(set) var detailRequests: [String] = []
    private(set) var postStatusCallCount = 0
    private(set) var bannerCallCount = 0
    private(set) var bannerRequests: [[Int]] = []
    var bannerResult: Result<BannerPage, Error> = .success(BannerPage(currentPage: 1, pageSize: 1, hasNext: false, banners: []))
    var bannerHandler: (@Sendable () async throws -> BannerPage)?

    init(
        todayHandler: @escaping @Sendable (Date) async throws -> DisplayContent,
        rankingResult: Result<[DisplayPhoto], Error>,
        calendars: [RecordMonth: RecordCalendar]? = nil,
        detailResult: Result<FeedContent, Error> = .failure(TestError.expected),
        postStatusResult: Result<PhotoUploadTodayPostStatus, Error> = .failure(TestError.expected)
    ) {
        self.todayHandler = todayHandler
        self.rankingResult = rankingResult
        self.calendars = calendars ?? [:]
        self.detailResult = detailResult
        self.postStatusResult = postStatusResult
    }

    convenience init(
        todayResult: Result<DisplayContent, Error>,
        rankingResult: Result<[DisplayPhoto], Error>,
        calendars: [RecordMonth: RecordCalendar]? = nil,
        detailResult: Result<FeedContent, Error> = .failure(TestError.expected),
        postStatusResult: Result<PhotoUploadTodayPostStatus, Error> = .failure(TestError.expected)
    ) {
        self.init(
            todayHandler: { _ in try todayResult.get() },
            rankingResult: rankingResult,
            calendars: calendars,
            detailResult: detailResult,
            postStatusResult: postStatusResult
        )
    }

    nonisolated var loader: HomeDataLoader {
        HomeDataLoader(
            today: { date in try await self.loadToday(date) },
            ranking: { _ in try await self.loadRanking() },
            calendar: { month in
                try await self.loadCalendar(month)
            },
            detail: { postID in
                try await self.loadDetail(postID)
            },
            banners: { page, pageSize in try await self.loadBanners(page: page, pageSize: pageSize) },
            postStatus: {
                try await self.loadPostStatus()
            }
        )
    }

    private func loadToday(_ date: Date) async throws -> DisplayContent {
        try await todayHandler(date)
    }

    private func loadRanking() throws -> [DisplayPhoto] {
        try rankingResult.get()
    }

    private func loadCalendar(_ month: RecordMonth) throws -> RecordCalendar {
        calendarRequests.append(month)
        guard let calendar = calendars[month] else { throw TestError.expected }
        return calendar
    }

    private func loadDetail(_ postID: String) throws -> FeedContent {
        detailRequests.append(postID)
        return try detailResult.get()
    }

    private func loadBanners(page: Int, pageSize: Int) async throws -> BannerPage {
        bannerRequests.append([page, pageSize])
        bannerCallCount += 1
        if let bannerHandler { return try await bannerHandler() }
        return try bannerResult.get()
    }

    private func loadPostStatus() throws -> PhotoUploadTodayPostStatus {
        postStatusCallCount += 1
        return try postStatusResult.get()
    }
}

private actor SuspendedTodayResult {
    private var didStart = false
    private var startWaiters: [CheckedContinuation<Void, Never>] = []
    private var resultContinuation: CheckedContinuation<DisplayContent, Error>?

    func waitUntilStarted() async {
        guard !didStart else { return }
        await withCheckedContinuation { continuation in
            startWaiters.append(continuation)
        }
    }

    func load() async throws -> DisplayContent {
        didStart = true
        startWaiters.forEach { $0.resume() }
        startWaiters.removeAll()
        return try await withCheckedThrowingContinuation { continuation in
            resultContinuation = continuation
        }
    }

    func complete(with result: Result<DisplayContent, Error>) {
        resultContinuation?.resume(with: result)
        resultContinuation = nil
    }
}

private actor SuspendedBannerResult {
    private var didStart = false
    private var startWaiters: [CheckedContinuation<Void, Never>] = []
    private var resultContinuation: CheckedContinuation<BannerPage, Error>?

    func waitUntilStarted() async {
        guard !didStart else { return }
        await withCheckedContinuation { startWaiters.append($0) }
    }

    func load() async throws -> BannerPage {
        didStart = true
        startWaiters.forEach { $0.resume() }
        startWaiters.removeAll()
        return try await withCheckedThrowingContinuation { resultContinuation = $0 }
    }

    func complete(with result: BannerPage) {
        resultContinuation?.resume(returning: result)
        resultContinuation = nil
    }
}
