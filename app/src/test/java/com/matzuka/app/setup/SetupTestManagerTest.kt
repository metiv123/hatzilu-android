package com.matzuka.app.setup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SetupTestManagerTest {
    @Test fun `records success and timeout as five independent attempts`() = runTest {
        val manager = SetupTestManager(this)
        repeat(3) { manager.startAttempt(); assertTrue(manager.consumeDetection()) }
        repeat(2) { manager.startAttempt(); advanceTimeBy(8_001L); runCurrent() }
        assertEquals(5, manager.state.value.attempts)
        assertEquals(3, manager.state.value.successes)
        assertTrue(manager.state.value.passed)
        assertFalse(manager.state.value.waiting)
    }

    @Test fun `does not create overlapping or sixth setup attempts`() = runTest {
        val manager = SetupTestManager(this)
        assertTrue(manager.startAttempt())
        assertFalse(manager.startAttempt())
        assertTrue(manager.consumeDetection())
        repeat(4) {
            assertTrue(manager.startAttempt())
            assertTrue(manager.consumeDetection())
        }
        assertFalse(manager.startAttempt())
        assertEquals(5, manager.state.value.attempts)
    }
}
