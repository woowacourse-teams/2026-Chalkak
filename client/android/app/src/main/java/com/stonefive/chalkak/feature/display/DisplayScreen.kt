package com.stonefive.chalkak.feature.display

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stonefive.chalkak.core.designsystem.component.bottombar.ChalkakBottomBarItem
import com.stonefive.chalkak.core.designsystem.component.bottombar.ChalkakScreenBottomBar
import com.stonefive.chalkak.core.designsystem.component.image.photoTransitionChrome
import com.stonefive.chalkak.core.designsystem.scroll.COLLAPSING_FLOATING_BACKGROUND_ALPHA
import com.stonefive.chalkak.core.designsystem.scroll.ChalkakScrollToTopButton
import com.stonefive.chalkak.core.designsystem.scroll.CollapsingScrollToTopThreshold
import com.stonefive.chalkak.core.designsystem.scroll.collapsingArea
import com.stonefive.chalkak.core.designsystem.theme.ChalkakBackground
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import com.stonefive.chalkak.core.ui.UiMessageEffect
import com.stonefive.chalkak.domain.model.Post
import com.stonefive.chalkak.domain.model.PostSort
import com.stonefive.chalkak.feature.display.component.DisplayDateHeader
import com.stonefive.chalkak.feature.display.component.DisplayDatePickerSheet
import com.stonefive.chalkak.feature.display.component.DisplaySortTabs
import com.stonefive.chalkak.feature.display.component.previewDisplayPhotos
import java.time.LocalDate
import kotlinx.coroutines.launch

@Composable
fun DisplayRoute(
    onOpenPhotoUpload: () -> Unit,
    onNavigateToBottomBar: (ChalkakBottomBarItem) -> Unit,
    modifier: Modifier = Modifier,
    initialDate: LocalDate? = null,
    initialSort: PostSort = PostSort.RANDOM,
    viewModel: DisplayViewModel = hiltViewModel<DisplayViewModel, DisplayViewModel.Factory>(
        key = "display-${initialDate ?: "latest"}-$initialSort",
    ) { factory ->
        factory.create(
            initialDate = initialDate,
            initialSort = initialSort,
        )
    },
    onOpenFeed: (Post, String, String, LocalDate?) -> Boolean = { _, _, _, _ -> false },
    scrollToTopRequested: Boolean = false,
    onScrollToTopHandled: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    UiMessageEffect(uiState.pendingMessage, viewModel::onMessageShown)

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisplayScreen(
        uiState = uiState,
        onPreviousDateClick = viewModel::moveToPreviousDate,
        onNextDateClick = viewModel::moveToNextDate,
        onDatePicked = viewModel::moveToDate,
        onSortSelected = viewModel::selectSort,
        onFeaturedPageChanged = viewModel::updateFeaturedPage,
        onEndThresholdChanged = viewModel::updateEndThreshold,
        onRetryClick = viewModel::retry,
        onRefresh = viewModel::refresh,
        onOpenPhotoUpload = onOpenPhotoUpload,
        onNavigateToBottomBar = onNavigateToBottomBar,
        onOpenFeed = { post, dateLabel, topic, topicDate ->
            if (onOpenFeed(post, dateLabel, topic, topicDate)) {
                viewModel.onFeedOpened(post.id)
            }
        },
        onLikeClick = viewModel::updateLike,
        modifier = modifier,
        scrollToTopRequested = scrollToTopRequested,
        onScrollToTopHandled = onScrollToTopHandled,
    )
}

