package com.stonefive.chalkak.debuglaunch

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.R
import com.stonefive.chalkak.domain.model.AuthorPostsPage
import com.stonefive.chalkak.domain.model.BannerPage
import com.stonefive.chalkak.domain.model.HomeFailure
import com.stonefive.chalkak.domain.model.HomeLike
import com.stonefive.chalkak.domain.model.HomeQuery
import com.stonefive.chalkak.domain.model.HomeResult
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PostCalendar
import com.stonefive.chalkak.domain.model.PostCalendarItem
import com.stonefive.chalkak.domain.model.PostContent
import com.stonefive.chalkak.domain.model.PostDetail
import com.stonefive.chalkak.domain.model.PostPage
import com.stonefive.chalkak.domain.model.PostStatus
import com.stonefive.chalkak.domain.model.PostUpdate
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AiReviewFailure
import com.stonefive.chalkak.domain.repository.AiReviewRepository
import com.stonefive.chalkak.domain.repository.AiReviewResponseResult
import com.stonefive.chalkak.domain.repository.BannerRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.feature.home.HomeScreen
import com.stonefive.chalkak.feature.home.HomeViewModel
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 홈 화면
 * - home-before-upload(#1039): 로그인했고 오늘 사진을 아직 올리지 않은 홈. 히어로 아래에 피드백 카드 자리가 있다.
 *   상태는 실제 HomeViewModel이 아래 가짜 저장소 응답(이번 주 기록 없음, 오늘 사진 안 올림)으로 만든다(서버 요청 없음).
 *   피드백 시작은 실제 HomeViewModel.startFeedback()으로 이어진다. AI 리뷰 저장소도 가짜라 요청해도 서버에 가지 않는다.
 * - home-pending(#1070): 오늘 올린 사진이 검수 대기(PENDING)인 홈. 맨 위 카드가 "검수 대기" 사진이다.
 *   상태는 실제 HomeViewModel이 가짜 저장소 응답(오늘 캘린더에 PENDING 게시물 "debug-pending-post")으로 만든다.
 *   맨 위 카드가 피드를 열면(onOpenOwnFeed) 홈 대신 [DEBUG_FEED_OPENED_TEXT] 글자만 보여 준다.
 *   실제 피드는 내비게이션이 필요해 바로 열기로 띄울 수 없어서, 피드가 열렸는지만 확인 스크립트가 알 수 있게 둔 대역이다.
 */
internal val homeDebugScreens: Map<String, @Composable () -> Unit> = mapOf(
    "home-before-upload" to { DebugHome(todayRecord = null) },
    "home-pending" to {
        DebugHome(
            todayRecord = PostCalendarItem(
                postId = DEBUG_PENDING_POST_ID,
                topicDate = DEBUG_HOME_DATE,
                thumbnailImageUrl = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.preview_photo}",
                status = PostStatus.PENDING,
            ),
        )
    },
)

/** home-pending에서 맨 위 카드가 피드를 열었을 때 홈 대신 보이는 글자. 확인 스크립트가 이 글자로 피드가 열렸는지 본다. */
const val DEBUG_FEED_OPENED_TEXT = "바로 열기: 피드 화면이 열렸어요"

private const val DEBUG_PENDING_POST_ID = "debug-pending-post"
private val DEBUG_HOME_DATE: LocalDate = LocalDate.of(2026, 11, 16)

/**
 * 가짜 저장소로 실제 HomeViewModel·HomeScreen을 띄운다.
 * todayRecord: 오늘 캘린더에 올 내 게시물. null이면 오늘 사진을 아직 올리지 않은 계정이다.
 */
@Composable
private fun DebugHome(todayRecord: PostCalendarItem?) {
    var openedFeedPostId by remember { mutableStateOf<String?>(null) }
    openedFeedPostId?.let { postId ->
        Text(text = "$DEBUG_FEED_OPENED_TEXT ($postId)")
        return
    }
    val viewModel = viewModel {
        val repository = DebugHomeRepository(todayRecord)
        HomeViewModel(
            repository = repository,
            uploadEntryRepository = repository,
            sessionState = MutableStateFlow(UserSessionState.Authenticated("debug-user")),
            bannerRepository = repository,
            aiReviewRepository = DebugAiReviewRepository(),
            dateProvider = { DEBUG_HOME_DATE },
        )
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // HomeRoute가 화면이 보일 때 부르는 순서(미리 불러오기 → 화면에 보임)를 따른다.
    LaunchedEffect(viewModel) {
        viewModel.startPreloading()
        viewModel.onResume()
    }
    HomeScreen(
        uiState = uiState,
        onOpenPhotoUpload = {},
        onOpenRecord = {},
        onOpenDisplay = {},
        onOpenFeed = {},
        onOpenOwnFeed = { target -> openedFeedPostId = target.postId },
        onNavigateToBottomBar = {},
        onRetry = {},
        onNotificationClick = {},
        onIssueClick = { _, _ -> },
        onStartFeedback = viewModel::startFeedback,
        onDismissFeedbackMessage = viewModel::dismissFeedbackMessage,
    )
}

/**
 * 오늘의 주제는 있고, 이번 주 기록은 todayRecord 하나뿐인 계정처럼 답하는 가짜 저장소.
 * todayRecord가 null이면 오늘 사진을 아직 안 올린 계정, PENDING이면 오늘 사진이 검수 대기인 계정이다.
 */
private class DebugHomeRepository(private val todayRecord: PostCalendarItem?) :
    PostRepository,
    PhotoUploadEntryRepository,
    BannerRepository {
    override suspend fun getPostContent(query: HomeQuery): HomeResult<PostContent> =
        HomeResult.Success(PostContent(query.date, "하늘", emptyList(), emptySet()))

    override suspend fun getPostPage(query: HomeQuery): HomeResult<PostPage> =
        HomeResult.Success(PostPage(emptyList(), emptySet(), 1, false, null))

    override suspend fun getPostCalendar(month: YearMonth): HomeResult<PostCalendar> =
        HomeResult.Success(PostCalendar(month, listOfNotNull(todayRecord)))

    override suspend fun getTodayPostStatus(): TodayPostStatusResult = TodayPostStatusResult.Success(
        TodayPostStatus(
            topicDate = DEBUG_HOME_DATE,
            isPosted = todayRecord != null,
            postId = todayRecord?.postId,
            moderationStatus = todayRecord?.let { TodayPostModerationStatus.PENDING },
        ),
    )

    override suspend fun getBanners(
        page: Int,
        pageSize: Int,
    ): HomeResult<BannerPage> = HomeResult.Success(BannerPage(1, pageSize, false, emptyList()))

    override suspend fun getAuthorPosts(
        authorId: String,
        page: Int,
        pageSize: Int,
    ): HomeResult<AuthorPostsPage> = HomeResult.Failure(HomeFailure.Network)

    override suspend fun getPostDetail(postId: String): HomeResult<PostDetail> = HomeResult.Failure(HomeFailure.Network)

    override suspend fun deletePost(postId: String): HomeResult<Unit> = HomeResult.Failure(HomeFailure.Network)

    override suspend fun updatePost(
        postId: String,
        title: String?,
        description: String?,
        instagramConsent: InstagramConsent,
    ): HomeResult<PostUpdate> = HomeResult.Failure(HomeFailure.Network)

    override suspend fun updateLike(
        photoId: String,
        isLiked: Boolean,
    ): HomeResult<HomeLike> = HomeResult.Failure(HomeFailure.Network)
}

/** 서버에 가지 않는 AI 리뷰 저장소. 오늘 사진이 없으면 불리지 않아야 한다. 불리면 네트워크 실패로 답한다. */
private class DebugAiReviewRepository : AiReviewRepository {
    override suspend fun getReview(postId: String): AiReviewResponseResult =
        AiReviewResponseResult.Failure(AiReviewFailure.Network)

    override suspend fun requestReview(postId: String): AiReviewResponseResult =
        AiReviewResponseResult.Failure(AiReviewFailure.Network)
}
