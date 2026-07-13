package com.matzuka.app.listening

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenerPrerequisitesTest {
    @Test fun `normal listener requires every prerequisite`() {
        assertTrue(ListenerPrerequisites(true, true, true, true).ready)
        assertFalse(ListenerPrerequisites(false, true, true, true).ready)
        assertFalse(ListenerPrerequisites(true, false, true, true).ready)
        assertFalse(ListenerPrerequisites(true, true, false, true).ready)
        assertFalse(ListenerPrerequisites(true, true, true, false).ready)
    }
}
