package com.stonefive.chalkak.di

/**
 * AppContainer의 푸시 기기 등록 함수를 Activity·Service가 Hilt로 받아 쓰게 하는 창구.
 * 등록 흐름은 AppContainer가 그대로 맡는다(만드는 쪽 이전은 2/2 이슈).
 */
class PushDeviceRegistrar(
    private val onRegister: (token: String) -> Unit,
    private val onSync: () -> Unit,
) {
    /** 새 FCM 토큰을 서버에 등록한다. */
    fun register(token: String) = onRegister(token)

    /** 로그인한 사용자의 현재 FCM 토큰을 서버와 맞춘다. */
    fun sync() = onSync()
}
