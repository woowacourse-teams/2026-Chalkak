package com.stonefive.chalkak.feature.home

import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.AiReview
import com.stonefive.chalkak.domain.model.AuthorPostsPage
import com.stonefive.chalkak.domain.model.Banner
import com.stonefive.chalkak.domain.model.BannerPage
import com.stonefive.chalkak.domain.model.FailedPhotoUpload
import com.stonefive.chalkak.domain.model.HomeFailure
import com.stonefive.chalkak.domain.model.HomeLike
import com.stonefive.chalkak.domain.model.HomeQuery
import com.stonefive.chalkak.domain.model.HomeResult
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.NotificationDetail
import com.stonefive.chalkak.domain.model.NotificationFailure
import com.stonefive.chalkak.domain.model.NotificationPage
import com.stonefive.chalkak.domain.model.NotificationPushSettings
import com.stonefive.chalkak.domain.model.NotificationPushSettingsUpdate
import com.stonefive.chalkak.domain.model.NotificationResult
import com.stonefive.chalkak.domain.model.PendingPhotoUpload
import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import com.stonefive.chalkak.domain.model.PhotoUploadQueue
import com.stonefive.chalkak.domain.model.Post
import com.stonefive.chalkak.domain.model.PostCalendar
import com.stonefive.chalkak.domain.model.PostCalendarItem
import com.stonefive.chalkak.domain.model.PostContent
import com.stonefive.chalkak.domain.model.PostDetail
import com.stonefive.chalkak.domain.model.PostPage
import com.stonefive.chalkak.domain.model.PostSort
import com.stonefive.chalkak.domain.model.PostStatus
import com.stonefive.chalkak.domain.model.PostUpdate
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AiReviewFailure
import com.stonefive.chalkak.domain.repository.AiReviewRepository
import com.stonefive.chalkak.domain.repository.AiReviewResponseResult
import com.stonefive.chalkak.domain.repository.BannerRepository
import com.stonefive.chalkak.domain.repository.NotificationRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadQueueRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.domain.repository.UploadedPostPhotoRepository
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `today and yesterday rankings request popular and preserve server order`() = runTest {
        val repository = FakeHomeRepository()
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(listOf(HomeQuery(TODAY, PostSort.POPULAR, 1)), repository.contentQueries)
        assertEquals(listOf(HomeQuery(TODAY.minusDays(1), PostSort.POPULAR, 1)), repository.pageQueries)
        assertEquals(
            listOf("rank-1", "rank-2"),
            viewModel.uiState.value.trending.photos
                .map { it.id },
        )
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.yesterday.status)
    }

    @Test
    fun `Sunday to Saturday week crosses year boundary and includes pending records`() = runTest {
        val date = LocalDate.of(2027, 1, 1)
        val repository = FakeHomeRepository().apply {
            records = listOf(
                record(LocalDate.of(2026, 12, 27), PostStatus.APPROVED),
                record(date, PostStatus.PENDING),
            )
        }
        val viewModel = createViewModel(repository, dateProvider = { date })
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2027, 1)), repository.months)
        assertEquals(
            LocalDate.of(2026, 12, 27),
            state.week
                .first()
                .date,
        )
        assertEquals(
            LocalDate.of(2027, 1, 2),
            state.week
                .last()
                .date,
        )
        assertEquals(2, state.week.count { it.post != null })
        assertEquals(HomeHeroState.Photo("thumb-$date", isPending = true, postId = "own-$date"), state.hero)
        assertTrue(repository.details.isEmpty())
    }

    @Test
    fun `Sunday starts new week`() {
        val sunday = LocalDate.of(2026, 10, 4)
        assertEquals(sunday, homeWeekDates(sunday).first())
        assertEquals(sunday.plusDays(6), homeWeekDates(sunday).last())
    }

    @Test
    fun `approved hero loads original and signature by calendar id outside ranking page`() = runTest {
        val repository = FakeHomeRepository().apply { records = listOf(record(TODAY, PostStatus.APPROVED)) }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(listOf("own-$TODAY"), repository.details)
        assertEquals(
            HomeHeroState.Photo(
                "original-own-$TODAY",
                "thumb-$TODAY",
                "signature",
                "signature-thumb",
                postId = "own-$TODAY",
            ),
            viewModel.uiState.value.hero,
        )
    }

    @Test
    fun `approved detail failure preserves calendar photo`() = runTest {
        val repository = FakeHomeRepository().apply {
            records = listOf(record(TODAY, PostStatus.APPROVED))
            detailFailure = true
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Photo("thumb-$TODAY", postId = "own-$TODAY"), viewModel.uiState.value.hero)
    }

    @Test
    fun `승인된 사진 카드는 그대로 그 게시물 피드를 연다`() = runTest {
        // Given 맨 위 카드가 승인된 사진(게시물 ID "post-1", 썸네일 "https://cdn.example.com/thumb.webp")
        val repository = FakeHomeRepository().apply {
            records =
                listOf(PostCalendarItem("post-1", TODAY, "https://cdn.example.com/thumb.webp", PostStatus.APPROVED))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()

        // When  맨 위 사진 카드를 누른다
        val target = viewModel.uiState.value.hero.feedTarget

        // Then  피드 화면을 게시물 ID "post-1", 내 게시물, 자리 표시 이미지 "https://cdn.example.com/thumb.webp"로 연다
        assertEquals(
            HomeFeedTarget(
                postId = "post-1",
                isOwnedByCurrentUser = true,
                thumbnailImageUrl = "https://cdn.example.com/thumb.webp",
            ),
            target,
        )
    }

    @Test
    fun `검수 대기 사진 카드는 피드를 열지 않는다`() = runTest {
        // Given 맨 위 카드가 검수 대기 사진(게시물 ID "post-2", PENDING)
        val repository = FakeHomeRepository().apply {
            records =
                listOf(PostCalendarItem("post-2", TODAY, "https://cdn.example.com/pending.webp", PostStatus.PENDING))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()

        // When  맨 위 사진 카드를 누른다(열 피드를 구한다)
        val target = viewModel.uiState.value.hero.feedTarget

        // Then  열 피드가 없음(null)
        assertEquals(null, target)
    }

    @Test
    fun `새로고침해 검수 대기가 승인으로 바뀌면 카드가 피드를 연다`() = runTest {
        // Given 맨 위 카드가 검수 대기 사진 "post-2"이고, 서버의 오늘 게시물이 APPROVED로 바뀜
        val repository = FakeHomeRepository().apply {
            records =
                listOf(PostCalendarItem("post-2", TODAY, "https://cdn.example.com/pending.webp", PostStatus.PENDING))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        repository.records =
            listOf(PostCalendarItem("post-2", TODAY, "https://cdn.example.com/pending.webp", PostStatus.APPROVED))

        // When  홈을 새로고침하고 맨 위 사진 카드를 누른다
        viewModel.refresh()
        advanceUntilIdle()
        val target = viewModel.uiState.value.hero.feedTarget

        // Then  열 피드가 게시물 ID "post-2", 내 게시물
        assertEquals("post-2", target?.postId)
        assertEquals(true, target?.isOwnedByCurrentUser)
    }

    @Test
    fun `상세 조회가 실패해 사인 없이 보이는 사진 카드도 그 게시물을 연다`() = runTest {
        // Given 승인된 오늘 게시물 "post-3"의 상세 조회가 실패해 맨 위 카드가 사인 없이 썸네일만 보임
        val repository = FakeHomeRepository().apply {
            records =
                listOf(PostCalendarItem("post-3", TODAY, "https://cdn.example.com/thumb-3.webp", PostStatus.APPROVED))
            detailFailure = true
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()

        // When  맨 위 사진 카드를 누른다
        val target = viewModel.uiState.value.hero.feedTarget

        // Then  피드 화면을 게시물 ID "post-3", 내 게시물로 연다
        assertEquals("post-3", target?.postId)
        assertEquals(true, target?.isOwnedByCurrentUser)
    }

    @Test
    fun `게시물 ID를 모르는 사진 카드는 눌러도 아무 화면도 열지 않는다`() {
        // Given 맨 위 카드가 사진 상태지만 게시물 ID가 없음
        val hero = HomeHeroState.Photo(imageUrl = "https://cdn.example.com/thumb.webp", postId = null)

        // When  맨 위 사진 카드를 누른다
        val target = hero.feedTarget

        // Then  피드 화면을 열지 않는다(열 게시물 없음)
        assertEquals(null, target)
    }

    @Test
    fun `validating upload is processing rather than empty`() = runTest {
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Success(
                TodayPostStatus(TODAY, true, "validating", TodayPostModerationStatus.VALIDATING),
            )
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Processing, viewModel.uiState.value.hero)
    }

    @Test
    fun `오늘 게시물이 처리 중이고 보관 사진이 그 게시물 것이면 홈 맨 위에 그 사진을 처리 중으로 보여 준다`() = runTest {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 VALIDATING·"p1"
        // When  홈을 불러온다
        // Then  맨 위 카드가 처리 중이고, 보여 줄 사진이 "p1"의 보관 사진
        val photos = FakeUploadedPostPhotoRepository(postId = "p1")
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Success(
                TodayPostStatus(TODAY, true, "p1", TodayPostModerationStatus.VALIDATING),
            )
        }
        val viewModel = createViewModel(repository, uploadedPhotoRepository = photos)
        advanceUntilIdle()
        assertEquals(HomeHeroState.ProcessingPhoto("/cache/p1.webp"), viewModel.uiState.value.hero)
    }

    @Test
    fun `보관 사진이 다른 게시물 것이면 사진 없이 처리 중 문구를 보여 준다`() = runTest {
        // Given 보관 사진 "p0", 오늘 게시물 상태 VALIDATING·"p1"
        // When  홈을 불러온다
        // Then  맨 위 카드가 처리 중이고, 보여 줄 사진이 없다
        val photos = FakeUploadedPostPhotoRepository(postId = "p0")
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Success(
                TodayPostStatus(TODAY, true, "p1", TodayPostModerationStatus.VALIDATING),
            )
        }
        val viewModel = createViewModel(repository, uploadedPhotoRepository = photos)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Processing, viewModel.uiState.value.hero)
    }

    @Test
    fun `처리가 끝나 캘린더에 검수 대기로 오면 서버 썸네일을 쓰고 보관 사진을 버린다`() = runTest {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 "p1" PENDING
        // When  홈을 불러온다
        // Then  맨 위 카드가 서버 썸네일 + 검수 대기이고, "p1"의 보관 사진이 없다
        val photos = FakeUploadedPostPhotoRepository(postId = "p1")
        val repository = FakeHomeRepository().apply {
            records = listOf(PostCalendarItem("p1", TODAY, "thumb-p1", PostStatus.PENDING))
        }
        val viewModel = createViewModel(repository, uploadedPhotoRepository = photos)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Photo("thumb-p1", isPending = true, postId = "p1"), viewModel.uiState.value.hero)
        assertEquals(null, photos.photoPath("p1"))
    }

    @Test
    fun `처리에 실패해 오늘 게시물이 없어지면 보관 사진을 버린다`() = runTest {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 isPosted=false(처리 실패로 REJECTED)
        // When  홈을 불러온다
        // Then  맨 위 카드에 사진이 없고(지금과 같은 상태), "p1"의 보관 사진이 없다
        val photos = FakeUploadedPostPhotoRepository(postId = "p1")
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Success(TodayPostStatus(TODAY, false, null, null))
        }
        val viewModel = createViewModel(repository, uploadedPhotoRepository = photos)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)
        assertEquals(null, photos.photoPath("p1"))
    }

    @Test
    fun `캘린더에 아직 없어도 오늘 게시물 처리가 끝났으면 보관 사진을 버린다`() = runTest {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 PENDING·"p1"
        // When  홈을 불러온다
        // Then  맨 위 카드는 지금처럼 오류이고, "p1"의 보관 사진이 없다
        val photos = FakeUploadedPostPhotoRepository(postId = "p1")
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Success(
                TodayPostStatus(TODAY, true, "p1", TodayPostModerationStatus.PENDING),
            )
        }
        val viewModel = createViewModel(repository, uploadedPhotoRepository = photos)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Error, viewModel.uiState.value.hero)
        assertEquals(null, photos.photoPath("p1"))
    }

    @Test
    fun `오늘 게시물 상태를 못 불러오면 보관 사진을 버리지 않는다`() = runTest {
        // Given 보관 사진 "p1", 캘린더에 오늘 게시물 없음, 오늘 게시물 상태 요청이 네트워크 오류
        // When  홈을 불러온다
        // Then  맨 위 카드는 지금처럼 오류이고, "p1"의 보관 사진은 남아 있다(다시 시도하면 보여 줄 수 있음)
        val photos = FakeUploadedPostPhotoRepository(postId = "p1")
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Failure(TodayPostStatusFailure.Network)
        }
        val viewModel = createViewModel(repository, uploadedPhotoRepository = photos)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Error, viewModel.uiState.value.hero)
        assertEquals("/cache/p1.webp", photos.photoPath("p1"))
    }

    @Test
    fun `no uploaded photo shows empty hero`() = runTest {
        val viewModel = createViewModel(FakeHomeRepository())
        advanceUntilIdle()
        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)
    }

    @Test
    fun `missing today topic is ready for guest without private requests`() = runTest {
        val repository = FakeHomeRepository().apply { todayFailure = HomeFailure.TopicNotFound }
        val viewModel = createViewModel(repository, MutableStateFlow(UserSessionState.Guest))
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("", state.topic)
        assertEquals(HomeSectionStatus.Ready, state.topicStatus)
        assertEquals(HomeRankingState(HomeSectionStatus.Ready), state.trending)
        assertTrue(state.isInitialLoadComplete)
        assertEquals(0, repository.statusCalls)
    }

    @Test
    fun `no open topic does not invite upload even when today topic exists`() = runTest {
        val repository = FakeHomeRepository().apply {
            uploadStatus = TodayPostStatusResult.Failure(TodayPostStatusFailure.NoOpenTopic)
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals("하늘", viewModel.uiState.value.topic)
        assertEquals(HomeHeroState.NoOpenTopic, viewModel.uiState.value.hero)
    }

    @Test
    fun `today network failure remains an error`() = runTest {
        val repository = FakeHomeRepository().apply { todayFailure = HomeFailure.Network }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(HomeSectionStatus.Error, viewModel.uiState.value.topicStatus)
        assertEquals(HomeSectionStatus.Error, viewModel.uiState.value.trending.status)
    }

    @Test
    fun `refresh after topic opens restores topic and empty upload slot`() = runTest {
        val repository = FakeHomeRepository().apply {
            todayFailure = HomeFailure.TopicNotFound
            uploadStatus = TodayPostStatusResult.Failure(TodayPostStatusFailure.NoOpenTopic)
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(HomeHeroState.NoOpenTopic, viewModel.uiState.value.hero)
        repository.todayFailure = null
        repository.uploadStatus = TodayPostStatusResult.Success(TodayPostStatus(TODAY, false, null, null))
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals("하늘", viewModel.uiState.value.topic)
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.topicStatus)
        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)
    }

    @Test
    fun `calendar failure cannot masquerade as no upload or erase public rankings`() = runTest {
        val repository = FakeHomeRepository().apply { calendarFailure = true }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(HomeSectionStatus.Error, viewModel.uiState.value.recordsStatus)
        assertEquals(HomeHeroState.Error, viewModel.uiState.value.hero)
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.trending.status)
    }

    @Test
    fun `yesterday failure leaves personal photo and today ranking usable`() = runTest {
        val repository = FakeHomeRepository().apply {
            records = listOf(record(TODAY, PostStatus.PENDING))
            yesterdayFailure = HomeFailure.Network
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(HomeSectionStatus.Error, viewModel.uiState.value.yesterday.status)
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.trending.status)
        assertTrue(viewModel.uiState.value.hero is HomeHeroState.Photo)
    }

    @Test
    fun `guest does not call private APIs and logout clears owned photo`() = runTest {
        val repository = FakeHomeRepository().apply { records = listOf(record(TODAY, PostStatus.PENDING)) }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user"))
        val viewModel = createViewModel(repository, session)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hero is HomeHeroState.Photo)
        val calls = repository.months.size
        session.value = UserSessionState.Guest
        advanceUntilIdle()
        assertEquals(calls, repository.months.size)
        assertEquals(0, repository.statusCalls)
        assertEquals(HomeHeroState.LoginRequired, viewModel.uiState.value.hero)
        assertTrue(
            viewModel.uiState.value.week
                .all { it.post == null },
        )
        assertFalse(viewModel.uiState.value.isAuthenticated)
    }

    @Test
    fun `재인증이 필요해져도 홈 내용을 비우지 않는다`() = runTest {
        // Given 게시물 3개로 불러온 홈("u1")
        // When  세션 ReauthenticationRequired("u1")
        // Then  홈 게시물 3개 그대로, 게스트용 다시 불러오기 요청 0회
        val repository = FakeHomeRepository().apply {
            todayPhotos = listOf(photo("p1"), photo("p2"), photo("p3"))
        }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("u1"))
        val viewModel = createViewModel(repository, session)
        advanceUntilIdle()
        val contentRequests = repository.contentQueries.size

        session.value = UserSessionState.ReauthenticationRequired("u1")
        advanceUntilIdle()

        assertEquals(
            listOf("p1", "p2", "p3"),
            viewModel.uiState.value.trending.photos
                .map { it.id },
        )
        assertEquals(contentRequests, repository.contentQueries.size)
    }

    @Test
    fun `signed out session waits before preloading home APIs`() = runTest {
        val repository = FakeHomeRepository()
        val session = MutableStateFlow<UserSessionState>(UserSessionState.SignedOut)
        val viewModel = createViewModel(repository, session)
        advanceUntilIdle()

        assertTrue(repository.contentQueries.isEmpty())
        assertTrue(repository.pageQueries.isEmpty())
        assertTrue(repository.months.isEmpty())

        session.value = UserSessionState.Guest
        advanceUntilIdle()

        assertEquals(listOf(HomeQuery(TODAY, PostSort.POPULAR, 1)), repository.contentQueries)
        assertEquals(listOf(HomeQuery(TODAY.minusDays(1), PostSort.POPULAR, 1)), repository.pageQueries)
        assertTrue(repository.months.isEmpty())
        assertTrue(viewModel.isReadyForInitialDisplay.value)
    }

    @Test
    fun `initial display waits for home preload to finish`() = runTest {
        val repository = FakeHomeRepository().apply { calendarGate = CompletableDeferred() }
        val viewModel = createViewModel(repository)
        runCurrent()

        assertFalse(viewModel.isReadyForInitialDisplay.value)

        repository.calendarGate!!.complete(Unit)
        advanceUntilIdle()

        assertTrue(viewModel.isReadyForInitialDisplay.value)
    }

    @Test
    fun `initial display is released after deadline when session stays loading`() = runTest {
        val repository = FakeHomeRepository()
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Loading)
        val viewModel = createViewModel(repository, session)
        runCurrent()
        advanceTimeBy(699)
        runCurrent()
        assertFalse(viewModel.isReadyForInitialDisplay.value)

        advanceTimeBy(1)
        runCurrent()
        assertTrue(viewModel.isReadyForInitialDisplay.value)
        assertEquals(UserSessionState.Loading, session.value)
        assertTrue(repository.contentQueries.isEmpty())
        assertTrue(repository.months.isEmpty())

        session.value = UserSessionState.Authenticated("user")
        advanceUntilIdle()
        assertEquals(listOf(HomeQuery(TODAY, PostSort.POPULAR, 1)), repository.contentQueries)
        assertTrue(viewModel.uiState.value.isInitialLoadComplete)
        assertTrue(viewModel.isReadyForInitialDisplay.value)
    }

    @Test
    fun `session and home loading share initial display deadline`() = runTest {
        val repository = FakeHomeRepository().apply { calendarGate = CompletableDeferred() }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Loading)
        val viewModel = createViewModel(repository, session)
        runCurrent()
        advanceTimeBy(500)
        session.value = UserSessionState.Authenticated("user")
        runCurrent()
        advanceTimeBy(199)
        runCurrent()
        assertFalse(viewModel.isReadyForInitialDisplay.value)

        advanceTimeBy(1)
        runCurrent()
        assertTrue(viewModel.isReadyForInitialDisplay.value)
        assertFalse(viewModel.uiState.value.isInitialLoadComplete)

        repository.calendarGate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isInitialLoadComplete)
    }

    @Test
    fun `first presentation after KST midnight refreshes preloaded content`() = runTest {
        var date = LocalDate.of(2026, 10, 10)
        val repository = FakeHomeRepository()
        val viewModel = createViewModel(repository, dateProvider = { date })
        advanceUntilIdle()

        date = date.plusDays(1)
        repository.records = listOf(record(date, PostStatus.PENDING))
        viewModel.onResume()
        advanceUntilIdle()

        assertEquals(date, viewModel.uiState.value.date)
        assertEquals(
            date,
            viewModel.uiState.value.week
                .first()
                .date,
        )
        assertEquals(
            HomeHeroState.Photo("thumb-$date", isPending = true, postId = "own-$date"),
            viewModel.uiState.value.hero,
        )
        assertEquals(listOf(date.minusDays(1), date), repository.contentQueries.map { it.date })
        assertEquals(listOf(date.minusDays(2), date.minusDays(1)), repository.pageQueries.map { it.date })
    }

    @Test
    fun `returning from upload refreshes and crossing KST midnight moves week`() = runTest {
        var date = LocalDate.of(2026, 10, 10)
        val repository = FakeHomeRepository()
        val viewModel = createViewModel(repository, dateProvider = { date })
        advanceUntilIdle()
        viewModel.onResume()
        assertEquals(1, repository.contentQueries.size)
        date = date.plusDays(1)
        repository.records = listOf(record(date, PostStatus.PENDING))
        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(date, viewModel.uiState.value.date)
        assertEquals(
            date,
            viewModel.uiState.value.week
                .first()
                .date,
        )
        assertTrue((viewModel.uiState.value.hero as HomeHeroState.Photo).isPending)
        assertEquals(2, repository.contentQueries.size)
    }

    @Test
    fun `returning home keeps cached content without refresh indicator and updates silently`() = runTest {
        val repository = FakeHomeRepository().apply {
            records = listOf(record(TODAY, PostStatus.PENDING))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        viewModel.onResume()
        val cached = viewModel.uiState.value
        repository.calendarGate = CompletableDeferred()
        repository.records = emptyList()

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(cached.hero, viewModel.uiState.value.hero)
        assertEquals(cached.week, viewModel.uiState.value.week)
        assertEquals(cached.trending, viewModel.uiState.value.trending)
        assertFalse(viewModel.uiState.value.isRefreshing)

        repository.calendarGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)
        assertFalse(viewModel.uiState.value.isRefreshing)
    }

    @Test
    fun `manual refresh shows indicator while preserving cached content`() = runTest {
        val repository = FakeHomeRepository().apply {
            records = listOf(record(TODAY, PostStatus.PENDING))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        val cached = viewModel.uiState.value
        repository.calendarGate = CompletableDeferred()

        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(cached.hero, viewModel.uiState.value.hero)
        assertEquals(cached.week, viewModel.uiState.value.week)
        assertTrue(viewModel.uiState.value.isRefreshing)

        repository.calendarGate!!.complete(Unit)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isRefreshing)
    }

    @Test
    fun `late cancelled private request cannot repopulate guest state`() = runTest {
        val repository = FakeHomeRepository().apply {
            records = listOf(record(TODAY, PostStatus.PENDING))
            calendarGate = CompletableDeferred()
        }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user"))
        val viewModel = createViewModel(repository, session)
        session.value = UserSessionState.Guest
        repository.calendarGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(HomeHeroState.LoginRequired, viewModel.uiState.value.hero)
        assertTrue(
            viewModel.uiState.value.week
                .all { it.post == null },
        )
    }

    @Test
    fun `guest loads latest banner independently of failed rankings`() = runTest {
        val repository = FakeHomeRepository().apply {
            todayFailure = HomeFailure.Network
            bannerResult = HomeResult.Success(BannerPage(1, 1, true, listOf(banner())))
        }
        val viewModel = createViewModel(repository, MutableStateFlow(UserSessionState.Guest))
        advanceUntilIdle()
        assertEquals(listOf(1 to 10), repository.bannerQueries)
        assertEquals(listOf(banner()), viewModel.uiState.value.banners)
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.bannerStatus)
        assertEquals(0, repository.statusCalls)
    }

    @Test
    fun `initial banner failure does not fail other home sections`() = runTest {
        val repository = FakeHomeRepository().apply { bannerResult = HomeResult.Failure(HomeFailure.Network) }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertTrue(
            viewModel.uiState.value.banners
                .isEmpty(),
        )
        assertEquals(HomeSectionStatus.Error, viewModel.uiState.value.bannerStatus)
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.trending.status)
        assertTrue(viewModel.uiState.value.isInitialLoadComplete)
    }

    @Test
    fun `refresh preserves banner on failure and removes it on empty success`() = runTest {
        val repository = FakeHomeRepository().apply {
            bannerResult = HomeResult.Success(BannerPage(1, 1, false, listOf(banner())))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        repository.bannerResult = HomeResult.Failure(HomeFailure.Network)
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(listOf(banner()), viewModel.uiState.value.banners)
        assertFalse(viewModel.uiState.value.isRefreshing)
        repository.bannerResult = HomeResult.Success(BannerPage(1, 1, false, emptyList()))
        viewModel.refresh()
        advanceUntilIdle()
        assertTrue(
            viewModel.uiState.value.banners
                .isEmpty(),
        )
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.bannerStatus)
    }

    @Test
    fun `slow banner does not delay initial home readiness`() = runTest {
        val repository = FakeHomeRepository().apply { bannerGate = CompletableDeferred() }
        val viewModel = createViewModel(repository)
        runCurrent()
        assertTrue(viewModel.isReadyForInitialDisplay.value)
        assertEquals(HomeSectionStatus.Loading, viewModel.uiState.value.bannerStatus)
        repository.bannerGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(HomeSectionStatus.Ready, viewModel.uiState.value.bannerStatus)
    }

    @Test
    fun `cancelled banner response cannot repopulate signed out home`() = runTest {
        val repository = FakeHomeRepository().apply {
            bannerGate = CompletableDeferred()
            bannerResult = HomeResult.Success(BannerPage(1, 1, false, listOf(banner())))
        }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user"))
        val viewModel = createViewModel(repository, session)
        runCurrent()
        session.value = UserSessionState.SignedOut
        runCurrent()
        repository.bannerGate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(
            viewModel.uiState.value.banners
                .isEmpty(),
        )
    }

    @Test
    fun `banner pagination appends ten items and stops after last page`() = runTest {
        val first = List(10) { banner().copy(id = "first-$it") }
        val second = List(10) { banner().copy(id = "second-$it") }
        val repository = FakeHomeRepository().apply {
            bannerResult = HomeResult.Success(BannerPage(1, 10, true, first))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        assertEquals(first, viewModel.uiState.value.banners)
        repository.bannerResult = HomeResult.Success(BannerPage(2, 10, false, second))
        viewModel.loadMoreBanners()
        viewModel.loadMoreBanners()
        advanceUntilIdle()
        viewModel.loadMoreBanners()
        advanceUntilIdle()
        assertEquals(listOf(1 to 10, 2 to 10), repository.bannerQueries)
        assertEquals(first + second, viewModel.uiState.value.banners)
        assertFalse(viewModel.uiState.value.bannerHasNext)
        assertFalse(viewModel.uiState.value.isLoadingMoreBanners)
    }

    @Test
    fun `banner pagination failure retries same page and deduplicates overlapping items`() = runTest {
        val repository = FakeHomeRepository().apply {
            bannerResult = HomeResult.Success(BannerPage(1, 10, true, listOf(banner())))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        repository.bannerResult = HomeResult.Failure(HomeFailure.Network)
        viewModel.loadMoreBanners()
        advanceUntilIdle()
        assertEquals(listOf(banner()), viewModel.uiState.value.banners)
        assertTrue(viewModel.uiState.value.bannerLoadMoreError)
        assertTrue(viewModel.uiState.value.bannerHasNext)
        val next = banner().copy(id = "next")
        repository.bannerResult = HomeResult.Success(BannerPage(2, 10, false, listOf(banner(), next)))
        viewModel.loadMoreBanners()
        advanceUntilIdle()
        assertEquals(listOf(1 to 10, 2 to 10, 2 to 10), repository.bannerQueries)
        assertEquals(listOf(banner(), next), viewModel.uiState.value.banners)
        assertFalse(viewModel.uiState.value.bannerLoadMoreError)
    }

    @Test
    fun `banner pagination does not request after false or empty page`() = runTest {
        for (page in listOf(
            BannerPage(1, 10, false, listOf(banner())),
            BannerPage(1, 10, true, emptyList()),
        )) {
            val repository = FakeHomeRepository().apply { bannerResult = HomeResult.Success(page) }
            val viewModel = createViewModel(repository)
            advanceUntilIdle()
            viewModel.loadMoreBanners()
            advanceUntilIdle()
            assertEquals(listOf(1 to 10), repository.bannerQueries)
        }
    }

    @Test
    fun `banner refresh replaces accumulated pages and restarts pagination`() = runTest {
        val repository = FakeHomeRepository().apply {
            bannerResult = HomeResult.Success(BannerPage(1, 10, true, listOf(banner())))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        repository.bannerResult = HomeResult.Success(BannerPage(2, 10, false, listOf(banner().copy(id = "old"))))
        viewModel.loadMoreBanners()
        advanceUntilIdle()
        val fresh = banner().copy(id = "fresh")
        repository.bannerResult = HomeResult.Success(BannerPage(1, 10, true, listOf(fresh)))
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(listOf(fresh), viewModel.uiState.value.banners)
        repository.bannerResult = HomeResult.Success(BannerPage(2, 10, false, emptyList()))
        viewModel.loadMoreBanners()
        advanceUntilIdle()
        viewModel.loadMoreBanners()
        assertEquals(listOf(1 to 10, 2 to 10, 1 to 10, 2 to 10), repository.bannerQueries)
        assertFalse(viewModel.uiState.value.bannerHasNext)
    }

    @Test
    fun `refresh cancels pagination and ignores late response`() = runTest {
        val repository = FakeHomeRepository().apply {
            bannerResult = HomeResult.Success(BannerPage(1, 10, true, listOf(banner())))
        }
        val viewModel = createViewModel(repository)
        advanceUntilIdle()
        val staleGate = CompletableDeferred<Unit>()
        repository.bannerGate = staleGate
        viewModel.loadMoreBanners()
        runCurrent()
        repository.bannerGate = null
        val fresh = banner().copy(id = "fresh")
        repository.bannerResult = HomeResult.Success(BannerPage(1, 10, true, listOf(fresh)))
        viewModel.refresh()
        runCurrent()
        staleGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(fresh), viewModel.uiState.value.banners)
        assertEquals(1, viewModel.uiState.value.bannerCurrentPage)
        assertFalse(viewModel.uiState.value.isLoadingMoreBanners)
        assertEquals(listOf(1 to 10, 2 to 10, 1 to 10), repository.bannerQueries)
    }

    @Test
    fun `cancelled pagination cannot repopulate signed out home`() = runTest {
        val repository = FakeHomeRepository().apply {
            bannerResult = HomeResult.Success(BannerPage(1, 10, true, listOf(banner())))
        }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user"))
        val viewModel = createViewModel(repository, session)
        advanceUntilIdle()
        repository.bannerGate = CompletableDeferred()
        viewModel.loadMoreBanners()
        runCurrent()
        session.value = UserSessionState.SignedOut
        runCurrent()
        repository.bannerGate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(
            viewModel.uiState.value.banners
                .isEmpty(),
        )
        assertFalse(viewModel.uiState.value.isLoadingMoreBanners)
    }

    @Test
    fun `unread notifications show dot and refresh on resume`() = runTest {
        val notifications = FakeUnreadNotificationRepository(hasUnread = true)
        val viewModel = createViewModel(FakeHomeRepository(), notificationRepository = notifications)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasUnreadNotifications)

        notifications.hasUnread = false
        viewModel.onPause()
        viewModel.onResume()
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.hasUnreadNotifications)
    }

    @Test
    fun `unread notification dot survives home reload and is cleared on sign out`() = runTest {
        val notifications = FakeUnreadNotificationRepository(hasUnread = true)
        var date = TODAY
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user"))
        val viewModel = createViewModel(
            FakeHomeRepository(),
            session = session,
            dateProvider = { date },
            notificationRepository = notifications,
        )
        advanceUntilIdle()
        notifications.failure = true
        date = TODAY.plusDays(1)
        viewModel.onResume()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasUnreadNotifications)

        session.value = UserSessionState.SignedOut
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.hasUnreadNotifications)
    }

    @Test
    fun `guest does not request unread notifications`() = runTest {
        val notifications = FakeUnreadNotificationRepository(hasUnread = true)
        val viewModel = createViewModel(
            FakeHomeRepository(),
            session = MutableStateFlow(UserSessionState.Guest),
            notificationRepository = notifications,
        )
        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(0, notifications.unreadRequestCount)
        assertFalse(viewModel.uiState.value.hasUnreadNotifications)
    }

    @Test
    fun `올리는 중이면 서버에 게시물이 없어도 사진을 보여 준다`() = runTest {
        // Given 대기 작업, 오늘 게시물 없음
        // When  홈을 연다
        // Then  처리 중 사진 카드와 그 사진
        val viewModel = createViewModel(FakeHomeRepository(), uploadQueue = FakePhotoUploadQueue(uploading()))
        advanceUntilIdle()

        assertEquals(HomeHeroState.ProcessingPhoto("/jobs/job-1/photo.webp"), viewModel.uiState.value.hero)
        assertEquals(HomeFeedbackNotice.AwaitingApproval, viewModel.uiState.value.feedbackNotice)
    }

    @Test
    fun `업로드가 끝나면 홈을 다시 불러온다`() = runTest {
        // Given 올리는 중인 홈
        // When  작업이 성공한다
        // Then  오늘 게시물 카드로 바뀐다
        val repository = FakeHomeRepository()
        val queue = FakePhotoUploadQueue(uploading())
        val viewModel = createViewModel(repository, uploadQueue = queue)
        advanceUntilIdle()

        repository.records = listOf(record(TODAY, PostStatus.PENDING))
        queue.queue.value = PhotoUploadQueue()
        advanceUntilIdle()

        assertEquals(
            HomeHeroState.Photo("thumb-$TODAY", isPending = true, postId = "own-$TODAY"),
            viewModel.uiState.value.hero,
        )
    }

    @Test
    fun `최종 실패는 토스트로 한 번만 알린다`() = runTest {
        // Given "주제 바뀜"으로 끝난 작업
        // When  홈을 두 번 연다
        // Then  "주제가 변경되어 전시할 수 없어요." 토스트 1번
        val queue = FakePhotoUploadQueue(failed(PhotoUploadFailure.TopicChanged))
        val first = createViewModel(FakeHomeRepository(), uploadQueue = queue)
        advanceUntilIdle()

        val shown = showMessages(first)
        val second = createViewModel(FakeHomeRepository(), uploadQueue = queue)
        advanceUntilIdle()

        assertEquals(listOf("주제가 변경되어 전시할 수 없어요."), shown + showMessages(second))
    }

    @Test
    fun `실패 이유마다 정한 문구로 알린다`() = runTest {
        // Given 이유가 다른 실패 3건
        // When  홈을 연다
        // Then  차례로 이유에 맞는 토스트가 나온다
        val queue = FakePhotoUploadQueue(
            failed(PhotoUploadFailure.AlreadyExhibited, PhotoUploadFailure.Unconfirmed, PhotoUploadFailure.Failed),
        )
        val viewModel = createViewModel(FakeHomeRepository(), uploadQueue = queue)
        advanceUntilIdle()

        assertEquals(
            listOf(
                "이미 이 주제에 전시한 사진이 있어요.",
                "사진이 전시됐는지 확인하지 못했어요.",
                "전시를 완료하지 못했어요. 다시 시도해 주세요.",
            ),
            showMessages(viewModel),
        )
    }

    @Test
    fun `실패 기록을 지우지 못해도 같은 화면에서 또 알리지 않는다`() = runTest {
        // Given 알린 뒤 기록이 지워지지 않는 저장소
        // When  토스트를 보여 주고 대기 목록이 다시 온다
        // Then  토스트 1번
        val queue = FakePhotoUploadQueue(failed(PhotoUploadFailure.Failed)).apply { removesShownFailure = false }
        val viewModel = createViewModel(FakeHomeRepository(), uploadQueue = queue)
        advanceUntilIdle()
        val shown = showMessages(viewModel)

        queue.queue.value = queue.queue.value
            .copy(pending = uploading().pending)
        advanceUntilIdle()

        assertEquals(1, shown.size)
        assertEquals(null, viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `다른 계정의 업로드와 실패는 홈에 나오지 않는다`() = runTest {
        // Given 사용자 B의 대기 작업과 실패
        // When  사용자 A가 홈을 연다
        // Then  빈 카드, 토스트 없음
        val queue = FakePhotoUploadQueue(
            PhotoUploadQueue(
                pending = uploading(userId = "user-b").pending,
                failures = listOf(FailedPhotoUpload("job-2", "user-b", PhotoUploadFailure.Failed)),
            ),
        )
        val viewModel = createViewModel(FakeHomeRepository(), uploadQueue = queue)
        advanceUntilIdle()

        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)
        assertEquals(null, viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `오프라인이어도 올리는 중인 사진을 보여 준다`() = runTest {
        // Given 대기 작업, 캘린더 조회 실패, 앞서 처리 중이던 보관 사진
        // When  홈을 연다
        // Then  처리 중 사진 카드, 보관 사진은 그대로
        val repository = FakeHomeRepository().apply { calendarFailure = true }
        val photos = FakeUploadedPostPhotoRepository("post-1")
        val viewModel = createViewModel(
            repository,
            uploadedPhotoRepository = photos,
            uploadQueue = FakePhotoUploadQueue(uploading()),
        )
        advanceUntilIdle()

        assertEquals(HomeHeroState.ProcessingPhoto("/jobs/job-1/photo.webp"), viewModel.uiState.value.hero)
        assertEquals("post-1", photos.postId)
    }

    @Test
    fun `홈이 떠 있을 때 전시하면 바로 그 사진으로 바뀐다`() = runTest {
        // Given 오늘 사진을 올리기 전인 홈
        // When  대기 작업이 생긴다
        // Then  서버를 기다리지 않고 처리 중 사진 카드
        val repository = FakeHomeRepository()
        val queue = FakePhotoUploadQueue()
        val viewModel = createViewModel(repository, uploadQueue = queue)
        advanceUntilIdle()
        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)

        repository.calendarGate = CompletableDeferred()
        queue.queue.value = uploading()
        runCurrent()

        assertEquals(HomeHeroState.ProcessingPhoto("/jobs/job-1/photo.webp"), viewModel.uiState.value.hero)
        repository.calendarGate?.complete(Unit)
    }

    @Test
    fun `지난 주제의 업로드는 오늘 카드에 나오지 않는다`() = runTest {
        // Given 어제 주제의 대기 작업
        // When  홈을 연다
        // Then  빈 카드
        val queue = FakePhotoUploadQueue(uploading(topicDate = TODAY.minusDays(1)))
        val viewModel = createViewModel(FakeHomeRepository(), uploadQueue = queue)
        advanceUntilIdle()

        assertEquals(HomeHeroState.Empty, viewModel.uiState.value.hero)
    }

    // 화면이 토스트를 보여 준 뒤 알리는 흐름을 토스트가 없을 때까지 반복한다.
    private fun TestScope.showMessages(viewModel: HomeViewModel): List<String> = buildList {
        while (size < 10) {
            val message = viewModel.uiState.value.pendingMessage as? UiMessage.Toast ?: break
            add(message.text)
            viewModel.onMessageShown(message.id)
            advanceUntilIdle()
        }
    }

    private fun createViewModel(
        repository: FakeHomeRepository,
        session: MutableStateFlow<UserSessionState> = MutableStateFlow(UserSessionState.Authenticated("user")),
        dateProvider: () -> LocalDate = { TODAY },
        notificationRepository: NotificationRepository? = null,
        uploadedPhotoRepository: UploadedPostPhotoRepository? = null,
        uploadQueue: PhotoUploadQueueRepository? = null,
    ) = HomeViewModel(
        repository,
        repository,
        session,
        repository,
        repository,
        dateProvider,
        notificationRepository,
        uploadedPhotoRepository = uploadedPhotoRepository,
        uploadQueueRepository = uploadQueue,
    ).also {
        it.startPreloading()
    }
}

private class FakeUnreadNotificationRepository(var hasUnread: Boolean) : NotificationRepository {
    var failure = false
    var unreadRequestCount = 0

    override suspend fun getUnreadStatus(): NotificationResult<Boolean> {
        unreadRequestCount++
        return if (failure) {
            NotificationResult.Failure(NotificationFailure.Network)
        } else {
            NotificationResult.Success(hasUnread)
        }
    }

    override suspend fun getNotifications(
        page: Int,
        pageSize: Int,
    ): NotificationResult<NotificationPage> = error("Not used")

    override suspend fun getNotification(notificationId: String): NotificationResult<NotificationDetail> =
        error("Not used")

    override suspend fun markAsRead(notificationId: String): NotificationResult<Unit> = error("Not used")

    override suspend fun markAllAsRead(): NotificationResult<Unit> = error("Not used")

    override suspend fun getPushSettings(): NotificationResult<NotificationPushSettings> = error("Not used")

    override suspend fun updatePushSettings(settings: NotificationPushSettingsUpdate): NotificationResult<Unit> =
        error("Not used")

    override suspend fun registerCurrentPushDevice(fcmToken: String): NotificationResult<Unit> = error("Not used")
}

internal class FakePhotoUploadQueue(initial: PhotoUploadQueue = PhotoUploadQueue()) : PhotoUploadQueueRepository {
    override val queue = MutableStateFlow(initial)
    var removesShownFailure = true

    override suspend fun onFailureShown(id: String) {
        if (removesShownFailure) queue.update { it.copy(failures = it.failures.filterNot { job -> job.id == id }) }
    }
}

private fun uploading(
    userId: String = "user",
    topicDate: LocalDate = TODAY,
) = PhotoUploadQueue(pending = listOf(PendingPhotoUpload("job-1", userId, topicDate, "/jobs/job-1/photo.webp")))

private fun failed(vararg reasons: PhotoUploadFailure) = PhotoUploadQueue(
    failures = reasons.map { FailedPhotoUpload("failed-$it", "user", it) },
)

private class FakeUploadedPostPhotoRepository(var postId: String?) : UploadedPostPhotoRepository {
    override fun photoPath(postId: String): String? = "/cache/$postId.webp".takeIf { postId == this.postId }

    override fun clear() {
        postId = null
    }
}

internal class FakeHomeRepository :
    PostRepository,
    PhotoUploadEntryRepository,
    BannerRepository,
    AiReviewRepository {
    override suspend fun getAuthorPosts(
        authorId: String,
        page: Int,
        pageSize: Int,
    ): HomeResult<AuthorPostsPage> = HomeResult.Failure(HomeFailure.Network)

    val contentQueries = mutableListOf<HomeQuery>()
    val pageQueries = mutableListOf<HomeQuery>()
    val months = mutableListOf<YearMonth>()
    val details = mutableListOf<String>()
    val bannerQueries = mutableListOf<Pair<Int, Int>>()
    var bannerResult: HomeResult<BannerPage> = HomeResult.Success(BannerPage(1, 1, false, emptyList()))
    var bannerGate: CompletableDeferred<Unit>? = null
    var todayPhotos = listOf(photo("rank-1"), photo("rank-2"))
    var statusCalls = 0
    var records = emptyList<PostCalendarItem>()
    var calendarFailure = false
    var detailFailure = false
    var todayFailure: HomeFailure? = null
    var yesterdayFailure: HomeFailure? = null
    var calendarGate: CompletableDeferred<Unit>? = null
    var uploadStatus: TodayPostStatusResult = TodayPostStatusResult.Success(TodayPostStatus(TODAY, false, null, null))

    override suspend fun getReview(postId: String): AiReviewResponseResult = AiReviewResponseResult.Success(
        AiReview(AiReview.Status.NONE, null, null, null, false),
    )

    override suspend fun requestReview(postId: String): AiReviewResponseResult =
        AiReviewResponseResult.Failure(AiReviewFailure.Network)

    override suspend fun getBanners(
        page: Int,
        pageSize: Int,
    ): HomeResult<BannerPage> {
        bannerQueries += page to pageSize
        bannerGate?.let { gate -> withContext(NonCancellable) { gate.await() } }
        return bannerResult
    }

    override suspend fun getPostContent(query: HomeQuery): HomeResult<PostContent> {
        contentQueries += query
        todayFailure?.let { return HomeResult.Failure(it) }
        return HomeResult.Success(PostContent(query.date, "하늘", todayPhotos, emptySet()))
    }

    override suspend fun getPostPage(query: HomeQuery): HomeResult<PostPage> {
        pageQueries += query
        return yesterdayFailure?.let { HomeResult.Failure(it) }
            ?: HomeResult.Success(PostPage(listOf(photo("yesterday")), emptySet(), 1, false, null))
    }

    override suspend fun getPostCalendar(month: YearMonth): HomeResult<PostCalendar> {
        months += month
        calendarGate?.let { gate -> withContext(NonCancellable) { gate.await() } }
        return if (calendarFailure) {
            HomeResult.Failure(HomeFailure.Network)
        } else {
            HomeResult.Success(PostCalendar(month, records.filter { YearMonth.from(it.topicDate) == month }))
        }
    }

    override suspend fun getPostDetail(postId: String): HomeResult<PostDetail> {
        details += postId
        return if (detailFailure) {
            HomeResult.Failure(HomeFailure.Network)
        } else {
            HomeResult.Success(PostDetail(photo(postId), "하늘", TODAY))
        }
    }

    override suspend fun getTodayPostStatus(): TodayPostStatusResult {
        statusCalls++
        return uploadStatus
    }

    override suspend fun deletePost(postId: String): HomeResult<Unit> = error("unused")

    override suspend fun updatePost(
        postId: String,
        title: String?,
        description: String?,
        instagramConsent: InstagramConsent,
    ): HomeResult<PostUpdate> = error("unused")

    override suspend fun updateLike(
        photoId: String,
        isLiked: Boolean,
    ): HomeResult<HomeLike> = error("unused")
}

private val TODAY = LocalDate.of(2026, 10, 8)

private fun record(
    date: LocalDate,
    status: PostStatus,
) = PostCalendarItem("own-$date", date, "thumb-$date", status)

private fun photo(id: String) = Post(
    id = id,
    originalImageUrl = "original-$id",
    thumbnailImageUrl = "thumbnail-$id",
    signatureOriginalImageUrl = "signature",
    signatureThumbnailImageUrl = "signature-thumb",
    contentDescription = "사진 $id",
    title = null,
    likeCount = 10,
    authorId = "author",
)

private fun banner() = Banner(
    id = "banner-id",
    title = "서버 배너 제목",
    subtitle = "서버 배너 설명",
    webViewUrl = "https://example.com/issue",
    thumbnailUrl = "https://example.com/banner.jpg",
    createdAt = "2026-10-20T08:08:11.001Z",
)
