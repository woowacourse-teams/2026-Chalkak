package com.stonefive.chalkak

import android.app.Application
import com.kakao.sdk.common.KakaoSdk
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
        super.onCreate()
        KakaoSdk.init(this, BuildConfig.KAKAO_NATIVE_APP_KEY)
        appConfigRepository.get().start()
        pushDeviceRegistrar.get().start()
        crashReportContext.get().start()
    }
}
