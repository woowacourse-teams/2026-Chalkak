// AGP에 내장된 Kotlin(2.2.10) 대신 버전 카탈로그의 Kotlin으로 컴파일한다.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.baselineprofile) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ktlint)
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.firebase.crashlytics) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ksp) apply false
}

tasks.named("ktlintCheck") {
    dependsOn(":app:ktlintCheck", ":baselineprofile:ktlintCheck")
}

tasks.named("ktlintFormat") {
    dependsOn(":app:ktlintFormat", ":baselineprofile:ktlintFormat")
}
