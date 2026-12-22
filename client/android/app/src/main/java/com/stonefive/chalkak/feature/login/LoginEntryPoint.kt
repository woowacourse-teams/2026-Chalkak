package com.stonefive.chalkak.feature.login

import com.stonefive.chalkak.core.auth.GoogleIdTokenClient
import com.stonefive.chalkak.core.auth.KakaoIdTokenClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** 소셜 로그인 버튼이 Activity로 토큰을 받을 때 쓰는 클라이언트. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface LoginEntryPoint {
    fun googleIdTokenClient(): GoogleIdTokenClient

    fun kakaoIdTokenClient(): KakaoIdTokenClient
}
