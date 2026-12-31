package com.stonefive.chalkak

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.stonefive.chalkak.core.analytics.AnalyticsTracker
import com.stonefive.chalkak.core.appupdate.AppUpdateGateway
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import com.stonefive.chalkak.core.notification.NotificationPushData
import com.stonefive.chalkak.core.notification.PendingNotificationNavigationStore
import com.stonefive.chalkak.core.notification.restoreFrom
import com.stonefive.chalkak.core.notification.saveTo
import com.stonefive.chalkak.core.share.PendingSharedPhotoStore
import com.stonefive.chalkak.core.share.SharedImageImporter
import com.stonefive.chalkak.core.share.restoreFrom
import com.stonefive.chalkak.core.share.saveTo
import com.stonefive.chalkak.core.share.sharedImageUriOf
import com.stonefive.chalkak.core.trace.SplashWaitTrace
import com.stonefive.chalkak.core.trace.StartupSection
import com.stonefive.chalkak.di.PushDeviceRegistrar
import com.stonefive.chalkak.feature.home.HomeViewModel
import com.stonefive.chalkak.feature.versiongate.VersionGateStatus
import com.stonefive.chalkak.feature.versiongate.VersionGateViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val versionGateViewModel: VersionGateViewModel by viewModels()
    private val homeViewModel: HomeViewModel by viewModels()

    @Inject
    lateinit var appUpdateGateway: AppUpdateGateway

    @Inject
    lateinit var analyticsTracker: AnalyticsTracker

    @Inject
    lateinit var pendingNotificationNavigation: PendingNotificationNavigationStore

    @Inject
    lateinit var pendingSharedPhoto: PendingSharedPhotoStore

    @Inject
    lateinit var sharedImageImporter: SharedImageImporter

    @Inject
    lateinit var pushDeviceRegistrar: PushDeviceRegistrar

    // MainActivity는 ComponentActivity를 상속하므로, 해당 Activity 결과 API는 FragmentActivity를 사용하지 않는다.
    @Suppress("InvalidFragmentVersionForActivityResult")
    private val updateLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) {
        versionGateViewModel.onImmediateUpdateFinished()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingNotificationNavigation.startWith(NotificationPushData.from(intent))
            pendingSharedPhoto.startWith(null)
            receiveSharedImage(intent)
        } else {
            pendingNotificationNavigation.restoreFrom(savedInstanceState)
            pendingSharedPhoto.restoreFrom(savedInstanceState)
        }
        val splashWaitTrace = SplashWaitTrace()
        splashScreen.setKeepOnScreenCondition {
            val waitingFor = when (versionGateViewModel.uiState.value.status) {
                VersionGateStatus.Checking -> StartupSection.SPLASH_VERSION_CHECK

                VersionGateStatus.Accessible ->
                    StartupSection.SPLASH_HOME_DATA.takeUnless { homeViewModel.isReadyForInitialDisplay.value }

                VersionGateStatus.CheckFailed,
                VersionGateStatus.UpdateRequired,
                VersionGateStatus.UpdateInProgress,
                -> null
            }
            splashWaitTrace.waitFor(waitingFor)
            waitingFor != null
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                scrim = android.graphics.Color.TRANSPARENT,
                darkScrim = android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                scrim = android.graphics.Color.TRANSPARENT,
                darkScrim = android.graphics.Color.TRANSPARENT,
            ),
        )
        setContent {
            ChalkakTheme {
                ChalkakApp(
                    versionGateViewModel = versionGateViewModel,
                    homeViewModel = homeViewModel,
                    analyticsTracker = analyticsTracker,
                    onStartImmediateUpdate = {
                        appUpdateGateway.startImmediateUpdate(updateLauncher)
                    },
                    onImmediateUpdateStartFailed = {
                        appUpdateGateway.storeUrl?.let { url ->
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        enqueueNotificationNavigation(intent)
        receiveSharedImage(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingNotificationNavigation.saveTo(outState)
        pendingSharedPhoto.saveTo(outState)
    }

    override fun onResume() {
        super.onResume()
        pushDeviceRegistrar.sync()
    }

    private fun enqueueNotificationNavigation(intent: Intent?) {
        NotificationPushData.from(intent)?.let(pendingNotificationNavigation::enqueue)
    }

    // 공유받은 URI의 읽기 권한은 이 화면이 살아 있는 동안만 보장돼서 받는 즉시 앱 캐시로 복사해 둔다.
    private fun receiveSharedImage(intent: Intent?) {
        sharedImageUriOf(intent, packageName)?.let(sharedImageImporter::import)
    }
}
