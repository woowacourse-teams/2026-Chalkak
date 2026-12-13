package com.stonefive.chalkak.feature.upload

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.delete

/** 업로드 제목 칸의 입력 규칙. 제목은 한 줄이므로 붙여넣은 줄바꿈을 지운다. 예: "오늘\n하늘" → "오늘하늘" */
object PhotoUploadCaptionInputTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val text = asCharSequence()
        for (index in text.indices.reversed()) {
            if (text[index] == '\n' || text[index] == '\r') delete(index, index + 1)
        }
    }
}
