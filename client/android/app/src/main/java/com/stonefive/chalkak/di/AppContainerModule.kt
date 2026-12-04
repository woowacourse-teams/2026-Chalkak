package com.stonefive.chalkak.di

import android.content.Context
import com.stonefive.chalkak.AppContainer
import com.stonefive.chalkak.ChalkakApplication
import com.stonefive.chalkak.buildvariant.BuildVariantServices
import com.stonefive.chalkak.core.analytics.AnalyticsTracker
import com.stonefive.chalkak.core.appupdate.AppUpdateGateway
import com.stonefive.chalkak.core.auth.GoogleIdTokenClient
import com.stonefive.chalkak.core.auth.KakaoIdTokenClient
import com.stonefive.chalkak.core.network.ConnectivityObserver
import com.stonefive.chalkak.core.notification.LocalNotificationPublisher
import com.stonefive.chalkak.core.notification.PendingNotificationNavigationStore
import com.stonefive.chalkak.domain.repository.AiReviewRepository
import com.stonefive.chalkak.domain.repository.AppConfigRepository
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.BannerRepository
import com.stonefive.chalkak.domain.repository.FeedbackRepository
import com.stonefive.chalkak.domain.repository.InstagramConsentPreferenceRepository
import com.stonefive.chalkak.domain.repository.NotificationRepository
import com.stonefive.chalkak.domain.repository.PhotoColorRepository
import com.stonefive.chalkak.domain.repository.PhotoEditImageRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PostCreationRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.domain.repository.RecordPreferenceRepository
import com.stonefive.chalkak.domain.repository.SignatureHintRepository
import com.stonefive.chalkak.domain.repository.UploadedPostPhotoRepository
import com.stonefive.chalkak.domain.repository.UserRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent

/**
 * Hilt가 기존 [AppContainer]의 객체를 그대로 꺼내 준다. 만드는 방식과 수명은 AppContainer가 정한다.
 * 객체를 만드는 쪽을 Hilt로 옮기고 AppContainer를 지우는 일은 2/2 이슈에서 한다(#1088).
 */
@Module
@InstallIn(SingletonComponent::class)
object AppContainerModule {
    @Provides
    fun appContainer(@ApplicationContext context: Context): AppContainer = (context as ChalkakApplication).appContainer

    @Provides
    fun authRepository(container: AppContainer): AuthRepository = container.authRepository

    @Provides
    fun userRepository(container: AppContainer): UserRepository = container.userRepository

    @Provides
    fun postRepository(container: AppContainer): PostRepository = container.postRepository

    @Provides
    fun photoUploadEntryRepository(container: AppContainer): PhotoUploadEntryRepository =
        container.photoUploadEntryRepository

    @Provides
    fun postCreationRepository(container: AppContainer): PostCreationRepository = container.postCreationRepository

    @Provides
    fun uploadedPostPhotoRepository(container: AppContainer): UploadedPostPhotoRepository =
        container.uploadedPostPhotoRepository

    @Provides
    fun bannerRepository(container: AppContainer): BannerRepository = container.bannerRepository

    @Provides
    fun aiReviewRepository(container: AppContainer): AiReviewRepository = container.aiReviewRepository

    @Provides
    fun notificationRepository(container: AppContainer): NotificationRepository = container.notificationRepository

    @Provides
    fun feedbackRepository(container: AppContainer): FeedbackRepository = container.feedbackRepository

    @Provides
    fun appConfigRepository(container: AppContainer): AppConfigRepository = container.appConfigRepository

    @Provides
    fun instagramConsentPreferences(container: AppContainer): InstagramConsentPreferenceRepository =
        container.instagramConsentPreferences

    @Provides
    fun signatureHintRepository(container: AppContainer): SignatureHintRepository = container.signatureHintRepository

    @Provides
    fun recordPreferenceRepository(container: AppContainer): RecordPreferenceRepository =
        container.recordPreferenceRepository

    @Provides
    fun photoColorRepository(container: AppContainer): PhotoColorRepository = container.photoColorRepository

    @Provides
    fun photoEditImageRepository(container: AppContainer): PhotoEditImageRepository = container.photoEditImageRepository

    @Provides
    fun appUpdateGateway(container: AppContainer): AppUpdateGateway = container.appUpdateGateway

    @Provides
    fun connectivityObserver(container: AppContainer): ConnectivityObserver = container.connectivityObserver

    @Provides
    fun analyticsTracker(container: AppContainer): AnalyticsTracker = container.analyticsTracker

    @Provides
    fun pendingNotificationNavigation(container: AppContainer): PendingNotificationNavigationStore =
        container.pendingNotificationNavigation

    @Provides
    fun localNotificationPublisher(container: AppContainer): LocalNotificationPublisher =
        container.localNotificationPublisher

    @Provides
    fun googleIdTokenClient(container: AppContainer): GoogleIdTokenClient = container.googleIdTokenClient

    @Provides
    fun kakaoIdTokenClient(container: AppContainer): KakaoIdTokenClient = container.kakaoIdTokenClient

    @Provides
    fun buildVariantServices(container: AppContainer): BuildVariantServices = container.buildVariantServices

    @Provides
    fun pushDeviceRegistrar(container: AppContainer): PushDeviceRegistrar = PushDeviceRegistrar(
        onRegister = { token -> container.registerPushDevice(token) },
        onSync = { container.syncPushDevice() },
    )
}
