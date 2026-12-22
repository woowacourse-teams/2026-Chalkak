package com.stonefive.chalkak.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackPressExitGateTest {
    private val gate = BackPressExitGate(windowMillis = 2_000L)

    @Test
    fun `첫 뒤로가기는 종료하지 않고 안내한다`() {
        assertFalse(gate.onBackPressed(nowMillis = 0L))
    }

    @Test
    fun `안내 후 2초 안에 다시 누르면 종료한다`() {
        gate.onBackPressed(nowMillis = 0L)

        assertTrue(gate.onBackPressed(nowMillis = 1_999L))
    }

    @Test
    fun `안내 후 2초가 지나 누르면 다시 안내한다`() {
        gate.onBackPressed(nowMillis = 0L)

        assertFalse(gate.onBackPressed(nowMillis = 2_000L))
        assertTrue(gate.onBackPressed(nowMillis = 3_000L))
    }
}
