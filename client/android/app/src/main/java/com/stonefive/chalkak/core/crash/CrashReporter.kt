package com.stonefive.chalkak.core.crash

/** 크래시 리포트에 누가, 어떤 상태에서 겪었는지 붙인다. */
interface CrashReporter {
    /** 내부 회원 ID만 넣는다. 이메일·닉네임 같은 개인정보는 넣지 않는다. null이면 비운다. */
    fun setUserId(userId: String?)

    fun setSessionState(state: CrashSessionState)
}

enum class CrashSessionState(val value: String) {
    Authenticated("authenticated"),
    ReauthenticationRequired("reauthentication_required"),
    Guest("guest"),
    SignedOut("signed_out"),
}
