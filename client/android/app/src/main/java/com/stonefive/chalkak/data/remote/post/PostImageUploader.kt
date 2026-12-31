package com.stonefive.chalkak.data.remote.post

import java.io.File

sealed interface PostImageUploadResult {
    data object Success : PostImageUploadResult

    data object NetworkFailure : PostImageUploadResult

    data object InvalidUploadRequest : PostImageUploadResult

    /** URL이 만료됐거나 서명이 맞지 않는다(403). 새 URL을 발급받으면 올릴 수 있다. */
    data object Forbidden : PostImageUploadResult

    /** 저장소가 잠시 받지 못한다(5xx·408·429). 나중에 다시 올리면 된다. */
    data object Unavailable : PostImageUploadResult

    data object Rejected : PostImageUploadResult
}

interface PostImageUploader {
    suspend fun upload(
        uploadUrl: String,
        contentType: String,
        imageFile: File,
    ): PostImageUploadResult
}
