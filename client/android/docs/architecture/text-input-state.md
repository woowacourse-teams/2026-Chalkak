# 입력 칸의 글은 ViewModel이 TextFieldState로 갖는다

관련 경로: core/ui/TextInput.kt, core/designsystem/component/input/**, feature/**/*ViewModel.kt, feature/**/*UiState.kt

## 맥락
Compose 1.13부터 값 기반 `BasicTextField(value, onValueChange)`가 지원 중단됐다. 값 기반은 글이 키보드와
`UiState` 두 곳에 있고 `onValueChange → ViewModel → StateFlow → 리컴포지션`으로 비동기로 맞춘다.
그래서 글자 수 제한처럼 받은 값을 바꿔 돌려주면 한글 조합이 깨지거나 커서가 튈 수 있다.
`TextFieldState`로 옮기면서 이 상태를 누가 가질지 정해야 했다.

## 선택지
- A: ViewModel이 `UiState` 밖의 별도 프로퍼티로 `TextFieldState`를 갖는다 — 글의 원본이 하나이고, 제출·검증·초기값 채우기·비우기를 ViewModel이 바로 한다 / ui-state-navigation의 "입력은 Screen 람다로 전달"과 다르다
- B: 화면이 `rememberTextFieldState()`로 갖고 `snapshotFlow`로 ViewModel에 값을 올린다 — `UiState`를 String 그대로 둔다 / 글이 다시 두 곳에 생겨 값 기반과 같은 어긋남이 형태만 바뀌어 남는다
- C: `UiState` data class 안에 `TextFieldState`를 둔다 — 값이 바뀌는 객체라 `copy`·`equals`와 맞지 않는다

## 결정
A. 공식 문서 마이그레이션 가이드의 "Recommended simple approach"와 같다. 지킬 것:
- `TextFieldState`는 `UiState`에 넣지 않는다. 제출 가능 여부처럼 글에서 계산되는 값만 `UiState`로 낸다.
- ViewModel은 `core/ui/TextInput`으로 칸을 갖는다. 사용자가 고친 글은 `collectUserEdits`로 받아 저장·오류 지우기를 하고,
  ViewModel이 넣는 글(처음 값, 불러온 값, 비우기)은 `setText`로 넣어 사용자 입력 뒤처리가 돌지 않게 한다.
- 제출할 때는 `UiState`가 아니라 칸의 지금 글을 읽는다. 변경 알림은 다음 프레임에 오기 때문이다.
- 글자 수 제한·필터는 `onValueChange`가 아니라 `InputTransformation`으로 한다.
- 프로세스 종료 뒤 복원은 `SavedStateHandle`에 직접 저장한다(`rememberTextFieldState`의 자동 복원을 쓰지 않으므로).

## 근거
이슈 #1105, [State-based TextField 마이그레이션](https://developer.android.com/develop/ui/compose/text/migrate-state-based)
