package com.stonefive.chalkak.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 프로필이 없을 때(None)와 있을 때(Partial)를 같은 기기에서 비교한다. */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class BaselineProfileBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupWithoutProfile() = measureStartup(CompilationMode.None())

    @Test
    fun startupWithProfile() = measureStartup(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test
    fun displayScrollWithoutProfile() = measureDisplayScroll(CompilationMode.None())

    @Test
    fun displayScrollWithProfile() = measureDisplayScroll(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun measureStartup(compilationMode: CompilationMode) {
        var enteredAsGuest = false
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric(), SplashIdleMetric()) + startupSections,
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = iterations(default = STARTUP_ITERATIONS),
            setupBlock = {
                if (!enteredAsGuest) {
                    enterHomeAsGuest()
                    enteredAsGuest = true
                }
                pressHome()
            },
        ) {
            startActivityAndWait()
        }
    }

    private fun measureDisplayScroll(compilationMode: CompilationMode) = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilationMode,
        iterations = iterations(default = SCROLL_ITERATIONS),
        setupBlock = {
            // JIT로 이미 컴파일된 코드가 다음 회차에 남지 않게 매번 새 프로세스에서 시작한다.
            killProcess()
            pressHome()
            enterHomeAsGuest()
            openDisplayTab()
        },
    ) {
        scrollDownAndUp()
    }

    // compare.sh가 여러 묶음으로 나눠 돌릴 때 묶음당 횟수를 정한다.
    private fun iterations(default: Int): Int = InstrumentationRegistry
        .getArguments()
        .getString("chalkak.iterations")
        ?.toInt() ?: default

    private companion object {
        // 앱의 StartupSection과 이름이 같아야 한다.
        val startupSections = listOf(
            "app:inject",
            "app:kakao",
            "app:remoteConfig",
            "app:push",
            "app:crashReport",
            "splash:versionCheck",
            "splash:homeData",
        ).map { TraceSectionMetric(it, TraceSectionMetric.Mode.Sum) }
        const val STARTUP_ITERATIONS = 15
        const val SCROLL_ITERATIONS = 8
    }
}
