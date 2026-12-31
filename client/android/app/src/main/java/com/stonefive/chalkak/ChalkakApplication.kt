package com.stonefive.chalkak

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.kakao.sdk.common.KakaoSdk
import com.stonefive.chalkak.core.trace.StartupSection
import com.stonefive.chalkak.core.trace.traceSection
import com.stonefive.chalkak.data.remote.config.FirebaseAppConfigRepository
import com.stonefive.chalkak.di.CrashReportContext
import com.stonefive.chalkak.di.PhotoUploadResumer
import com.stonefive.chalkak.di.PushDeviceRegistrar
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class ChalkakApplication :
    Application(),
    Configuration.Provider {
    // 그래프의 객체를 KakaoSdk.init 뒤에 만들도록 Lazy로 받는다.
    @Inject
    lateinit var appConfigRepository: Lazy<FirebaseAppConfigRepository>

    @Inject
    lateinit var pushDeviceRegistrar: Lazy<PushDeviceRegistrar>

    @Inject
    lateinit var crashReportContext: Lazy<CrashReportContext>

    @Inject
    lateinit var photoUploadResumer: Lazy<PhotoUploadResumer>

    @Inject
    lateinit var workerFactory: Lazy<HiltWorkerFactory>

    // WorkManager가 처음 쓰일 때 읽는다. 매니페스트에서 자동 초기화를 껐다.
    override val workManagerConfiguration: Configuration
        get() = Configuration
            .Builder()
            .setWorkerFactory(workerFactory.get())
            .build()

    override fun onCreate() {
        traceSection(StartupSection.INJECT) { super.onCreate() }
        traceSection(StartupSection.KAKAO) { KakaoSdk.init(this, BuildConfig.KAKAO_NATIVE_APP_KEY) }
        traceSection(StartupSection.REMOTE_CONFIG) { appConfigRepository.get().start() }
        traceSection(StartupSection.PUSH) { pushDeviceRegistrar.get().start() }
        traceSection(StartupSection.CRASH_REPORT) { crashReportContext.get().start() }
        photoUploadResumer.get().start()
    }
}
