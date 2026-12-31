package com.stonefive.chalkak.feature.instagramconsent

import androidx.compose.runtime.Immutable
import com.stonefive.chalkak.domain.model.InstagramConsent

/**
 * 전시하기 화면과 게시물 수정 시트가 함께 쓰는 "공식 인스타그램 소개 허용" 입력 상태(이슈 #939).
 *
 * - [agreed]: 스위치가 켜져 있는지.
 * - [instagramIdError]: ID 형식이 틀렸을 때 ID 칸 아래에 보여 줄 문구. 없으면 null.
 *
 * ID 칸의 글은 여기 두지 않고 화면의 ViewModel이 `TextFieldState`로 갖는다. 스위치를 꺼도 지우지 않아, 다시 켜면 쓰던 ID가 남아 있다.
 * 서버로 보낼 값은 [toConsent]로 만든다. 스위치가 꺼져 있거나 ID가 공백뿐이면 ID는 null로 보낸다.
 */
@Immutable
data class InstagramConsentInputState(
    val agreed: Boolean = false,
    val instagramIdError: String? = null,
) {
    /** 스위치를 켜거나 끈다. 이전 ID 오류는 지운다. */
    fun withAgreed(agreed: Boolean): InstagramConsentInputState = copy(agreed = agreed, instagramIdError = null)

    /** 사용자가 ID 칸을 고쳤을 때. 이전 ID 오류는 지운다. */
    fun withInstagramIdEdited(): InstagramConsentInputState = copy(instagramIdError = null)

    /** ID 형식이 틀렸을 때(전시하기는 앱이, 수정은 서버가 확인한다). 스위치와 입력한 ID는 그대로 둔다. */
    fun withInvalidInstagramId(): InstagramConsentInputState = copy(instagramIdError = INVALID_INSTAGRAM_ID_MESSAGE)

    /**
     * 요청에 실을 값. [instagramId]는 ID 칸의 글이며 입력한 그대로 보낸다(앞의 `@` 제거·소문자 변환은 서버가 한다).
     * 예: 켜짐 + "chalkak.daily" → (true, "chalkak.daily"), 켜짐 + "  " → (true, null), 꺼짐 + "chalkak.daily" → (false, null)
     */
    fun toConsent(instagramId: String): InstagramConsent = InstagramConsent(
        agreed = agreed,
        instagramId = instagramId.takeIf { agreed && it.isNotBlank() },
    )
}

/** 저장된·상세에서 받은 동의를 스위치 입력으로 바꾼다. ID는 ID 칸에 따로 넣는다. */
fun InstagramConsent.toInputState(): InstagramConsentInputState = InstagramConsentInputState(agreed = agreed)

/**
 * 서버가 받아 주는 ID인지. 올리기는 화면을 떠난 뒤 하므로 전시하기를 누를 때 미리 본다.
 * 서버처럼 앞뒤 공백과 맨 앞 `@` 하나를 뺀 뒤 검사하고, 비면 ID 없음이라 괜찮다.
 */
fun isValidInstagramId(text: String): Boolean {
    val id = text.trim().removePrefix("@")
    return id.isEmpty() || INSTAGRAM_ID_PATTERN.matches(id)
}

/** 인스타그램 ID 최대 글자 수. 인스타그램 사용자 이름 한도와 같다. ID 칸이 이 글자 수까지만 받는다. */
const val INSTAGRAM_ID_MAX_LENGTH = 30

const val INVALID_INSTAGRAM_ID_MESSAGE = "영문, 숫자, 마침표(.), 밑줄(_)만 쓸 수 있어요"

private val INSTAGRAM_ID_PATTERN = Regex("[A-Za-z0-9._]{1,$INSTAGRAM_ID_MAX_LENGTH}")
