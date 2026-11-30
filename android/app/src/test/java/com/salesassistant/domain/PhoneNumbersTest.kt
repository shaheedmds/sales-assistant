package com.salesassistant.domain

import com.salesassistant.core.common.PhoneNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumbersTest {
    @Test fun `indian formats normalise to the same key`() {
        listOf("+91 98450 12345", "09845012345", "9845012345", "+91-984-501-2345").forEach { assertEquals("9845012345", PhoneNumbers.normalize(it)) }
    }
    @Test fun `short codes are not numbers`() { assertNull(PhoneNumbers.normalize("121")) }
    @Test fun `same number comparison`() { assertTrue(PhoneNumbers.sameNumber("+919845012345", "098450 12345")); assertFalse(PhoneNumbers.sameNumber("9845012345", "9845012346")) }
    @Test fun `looks like number`() { assertTrue(PhoneNumbers.looksLikeNumber("+91 98450 12345")); assertFalse(PhoneNumbers.looksLikeNumber("Ravi 2")) }
}
