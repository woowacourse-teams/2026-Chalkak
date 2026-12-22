package com.stonefive.chalkak.core.designsystem.component.input

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme

/**
 * 텍스트 길이를 어떤 단위로 세고 제한할지 정한다.
 *
 * 서버 검증 기준과 UI 제한·카운터를 맞추기 위한 값이다. 기본값은 사용자가 눈으로 세는 글자 수(grapheme)이며,
 * 서버가 다른 단위로 검증하는 화면은 그 단위를 골라 맞춘다.
 */
enum class ChalkakTextLengthMetric {
    /** 사람이 인식하는 글자(grapheme cluster) 수. */
    CHARACTERS,

    /** Unicode code point 수. 서버가 code point로 길이를 검증할 때 사용한다. */
    CODE_POINTS,
}

/**
 * 찰칵 입력 칸. 글의 원본은 [state] 하나이며 키보드 입력이 바로 반영된다(값을 위로 올렸다 다시 받지 않는다).
 *
 * - [maxLength]가 있으면 [lengthMetric] 단위로 그 수까지만 받는다. 넘는 입력은 넘는 부분만 잘린다([ChalkakMaxLengthTransformation]).
 * - [inputTransformation]은 칸마다 다른 입력 규칙(예: 줄바꿈 지우기)이다. 글자 수 제한보다 먼저 적용한다.
 * - [singleLine]이면 한 줄, 아니면 [minLines]–[maxLines]줄 높이다.
 */
@Composable
fun ChalkakTextField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    maxLength: Int? = null,
    lengthMetric: ChalkakTextLengthMetric = ChalkakTextLengthMetric.CHARACTERS,
    showCharacterCount: Boolean = maxLength != null,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    prefix: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val text = state.text
    val characterCount = remember(text, lengthMetric) { text.toString().length(lengthMetric) }
    val resolvedTextStyle = (textStyle ?: ChalkakTheme.typography.body).copy(
        color = if (enabled) {
            ChalkakTheme.colors.textPrimary
        } else {
            ChalkakTheme.colors.textMuted
        },
    )
    val borderColor = if (isFocused) {
        ChalkakTheme.colors.actionPrimary
    } else {
        ChalkakTheme.colors.border
    }
    val resolvedInputTransformation = remember(inputTransformation, maxLength, lengthMetric) {
        val lengthLimit = maxLength?.let { ChalkakMaxLengthTransformation(it, lengthMetric) }
        when {
            inputTransformation == null -> lengthLimit
            lengthLimit == null -> inputTransformation
            else -> inputTransformation.then(lengthLimit)
        }
    }

    BasicTextField(
        state = state,
        modifier = modifier
            .background(
                color = ChalkakTheme.colors.inputBackground,
                shape = ChalkakTheme.shapes.input,
            ).border(
                width = 1.dp,
                color = borderColor,
                shape = ChalkakTheme.shapes.input,
            ).padding(16.dp),
        enabled = enabled,
        readOnly = readOnly,
        inputTransformation = resolvedInputTransformation,
        textStyle = resolvedTextStyle,
        keyboardOptions = keyboardOptions,
        lineLimits = if (singleLine) {
            TextFieldLineLimits.SingleLine
        } else {
            TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines)
        },
        interactionSource = interactionSource,
        cursorBrush = SolidColor(ChalkakTheme.colors.inputCursor),
        decorator = { innerTextField ->
            ChalkakTextFieldDecoration(
                isEmpty = text.isEmpty(),
                placeholder = placeholder,
                textStyle = resolvedTextStyle,
                singleLine = singleLine,
                prefix = prefix,
                counterText = if (showCharacterCount && maxLength != null) "$characterCount / $maxLength" else null,
                innerTextField = innerTextField,
            )
        },
    )
}

