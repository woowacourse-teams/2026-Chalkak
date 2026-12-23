package com.stonefive.chalkak.feature.instagramconsent.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.stonefive.chalkak.core.designsystem.component.input.ChalkakTextField
import com.stonefive.chalkak.core.designsystem.component.toggle.ChalkakSwitch
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import com.stonefive.chalkak.feature.instagramconsent.INSTAGRAM_ID_MAX_LENGTH
import com.stonefive.chalkak.feature.instagramconsent.InstagramConsentInputState

/**
 * 전시하기 화면과 게시물 수정 시트의 이야기 칸 아래에 두는 "공식 인스타그램 소개 허용" 묶음(이슈 #939).
 *
 * - 위: 제목 "이 사진이 선정될 경우, 찰캌 인스타그램에 소개해도 될까요?", 오른쪽 스위치. 행 전체를 눌러도 켜고 끈다.
 *   제목은 스위치 왼쪽 남은 폭 안에서 줄바꿈되어 스위치와 겹치지 않는다.
 * - 스위치가 켜지면: 앞에 `@`가 붙은 ID 칸과, 그 아래 안내 "작성하신 계정을 게시물에 태그해 드릴게요. (선택)".
 *   서버가 ID를 거절했으면([InstagramConsentInputState.instagramIdError]) 안내 자리에 오류 색으로 오류 문구를 보여 준다.
 * - 스위치가 꺼지면 ID 칸과 안내를 감춘다. 쓰던 ID는 상태에 남는다.
 *   켜고 끌 때 ID 칸과 안내는 위에서부터 펼쳐지고 접히며 서서히 나타나고 사라진다. 묶음 높이가 매 프레임 바뀌므로
 *   아래 내용과 이 묶음을 담은 바텀시트의 높이도 함께 따라 움직인다(한 번에 툭 튀어나오지 않게).
 *   움직임은 기본 스프링 대신 정해진 시간([INSTAGRAM_CONSENT_REVEAL_MILLIS])의 감속 곡선이다. 스프링은 처음 몇 프레임에 크게 움직여,
 *   시트 높이가 같이 바뀌면 프레임이 하나만 밀려도 시트가 뚝 끊겨 보였다(#939 리뷰).
 *
 * 스위치·오류는 [state]로 받기만 하고, 스위치 변경은 [onAgreedChange]로 올린다. ID 칸의 글은 [instagramIdState]이며 칸이 직접 고친다.
 * ID 칸 포커스는 [onInstagramIdFocusChange]로 알려, 맨 아래 칸일 때 부모가 스크롤을 따라 내릴 수 있게 한다.
 */
@Composable
fun InstagramConsentSection(
    state: InstagramConsentInputState,
    instagramIdState: TextFieldState,
    onAgreedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onInstagramIdFocusChange: (Boolean) -> Unit = {},
) {
    val sizeSpec = tween<IntSize>(INSTAGRAM_CONSENT_REVEAL_MILLIS, easing = FastOutSlowInEasing)
    val fadeSpec = tween<Float>(INSTAGRAM_CONSENT_REVEAL_MILLIS)
    Column(modifier = modifier) {
        InstagramConsentToggleRow(
            checked = state.agreed,
            enabled = enabled,
            onCheckedChange = onAgreedChange,
            modifier = Modifier.fillMaxWidth(),
        )
        AnimatedVisibility(
            visible = state.agreed,
            enter = expandVertically(sizeSpec, expandFrom = Alignment.Top) + fadeIn(fadeSpec),
            exit = shrinkVertically(sizeSpec, shrinkTowards = Alignment.Top) + fadeOut(fadeSpec),
        ) {
            InstagramConsentIdInput(
                state = state,
                instagramIdState = instagramIdState,
                enabled = enabled,
                onInstagramIdFocusChange = onInstagramIdFocusChange,
            )
        }
    }
}

