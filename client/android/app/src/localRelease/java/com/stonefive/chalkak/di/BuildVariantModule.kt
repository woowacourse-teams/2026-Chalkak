package com.stonefive.chalkak.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.Interceptor

/** release 빌드에는 개발자 도구가 없다. debug에는 같은 이름의 모듈이 있다. */
@Module
@InstallIn(SingletonComponent::class)
object BuildVariantModule {
    // release 빌드에는 개발자 도구가 없으므로 토큰 갱신 클라이언트에 아무것도 붙이지 않는다.
    @Provides
    @RefreshInterceptors
    fun refreshInterceptors(): List<Interceptor> = emptyList()
}
