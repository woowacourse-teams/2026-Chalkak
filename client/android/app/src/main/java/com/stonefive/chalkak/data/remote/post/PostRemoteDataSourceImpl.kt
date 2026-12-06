package com.stonefive.chalkak.data.remote.post

import com.stonefive.chalkak.data.remote.ApiRequestExecutor
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.post.model.AuthorPostsResponse
import com.stonefive.chalkak.data.remote.post.model.PostCalendarMonthsResponse
import com.stonefive.chalkak.data.remote.post.model.PostCalendarResponse
import com.stonefive.chalkak.data.remote.post.model.PostDetailResponse
import com.stonefive.chalkak.data.remote.post.model.PostLikeResponse
import com.stonefive.chalkak.data.remote.post.model.PostPageResponse
import com.stonefive.chalkak.data.remote.post.model.PostUpdateRequest
import com.stonefive.chalkak.data.remote.post.model.PostUpdateResponse
import com.stonefive.chalkak.domain.model.HomeQuery
import com.stonefive.chalkak.domain.model.PostSort
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PostRemoteDataSourceImpl @Inject constructor(
    private val postApi: PostApi,
    private val requestExecutor: ApiRequestExecutor,
) : PostRemoteDataSource {
    override suspend fun getAuthorPosts(
        authorId: String,
        page: Int,
        pageSize: Int,
    ): ApiResult<AuthorPostsResponse> = requestExecutor.execute {
        postApi.getAuthorPosts(authorId, page, pageSize)
    }

    override suspend fun getTodayPostStatus() = requestExecutor.execute {
        postApi.getTodayPostStatus()
    }

    override suspend fun getPostCalendar(month: YearMonth): ApiResult<PostCalendarResponse> = requestExecutor.execute {
        postApi.getPostCalendar(
            year = month.year,
            month = month.monthValue,
        )
    }

    override suspend fun getPostCalendarMonths(): ApiResult<PostCalendarMonthsResponse> = requestExecutor.execute {
        postApi.getPostCalendarMonths()
    }

    override suspend fun getPostDetail(postId: String): ApiResult<PostDetailResponse> = requestExecutor.execute {
        postApi.getPost(postId)
    }

    override suspend fun deletePost(postId: String): ApiResult<Unit> = requestExecutor.executeNoContent {
        postApi.deletePost(postId)
    }

    override suspend fun updatePost(
        postId: String,
        title: String?,
        description: String?,
        instagramUploadAgreed: Boolean,
        instagramId: String?,
    ): ApiResult<PostUpdateResponse> = requestExecutor.execute {
        postApi.updatePost(
            postId = postId,
            request = PostUpdateRequest(
                title = title,
                description = description,
                instagramUploadAgreed = instagramUploadAgreed,
                instagramId = instagramId,
            ),
        )
    }

    override suspend fun getPosts(query: HomeQuery): ApiResult<PostPageResponse> = requestExecutor.execute {
        postApi.getPosts(
            topicDate = query.date.toString(),
            sort = query.sort.apiValue,
            page = query.page,
            pageSize = query.pageSize,
            randomSeed = query.randomSeed.takeIf { query.sort == PostSort.RANDOM },
        )
    }

    override suspend fun updateLike(
        photoId: String,
        isLiked: Boolean,
    ): ApiResult<PostLikeResponse> = requestExecutor.execute {
        if (isLiked) postApi.likePost(photoId) else postApi.unlikePost(photoId)
    }
}

private val PostSort.apiValue: String
    get() = when (this) {
        PostSort.LATEST -> "recent"
        PostSort.POPULAR -> "popular"
        PostSort.RANDOM -> "random"
    }
