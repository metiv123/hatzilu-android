package com.matzuka.app.listening

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class RetryPolicyTest {
    @Test fun `uses bounded required backoff`() {
        assertArrayEquals(longArrayOf(1_000, 2_000, 5_000, 10_000, 30_000, 30_000),
            (1..6).map(RetryPolicy::delayForAttempt).toLongArray())
    }
}
