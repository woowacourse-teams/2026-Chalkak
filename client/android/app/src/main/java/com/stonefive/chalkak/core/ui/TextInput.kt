package com.stonefive.chalkak.core.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow

/**
 * ViewModel이 갖는 입력 칸 하나. 글의 원본은 [state] 하나이고, 칸(`ChalkakTextField`)이 키보드 입력을 바로 반영한다.
 *
 * ViewModel은 사용자가 고친 글만 [collectUserEdits]로 받아 저장·검증 같은 뒤처리를 한다.
 * ViewModel이 직접 넣는 글(처음 값, 불러온 값, 비우기)은 [setText]로 넣어 사용자 입력으로 알리지 않는다.
 * 예: 불러온 인스타그램 ID를 넣을 때 "ID를 고치면 오류를 지운다" 같은 뒤처리가 돌지 않는다.
 */
class TextInput(initialText: String = "") {
    val state = TextFieldState(initialText)

    // 마지막으로 알린 글이나 ViewModel이 직접 넣은 글. 이것과 같으면 알리지 않는다.
    private var knownText = initialText

    val text: String
        get() = state.text.toString()

    fun setText(text: String) {
        knownText = text
        state.setTextAndPlaceCursorAtEnd(text)
    }

    /**
     * 사용자가 글을 고칠 때마다 [onEdit]을 부른다. 처음 값과 [setText]로 넣은 글은 부르지 않는다.
     * 바뀐 글은 Compose가 스냅숏 변경을 알린 뒤(다음 프레임) 전달된다.
     */
    suspend fun collectUserEdits(onEdit: (String) -> Unit) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text == knownText) return@collect
            knownText = text
            onEdit(text)
        }
    }
}