@Composable
fun DisplayScreen(
    uiState: DisplayUiState,
    onPreviousDateClick: () -> Unit,
    onNextDateClick: () -> Unit,
    onSortSelected: (PostSort) -> Unit,
    onFeaturedPageChanged: (Int) -> Unit,
    onEndThresholdChanged: (Boolean) -> Unit,
    onOpenPhotoUpload: () -> Unit,
    onNavigateToBottomBar: (ChalkakBottomBarItem) -> Unit,
    modifier: Modifier = Modifier,
    onOpenFeed: (Post, String, String, LocalDate?) -> Unit = { _, _, _, _ -> },
    onLikeClick: (String) -> Unit = {},
    onRetryClick: () -> Unit = {},
    onRefresh: () -> Unit = {},
    scrollToTopRequested: Boolean = false,
    onScrollToTopHandled: () -> Unit = {},
    onDatePicked: (LocalDate) -> Unit = {},
) {
    val pullToRefreshState = rememberPullToRefreshState()
    // 사진이 보이는 상태에서만 당겨서 새로고침한다. 오류 화면은 다시 시도 버튼을 쓴다.
    val canRefresh = uiState.content is DisplayContentState.Latest ||
        uiState.content is DisplayContentState.Archive
    var isDatePickerVisible by rememberSaveable { mutableStateOf(false) }
    val selectedSort = (uiState.content as? DisplayContentState.Latest)?.selectedSort
    val gridState = rememberSaveable(uiState.selectedDate, saver = LazyStaggeredGridState.Saver) {
        LazyStaggeredGridState()
    }
    val settleScope = rememberCoroutineScope()
    var appliedScrollKey by remember {
        mutableStateOf(uiState.selectedDate to selectedSort)
    }
    var appliedRandomSeed by remember { mutableStateOf(uiState.randomSeed) }
    val density = LocalDensity.current
    val statusBarHeightPx = WindowInsets.statusBars.getTop(density)
    val scrollState = rememberDisplayScrollBehaviorState(
        gridState = gridState,
        settleScope = settleScope,
        scrollToTopToggleThresholdPx = with(density) {
            CollapsingScrollToTopThreshold.toPx()
        },
        hasFilter = uiState.content is DisplayContentState.Latest,
    )
    val bodyTopContentPadding = with(density) {
        scrollState.visibleTopAreaHeight(statusBarHeightPx).toDp()
    }
    val bottomBarHeight = with(density) {
        scrollState.bottomBarState.height
            .toDp()
    }

    SideEffect {
        val scrollKey = uiState.selectedDate to selectedSort
        if (appliedScrollKey != scrollKey) {
            // 새 소트/날짜가 그려지는 frame에서만 상단 상태를 적용해 이중 이동을 막는다.
            scrollState.reset()
            gridState.requestScrollToItem(0)
            appliedScrollKey = scrollKey
        }
        if (appliedRandomSeed != uiState.randomSeed) {
            // 랜덤 결과가 재배치되는 동일한 layout pass에서 0번 anchor를 고정한다.
            gridState.requestScrollToItem(0)
            appliedRandomSeed = uiState.randomSeed
        }
    }

    LaunchedEffect(
        gridState.canScrollBackward,
        scrollState.headerOffset,
        scrollState.filterOffset,
    ) {
        scrollState.updateScrollToTopVisibility()
    }

    LaunchedEffect(scrollToTopRequested) {
        if (scrollToTopRequested) {
            scrollState.scrollToTop()
            scrollState.reset()
            onScrollToTopHandled()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ChalkakBackground)
            .nestedScroll(scrollState.nestedScrollConnection),
    ) {
        // 홈·오늘의 PullToRefreshBox와 같은 표시. 오류·로딩 상태에서는 당김을 끄려고 modifier로 쓴다.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pullToRefresh(
                    isRefreshing = uiState.isRefreshing,
                    state = pullToRefreshState,
                    enabled = canRefresh,
                    onRefresh = onRefresh,
                ),
        ) {
            DisplayBody(
                content = uiState.content,
                onFeaturedPageChanged = onFeaturedPageChanged,
                onEndThresholdChanged = onEndThresholdChanged,
                onRetryClick = onRetryClick,
                isLoadingNext = uiState.isLoadingNext,
                gridState = gridState,
                onPhotoClick = { photo ->
                    onOpenFeed(
                        photo,
                        uiState.selectedDate
                            ?.toFeedDateLabel()
                            .orEmpty(),
                        uiState.topic,
                        uiState.selectedDate,
                    )
                },
                onLikeClick = { photo -> onLikeClick(photo.id) },
                topContentPadding = bodyTopContentPadding,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .photoTransitionChrome()
                .fillMaxWidth(),
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .background(
                        ChalkakBackground.copy(alpha = COLLAPSING_FLOATING_BACKGROUND_ALPHA),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .collapsingArea(scrollState.headerOffset),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ChalkakBackground)
                        .onSizeChanged { scrollState.headerHeight = it.height },
                ) {
                    DisplayDateHeader(
                        selectedDate = uiState.selectedDate,
                        topic = uiState.topic,
                        isArchiveDate = uiState.content is DisplayContentState.Archive,
                        canGoPrevious = uiState.canGoPrevious,
                        canGoNext = uiState.canGoNext,
                        onPreviousClick = onPreviousDateClick,
                        onNextClick = onNextDateClick,
                        onDateClick = { isDatePickerVisible = true },
                        canPickDate = uiState.canPickDate,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (uiState.content is DisplayContentState.Archive) {
                        Spacer(modifier = Modifier.height(15.dp))
                    }
                }
            }

            if (uiState.content is DisplayContentState.Latest) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            ChalkakBackground.copy(alpha = COLLAPSING_FLOATING_BACKGROUND_ALPHA),
                        ).clipToBounds()
                        .collapsingArea(scrollState.filterOffset),
                ) {
                    DisplaySortTabs(
                        selectedSort = uiState.content.selectedSort,
                        onSortSelected = onSortSelected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { scrollState.filterHeight = it.height },
                    )
                }
            }
        }
        // 헤더·정렬 탭보다 위 층에 두고 상태 표시줄 바로 아래에서 내려오게 한다(#989).
        // 헤더가 접히든 펼쳐지든 같은 자리이고, 정렬 탭이 없는 과거 전시도 같다.
        PullToRefreshDefaults.Indicator(
            state = pullToRefreshState,
            isRefreshing = uiState.isRefreshing,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars),
        )
        if (scrollState.bottomBarState.isScrollToTopButtonVisible) {
            ChalkakScrollToTopButton(
                onClick = {
                    settleScope.launch { scrollState.scrollToTop() }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .photoTransitionChrome()
                    .padding(
                        end = 24.dp,
                        bottom = bottomBarHeight + 18.dp,
                    ),
            )
        }
        ChalkakScreenBottomBar(
            selectedItem = ChalkakBottomBarItem.DISPLAY,
            onItemSelected = onNavigateToBottomBar,
            onAddClick = onOpenPhotoUpload,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            scrollState = scrollState.bottomBarState,
        )
    }
    val selectedDate = uiState.selectedDate
    val latestDate = uiState.latestDate
    if (isDatePickerVisible && selectedDate != null && latestDate != null) {
        DisplayDatePickerSheet(
            selectedDate = selectedDate,
            startDate = uiState.earliestDate ?: selectedDate,
            endDate = latestDate,
            onConfirm = { date ->
                isDatePickerVisible = false
                onDatePicked(date)
            },
            onDismiss = { isDatePickerVisible = false },
        )
    }
}

