package com.salesassistant.core.common

/**
 * Lightweight phone-number normalisation used for matching only (never for display).
 *
 * We intentionally avoid guessing country codes: two numbers are considered the same subscriber
 * when their last [MATCH_DIGITS] digits agree. That covers "+91 98450 12345", "098450 12345" and
 * "9845012345", which is what Samsung call logs / recording file names / contacts produce in India.
 */
object PhoneNumbers {
    const val MATCH_DIGITS = 10

    fun digitsOnly(raw: String?): String = raw.orEmpty().filter { it.isDigit() }

    /** Returns the matching key, or null when there are too few digits to be a real number. */
    fun normalize(raw: String?): String? {
        val digits = digitsOnly(raw)
        if (digits.length < 7) return null
        return if (digits.length > MATCH_DIGITS) digits.takeLast(MATCH_DIGITS) else digits
    }

    fun sameNumber(a: String?, b: String?): Boolean {
        val na = normalize(a) ?: return false
        val nb = normalize(b) ?: return false
        return na == nb
    }

    /** True if the string looks like a phone number rather than a contact name. */
    fun looksLikeNumber(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val allowed = trimmed.all { it.isDigit() || it in "+-() ." }
        return allowed && digitsOnly(trimmed).length >= 5
    }
}
