package com.stonefive.chalkak.core.designsystem.component.input

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshots.Snapshot

/**
 * 사용자가 칸의 글 전체를 [text]로 바꿔 입력한 것처럼 [TextFieldState]를 고친다.
 *
 * - [transformation]은 그 칸의 입력 규칙이다. 화면의 칸이 입력 때 거치는 것과 같은 함수를 부른다.
 * - 단위 테스트에는 Compose 프레임이 없어서 바뀐 값을 snapshotFlow에 알리려면 적용 알림을 직접 보내야 한다.
 */
internal fun TextFieldState.input(
    text: String,
    transformation: InputTransformation? = null,
) {
    edit {
        replace(0, length, text)
        transformation?.let { with(it) { transformInput() } }
    }
    Snapshot.sendApplyNotifications()
}
