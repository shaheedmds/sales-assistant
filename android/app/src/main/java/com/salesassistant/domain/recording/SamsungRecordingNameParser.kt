package com.salesassistant.domain.recording

import com.salesassistant.core.common.PhoneNumbers
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Parses call-recording file names into (contact name | phone number, call start time).
 *
 * Observed patterns (Samsung One UI; verify on target firmware — see TECHNICAL_RISKS.md):
 *  - "Call recording Ramesh Kumar_240315_143012.m4a"
 *  - "Call recording +919845012345_240315_143012.m4a"
 *  - "Ramesh Kumar_240315_143012.m4a"              (older builds / some regions)
 *  - "Ramesh Kumar 240315_143012.amr"
 *  - "Call_recording_9845012345_20240315_143012.m4a" (generic recorder apps)
 *
 * The timestamp is device-local wall time of the call start. Anything we cannot parse returns
 * nulls; the importer then falls back to file metadata and manual matching.
 */
object SamsungRecordingNameParser {

    data class Parsed(
        val contactName: String?,
        val phoneNumber: String?,
        /** Epoch millis of the call start, interpreted in [zone]. */
        val timestamp: Long?,
    )

    private val prefixes = listOf("call recording", "call_recording", "callrecording", "recording", "call")

    // name/number, separator, date (6 or 8 digits), separator, time (6 digits)
    private val pattern = Regex("""^(.*?)[ _-]+(\d{8}|\d{6})[ _-](\d{6})(?:[ _-]\d+)?$""")

    private val date6 = DateTimeFormatter.ofPattern("yyMMddHHmmss")
    private val date8 = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    fun parse(fileName: String, zone: ZoneId): Parsed {
        val base = fileName.substringBeforeLast('.').trim()
        val match = pattern.find(base)
            ?: return classify(stripPrefix(base).trim(), timestamp = null)

        val (rawWho, date, time) = match.destructured
        val who = stripPrefix(rawWho).trim().trim('_', '-').trim()
        val timestamp = parseTimestamp(date, time, zone)

        return classify(who, timestamp)
    }

    private fun classify(who: String, timestamp: Long?): Parsed = when {
        who.isEmpty() -> Parsed(null, null, timestamp)
        PhoneNumbers.looksLikeNumber(who) -> Parsed(null, who.filter { it.isDigit() || it == '+' }, timestamp)
        // A "name" must contain a letter; "001" or "2024" are not contact names.
        who.any { it.isLetter() } -> Parsed(who.replace('_', ' ').replace(Regex("\\s+"), " "), null, timestamp)
        else -> Parsed(null, null, timestamp)
    }

    private fun stripPrefix(s: String): String {
        val lower = s.lowercase()
        for (p in prefixes) {
            if (lower.startsWith(p)) {
                val rest = s.substring(p.length)
                if (rest.isEmpty() || rest.first() in " _-") return rest.trimStart(' ', '_', '-')
            }
        }
        return s
    }

    private fun parseTimestamp(date: String, time: String, zone: ZoneId): Long? = try {
        val ldt = if (date.length == 6) LocalDateTime.parse(date + time, date6) else LocalDateTime.parse(date + time, date8)
        // Reject obviously wrong years (e.g. a 6-digit number that wasn't a date).
        if (ldt.year < 2010 || ldt.year > 2100) null else ldt.atZone(zone).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}
