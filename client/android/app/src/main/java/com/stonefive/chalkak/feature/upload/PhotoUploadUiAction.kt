package com.stonefive.chalkak.feature.upload

sealed interface PhotoUploadUiAction {
    data object BackClicked : PhotoUploadUiAction

    data object GalleryClicked : PhotoUploadUiAction

    data object CameraClicked : PhotoUploadUiAction

    data class InstagramUploadAgreedChanged(val agreed: Boolean) : PhotoUploadUiAction

    data object SubmitClicked : PhotoUploadUiAction
}
