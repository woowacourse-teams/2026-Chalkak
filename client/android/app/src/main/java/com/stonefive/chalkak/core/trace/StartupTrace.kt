package com.stonefive.chalkak.core.trace

import android.os.Build
import android.os.Trace

/** 시작 시간을 나눠 보려고 Perfetto에 남기는 구간. 이름은 `:baselineprofile`의 측정 코드와 같아야 한다. */
internal object StartupSection {
    const val INJECT = "app:inject"
    const val KAKAO = "app:kakao"
    const val REMOTE_CONFIG = "app:remoteConfig"
    const val PUSH = "app:push"
    const val CRASH_REPORT = "app:crashReport"
    const val SPLASH_VERSION_CHECK = "splash:versionCheck"
    const val SPLASH_HOME_DATA = "splash:homeData"
}

internal inline fun <T> traceSection(
    name: String,
    block: () -> T,
): T {
    Trace.beginSection(name)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}

/** 첫 화면을 그릴 준비가 됐는데도 스플래시가 붙잡고 있는 시간을 이유별로 남긴다. 메인 스레드에서만 쓴다. */
internal class SplashWaitTrace {
    private var current: String? = null

    fun waitFor(section: String?) {
        if (section == current) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            current?.let { Trace.endAsyncSection(it, COOKIE) }
            section?.let { Trace.beginAsyncSection(it, COOKIE) }
        }
        current = section
    }

    private companion object {
        const val COOKIE = 0
    }
}
