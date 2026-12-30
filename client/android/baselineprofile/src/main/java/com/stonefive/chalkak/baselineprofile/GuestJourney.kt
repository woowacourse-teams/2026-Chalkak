package com.stonefive.chalkak.baselineprofile

import android.os.Build
import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

internal const val TARGET_PACKAGE = "com.stonefive.chalkak"

private const val GUEST_BUTTON = "로그인 없이 사진 둘러보기"
private const val HOME_GUEST_MESSAGE = "사진을 전시하려면 로그인이 필요해요"
private const val DISPLAY_TAB = "전시"
private const val PREVIOUS_DATE = "이전 날짜"
private const val SETTINGS_TAB = "설정"
private const val SETTINGS_CONTENT = "정보 및 약관"
private val LikeCount: Pattern = Pattern.compile("좋아요 [0-9]+.*")

// 오늘과 지난 날짜의 빈 화면 문구가 서로 다르다.
private val DisplayEmpty: Pattern = Pattern.compile("아직 올라온 사진이 없어요|이 날 올라온 사진이 없어요")
private const val TIMEOUT_MILLIS = 30_000L
private const val EMPTY_GONE_TIMEOUT_MILLIS = 5_000L
private const val POLL_MILLIS = 200L
private const val MAX_EMPTY_DAYS = 6
private const val SCROLL_STEPS = 20
private const val SCROLL_COUNT = 3

/** 로그인 화면이 나오면 비로그인으로 들어가 홈이 보일 때까지 기다린다. 두 번째 실행부터는 바로 홈이 나온다. */
internal fun MacrobenchmarkScope.enterHomeAsGuest() {
    grantNotificationPermission()
    startActivityAndWait()
    val homeOrLogin = By.text(Pattern.compile("$GUEST_BUTTON|$HOME_GUEST_MESSAGE"))
    waitFor(homeOrLogin)
    device.findObject(By.text(GUEST_BUTTON))?.click()
    waitFor(By.text(HOME_GUEST_MESSAGE))
}

internal fun MacrobenchmarkScope.openDisplayTab() {
    openTab(DISPLAY_TAB)
    // 자정 직후처럼 오늘 사진이 아직 없으면 사진이 있는 날까지 하루씩 거슬러 간다.
    repeat(MAX_EMPTY_DAYS) {
        if (hasDisplayPhotos()) return
        device.findObject(By.desc(PREVIOUS_DATE)).click()
        device.wait(Until.gone(By.text(DisplayEmpty)), EMPTY_GONE_TIMEOUT_MILLIS)
    }
    check(hasDisplayPhotos()) { "최근 ${MAX_EMPTY_DAYS + 1}일 전시에 사진이 없어요" }
}

// 헤더는 불러오기 전에도 보이므로, 서버 응답이 있어야 나오는 좋아요 수나 빈 화면 문구로 확인한다.
private fun MacrobenchmarkScope.hasDisplayPhotos(): Boolean {
    val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MILLIS
    while (SystemClock.elapsedRealtime() < deadline) {
        if (device.hasObject(By.desc(LikeCount))) return true
        if (device.hasObject(By.text(DisplayEmpty))) return false
        SystemClock.sleep(POLL_MILLIS)
    }
    val texts = device.findObjects(By.text(Pattern.compile(".+"))).mapNotNull { it.text }
    error("전시를 불러오지 못했어요. 화면에 보이는 글자: $texts")
}

internal fun MacrobenchmarkScope.openSettingsTab() {
    openTab(SETTINGS_TAB)
    waitFor(By.text(SETTINGS_CONTENT))
}

/** 아래로 내렸다가 다시 올린다. 화면 가장자리의 시스템 제스처를 피해 가운데에서 움직인다. */
internal fun MacrobenchmarkScope.scrollDownAndUp() {
    val x = device.displayWidth / 2
    val top = device.displayHeight * 3 / 10
    val bottom = device.displayHeight * 7 / 10
    repeat(SCROLL_COUNT) {
        device.swipe(x, bottom, x, top, SCROLL_STEPS)
        device.waitForIdle()
    }
    repeat(SCROLL_COUNT) {
        device.swipe(x, top, x, bottom, SCROLL_STEPS)
        device.waitForIdle()
    }
}

private fun MacrobenchmarkScope.openTab(label: String) {
    waitFor(By.text(label))
    // 화면 제목에 같은 글자가 있을 수 있어 가장 아래에 있는 것(하단바)을 누른다.
    device
        .findObjects(By.text(label))
        .maxBy { it.visibleBounds.centerY() }
        .click()
}

private fun MacrobenchmarkScope.waitFor(selector: BySelector) {
    check(device.wait(Until.hasObject(selector), TIMEOUT_MILLIS)) { "화면에서 찾지 못했어요: $selector" }
}

// 권한 창이 화면을 가리지 않게 미리 허용한다.
private fun MacrobenchmarkScope.grantNotificationPermission() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        device.executeShellCommand("pm grant $packageName android.permission.POST_NOTIFICATIONS")
    }
}
