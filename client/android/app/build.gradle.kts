import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.baselineprofile)
}

fun Properties.requiredProperty(name: String): String = getProperty(name)
    ?.takeIf { it.isNotBlank() }
    ?: error("$name is missing from local.properties")

fun String.toBuildConfigString(): String = "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { input -> load(input) }
    }
}
val googleServerClientId = localProperties.requiredProperty("GOOGLE_SERVER_CLIENT_ID")

ktlint {
    version.set("1.8.0")
    outputToConsole.set(true)
    ignoreFailures.set(false)
    filter {
        exclude("**/generated/**")
        exclude("**/build/**")
    }
}

android {
    namespace = "com.stonefive.chalkak"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.stonefive.chalkak"
        minSdk = 26
        targetSdk = 37
        versionCode = 32
        versionName = "1.2.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["ANALYTICS_COLLECTION_ENABLED"] = "true"
        buildConfigField("boolean", "ENABLE_PLAY_APP_UPDATES", "true")
        buildConfigField(
            "String",
            "GOOGLE_SERVER_CLIENT_ID",
            googleServerClientId.toBuildConfigString(),
        )
    }

    val releaseSigningProperties = listOf(
        "RELEASE_STORE_FILE",
        "RELEASE_STORE_PASSWORD",
        "RELEASE_KEY_ALIAS",
        "RELEASE_KEY_PASSWORD",
    )
    val hasReleaseSigning = releaseSigningProperties.any { localProperties.containsKey(it) }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(localProperties.requiredProperty("RELEASE_STORE_FILE"))
                storePassword = localProperties.requiredProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProperties.requiredProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProperties.requiredProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "ENABLE_PLAY_APP_UPDATES", "false")
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            val apiBaseUrl = localProperties.requiredProperty("API_BASE_URL_DEV")
            val kakaoNativeAppKey = localProperties.requiredProperty("KAKAO_DEBUG_NATIVE_APP_KEY")
            buildConfigField("String", "API_BASE_URL", apiBaseUrl.toBuildConfigString())
            buildConfigField("String", "KAKAO_NATIVE_APP_KEY", kakaoNativeAppKey.toBuildConfigString())
            manifestPlaceholders["KAKAO_NATIVE_APP_KEY"] = kakaoNativeAppKey
            manifestPlaceholders["CRASHLYTICS_COLLECTION_ENABLED"] = "false"
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            val apiBaseUrl = localProperties.requiredProperty("API_BASE_URL")
            val kakaoNativeAppKey = localProperties.requiredProperty("KAKAO_NATIVE_APP_KEY")
            buildConfigField("String", "API_BASE_URL", apiBaseUrl.toBuildConfigString())
            buildConfigField("String", "KAKAO_NATIVE_APP_KEY", kakaoNativeAppKey.toBuildConfigString())
            manifestPlaceholders["KAKAO_NATIVE_APP_KEY"] = kakaoNativeAppKey
            manifestPlaceholders["CRASHLYTICS_COLLECTION_ENABLED"] = "true"
            optimization {
                enable = true
            }
            // Crashlytics 플러그인은 업로드 기본값을 isMinifyEnabled로 정하는데,
            // optimization { enable = true }에서는 그 값이 false라 mapping 업로드를 직접 켠다.
            // initWith로 만든 localRelease에는 이 설정이 복사되지 않아 업로드하지 않는다.
            // 근거: 이슈 #1099
            configure<com.google.firebase.crashlytics.buildtools.gradle.CrashlyticsExtension> {
                mappingFileUploadEnabled = true
            }
        }
        create("localRelease") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "ENABLE_PLAY_APP_UPDATES", "false")
            // 로컬 확인용 release라 크래시를 수집하지 않는다(release 값을 덮어쓴다).
            manifestPlaceholders["CRASHLYTICS_COLLECTION_ENABLED"] = "false"
        }
        // baselineprofile 플러그인이 쓰는 빌드 타입. 이름은 플러그인이 정한 것이라 바꾸지 않는다.
        // 직접 선언하지 않으면 release를 그대로 복사해 측정 실행이 운영 통계에 섞인다.
        listOf("nonMinifiedRelease", "benchmarkRelease").forEach { name ->
            create(name) {
                initWith(getByName("release"))
                matchingFallbacks += "release"
                // 운영 서명 키가 없는 팀원도 돌릴 수 있게 디버그 키로 서명한다.
                signingConfig = signingConfigs.getByName("debug")
                buildConfigField("boolean", "ENABLE_PLAY_APP_UPDATES", "false")
                manifestPlaceholders["CRASHLYTICS_COLLECTION_ENABLED"] = "false"
                manifestPlaceholders["ANALYTICS_COLLECTION_ENABLED"] = "false"
            }
        }
        // 프로필에는 난독화 전 이름이 필요하다. 플러그인은 isMinifyEnabled만 끄므로 optimization을 직접 끈다.
        getByName("nonMinifiedRelease") {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    // Preview 스냅샷(Roborazzi): Robolectric이 리소스를 읽고 화면을 실제 그래픽으로 그리게 한다
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperties["robolectric.pixelCopyRenderMode"] = "hardware"
                it.jvmArgs(
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
                )
            }
        }
    }
}

