# Baseline Profile

관련 경로: baselineprofile/**, app/build.gradle.kts, app/src/main/generated/baselineProfiles/**

설치·업데이트 직후의 첫 실행과 첫 스크롤이 느려지지 않도록, 자주 쓰는 코드를 미리 컴파일하게 알려 주는 목록이다.
`:baselineprofile` 모듈이 비로그인으로 홈 → 전시 스크롤 → 설정을 지나며 만들고, 만든 파일을 저장소에 넣어 release에 포함한다.

## 다시 만들 때

앱 시작, 홈, 전시 화면의 구조나 Compose 버전이 크게 바뀌면 다시 만든다. 평소 빌드와 CI는 만들지 않고 저장소의 파일을 쓴다.

Gradle이 Android 14 에뮬레이터를 받아 띄우고 끝나면 끈다. 연결한 폰은 쓰지 않는다. 처음 한 번은 시스템 이미지를 내려받는다.

```bash
./gradlew :app:generateBaselineProfile
```

## 전후 측정

Android 10(API 29) 이상 실기기를 연결하고 잠금을 푼 뒤 잰다. 에뮬레이터 숫자는 쓰지 않는다.

```bash
baselineprofile/compare/compare.sh build   # 비교할 앱 만들기(폰 필요 없음)
baselineprofile/compare/compare.sh run     # 재기. 끊기면 다시 실행해 이어서 잰다(앱을 다시 만들었으면 새로 잰다)
```

| 구성 | 내용 |
|---|---|
| A | 프로필 없음(참고용) |
| B | 라이브러리에 든 프로필만. 우리 프로필을 넣기 전의 출시 앱과 같다(기준) |
| C | B + 우리가 만든 프로필(홈·전시·설정) |

- 구성마다 시작을 10번씩 세 차례, 차례마다 순서를 바꿔 잰다. 스크롤은 B와 C만 6번씩 세 차례 잰다.
- 스플래시는 버전 확인과 홈 데이터를 기다린다(`MainActivity`). 서버 응답 시간이 섞이지 않게 `StartupTrace.kt`가 남긴 대기 구간에서 메인 스레드가 쉰 시간만 전체 시간에서 빼고 비교한다(`SplashIdleMetric`). 대기 중에도 화면을 만드는 일이 섞여 있어 구간 전체를 빼지 않는다.
- 채택 기준: B보다 중앙값이 5% 이상 빨라지고, 95% 구간이 0보다 크고, 세 차례 모두 빨라야 한다.
- 결과와 Perfetto 기록은 `baselineprofile/build/compare/results/`에 남는다.

### 2026-12-30 결과

Galaxy S10 5G(SM-G977N, Android 12), 비로그인, 같은 Wi-Fi. 구성마다 시작 30번, 스크롤 18번.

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
