package com.salesassistant.domain

import com.salesassistant.domain.recording.SamsungRecordingNameParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SamsungRecordingNameParserTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int) = LocalDateTime.of(y, mo, d, h, mi, s).atZone(ist).toInstant().toEpochMilli()

    @Test fun `samsung pattern with contact name`() {
        val p = SamsungRecordingNameParser.parse("Call recording Ramesh Kumar_240315_143012.m4a", ist)
        assertEquals("Ramesh Kumar", p.contactName)
        assertNull(p.phoneNumber)
        assertEquals(at(2024, 3, 15, 14, 30, 12), p.timestamp)
    }

    @Test fun `samsung pattern with phone number`() {
        val p = SamsungRecordingNameParser.parse("Call recording +919845012345_240315_143012.m4a", ist)
        assertNull(p.contactName)
        assertEquals("+919845012345", p.phoneNumber)
        assertEquals(at(2024, 3, 15, 14, 30, 12), p.timestamp)
    }

    @Test fun `number with spaces is still a number`() {
        val p = SamsungRecordingNameParser.parse("Call recording 098450 12345_240315_143012.m4a", ist)
        assertEquals("09845012345", p.phoneNumber)
    }

    @Test fun `older pattern without prefix`() {
        val p = SamsungRecordingNameParser.parse("Priya Raman_231201_090501.amr", ist)
        assertEquals("Priya Raman", p.contactName)
        assertEquals(at(2023, 12, 1, 9, 5, 1), p.timestamp)
    }

    @Test fun `eight digit date and underscores`() {
        val p = SamsungRecordingNameParser.parse("Call_recording_9845012345_20240315_143012.mp3", ist)
        assertEquals("9845012345", p.phoneNumber)
        assertEquals(at(2024, 3, 15, 14, 30, 12), p.timestamp)
    }

    @Test fun `duplicate suffix is ignored`() {
        val p = SamsungRecordingNameParser.parse("Call recording Asha_240315_143012_1.m4a", ist)
        assertEquals("Asha", p.contactName)
        assertEquals(at(2024, 3, 15, 14, 30, 12), p.timestamp)
    }

    @Test fun `unknown pattern yields no timestamp and never a numeric name`() {
        val p = SamsungRecordingNameParser.parse("Voice 001.m4a", ist)
        assertNull(p.timestamp)
        assertEquals("Voice 001", p.contactName)
        val q = SamsungRecordingNameParser.parse("20240315.m4a", ist)
        assertNull(q.contactName); assertNull(q.timestamp)
    }

    @Test fun `invalid date is rejected rather than guessed`() {
        val p = SamsungRecordingNameParser.parse("Call recording Ravi_241399_143012.m4a", ist)
        assertNull(p.timestamp)
    }

    // Real file names observed on a Galaxy S23 (One UI, 2026): prefix is just "Call ".
    @Test fun `s23 pattern with number`() {
        val p = SamsungRecordingNameParser.parse("Call 9518298220_261029_064847.m4a", ist)
        assertNull(p.contactName)
        assertEquals("9518298220", p.phoneNumber)
        assertEquals(at(2026, 10, 29, 6, 48, 47), p.timestamp)
    }

    @Test fun `s23 pattern with contact name`() {
        val p = SamsungRecordingNameParser.parse("Call Flipkart Support_260605_101530.m4a", ist)
        assertEquals("Flipkart Support", p.contactName)
        assertEquals(at(2026, 6, 5, 10, 15, 30), p.timestamp)
    }

    @Test fun `names that merely start with call are not stripped`() {
        assertEquals("Callum Rao", SamsungRecordingNameParser.parse("Callum Rao_260605_101530.m4a", ist).contactName)
    }

    @Test fun `s23 real names - multi-word contacts and older prefix`() {
        val a = SamsungRecordingNameParser.parse("Call Flipkart Customer Care_260605_225218.m4a", ist)
        assertEquals("Flipkart Customer Care", a.contactName); assertNull(a.phoneNumber)
        assertEquals(at(2026, 6, 5, 22, 52, 18), a.timestamp)
        val b = SamsungRecordingNameParser.parse("Call recording Darshan T N_250325_202316.m4a", ist)
        assertEquals("Darshan T N", b.contactName)
        assertEquals(at(2025, 3, 25, 20, 23, 16), b.timestamp)
    }
}
