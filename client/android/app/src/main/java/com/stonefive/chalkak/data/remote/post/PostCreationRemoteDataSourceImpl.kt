package com.stonefive.chalkak.data.remote.post

import com.stonefive.chalkak.data.remote.ApiRequestExecutor
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.post.model.PostCreateRequest
import com.stonefive.chalkak.data.remote.post.model.PostCreateResponse
import com.stonefive.chalkak.data.remote.post.model.PostImageUploadResponse
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PostCreationRemoteDataSourceImpl @Inject constructor(
    private val postApi: PostApi,
    private val requestExecutor: ApiRequestExecutor,
) : PostCreationRemoteDataSource {
    override suspend fun createPostImageUpload(): ApiResult<PostImageUploadResponse> = requestExecutor.execute {
        postApi.createPostImageUpload()
    }

    override suspend fun createPost(
        topicId: String,
        photoUploadId: String,
        title: String?,
        description: String?,
        instagramUploadAgreed: Boolean,
        instagramId: String?,
    ): ApiResult<PostCreateResponse> = requestExecutor.execute {
        postApi.createPost(
            PostCreateRequest(
                topicId = topicId,
                photoUploadId = photoUploadId,
                title = title,
                description = description,
                instagramUploadAgreed = instagramUploadAgreed,
                instagramId = instagramId,
            ),
        )
    }
}
