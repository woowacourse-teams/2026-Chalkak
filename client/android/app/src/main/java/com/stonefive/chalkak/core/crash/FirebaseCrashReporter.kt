package com.stonefive.chalkak.core.crash

import com.google.firebase.crashlytics.FirebaseCrashlytics

class FirebaseCrashReporter : CrashReporter {
    private val crashlytics = FirebaseCrashlytics.getInstance()

    override fun setUserId(userId: String?) {
        // Crashlytics는 빈 문자열을 넣어야 사용자 ID를 지운다.
        crashlytics.setUserId(userId.orEmpty())
    }

    override fun setSessionState(state: CrashSessionState) {
        crashlytics.setCustomKey(SESSION_STATE_KEY, state.value)
    }

    private companion object {
        const val SESSION_STATE_KEY = "session_state"
    }
}
