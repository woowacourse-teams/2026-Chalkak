package com.stonefive.chalkak.feature.today

sealed interface TodayUiAction {
    data object RetryClicked : TodayUiAction

    data object RefreshRequested : TodayUiAction

    data class EndThresholdChanged(val isReached: Boolean) : TodayUiAction

    data class LikeClicked(val photoId: String) : TodayUiAction
}
