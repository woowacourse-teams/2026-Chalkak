# Baseline Profile

관련 경로: baselineprofile/**, app/build.gradle.kts, app/src/main/generated/baselineProfiles/**

설치·업데이트 직후의 첫 실행과 첫 스크롤이 느려지지 않도록, 자주 쓰는 코드를 미리 컴파일하게 알려 주는 목록이다.
`:baselineprofile` 모듈이 비로그인으로 홈 → 전시 스크롤 → 설정을 지나며 만들고, 만든 파일을 저장소에 넣어 release에 포함한다.

## 다시 만들 때

앱 버전(`versionName`)을 올린 커밋이 `client/develop`에 머지되면 CI(`.github/workflows/android-baseline-profile.yml`)가 새로 만들어 PR로 올린다. 봇이 연 PR은 CI가 자동으로 돌지 않아 **닫았다가 다시 연다.** **출시 앱을 빌드하기 전에 그 PR을 머지한다.** 늦어도 앱은 정상이고 예전 프로필이 들어갈 뿐이다. 다른 빌드와 CI는 만들지 않고 저장소의 파일을 쓴다.

그 전에 필요하면 GitHub Actions에서 직접 실행하거나 아래 명령으로 만든다. 직접 실행 버튼은 워크플로 파일이 `main`에 들어간 뒤부터 보인다.

Gradle이 Android 14 에뮬레이터를 받아 띄우고 끝나면 끈다. 연결한 폰은 쓰지 않는다. 처음 한 번은 시스템 이미지를 내려받는다.

```bash
./gradlew :app:generateBaselineProfile
```

## 전후 측정

Android 10(API 29) 이상 실기기를 연결하고 잠금을 푼 뒤 잰다. 에뮬레이터 숫자는 쓰지 않는다.

```bash
./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.stonefive.chalkak.baselineprofile.BaselineProfileBenchmark
```

- 결과와 Perfetto 기록은 `baselineprofile/build/outputs/connected_android_test_additional_output/`에 남는다.
- `WithoutProfile`은 라이브러리 프로필까지 없는 상태다. 지금 출시 앱과 비교하려면 `baseline-prof.txt`를 잠시 치운 앱과 넣은 앱을 각각 `WithProfile`로 잰다.
- 발열과 서버 상태가 한쪽에 몰리지 않게, 비교할 앱을 10번씩 번갈아 여러 차례 잰다.
- 스플래시는 버전 확인과 홈 데이터를 기다린다(`MainActivity`). 서버 응답 시간이 섞이지 않게 전체 시간(`timeToInitialDisplayMs`)에서 메인 스레드가 쉰 시간(`splashIdleMs`)을 빼고 비교한다.

### 2026-12-30 결과

Galaxy S10 5G(SM-G977N, Android 12), 비로그인, 같은 Wi-Fi. 구성마다 시작을 10번씩 세 차례(총 30번), 차례마다 순서를 바꿔 쟀다. 스크롤은 B와 C만 18번.
채택 기준은 재기 전에 정했다: B보다 중앙값 5% 이상 단축, 95% 구간이 0보다 큼, 세 차례 모두 단축.

| 구성 | 앱이 쓴 시간 (중앙값) | 첫 화면까지 (중앙값) | B보다 빠른 정도 (95% 구간) |
|---|---|---|---|
| A 프로필 없음 | 775ms | 898ms | -11.7% |
| B 라이브러리 프로필만 | 694ms | 861ms | 기준 |
| C 우리 프로필 추가 | 635ms | 788ms | +8.5% (6.6 ~ 10.3) |
| C + Startup Profile | 636ms | 797ms | +8.4% (6.3 ~ 10.0) |

- C를 넣는다. Startup Profile은 C와 속도가 같고 APK만 약 0.2MB 커져 넣지 않는다.
- 전시 스크롤에서 늦은 프레임은 B 37.3%, C 27.2%였다. 회차마다 1~80%로 흔들려 참고로만 본다.

## 주의할 점

- 만들기·측정용 앱은 패키지 이름이 운영 앱과 같다. 스토어에서 설치한 앱은 서명이 달라 먼저 지워야 하고, 지우면 로그인이 풀린다.
- 운영 서버를 비로그인으로 조회한다. 측정 실행이 운영 통계에 섞이지 않도록 `nonMinifiedRelease`·`benchmarkRelease`에서 Analytics·Crashlytics 수집을 끈다.
- 프로필에는 난독화 전 이름이 필요하다. baselineprofile 플러그인은 `isMinifyEnabled`만 끄므로 `nonMinifiedRelease`에서 `optimization.enable`을 직접 끈다.
- 로그인이 필요한 기록·업로드 화면은 경로에 없다.
