package com.stonefive.chalkak.di

import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.data.developer.DeveloperAuthRepositoryImpl
import com.stonefive.chalkak.data.developer.RefreshRequestProbe
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.remote.BackendNetwork
import com.stonefive.chalkak.domain.developer.DeveloperAuthRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor

/** debug 빌드 전용 기능(개발자 도구, 토큰 갱신 표시)이 쓰는 객체. release·localRelease에는 같은 이름의 모듈이 있다. */
@Module
@InstallIn(SingletonComponent::class)
object BuildVariantModule {
    // 갱신 요청 수 세기와 네트워크 실패 스위치는 앱 전체에서 하나만 둔다(갱신 클라이언트와 개발자 도구가 같은 것을 본다).
    @Provides
    @Singleton
    fun refreshRequestProbe(): RefreshRequestProbe = RefreshRequestProbe()

    /** debug 빌드에서만 토큰 갱신 클라이언트에 [RefreshRequestProbe]를 붙인다. release는 빈 목록이다. */
    @Provides
    @RefreshInterceptors
    fun refreshInterceptors(probe: RefreshRequestProbe): List<Interceptor> = listOf(probe)

    @Provides
    @Singleton
    fun developerAuthRepository(
        sessionStore: SessionStore,
        network: BackendNetwork,
        probe: RefreshRequestProbe,
    ): DeveloperAuthRepository = DeveloperAuthRepositoryImpl(
        sessionStore = sessionStore,
        authenticatedClient = network.backendClient,
        baseUrl = BuildConfig.API_BASE_URL.toHttpUrl(),
        refreshRequestProbe = probe,
    )
}
