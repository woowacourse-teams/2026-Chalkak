package com.stonefive.chalkak.navigation

/**
 * 홈에서 뒤로가기로 앱을 끝낼지 정한다.
 *
 * 첫 입력은 안내만 하고, 안내 후 [windowMillis] 안에 한 번 더 누르면 종료한다.
 * 예: 0ms 누름 → 안내, 1500ms 누름 → 종료 / 0ms 누름 → 안내, 2500ms 누름 → 다시 안내.
 */
internal class BackPressExitGate(private val windowMillis: Long = EXIT_WINDOW_MILLIS) {
    // 마지막으로 안내한 시각. null이면 아직 안내하지 않았다.
    private var lastPromptAtMillis: Long? = null

    /** 뒤로가기를 [nowMillis]에 눌렀을 때 앱을 종료해야 하면 true, 안내해야 하면 false. */
    fun onBackPressed(nowMillis: Long): Boolean {
        val lastPrompt = lastPromptAtMillis
        if (lastPrompt != null && nowMillis - lastPrompt < windowMillis) {
            lastPromptAtMillis = null
            return true
        }
        lastPromptAtMillis = nowMillis
        return false
    }

    private companion object {
        const val EXIT_WINDOW_MILLIS = 2_000L
    }
}
