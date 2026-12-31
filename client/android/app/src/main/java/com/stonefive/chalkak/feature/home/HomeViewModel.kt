package com.stonefive.chalkak.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.FailedPhotoUpload
import com.stonefive.chalkak.domain.model.HomeFailure
import com.stonefive.chalkak.domain.model.HomeQuery
import com.stonefive.chalkak.domain.model.HomeResult
import com.stonefive.chalkak.domain.model.NotificationResult
import com.stonefive.chalkak.domain.model.PendingPhotoUpload
import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import com.stonefive.chalkak.domain.model.PostCalendarItem
import com.stonefive.chalkak.domain.model.PostSort
import com.stonefive.chalkak.domain.model.PostStatus
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AiReviewRepository
import com.stonefive.chalkak.domain.repository.AppConfigRepository
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.BannerRepository
import com.stonefive.chalkak.domain.repository.NotificationRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadQueueRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.domain.repository.UploadedPostPhotoRepository
import com.stonefive.chalkak.feature.aireview.AiReviewSession
import com.stonefive.chalkak.feature.aireview.AiReviewUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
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

@HiltViewModel
class HomeViewModel(
    private val repository: PostRepository,
    private val uploadEntryRepository: PhotoUploadEntryRepository,
    private val sessionState: StateFlow<UserSessionState>,
    private val bannerRepository: BannerRepository,
    private val aiReviewRepository: AiReviewRepository,
    private val dateProvider: () -> LocalDate = { LocalDate.now(ZoneId.of("Asia/Seoul")) },
    private val notificationRepository: NotificationRepository? = null,
    private val isAiReviewEnabled: () -> Boolean = { true },
    private val uploadedPhotoRepository: UploadedPostPhotoRepository? = null,
    private val uploadQueueRepository: PhotoUploadQueueRepository? = null,
) : ViewModel() {
    @Inject
    constructor(
        repository: PostRepository,
        uploadEntryRepository: PhotoUploadEntryRepository,
        authRepository: AuthRepository,
        bannerRepository: BannerRepository,
        aiReviewRepository: AiReviewRepository,
        notificationRepository: NotificationRepository,
        appConfigRepository: AppConfigRepository,
        uploadedPhotoRepository: UploadedPostPhotoRepository,
        uploadQueueRepository: PhotoUploadQueueRepository,
    ) : this(
        repository = repository,
        uploadEntryRepository = uploadEntryRepository,
        sessionState = authRepository.sessionState,
        bannerRepository = bannerRepository,
        aiReviewRepository = aiReviewRepository,
        notificationRepository = notificationRepository,
        // 만들 때 값을 붙잡지 않고 부를 때마다 지금 원격 설정을 읽는다.
        isAiReviewEnabled = { appConfigRepository.config.value.isAiReviewEnabled },
        uploadedPhotoRepository = uploadedPhotoRepository,
        uploadQueueRepository = uploadQueueRepository,
    )

    private val _uiState = MutableStateFlow(HomeUiState(date = dateProvider()))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null
    private var bannerLoadMoreJob: Job? = null
    private var unreadNotificationsJob: Job? = null
    private var hasBeenPresented = false
    private var isResumed = false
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

    // 화면이 보여 준 실패. 기록을 지우지 못해도 이 화면에서는 다시 알리지 않는다.
    private val shownFailureIds = mutableSetOf<String>()
    private var announcedFailure: FailedPhotoUpload? = null
    private var ownUploads = OwnUploads()
    private var nextMessageId = 0L

    init {
        observeUploadQueue()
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

    private fun observeUploadQueue() {
        val repository = uploadQueueRepository ?: return
        viewModelScope.launch {
            combine(repository.queue, sessionState) { queue, session ->
                val userId = (session as? UserSessionState.Authenticated)?.userId
                OwnUploads(
                    userId = userId,
                    pending = queue.pending.filter { it.userId == userId },
                    failures = queue.failures.filter { it.userId == userId },
                )
            }.collect(::onUploadsChanged)
        }
    }

    private fun onUploadsChanged(uploads: OwnUploads) {
        val previous = ownUploads
        ownUploads = uploads
        announceNextFailure()
        // 로그인이 바뀐 경우는 홈을 처음부터 불러오므로 여기서는 같은 사용자의 업로드가 시작되거나 끝난 때만 본다.
        if (previous.userId != uploads.userId || previous.pending == uploads.pending) return
        if (!isPreloadingEnabled.value || !sessionState.value.canLoadHome()) return
        uploads.pending.firstOrNull { it.topicDate == _uiState.value.date }?.let { upload ->
            applyHero(HomeHeroState.ProcessingPhoto(upload.photoPath))
        }
        loadHome(reset = false)
    }

    // 실패는 한 번에 하나씩 토스트로 알린다.
    private fun announceNextFailure() {
        if (announcedFailure != null && announcedFailure in ownUploads.failures) return
        val failure = ownUploads.failures.firstOrNull { it.id !in shownFailureIds }
        announcedFailure = failure
        val message = failure?.let { UiMessage.Toast(id = nextMessageId++, text = it.reason.toMessage()) }
        _uiState.update { it.copy(pendingMessage = message) }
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

    fun onMessageShown(messageId: Long) {
        val failure = announcedFailure ?: return
        if (_uiState.value.pendingMessage
                ?.id != messageId
        ) {
            return
        }
        shownFailureIds += failure.id
        announcedFailure = null
        announceNextFailure()
        viewModelScope.launch { uploadQueueRepository?.onFailureShown(failure.id) }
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

    private fun resetState(state: HomeUiState) {
        aiReviewSession.setTarget(null)
        val isAuthenticated = sessionState.value is UserSessionState.Authenticated
        if (!isAuthenticated) unreadNotificationsJob?.cancel()
        _uiState.value = state.copy(
            hasUnreadNotifications = isAuthenticated && _uiState.value.hasUnreadNotifications,
            // 알릴 실패는 홈 내용과 따로 정한다(announceNextFailure).
            pendingMessage = _uiState.value.pendingMessage,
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
        val uploadingPhoto = uploadingPhoto(date)
        val hero = if (todayRecord != null) {
            // 처리가 끝나 캘린더에 오면 서버 이미지를 쓰므로 보관 사진은 더 필요 없다.
            uploadedPhotoRepository?.clear()
            loadHero(todayRecord)
        } else if (uploadingPhoto != null) {
            // 아직 올리는 중이면 서버에 게시물이 없거나 오프라인이어도 이 기기의 사진을 보여 준다.
            uploadingPhoto
        } else if (hasFailure) {
            HomeHeroState.Error
        } else {
            loadMissingHero(date)
        }
        applyHero(hero)
        if (isResumed) aiReviewSession.onResume()
    }

    private suspend fun uploadingPhoto(date: LocalDate): HomeHeroState.ProcessingPhoto? {
        val userId = (sessionState.value as? UserSessionState.Authenticated)?.userId ?: return null
        return uploadQueueRepository
            ?.queue
            ?.first()
            ?.pending
            ?.firstOrNull { it.userId == userId && it.topicDate == date }
            ?.let { HomeHeroState.ProcessingPhoto(it.photoPath) }
    }

    private fun applyHero(hero: HomeHeroState) {
        // AI 리뷰는 승인된 사진만 대상이다. 승인 전에는 대상을 비우고(API 호출 없음) 안내만 보여 준다.
        val nextPostId = (hero as? HomeHeroState.Photo)?.takeUnless { it.isPending }?.postId
        aiReviewSession.setTarget(nextPostId)
        _uiState.update { it.copy(hero = hero, feedbackNotice = feedbackNoticeFor(hero)) }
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
    }
}

/** 지금 로그인한 사용자의 업로드. 로그인하지 않았으면 비어 있다. */
private data class OwnUploads(
    val userId: String? = null,
    val pending: List<PendingPhotoUpload> = emptyList(),
    val failures: List<FailedPhotoUpload> = emptyList(),
)

private fun PhotoUploadFailure.toMessage(): String = when (this) {
    PhotoUploadFailure.TopicChanged -> "주제가 변경되어 전시할 수 없어요."
    PhotoUploadFailure.AlreadyExhibited -> "이미 이 주제에 전시한 사진이 있어요."
    PhotoUploadFailure.Unconfirmed -> "사진이 전시됐는지 확인하지 못했어요."
    PhotoUploadFailure.Failed -> "전시를 완료하지 못했어요. 다시 시도해 주세요."
}

private fun UserSessionState.canLoadHome(): Boolean =
    this == UserSessionState.Guest || this is UserSessionState.Authenticated
