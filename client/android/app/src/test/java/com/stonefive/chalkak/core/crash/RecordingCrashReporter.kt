package com.stonefive.chalkak.core.crash

class RecordingCrashReporter : CrashReporter {
    val nonFatals = mutableListOf<Pair<Throwable, CrashFlow>>()

    override fun setUserId(userId: String?) = Unit

    override fun setSessionState(state: CrashSessionState) = Unit

    override fun recordNonFatal(
        error: Throwable,
        flow: CrashFlow,
    ) {
        nonFatals += error to flow
    }
}
