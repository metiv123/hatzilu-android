package com.matzuka.app.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionGateTest {
    @Test fun `requires two adjacent positives`() {
        val gate = DetectionGate()
        assertFalse(gate.accept(DetectionResult(true, .99f), 1_000L))
        assertTrue(gate.accept(DetectionResult(true, .99f), 1_500L))
    }

    @Test fun `negative resets consecutive count`() {
        val gate = DetectionGate()
        assertFalse(gate.accept(DetectionResult(true), 1_000L))
        assertFalse(gate.accept(DetectionResult(false), 1_100L))
        assertFalse(gate.accept(DetectionResult(true), 1_200L))
    }

    @Test fun `handling prevents duplicate incident`() {
        val gate = DetectionGate()
        gate.accept(DetectionResult(true), 1_000L)
        assertTrue(gate.accept(DetectionResult(true), 1_100L))
        assertFalse(gate.accept(DetectionResult(true), 20_000L))
        gate.releaseHandling()
        assertFalse(gate.accept(DetectionResult(true), 20_100L))
        assertTrue(gate.accept(DetectionResult(true), 20_200L))
    }
}
