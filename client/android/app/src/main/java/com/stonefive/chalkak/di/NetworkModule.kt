package com.stonefive.chalkak.di

import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.remote.ApiRequestExecutor
import com.stonefive.chalkak.data.remote.BackendNetwork
import com.stonefive.chalkak.data.remote.SessionRefreshCoordinator
import com.stonefive.chalkak.data.remote.aireview.AiReviewQueryApi
import com.stonefive.chalkak.data.remote.aireview.AiReviewRequestApi
import com.stonefive.chalkak.data.remote.auth.AuthApi
import com.stonefive.chalkak.data.remote.banner.BannerApi
import com.stonefive.chalkak.data.remote.feedback.FeedbackApi
import com.stonefive.chalkak.data.remote.notification.NotificationApi
import com.stonefive.chalkak.data.remote.post.OkHttpPostImageUploader
import com.stonefive.chalkak.data.remote.post.PostApi
import com.stonefive.chalkak.data.remote.post.PostImageUploader
import com.stonefive.chalkak.data.remote.signature.OkHttpSignatureUploader
import com.stonefive.chalkak.data.remote.signature.SignatureUploader
import com.stonefive.chalkak.data.remote.topic.TopicApi
import com.stonefive.chalkak.data.remote.user.UserApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import okhttp3.Interceptor

/** 토큰 갱신 클라이언트에 붙이는 변형별 인터셉터. debug만 갱신 요청을 센다(변형별 `BuildVariantModule`). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RefreshInterceptors

/**
 * 서버 요청 객체는 [BackendNetwork] 하나가 만든다. 클라이언트·Retrofit·토큰 갱신 조정자가 앱 전체에 하나씩이어야
 * 동시에 401을 받아도 갱신이 한 번만 나간다(auth-session-expiry).
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun backendNetwork(
        sessionStore: SessionStore,
        @RefreshInterceptors refreshInterceptors: List<@JvmSuppressWildcards Interceptor>,
    ): BackendNetwork = BackendNetwork(
        baseUrl = BuildConfig.API_BASE_URL,
        sessionStore = sessionStore,
        refreshInterceptors = refreshInterceptors,
    )

    @Provides
    fun sessionRefreshCoordinator(network: BackendNetwork): SessionRefreshCoordinator =
        network.sessionRefreshCoordinator

    @Provides
    fun apiRequestExecutor(network: BackendNetwork): ApiRequestExecutor = network.apiRequestExecutor

    @Provides
    fun bannerApi(network: BackendNetwork): BannerApi = network.bannerApi

    @Provides
    fun authApi(network: BackendNetwork): AuthApi = network.authApi

    @Provides
    fun topicApi(network: BackendNetwork): TopicApi = network.topicApi

    @Provides
    fun postApi(network: BackendNetwork): PostApi = network.postApi

    @Provides
    fun userApi(network: BackendNetwork): UserApi = network.userApi

    @Provides
    fun feedbackApi(network: BackendNetwork): FeedbackApi = network.feedbackApi

    @Provides
    fun notificationApi(network: BackendNetwork): NotificationApi = network.notificationApi

    @Provides
    fun aiReviewQueryApi(network: BackendNetwork): AiReviewQueryApi = network.aiReviewQueryApi

    @Provides
    fun aiReviewRequestApi(network: BackendNetwork): AiReviewRequestApi = network.aiReviewRequestApi

    // 로그인·회원 저장소가 같은 서명 업로더를 나눠 쓴다.
    @Provides
    @Singleton
    fun signatureUploader(network: BackendNetwork): SignatureUploader =
        OkHttpSignatureUploader(network.presignedUploadClient)

    @Provides
    @Singleton
    fun postImageUploader(network: BackendNetwork): PostImageUploader =
        OkHttpPostImageUploader(network.presignedUploadClient)
}