/** 스위치가 켜졌을 때 펼쳐지는 '@ ID' 칸과 그 아래 안내(또는 서버 오류) 문구. */
@Composable
private fun InstagramConsentIdInput(
    state: InstagramConsentInputState,
    instagramIdState: TextFieldState,
    enabled: Boolean,
    onInstagramIdFocusChange: (Boolean) -> Unit,
) {
    Column {
        Spacer(modifier = Modifier.height(ChalkakTheme.spacing.sm))
        ChalkakTextField(
            state = instagramIdState,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onInstagramIdFocusChange(it.isFocused) }
                .testTag(INSTAGRAM_CONSENT_ID_TAG),
            placeholder = "인스타그램 ID",
            enabled = enabled,
            textStyle = ChalkakTheme.typography.subheadline,
            singleLine = true,
            maxLength = INSTAGRAM_ID_MAX_LENGTH,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            prefix = "@",
        )
        Spacer(modifier = Modifier.height(ChalkakTheme.spacing.xs))
        val error = state.instagramIdError
        Text(
            text = error ?: "작성하신 계정을 게시물에 태그해 드릴게요. (선택)",
            modifier = Modifier.testTag(INSTAGRAM_CONSENT_HELPER_TAG),
            color = if (error != null) ChalkakTheme.colors.error else ChalkakTheme.colors.textMuted,
            style = ChalkakTheme.typography.footnote,
        )
    }
}

@Composable
private fun InstagramConsentToggleRow(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            ).testTag(INSTAGRAM_CONSENT_SWITCH_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // weight(1f)로 스위치 왼쪽 남은 폭만 쓰게 해, 긴 제목이 스위치 아래로 밀리지 않고 줄바꿈된다.
        Text(
            text = "이 사진이 선정될 경우, 찰캌 인스타그램에 소개해도 될까요?",
            modifier = Modifier.weight(1f),
            color = ChalkakTheme.colors.textPrimary,
            style = ChalkakTheme.typography.caption,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.width(ChalkakTheme.spacing.md))
        ChalkakSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Preview(showBackground = true, widthDp = 402)
@Composable
private fun InstagramConsentSectionOffPreview() {
    ChalkakTheme {
        InstagramConsentSection(
            state = InstagramConsentInputState(),
            instagramIdState = rememberTextFieldState(),
            onAgreedChange = {},
            modifier = Modifier
                .background(ChalkakTheme.colors.background)
                .padding(ChalkakTheme.spacing.xl),
        )
    }
}

@Preview(showBackground = true, widthDp = 402)
@Composable
private fun InstagramConsentSectionOnPreview() {
    ChalkakTheme {
        InstagramConsentSection(
            state = InstagramConsentInputState(agreed = true),
            instagramIdState = rememberTextFieldState("chalkak.daily"),
            onAgreedChange = {},
            modifier = Modifier
                .background(ChalkakTheme.colors.background)
                .padding(ChalkakTheme.spacing.xl),
        )
    }
}

@Preview(showBackground = true, widthDp = 402)
@Composable
private fun InstagramConsentSectionErrorPreview() {
    ChalkakTheme {
        InstagramConsentSection(
            state = InstagramConsentInputState(
                agreed = true,
                instagramIdError = "영문, 숫자, 마침표(.), 밑줄(_)만 쓸 수 있어요",
            ),
            instagramIdState = rememberTextFieldState("chalkak-daily"),
            onAgreedChange = {},
            modifier = Modifier
                .background(ChalkakTheme.colors.background)
                .padding(ChalkakTheme.spacing.xl),
        )
    }
}

// 스위치를 켜고 끌 때 ID 칸·안내가 펼쳐지고 접히는 시간. iOS 작성·수정 화면과 같은 0.3초.
private const val INSTAGRAM_CONSENT_REVEAL_MILLIS = 300

const val INSTAGRAM_CONSENT_SWITCH_TAG = "instagram_consent_switch"
const val INSTAGRAM_CONSENT_ID_TAG = "instagram_consent_id"
const val INSTAGRAM_CONSENT_HELPER_TAG = "instagram_consent_helper"
