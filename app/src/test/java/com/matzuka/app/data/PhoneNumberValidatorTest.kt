package com.matzuka.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberValidatorTest {
    @Test fun `normalizes common formatting`() {
        assertEquals("+972501234567", PhoneNumberValidator.normalize("+972-50 123 4567"))
    }
    @Test fun `accepts contact and blocks emergency numbers`() {
        assertTrue(PhoneNumberValidator.isValid("050-123-4567"))
        assertFalse(PhoneNumberValidator.isValid("101"))
        assertFalse(PhoneNumberValidator.isValid("123"))
    }
}
