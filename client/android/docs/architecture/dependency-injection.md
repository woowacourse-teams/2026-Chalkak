# 의존성 주입은 Hilt로 하고, AppContainer는 단계적으로 걷어 낸다

관련 경로: di/**, ChalkakApplication.kt, /gradle/libs.versions.toml

## 맥락
수동 DI에서는 모든 객체의 생성과 연결을 `AppContainer` 한 파일이 맡았다. API를 절반쯤 붙였을 때 80줄이던 파일이 371줄까지 커졌고,
ViewModel 22개가 각자 `viewModelFactory`에서 `application.appContainer.xxx`를 꺼내 넘기는 코드를 반복했다.
화면·서비스도 `ChalkakApplication`으로 형변환해 `appContainer`에 직접 접근해서, 구현 클래스와 생성 방식이 한 파일에 묶였다.

## 선택지
- 수동 DI 정리(Container 나누기) — 라이브러리·빌드 영향 없음 / 연결 코드는 계속 사람이 쓰고 Factory 반복은 남음
- Hilt — 연결 누락을 컴파일 때 잡고 Factory가 사라지며 Android 생명주기 범위가 기본 제공 / KSP 코드 생성으로 빌드가 느려지고 개념(컴포넌트·스코프) 학습이 필요
- Koin — 시작이 쉽고 빌드 영향이 거의 없음 / 연결 누락이 실행 중에 드러나 전체 그래프 검사 테스트를 따로 둬야 함
- Metro·kotlin-inject — 컴파일 타임 검증에 가볍고 KMP 지원 / 사례가 적고 ViewModel 연동을 직접 붙여야 함

## 결정
Hilt를 쓴다. Android 전용 앱이고 KMP 계획이 없어 Koin·Metro의 장점이 크지 않다. 연결 실수를 컴파일에서 잡는 것이 Konsist로 구조를 검사하는 방식과 맞는다.

한 번에 갈아엎지 않고 두 단계로 옮긴다.
1. 사용하는 쪽(#1088): `di/AppContainerModule`이 기존 `AppContainer`의 객체를 그대로 내어 준다. 생성 방식과 수명은 바뀌지 않는다.
2. 만드는 쪽(#1091): `@Inject constructor`, `@Binds`, `@Provides`로 옮기고 수명(`@Singleton`)을 정한 뒤 `AppContainer`를 지운다.

앞으로 지킬 것:
- 새 ViewModel은 `@HiltViewModel`로 만들고 화면에서는 `hiltViewModel()`로 받는다. `viewModelFactory`는 쓰지 않는다(`HiltKonsistTest`).
- 화면 인자가 필요한 ViewModel은 `@AssistedInject`/`@AssistedFactory`로 받는다.
- 기존 주 생성자는 테스트가 가짜를 넣는 자리라 유지한다. Hilt가 바로 줄 수 없는 인자(람다, `sessionState` 등)는 `@Inject` 보조 생성자에서 만들어 넘긴다.
- `AppContainer` 같은 수동 컨테이너를 다시 두지 않는다(`HiltKonsistTest`). 객체는 `@Inject constructor`·`@Binds`, Context·BuildConfig·외부 SDK·기본 인자가 필요하면 `di`의 `@Provides`로 만든다.
- 앱 전체에 하나여야 하는 객체(세션 저장소, 네트워크, 캐시·Mutex를 가진 저장소)는 `@Singleton`으로 둔다. 인터페이스 둘이 한 구현을 나눠 쓰면 구현 쪽에 `@Singleton`을 둔다(`AppGraphLifetimeTest`).
- KSP는 2.3.x 이상을 쓴다. 2.2.10-2.0.x는 AGP 9 내장 Kotlin에서 `kotlin.sourceSets` 오류로 빌드가 실패한다(google/ksp#2615). `android.disallowKotlinSourceSets=false` 우회는 쓰지 않는다.

## 근거
이슈 #1088, #1091. 빌드 시간(같은 조건, 캐시 데운 뒤)
- 1단계(#1088): 클린 37초 → 43초, 증분 3초 → 6초
- 2단계(#1091): 클린 43초 → 46.5초, 증분 8.8초 → 7.1초

단위 테스트의 KSP(`kspTest`)는 증분 처리를 끈다(`app/build.gradle.kts` 주석, #1091).
