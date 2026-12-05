package com.stonefive.chalkak.di

import com.stonefive.chalkak.buildvariant.BuildVariantServices
import com.stonefive.chalkak.domain.developer.DeveloperAuthRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** debug 빌드의 개발자 도구가 쓰는 객체를 [BuildVariantServices]에서 그대로 꺼내 준다. */
@Module
@InstallIn(SingletonComponent::class)
object BuildVariantModule {
    @Provides
    fun developerAuthRepository(services: BuildVariantServices): DeveloperAuthRepository =
        services.developerAuthRepository
}
