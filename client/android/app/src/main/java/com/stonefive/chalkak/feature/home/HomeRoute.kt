package com.stonefive.chalkak.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stonefive.chalkak.core.analytics.HomeInteraction
import com.stonefive.chalkak.core.designsystem.component.bottombar.ChalkakBottomBarItem
import com.stonefive.chalkak.core.ui.UiMessageEffect
import com.stonefive.chalkak.domain.model.Post
import java.time.LocalDate

@Composable
fun HomeRoute(
    onOpenPhotoUpload: () -> Unit,
    onNavigateToBottomBar: (ChalkakBottomBarItem) -> Unit,
    onOpenRecord: () -> Unit,
    onOpenDisplay: (LocalDate) -> Unit,
    onOpenFeed: (Post) -> Unit,
    onOpenOwnFeed: (HomeFeedTarget) -> Unit,
    onNotificationClick: () -> Unit,
    onIssueClick: (title: String, url: String) -> Unit,
    onNavigateToLogin: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
    onOpenRecordDate: (LocalDate) -> Unit = {},
    onInteraction: (HomeInteraction) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        var isResumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (!isResumed) {
                    isResumed = true
                    viewModel.onResume()
                }

                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    viewModel.onPause()
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (
            lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED)
        ) {
            if (!isResumed) {
                isResumed = true
                viewModel.onResume()
            }
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onPause()
        }
    }
    UiMessageEffect(uiState.pendingMessage, viewModel::onMessageShown)
    HomeScreen(
        uiState = uiState,
        onOpenPhotoUpload = onOpenPhotoUpload,
        onNavigateToLogin = onNavigateToLogin,
        onOpenRecord = onOpenRecord,
        onOpenRecordDate = onOpenRecordDate,
        onOpenDisplay = onOpenDisplay,
        onOpenFeed = onOpenFeed,
        onOpenOwnFeed = onOpenOwnFeed,
        onNavigateToBottomBar = onNavigateToBottomBar,
        onRetry = viewModel::refresh,
        onNotificationClick = onNotificationClick,
        onIssueClick = onIssueClick,
        onStartFeedback = viewModel::startFeedback,
        modifier = modifier,
        onLoadMoreBanners = viewModel::loadMoreBanners,
        onDismissFeedbackMessage = viewModel::dismissFeedbackMessage,
        onInteraction = onInteraction,
    )
}
