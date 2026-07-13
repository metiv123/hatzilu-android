package com.matzuka.app.listening

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionRecoveryPolicyTest {
    @Test fun `watchdog only restarts a fully configured active protection route`() {
        assertTrue(RecoveryPrerequisites(true, true, true, true).eligible)
        assertFalse(RecoveryPrerequisites(false, true, true, true).eligible)
        assertFalse(RecoveryPrerequisites(true, false, true, true).eligible)
        assertFalse(RecoveryPrerequisites(true, true, false, true).eligible)
        assertFalse(RecoveryPrerequisites(true, true, true, false).eligible)
    }

    @Test fun `task removal recovery is sooner than periodic health check`() {
        assertTrue(ProtectionRecoveryScheduler.TASK_REMOVED_DELAY_MS > 0L)
        assertTrue(
            ProtectionRecoveryScheduler.TASK_REMOVED_DELAY_MS <
                ProtectionRecoveryScheduler.PERIODIC_CHECK_MS,
        )
    }

    @Test fun `watchdog preserves startup and fresh audio but restarts stale work`() {
        val now = 1_000_000L
        assertFalse(ListenerWatchdogPolicy.shouldRestart(true, now - 1_000L, 0L, now))
        assertFalse(ListenerWatchdogPolicy.shouldRestart(true, now - 120_000L, now - 5_000L, now))
        assertTrue(ListenerWatchdogPolicy.shouldRestart(true, now - 120_000L, now - 61_000L, now))
        assertTrue(ListenerWatchdogPolicy.shouldRestart(false, 0L, now, now))
    }

    @Test fun `boot probe can report health but never request the microphone listener`() {
        assertFalse(
            ProtectionRecoveryScheduler.mayRequestMicrophoneListener(
                ProtectionRecoveryScheduler.BOOT_PROBE_REASON,
            ),
        )
        assertTrue(ProtectionRecoveryScheduler.mayRequestMicrophoneListener("task_removed"))
        assertTrue(ProtectionRecoveryScheduler.mayRequestMicrophoneListener("periodic"))
    }
}
