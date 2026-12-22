package com.stonefive.chalkak.feature.upload

sealed interface PhotoUploadUiAction {
    data class InstagramUploadAgreedChanged(val agreed: Boolean) : PhotoUploadUiAction

    data object SubmitClicked : PhotoUploadUiAction
}