// 프로필 생성·측정은 release로만 한다. localRelease에서 파생되는 변형은 만들지 않는다.
androidComponents {
    beforeVariants { variant ->
        if (variant.buildType in setOf("nonMinifiedLocalRelease", "benchmarkLocalRelease")) variant.enable = false
    }
}

baselineProfile {
    // 만든 프로필을 저장소에 넣고 release·localRelease가 함께 쓴다. 만드는 법은 docs/architecture/baseline-profile.md 참고.
    mergeIntoMain = true
}

// Preview 스냅샷: @Preview를 찾아 스크린샷 테스트를 만든다.
// 평소 testDebugUnitTest에는 넣지 않고 -Pchalkak.previewSnapshots를 줄 때만 만든다(전체 검사 시간·실패에 영향 없게).
// 찍을 패키지는 -Pchalkak.previewPackages=a.b,c.d (기본: 모든 feature). 사용법은 하네스의 화면 자동 확인 문서.
roborazzi {
    generateComposePreviewRobolectricTests {
        enable = providers
            .gradleProperty("chalkak.previewSnapshots")
            .isPresent
        packages = providers
            .gradleProperty("chalkak.previewPackages")
            .map { value ->
                value
                    .split(",")
                    .map(String::trim)
                    .filter(String::isNotEmpty)
            }.getOrElse(listOf("com.stonefive.chalkak.feature"))
        includePrivatePreviews = true
        robolectricConfig = mapOf("sdk" to "[36]", "qualifiers" to "RobolectricDeviceQualifiers.Pixel7")
    }
}

// 단위 테스트의 Hilt 그래프(kspTest)는 main을 고친 뒤 테스트만 고치면 KSP 증분 처리가
// "Number of loaded files in snapshots differs"로 실패한다(KSP 2.3.15, #1091에서 재현).
// 테스트 소스의 KSP 처리량은 작아서 단위 테스트 변형만 증분을 끈다.
// KSP 플러그인이 태스크를 만들며 incremental을 정하므로 그 뒤(afterEvaluate)에 덮어쓴다.
afterEvaluate {
    tasks.withType<com.google.devtools.ksp.gradle.KspAATask>().configureEach {
        if (name.endsWith("UnitTestKotlin")) {
            kspConfig.incremental.set(false)
        }
    }
}

dependencies {
    baselineProfile(project(":baselineprofile"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(platform(libs.firebase.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.exifinterface)
    implementation(libs.play.app.update)
    implementation(libs.play.app.update.ktx)
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.config)
    implementation(libs.firebase.crashlytics)
    implementation(libs.googleid)
    implementation(libs.kakao.user)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.preview.scanner.support)
    testImplementation(libs.composable.preview.scanner)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.konsist)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.hilt.android.testing)
    testImplementation(libs.androidx.work.testing)
    kspTest(libs.hilt.compiler)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