/** 입력 칸의 placeholder, 앞글자([prefix]), 글자 수 카운터 배치. */
@Composable
private fun ChalkakTextFieldDecoration(
    isEmpty: Boolean,
    placeholder: String,
    textStyle: TextStyle,
    singleLine: Boolean,
    prefix: String?,
    counterText: String?,
    innerTextField: @Composable () -> Unit,
) {
    val textArea: @Composable (Modifier) -> Unit = { areaModifier ->
        Box(modifier = areaModifier) {
            if (isEmpty && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    color = ChalkakTheme.colors.textInactive,
                    style = textStyle,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            innerTextField()
        }
    }
    val inputContent: @Composable (Modifier) -> Unit = { inputModifier ->
        if (prefix == null) {
            textArea(inputModifier)
        } else {
            // 입력값에 들어가지 않는 고정 글자(예: 인스타그램 ID 앞의 "@")를 입력 앞에 둔다.
            Row(modifier = inputModifier) {
                Text(
                    text = prefix,
                    color = ChalkakTheme.colors.textMuted,
                    style = textStyle,
                    maxLines = 1,
                )
                textArea(Modifier.weight(1f))
            }
        }
    }
    val counter: @Composable (Modifier) -> Unit = { counterModifier ->
        if (counterText != null) {
            Text(
                text = counterText,
                modifier = counterModifier,
                color = ChalkakTheme.colors.textInactive,
                style = ChalkakTheme.typography.subheadline,
            )
        }
    }

    if (singleLine) {
        // 한 줄 입력은 글자 수를 같은 줄 오른쪽에 두어 한 줄 높이를 유지한다.
        Row(verticalAlignment = Alignment.CenterVertically) {
            inputContent(Modifier.weight(1f))
            Spacer(modifier = Modifier.width(ChalkakTheme.spacing.sm))
            counter(Modifier)
        }
    } else {
        Box {
            inputContent(
                if (counterText != null) Modifier.padding(bottom = 24.dp) else Modifier,
            )
            counter(Modifier.align(Alignment.BottomEnd))
        }
    }
}

/**
 * 칸에 [maxLength]개([metric] 단위)까지만 받는 입력 규칙. 넘으면 이번에 들어온 글에서 넘는 부분만 뺀다.
 *
 * 기본 `InputTransformation.maxLength()`는 UTF-16 단위로 세어 이모지를 여러 글자로 보므로 쓰지 않는다.
 * 키보드가 조합 중인 글(한글 등)도 반영되기 전에 여기를 거치므로, 바깥에서 값을 덮어쓸 때처럼 조합이 깨지지 않는다.
 * 예: 5글자 칸의 "찰칵사진"에 "입니다"를 붙여넣으면 "찰칵사진입".
 */
internal data class ChalkakMaxLengthTransformation(
    val maxLength: Int,
    val metric: ChalkakTextLengthMetric,
) : InputTransformation {
    // 이번에 들어온 글의 위치는 버퍼가 기록한 고친 구간(changes)으로만 정확히 알 수 있다.
    // 앞뒤 글자와 비교하면 같은 글자가 이어질 때 다른 곳을 들어온 글로 잘못 본다. 근거: PR #1106 리뷰
    @OptIn(ExperimentalFoundationApi::class)
    override fun TextFieldBuffer.transformInput() {
        val text = asCharSequence().toString()
        if (text.length(metric) <= maxLength) return
        val original = originalText.toString()
        // 지우기처럼 길이를 늘리지 않는 고침은 받는다(처음부터 넘는 글이 들어 있어도 지울 수 있게).
        if (text.length(metric) <= original.length(metric)) return
        if (changes.changeCount == 0) return

        // 여러 곳을 고쳤으면 전부 덮는 구간을 들어온 글로 본다.
        val ranges = (0 until changes.changeCount).map { changes.getRange(it) }
        val start = ranges.minOf { it.min }
        val end = ranges.maxOf { it.max }
        val before = text.substring(0, start)
        val after = text.substring(end)
        replace(start, end, text.substring(start, end).longestPrefixFitting(before, after, maxLength, metric))
        // 원래 글부터 넘어 있었으면 들어온 글을 다 빼도 넘으므로 앞에서부터 자른다.
        val limited = asCharSequence().toString()
        if (limited.length(metric) > maxLength) {
            replace(0, length, limited.limited(maxLength, metric))
        }
    }
}

/**
 * 이 글을 글자 경계에서 잘라 [before]와 [after] 사이에 넣었을 때 [maxLength] 안에 드는 가장 긴 앞부분.
 * 결합 부호·국기처럼 앞뒤 글과 붙어 한 글자가 되는 경우가 있어 붙인 뒤의 길이로 잰다.
 */
private fun String.longestPrefixFitting(
    before: String,
    after: String,
    maxLength: Int,
    metric: ChalkakTextLengthMetric,
): String {
    val iterator = java.text.BreakIterator.getCharacterInstance().apply {
        setText(this@longestPrefixFitting)
    }
    val boundaries = mutableListOf(iterator.first())
    var boundary = iterator.next()
    while (boundary != java.text.BreakIterator.DONE) {
        boundaries += boundary
        boundary = iterator.next()
    }
    // 앞부분이 길수록 붙인 길이도 줄지 않으므로, 들어가는 가장 긴 경계를 이분 탐색한다.
    var fitting = 0
    var low = 1
    var high = boundaries.lastIndex
    while (low <= high) {
        val middle = (low + high) / 2
        if ((before + substring(0, boundaries[middle]) + after).length(metric) <= maxLength) {
            fitting = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return substring(0, boundaries[fitting])
}

internal fun String.length(metric: ChalkakTextLengthMetric): Int = when (metric) {
    ChalkakTextLengthMetric.CHARACTERS -> graphemeCount()
    ChalkakTextLengthMetric.CODE_POINTS -> codePointCount(0, length)
}

internal fun String.limited(
    maxLength: Int,
    metric: ChalkakTextLengthMetric,
): String = when (metric) {
    ChalkakTextLengthMetric.CHARACTERS -> takeGraphemes(maxLength)
    ChalkakTextLengthMetric.CODE_POINTS -> takeCodePoints(maxLength)
}

private fun String.takeCodePoints(count: Int): String {
    if (codePointCount(0, length) <= count) return this

    // 글자 중간에서 자르면 국기·피부색 이모지가 깨지므로, 글자 단위로 담다가 합이 넘기 전에 멈춘다.
    // JVM 단위 테스트에서도 쓸 수 있도록 java.text 구현을 쓴다. 기기에서는 ICU 기반으로 동작한다.
    val iterator = java.text.BreakIterator.getCharacterInstance().apply {
        setText(this@takeCodePoints)
    }
    var start = iterator.first()
    var end = iterator.next()
    var usedCount = 0
    while (end != java.text.BreakIterator.DONE) {
        val size = codePointCount(start, end)
        if (usedCount + size > count) break
        usedCount += size
        start = end
        end = iterator.next()
    }
    return substring(0, start)
}

// 글자(grapheme) 나누기는 JVM 단위 테스트에서도 쓸 수 있도록 java.text 구현을 쓴다. 기기에서는 ICU 기반으로 동작한다.
private fun String.graphemeCount(): Int {
    val iterator = java.text.BreakIterator.getCharacterInstance().apply {
        setText(this@graphemeCount)
    }
    var count = 0

    while (iterator.next() != java.text.BreakIterator.DONE) {
        count++
    }

    return count
}

private fun String.takeGraphemes(count: Int): String {
    if (count == 0 || isEmpty()) return ""

    val iterator = java.text.BreakIterator.getCharacterInstance().apply {
        setText(this@takeGraphemes)
    }
    var endIndex = iterator.first()

    repeat(count) {
        val nextIndex = iterator.next()
        if (nextIndex == java.text.BreakIterator.DONE) return this
        endIndex = nextIndex
    }

    return substring(0, endIndex)
}

@Preview(showBackground = true)
@Composable
private fun ChalkakTextFieldPreview() {
    ChalkakTheme {
        ChalkakTextField(
            state = rememberTextFieldState(),
            modifier = Modifier.size(
                width = 320.dp,
                height = 148.dp,
            ),
            placeholder = "한 줄은 선택이에요.",
            maxLength = 50,
        )
    }
}

@Preview(name = "한 줄 앞글자 카운터", showBackground = true)
@Composable
private fun ChalkakTextFieldSingleLinePreview() {
    ChalkakTheme {
        ChalkakTextField(
            state = rememberTextFieldState("chalkak.daily"),
            modifier = Modifier.width(320.dp),
            placeholder = "인스타그램 ID",
            singleLine = true,
            maxLength = 30,
            prefix = "@",
        )
    }
}

@Preview(name = "비활성", showBackground = true)
@Composable
private fun ChalkakTextFieldDisabledPreview() {
    ChalkakTheme {
        ChalkakTextField(
            state = rememberTextFieldState("전시 중에는 고칠 수 없어요"),
            modifier = Modifier.width(320.dp),
            enabled = false,
            minLines = 3,
            maxLength = 150,
        )
    }
}