private fun LocalDate.toFeedDateLabel(): String = "${monthValue}월 ${dayOfMonth}일의 주제"

private val previewLatestState = DisplayUiState(
    selectedDate = LocalDate.of(2026, 8, 5),
    latestDate = LocalDate.of(2026, 8, 5),
    earliestDate = LocalDate.of(2026, 8, 1),
    topic = "바다",
    content = DisplayContentState.Latest(
        photos = previewDisplayPhotos,
        selectedSort = PostSort.RANDOM,
    ),
)

private val previewArchiveState = DisplayUiState(
    selectedDate = LocalDate.of(2026, 8, 4),
    latestDate = LocalDate.of(2026, 8, 5),
    earliestDate = LocalDate.of(2026, 8, 1),
    topic = "다리",
    content = DisplayContentState.Archive(
        photos = previewDisplayPhotos,
        featuredPhotos = previewDisplayPhotos,
    ),
)

@Preview(name = "최신 전시", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun LatestDisplayScreenPreview() {
    DisplayScreenPreviewContent(uiState = previewLatestState)
}

@Preview(name = "최신 전시 새로고침 중", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun RefreshingDisplayScreenPreview() {
    DisplayScreenPreviewContent(uiState = previewLatestState.copy(isRefreshing = true))
}

@Preview(name = "과거 전시", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun ArchiveDisplayScreenPreview() {
    DisplayScreenPreviewContent(uiState = previewArchiveState)
}

@Preview(name = "과거 전시 새로고침 중", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun RefreshingArchiveDisplayScreenPreview() {
    DisplayScreenPreviewContent(uiState = previewArchiveState.copy(isRefreshing = true))
}

@Preview(name = "본문 로딩", showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun DisplayLoadingContentPreview() {
    ChalkakTheme {
        DisplayBody(
            content = DisplayContentState.Loading,
            onFeaturedPageChanged = {},
            onEndThresholdChanged = {},
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Preview(name = "최신 본문", showBackground = true, widthDp = 390, heightDp = 640)
@Composable
private fun LatestDisplayContentPreview() {
    ChalkakTheme {
        LatestDisplayContent(
            content = previewLatestState.content as DisplayContentState.Latest,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Preview(name = "과거 본문", showBackground = true, widthDp = 390, heightDp = 720)
@Composable
private fun ArchiveDisplayContentPreview() {
    ChalkakTheme {
        ArchiveDisplayContent(
            content = previewArchiveState.content as DisplayContentState.Archive,
            onFeaturedPageChanged = {},
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Preview(name = "오류 본문", showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun DisplayErrorContentPreview() {
    ChalkakTheme {
        DisplayErrorContent(
            message = "전시를 불러오지 못했어요",
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun DisplayScreenPreviewContent(uiState: DisplayUiState) {
    ChalkakTheme {
        DisplayScreen(
            uiState = uiState,
            onPreviousDateClick = {},
            onNextDateClick = {},
            onSortSelected = {},
            onFeaturedPageChanged = {},
            onEndThresholdChanged = {},
            onOpenPhotoUpload = {},
            onNavigateToBottomBar = {},
            modifier = Modifier.fillMaxSize(),
        )
    }
}
