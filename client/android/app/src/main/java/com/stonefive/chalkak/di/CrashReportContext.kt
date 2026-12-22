package com.stonefive.chalkak.di

import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.core.crash.CrashSessionState
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.domain.model.UserSessionState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 세션 상태가 바뀔 때마다 크래시 리포트의 사용자 ID와 세션 상태를 맞춘다. */
@Singleton
class CrashReportContext @Inject constructor(
    @ApplicationScope private val scope: CoroutineScope,
    private val sessionStore: SessionStore,
    private val crashReporter: CrashReporter,
) {
    /** 앱 시작 때 한 번 부른다. */
    fun start() {
        scope.launch {
            sessionStore.sessionState.collect(::report)
        }
    }

    private fun report(state: UserSessionState) {
        when (state) {
            // 저장소를 읽는 중에는 이전 값을 그대로 둔다.
            UserSessionState.Loading -> Unit

            is UserSessionState.Authenticated -> {
                crashReporter.setUserId(state.userId)
                crashReporter.setSessionState(CrashSessionState.Authenticated)
            }

            is UserSessionState.ReauthenticationRequired -> {
                crashReporter.setUserId(state.userId)
                crashReporter.setSessionState(CrashSessionState.ReauthenticationRequired)
            }

            UserSessionState.Guest -> {
                crashReporter.setUserId(null)
                crashReporter.setSessionState(CrashSessionState.Guest)
            }

            UserSessionState.SignedOut -> {
                crashReporter.setUserId(null)
                crashReporter.setSessionState(CrashSessionState.SignedOut)
            }
        }
    }
}
