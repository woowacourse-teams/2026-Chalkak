package com.stonefive.chalkak.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.stonefive.chalkak.ChalkakApplication
import com.stonefive.chalkak.domain.model.HomeFailure
import com.stonefive.chalkak.domain.model.HomeIssueExperiment
import com.stonefive.chalkak.domain.model.HomeQuery
import com.stonefive.chalkak.domain.model.HomeResult
import com.stonefive.chalkak.domain.model.NotificationResult
import com.stonefive.chalkak.domain.model.PostCalendarItem
import com.stonefive.chalkak.domain.model.PostSort
import com.stonefive.chalkak.domain.model.PostStatus
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AiReviewRepository
import com.stonefive.chalkak.domain.repository.BannerRepository
import com.stonefive.chalkak.domain.repository.NotificationRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.domain.repository.UploadedPostPhotoRepository
import com.stonefive.chalkak.feature.aireview.AiReviewSession
import com.stonefive.chalkak.feature.aireview.AiReviewUiState
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class HomeViewModel(
    private val repository: PostRepository,
    private val uploadEntryRepository: PhotoUploadEntryRepository,
    private val sessionState: StateFlow<UserSessionState>,
    private val bannerRepository: BannerRepository,
    private val aiReviewRepository: AiReviewRepository,
    private val dateProvider: () -> LocalDate = { LocalDate.now(ZoneId.of("Asia/Seoul")) },
    private val notificationRepository: NotificationRepository? = null,
    private val isAiReviewEnabled: () -> Boolean = { true },
    private val loadHomeIssueExperiment: suspend () -> HomeIssueExperiment = { HomeIssueExperiment() },
    private val onIssueExperimentExposed: (isIssueOnTop: Boolean) -> Unit = {},
    private val uploadedPhotoRepository: UploadedPostPhotoRepository? = null,
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState(date = dateProvider(), isIssueLayoutResolved = false))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null
    private var bannerLoadMoreJob: Job? = null
    private var unreadNotificationsJob: Job? = null
    private var hasBeenPresented = false
    private var isResumed = false
    private var issueExperiment: HomeIssueExperiment? = null
    private var hasReportedIssueExposure = false
    private val isPreloadingEnabled = MutableStateFlow(false)
    private val aiReviewSession = AiReviewSession(
        scope = viewModelScope,
        repository = aiReviewRepository,
        currentUserId = { (sessionState.value as? UserSessionState.Authenticated)?.userId },
        onStateChanged = ::updateFeedbackState,
        isEnabled = isAiReviewEnabled,
    )
    private val _isReadyForInitialDisplay = MutableStateFlow(false)
    val isReadyForInitialDisplay: StateFlow<Boolean> = _isReadyForInitialDisplay.asStateFlow()

    init {
        viewModelScope.launch {
            val experiment = loadHomeIssueExperiment()
            issueExperiment = experiment
            _uiState.update {
                it.copy(isIssueOnTop = experiment.isIssueOnTop, isIssueLayoutResolved = true)
            }
            reportIssueExposureIfNeeded()
        }
        viewModelScope.launch {
            combine(sessionState, isPreloadingEnabled) { session, enabled -> session to enabled }
                .collectLatest { (session, enabled) ->
                    if (!enabled) return@collectLatest
                    when {
                        session.canLoadHome() -> {
                            loadHome(reset = true)
                            refreshUnreadNotifications()
                        }

                        // 같은 계정으로 다시 로그인하면 원래 화면으로 돌아오므로, 그동안 보던 홈 내용은 그대로 둔다.
                        session is UserSessionState.ReauthenticationRequired -> Unit

                        session == UserSessionState.SignedOut -> {
                            loadJob?.cancel()
                            bannerLoadMoreJob?.cancel()
                            resetState(HomeUiState(date = dateProvider()))
                        }

                        else -> {
                            loadJob?.cancel()
                            bannerLoadMoreJob?.cancel()
                            resetState(HomeUiState(date = dateProvider()))
                        }
                    }
                }
        }
    }

    fun startPreloading() {
        if (isPreloadingEnabled.value) return
        isPreloadingEnabled.value = true
        viewModelScope.launch {
            withTimeoutOrNull(HOME_PRELOAD_MAX_WAIT_MS) {
                val session = sessionState.first { it != UserSessionState.Loading }
                if (session.canLoadHome()) {
                    uiState.first { it.isInitialLoadComplete }
                }
            }
            _isReadyForInitialDisplay.value = true
        }
    }

    fun refresh() {
        if (!sessionState.value.canLoadHome() || loadJob?.isActive == true) return
        loadHome(reset = false, showRefreshIndicator = true)
    }

    fun onResume() {
        val isFirstPresentation = !hasBeenPresented
        hasBeenPresented = true
        reportIssueExposureIfNeeded()
        if (!sessionState.value.canLoadHome()) return
        isResumed = true
        refreshUnreadNotifications()
        if (_uiState.value.date != dateProvider()) {
            loadHome(reset = true)
        } else if (!isFirstPresentation && loadJob?.isActive != true) {
            loadHome(reset = false)
        } else {
            // 원격 설정으로 AI 리뷰가 켜지거나 꺼졌을 수 있으므로 승인 전 안내도 다시 정한다.
            _uiState.update { it.copy(feedbackNotice = feedbackNoticeFor(it.hero)) }
            aiReviewSession.onResume()
        }
    }

    // AI 리뷰 기능이 꺼져 있으면 승인 전 안내도 숨긴다(승인된 사진의 카드와 같은 조건).
    private fun feedbackNoticeFor(hero: HomeHeroState): HomeFeedbackNotice? =
        if (isAiReviewEnabled()) hero.feedbackNotice() else null

    fun onPause() {
        isResumed = false
        aiReviewSession.onPause()
    }

    fun dismissFeedbackMessage() {
        aiReviewSession.dismissMessage()
    }

    fun startFeedback() {
        aiReviewSession.startReview()
    }

    private fun updateFeedbackState(state: AiReviewUiState) {
        _uiState.update {
            it.copy(
                feedbackPhase = state.phase,
                feedbackResult = state.result,
                feedbackMessage = state.message,
                feedbackCanRequestAgain = state.canRequestAgain,
            )
        }
    }

    // 홈 ViewModel은 화면이 보이기 전에 미리 만들어지므로 실제로 홈을 본 뒤에만 노출로 센다.
    private fun reportIssueExposureIfNeeded() {
        val experiment = issueExperiment ?: return
        if (!hasBeenPresented || hasReportedIssueExposure || !experiment.isAssigned) return
        hasReportedIssueExposure = true
        onIssueExperimentExposed(experiment.isIssueOnTop)
    }

    private fun resetState(state: HomeUiState) {
        aiReviewSession.setTarget(null)
        val isAuthenticated = sessionState.value is UserSessionState.Authenticated
        if (!isAuthenticated) unreadNotificationsJob?.cancel()
        _uiState.value = state.copy(
            hasUnreadNotifications = isAuthenticated && _uiState.value.hasUnreadNotifications,
            isIssueOnTop = _uiState.value.isIssueOnTop,
            isIssueLayoutResolved = _uiState.value.isIssueLayoutResolved,
        )
    }

    private fun refreshUnreadNotifications() {
        val repository = notificationRepository ?: return
        if (sessionState.value !is UserSessionState.Authenticated) return
        unreadNotificationsJob?.cancel()
        unreadNotificationsJob = viewModelScope.launch {
            val result = try {
                repository.getUnreadStatus().also { currentCoroutineContext().ensureActive() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                return@launch
            }
            if (result is NotificationResult.Success) {
                _uiState.update { it.copy(hasUnreadNotifications = result.value) }
            }
        }
    }

    private fun loadHome(
        reset: Boolean,
        showRefreshIndicator: Boolean = false,
    ) {
        loadJob?.cancel()
        bannerLoadMoreJob?.cancel()
        val date = dateProvider()
        val authenticated = sessionState.value is UserSessionState.Authenticated
        val previous = _uiState.value
        if (reset || previous.date != date) {
            resetState(HomeUiState(date = date, isAuthenticated = authenticated))
        } else {
            _uiState.value = previous.copy(
                isRefreshing = showRefreshIndicator,
                isAuthenticated = authenticated,
                bannerStatus = HomeSectionStatus.Loading,
                isLoadingMoreBanners = false,
                bannerLoadMoreError = false,
            )
        }
        loadJob = viewModelScope.launch {
            coroutineScope {
                launch { loadTodayRanking(date) }
                launch { loadYesterdayRanking(date.minusDays(1)) }
                launch { loadPersonalContent(date, authenticated) }
                launch { loadBanner() }
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    private suspend fun loadBanner() {
        val result = request { bannerRepository.getBanners(page = 1, pageSize = BANNER_PAGE_SIZE) }
        _uiState.update { state ->
            when (result) {
                is HomeResult.Success -> state.copy(
                    banners = result.value.banners
                        .distinctBy { it.id },
                    bannerStatus = HomeSectionStatus.Ready,
                    bannerCurrentPage = result.value.currentPage,
                    bannerHasNext = result.value.hasNext && result.value.banners
                        .isNotEmpty(),
                )

                is HomeResult.Failure -> state.copy(bannerStatus = HomeSectionStatus.Error)
            }
        }
    }

    fun loadMoreBanners() {
        val state = _uiState.value
        if (!sessionState.value.canLoadHome() ||
            state.bannerStatus != HomeSectionStatus.Ready ||
            !state.bannerHasNext || state.isRefreshing || state.isLoadingMoreBanners
        ) {
            return
        }
        val nextPage = state.bannerCurrentPage + 1
        _uiState.update { it.copy(isLoadingMoreBanners = true, bannerLoadMoreError = false) }
        bannerLoadMoreJob = viewModelScope.launch {
            val result = request { bannerRepository.getBanners(page = nextPage, pageSize = BANNER_PAGE_SIZE) }
            _uiState.update { current ->
                when (result) {
                    is HomeResult.Success -> current.copy(
                        banners = (current.banners + result.value.banners).distinctBy { it.id },
                        bannerCurrentPage = result.value.currentPage,
                        bannerHasNext = result.value.hasNext && result.value.banners
                            .isNotEmpty() &&
                            result.value.currentPage >= nextPage,
                        isLoadingMoreBanners = false,
                    )

                    is HomeResult.Failure -> current.copy(
                        isLoadingMoreBanners = false,
                        bannerLoadMoreError = true,
                    )
                }
            }
        }
    }

    private suspend fun loadTodayRanking(date: LocalDate) {
        val result = request {
            repository.getPostContent(HomeQuery(date, PostSort.POPULAR, HomeQuery.FIRST_PAGE))
        }
        _uiState.update { state ->
            when (result) {
                is HomeResult.Success -> state.copy(
                    topic = result.value.topic,
                    topicStatus = HomeSectionStatus.Ready,
                    trending = HomeRankingState(HomeSectionStatus.Ready, result.value.photos),
                )

                is HomeResult.Failure -> state.copy(
                    topic = "",
                    topicStatus = if (result.reason == HomeFailure.TopicNotFound) {
                        HomeSectionStatus.Ready
                    } else {
                        HomeSectionStatus.Error
                    },
                    trending = HomeRankingState(
                        status = if (result.reason == HomeFailure.TopicNotFound) {
                            HomeSectionStatus.Ready
                        } else {
                            HomeSectionStatus.Error
                        },
                    ),
                )
            }
        }
    }

    private suspend fun loadYesterdayRanking(date: LocalDate) {
        val result = request {
            repository.getPostPage(HomeQuery(date, PostSort.POPULAR, HomeQuery.FIRST_PAGE))
        }
        _uiState.update { state ->
            state.copy(
                yesterday = when (result) {
                    is HomeResult.Success -> HomeRankingState(HomeSectionStatus.Ready, result.value.photos)

                    is HomeResult.Failure -> HomeRankingState(
                        status = if (result.reason == HomeFailure.Http(404)) {
                            HomeSectionStatus.Ready
                        } else {
                            HomeSectionStatus.Error
                        },
                    )
                },
            )
        }
    }

    private suspend fun loadPersonalContent(
        date: LocalDate,
        authenticated: Boolean,
    ) {
        if (!authenticated) {
            _uiState.update {
                it.copy(
                    hero = HomeHeroState.LoginRequired,
                    recordsStatus = HomeSectionStatus.Ready,
                    feedbackNotice = null,
                )
            }
            return
        }
        val dates = homeWeekDates(date)
        val months = dates.map(YearMonth::from).distinct()
        val results = coroutineScope {
            months
                .map { month -> async { request { repository.getPostCalendar(month) } } }
                .map { it.await() }
        }
        val records = results.flatMap { result ->
            when (result) {
                is HomeResult.Success -> result.value.posts
                is HomeResult.Failure -> emptyList()
            }
        }
        val hasFailure = results.any { it is HomeResult.Failure }
        _uiState.update {
            it.copy(
                week = dates.map { day -> HomeWeekDay(day, records.firstOrNull { post -> post.topicDate == day }) },
                recordsStatus = if (hasFailure) HomeSectionStatus.Error else HomeSectionStatus.Ready,
            )
        }
        val todayRecord = records.firstOrNull { it.topicDate == date }
        val hero = if (todayRecord != null) {
            // 처리가 끝나 캘린더에 오면 서버 이미지를 쓰므로 보관 사진은 더 필요 없다.
            uploadedPhotoRepository?.clear()
            loadHero(todayRecord)
        } else if (hasFailure) {
            HomeHeroState.Error
        } else {
            loadMissingHero(date)
        }
        // AI 리뷰는 승인된 사진만 대상이다. 승인 전에는 대상을 비우고(API 호출 없음) 안내만 보여 준다.
        val nextPostId = (hero as? HomeHeroState.Photo)?.takeUnless { it.isPending }?.postId
        aiReviewSession.setTarget(nextPostId)
        _uiState.update { it.copy(hero = hero, feedbackNotice = feedbackNoticeFor(hero)) }
        if (isResumed) aiReviewSession.onResume()
    }

    private suspend fun loadHero(record: PostCalendarItem): HomeHeroState {
        if (record.status == PostStatus.PENDING) {
            // 검수 대기 카드는 피드로 열지 않는다(feedTarget이 null, #1070). 게시물 ID는 사진 전환 키로만 쓴다.
            return HomeHeroState.Photo(imageUrl = record.thumbnailImageUrl, isPending = true, postId = record.postId)
        }
        return when (val detail = request { repository.getPostDetail(record.postId) }) {
            is HomeResult.Success -> HomeHeroState.Photo(
                imageUrl = detail.value.post.originalImageUrl,
                thumbnailUrl = record.thumbnailImageUrl,
                signatureUrl = detail.value.post.signatureOriginalImageUrl,
                signatureThumbnailUrl = detail.value.post.signatureThumbnailImageUrl,
                postId = record.postId,
            )

            // The calendar already proves ownership and provides a usable image.
            is HomeResult.Failure -> HomeHeroState.Photo(imageUrl = record.thumbnailImageUrl, postId = record.postId)
        }
    }

    private suspend fun loadMissingHero(date: LocalDate): HomeHeroState {
        val result = try {
            uploadEntryRepository.getTodayPostStatus().also { currentCoroutineContext().ensureActive() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return HomeHeroState.Error
        }
        return when (result) {
            is TodayPostStatusResult.Success -> when {
                result.value.topicDate != date || !result.value.isPosted -> {
                    // 처리에 실패해 게시물이 없어졌으면 보관 사진도 버린다.
                    uploadedPhotoRepository?.clear()
                    HomeHeroState.Empty
                }

                result.value.moderationStatus == TodayPostModerationStatus.VALIDATING -> processingHero(
                    result.value.postId,
                )

                // A posted result without a calendar image is not an empty upload slot.
                else -> {
                    // 처리가 끝났으면(VALIDATING 종료) 캘린더에 아직 없어도 보관 사진은 더 필요 없다.
                    uploadedPhotoRepository?.clear()
                    HomeHeroState.Error
                }
            }

            is TodayPostStatusResult.Failure -> if (result.reason == TodayPostStatusFailure.NoOpenTopic) {
                HomeHeroState.NoOpenTopic
            } else {
                HomeHeroState.Error
            }
        }
    }

    private fun processingHero(postId: String?): HomeHeroState {
        val photoPath = postId?.let { uploadedPhotoRepository?.photoPath(it) }
        return if (photoPath != null) HomeHeroState.ProcessingPhoto(photoPath) else HomeHeroState.Processing
    }

    private suspend fun <T> request(block: suspend () -> HomeResult<T>): HomeResult<T> = try {
        block().also { currentCoroutineContext().ensureActive() }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        HomeResult.Failure(HomeFailure.Network)
    }

    companion object {
        private const val HOME_PRELOAD_MAX_WAIT_MS = 700L
        internal const val FEEDBACK_POLL_INTERVAL_MS = AiReviewSession.POLL_INTERVAL_MS
        internal const val FEEDBACK_POLL_WINDOW_MS = AiReviewSession.POLL_WINDOW_MS
        private const val BANNER_PAGE_SIZE = 10

        val Factory = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as ChalkakApplication
                val appConfigRepository = application.appContainer.appConfigRepository
                val analyticsTracker = application.appContainer.analyticsTracker
                HomeViewModel(
                    repository = application.appContainer.postRepository,
                    uploadEntryRepository = application.appContainer.photoUploadEntryRepository,
                    sessionState = application.appContainer.authRepository.sessionState,
                    bannerRepository = application.appContainer.bannerRepository,
                    aiReviewRepository = application.appContainer.aiReviewRepository,
                    notificationRepository = application.appContainer.notificationRepository,
                    isAiReviewEnabled = { appConfigRepository.config.value.isAiReviewEnabled },
                    loadHomeIssueExperiment = appConfigRepository::homeIssueExperiment,
                    onIssueExperimentExposed = analyticsTracker::trackHomeIssueLayoutExposed,
                    uploadedPhotoRepository = application.appContainer.uploadedPostPhotoRepository,
                )
            }
        }
    }
}

private fun UserSessionState.canLoadHome(): Boolean =
    this == UserSessionState.Guest || this is UserSessionState.Authenticated
