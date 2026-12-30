package com.stonefive.chalkak

import android.app.Application
import com.kakao.sdk.common.KakaoSdk
import com.stonefive.chalkak.core.trace.StartupSection
import com.stonefive.chalkak.core.trace.traceSection
import com.stonefive.chalkak.data.remote.config.FirebaseAppConfigRepository
import com.stonefive.chalkak.di.CrashReportContext
import com.stonefive.chalkak.di.PushDeviceRegistrar
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class ChalkakApplication : Application() {
    // 그래프의 객체를 KakaoSdk.init 뒤에 만들도록 Lazy로 받는다.
    @Inject
    lateinit var appConfigRepository: Lazy<FirebaseAppConfigRepository>

    @Inject
    lateinit var pushDeviceRegistrar: Lazy<PushDeviceRegistrar>

    @Inject
    lateinit var crashReportContext: Lazy<CrashReportContext>

    override fun onCreate() {
        traceSection(StartupSection.INJECT) { super.onCreate() }
        traceSection(StartupSection.KAKAO) { KakaoSdk.init(this, BuildConfig.KAKAO_NATIVE_APP_KEY) }
        traceSection(StartupSection.REMOTE_CONFIG) { appConfigRepository.get().start() }
        traceSection(StartupSection.PUSH) { pushDeviceRegistrar.get().start() }
        traceSection(StartupSection.CRASH_REPORT) { crashReportContext.get().start() }
    }
}
