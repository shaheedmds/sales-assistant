package com.salesassistant.core.common

import android.util.Log
import com.salesassistant.BuildConfig

/**
 * Logging wrapper. Never pass transcripts, tokens, phone numbers or file contents here —
 * use [redactPhone] for anything that might contain a number.
 */
object AppLog {
    fun d(tag: String, msg: String) { if (BuildConfig.DEBUG) Log.d(tag, msg) }
    fun i(tag: String, msg: String) = Log.i(tag, msg)
    fun w(tag: String, msg: String, t: Throwable? = null) = Log.w(tag, msg + (t?.let { " (${it.javaClass.simpleName})" } ?: ""))
    fun e(tag: String, msg: String, t: Throwable? = null) = Log.e(tag, msg + (t?.let { " (${it.javaClass.simpleName})" } ?: ""))

    fun redactPhone(raw: String?): String {
        val d = PhoneNumbers.digitsOnly(raw)
        return if (d.length <= 4) "****" else "***" + d.takeLast(3)
    }
}
