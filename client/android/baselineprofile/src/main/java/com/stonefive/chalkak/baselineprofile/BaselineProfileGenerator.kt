package com.stonefive.chalkak.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 비로그인으로 자주 쓰는 경로를 지나며 release 앱에 넣을 프로필을 만든다. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        packageName = TARGET_PACKAGE,
        // 시작 코드를 dex 앞쪽에 모으는 Startup Profile은 재 보니 추가 효과가 없어 만들지 않는다(#1132).
        includeInStartupProfile = false,
    ) {
        pressHome()
        enterHomeAsGuest()
        scrollDownAndUp()
        openDisplayTab()
        scrollDownAndUp()
        openSettingsTab()
    }
}
