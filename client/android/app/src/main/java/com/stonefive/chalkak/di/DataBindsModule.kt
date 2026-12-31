package com.stonefive.chalkak.di

import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.local.auth.UserSessionStore
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.aireview.AiReviewDataSource
import com.stonefive.chalkak.data.remote.aireview.AiReviewDataSourceImpl
import com.stonefive.chalkak.data.remote.auth.AuthDataSource
import com.stonefive.chalkak.data.remote.auth.AuthDataSourceImpl
import com.stonefive.chalkak.data.remote.config.FirebaseAppConfigRepository
import com.stonefive.chalkak.data.remote.feedback.FeedbackDataSource
import com.stonefive.chalkak.data.remote.feedback.FeedbackDataSourceImpl
import com.stonefive.chalkak.data.remote.notification.FirebasePushTokenSource
import com.stonefive.chalkak.data.remote.notification.NotificationRemoteDataSource
import com.stonefive.chalkak.data.remote.notification.NotificationRemoteDataSourceImpl
import com.stonefive.chalkak.data.remote.notification.NotificationRepositoryImpl
import com.stonefive.chalkak.data.remote.notification.PushTokenSource
import com.stonefive.chalkak.data.remote.post.PostCreationRemoteDataSource
import com.stonefive.chalkak.data.remote.post.PostCreationRemoteDataSourceImpl
import com.stonefive.chalkak.data.remote.post.PostRemoteDataSource
import com.stonefive.chalkak.data.remote.post.PostRemoteDataSourceImpl
import com.stonefive.chalkak.data.remote.topic.TopicRemoteDataSource
import com.stonefive.chalkak.data.remote.topic.TopicRemoteDataSourceImpl
import com.stonefive.chalkak.data.remote.user.UserDataSource
import com.stonefive.chalkak.data.remote.user.UserDataSourceImpl
import com.stonefive.chalkak.data.repository.AiReviewRepositoryImpl
import com.stonefive.chalkak.data.repository.BannerRepositoryImpl
import com.stonefive.chalkak.data.repository.FeedbackRepositoryImpl
import com.stonefive.chalkak.data.repository.PostRepositoryImpl
import com.stonefive.chalkak.data.upload.PhotoUploadCanceller
import com.stonefive.chalkak.data.upload.PhotoUploadQueueRepositoryImpl
import com.stonefive.chalkak.domain.repository.AiReviewRepository
import com.stonefive.chalkak.domain.repository.AppConfigRepository
import com.stonefive.chalkak.domain.repository.BannerRepository
import com.stonefive.chalkak.domain.repository.FeedbackRepository
import com.stonefive.chalkak.domain.repository.NotificationRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadQueueRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.domain.repository.UploadedPostPhotoRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** 인터페이스를 구현 클래스에 잇는다. 수명은 구현 클래스(또는 그 @Provides)의 @Singleton을 따른다. */
@Module
@InstallIn(SingletonComponent::class)
interface DataBindsModule {
    @Binds
    fun sessionStore(impl: UserSessionStore): SessionStore

    @Binds
    fun appConfigRepository(impl: FirebaseAppConfigRepository): AppConfigRepository

    @Binds
    fun postRepository(impl: PostRepositoryImpl): PostRepository

    @Binds
    fun photoUploadEntryRepository(impl: PostRepositoryImpl): PhotoUploadEntryRepository

    @Binds
    fun uploadedPostPhotoRepository(impl: UploadedPostPhotoStore): UploadedPostPhotoRepository

    @Binds
    fun photoUploadQueueRepository(impl: PhotoUploadQueueRepositoryImpl): PhotoUploadQueueRepository

    @Binds
    fun photoUploadCanceller(impl: PhotoUploadQueueRepositoryImpl): PhotoUploadCanceller

    @Binds
    fun notificationRepository(impl: NotificationRepositoryImpl): NotificationRepository

    @Binds
    fun notificationRemoteDataSource(impl: NotificationRemoteDataSourceImpl): NotificationRemoteDataSource

    @Binds
    fun pushTokenSource(impl: FirebasePushTokenSource): PushTokenSource

    @Binds
    fun authDataSource(impl: AuthDataSourceImpl): AuthDataSource

    @Binds
    fun userDataSource(impl: UserDataSourceImpl): UserDataSource

    @Binds
    fun feedbackDataSource(impl: FeedbackDataSourceImpl): FeedbackDataSource

    @Binds
    fun feedbackRepository(impl: FeedbackRepositoryImpl): FeedbackRepository

    @Binds
    fun bannerRepository(impl: BannerRepositoryImpl): BannerRepository

    @Binds
    fun aiReviewDataSource(impl: AiReviewDataSourceImpl): AiReviewDataSource

    @Binds
    fun aiReviewRepository(impl: AiReviewRepositoryImpl): AiReviewRepository

    @Binds
    fun topicRemoteDataSource(impl: TopicRemoteDataSourceImpl): TopicRemoteDataSource

    @Binds
    fun postRemoteDataSource(impl: PostRemoteDataSourceImpl): PostRemoteDataSource

    @Binds
    fun postCreationRemoteDataSource(impl: PostCreationRemoteDataSourceImpl): PostCreationRemoteDataSource
}
