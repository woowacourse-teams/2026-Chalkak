package com.stonefive.chalkak

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// debug 변형의 병합된 manifest를 읽는다. release 단위 테스트에서는 값이 true라 testDebug에 둔다(#1099 리뷰).
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CrashlyticsCollectionTest {
    @Test
    fun `debug 빌드는 크래시를 수집하지 않는다`() {
        // Given debug 빌드의 앱
        // When  manifest의 firebase_crashlytics_collection_enabled 값을 읽는다
        // Then  값이 false
        val context = ApplicationProvider.getApplicationContext<Application>()
        val metaData = context.packageManager
            .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            .metaData

        assertEquals(false, metaData?.get("firebase_crashlytics_collection_enabled"))
    }
}
