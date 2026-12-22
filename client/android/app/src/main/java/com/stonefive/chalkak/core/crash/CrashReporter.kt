package com.stonefive.chalkak.core.crash

/** 크래시 리포트에 누가, 어떤 상태에서 겪었는지 붙인다. */
interface CrashReporter {
    /** 내부 회원 ID만 넣는다. 이메일·닉네임 같은 개인정보는 넣지 않는다. null이면 비운다. */
    fun setUserId(userId: String?)

    fun setSessionState(state: CrashSessionState)

    /** 앱은 죽지 않았지만 예상하지 못한 실패를 [flow]와 함께 보낸다. 취소·네트워크 없음 같은 예상된 실패는 보내지 않는다. */
    fun recordNonFatal(
        error: Throwable,
        flow: CrashFlow,
    )
}

enum class CrashFlow(val value: String) {
    Login("login"),
    GuestEntry("guest_entry"),
    PhotoUpload("photo_upload"),
    PushRegistration("push_registration"),
}

enum class CrashSessionState(val value: String) {
    Authenticated("authenticated"),
    ReauthenticationRequired("reauthentication_required"),
    Guest("guest"),
    SignedOut("signed_out"),
}
