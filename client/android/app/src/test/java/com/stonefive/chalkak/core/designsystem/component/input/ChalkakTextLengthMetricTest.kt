package com.stonefive.chalkak.core.designsystem.component.input

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.insert
import org.junit.Assert.assertEquals
import org.junit.Test

class ChalkakTextLengthMetricTest {
    @Test
    fun `최대 글자 수 안의 입력은 그대로 반영된다`() {
        // Given 최대 5글자 제한 칸에 "찰칵"
        // When  "사진"을 입력한다
        // Then  칸의 텍스트가 "찰칵사진"
        val state = TextFieldState("찰칵")

        state.appendAsUser("사진", ChalkakMaxLengthTransformation(5, ChalkakTextLengthMetric.CHARACTERS))

        assertEquals("찰칵사진", state.text.toString())
    }

    @Test
    fun `최대 글자 수를 넘는 입력은 넘는 부분만 잘린다`() {
        // Given 최대 5글자 제한 칸에 "찰칵사진"
        // When  "입니다"를 붙여넣는다
        // Then  칸의 텍스트가 "찰칵사진입"
        val state = TextFieldState("찰칵사진")

        state.appendAsUser("입니다", ChalkakMaxLengthTransformation(5, ChalkakTextLengthMetric.CHARACTERS))

        assertEquals("찰칵사진입", state.text.toString())
    }

    @Test
    fun `글자 단위로 셀 때 이모지를 중간에서 자르지 않는다`() {
        // Given 최대 3글자 제한 칸에 "ab"
        // When  "🇰🇷c"를 붙여넣는다
        // Then  칸의 텍스트가 "ab🇰🇷"
        val state = TextFieldState("ab")

        state.appendAsUser("🇰🇷c", ChalkakMaxLengthTransformation(3, ChalkakTextLengthMetric.CHARACTERS))

        assertEquals("ab🇰🇷", state.text.toString())
    }

    @Test
    fun `code point 단위로 셀 때 넘는 글자는 통째로 뺀다`() {
        // Given 최대 3 code point 제한 칸에 "ab"
        // When  "🇰🇷"(2 code point)를 입력한다
        // Then  칸의 텍스트가 "ab"
        val state = TextFieldState("ab")

        state.appendAsUser("🇰🇷", ChalkakMaxLengthTransformation(3, ChalkakTextLengthMetric.CODE_POINTS))

        assertEquals("ab", state.text.toString())
    }

    @Test
    fun `넘는 부분은 앞뒤 글과 같은 글자가 이어져도 실제로 넣은 글에서 뺀다`() {
        // Given 최대 5 code point 제한 칸에 "abcd"
        // When  맨 앞에 "aX"를 붙여넣는다
        // Then  넣은 글의 앞 "a"만 남아 칸의 텍스트가 "aabcd"
        val state = TextFieldState("abcd")

        state.insertAsUser(0, "aX", ChalkakMaxLengthTransformation(5, ChalkakTextLengthMetric.CODE_POINTS))

        assertEquals("aabcd", state.text.toString())
    }

    @Test
    fun `글자 단위로 셀 때 앞 글자에 붙는 결합 부호는 앞 글자와 한 글자로 센다`() {
        // Given 최대 10글자 제한 칸에 "a" 9개
        // When  결합 부호 + "bc"를 붙여넣는다
        // Then  결합 부호는 앞 "a"와 한 글자가 되어 "b"까지 남는다
        val state = TextFieldState("a".repeat(9))

        state.appendAsUser("\u0301bc", ChalkakMaxLengthTransformation(10, ChalkakTextLengthMetric.CHARACTERS))

        assertEquals("a".repeat(9) + "\u0301b", state.text.toString())
    }

    @Test
    fun `code point 기준은 이모지를 서버처럼 여러 글자로 센다`() {
        // 국기 이모지는 한 글자로 보이지만 code point 두 개다.
        assertEquals(3, "가🇰🇷".length(ChalkakTextLengthMetric.CODE_POINTS))
    }

    @Test
    fun `code point 기준 제한은 최대 개수를 넘는 부분만 자른다`() {
        val text = "가".repeat(298) + "🇰🇷" + "끝"

        val limited = text.limited(300, ChalkakTextLengthMetric.CODE_POINTS)

        assertEquals("가".repeat(298) + "🇰🇷", limited)
        assertEquals("짧은 설명", "짧은 설명".limited(300, ChalkakTextLengthMetric.CODE_POINTS))
    }

    @Test
    fun `code point 기준 제한은 글자 중간을 자르지 않는다`() {
        val flag = "가".repeat(299) + "🇰🇷"
        val family = "가".repeat(296) + "👨‍👩‍👧"

        assertEquals("가".repeat(299), flag.limited(300, ChalkakTextLengthMetric.CODE_POINTS))
        assertEquals("가".repeat(296), family.limited(300, ChalkakTextLengthMetric.CODE_POINTS))
    }
}

/** 커서(글 끝)에 [text]를 입력한다. 칸이 입력 때 부르는 것과 같은 [transformation]을 거친다. */
private fun TextFieldState.appendAsUser(
    text: String,
    transformation: InputTransformation,
) {
    edit {
        append(text)
        with(transformation) { transformInput() }
    }
}

/** [index] 위치에 [text]를 입력한다. 칸이 입력 때 부르는 것과 같은 [transformation]을 거친다. */
private fun TextFieldState.insertAsUser(
    index: Int,
    text: String,
    transformation: InputTransformation,
) {
    edit {
        insert(index, text)
        with(transformation) { transformInput() }
    }
}
