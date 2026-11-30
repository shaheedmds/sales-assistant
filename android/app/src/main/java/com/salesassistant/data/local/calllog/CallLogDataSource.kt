package com.salesassistant.data.local.calllog

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import com.salesassistant.BuildConfig
import com.salesassistant.domain.model.CallStatus
import com.salesassistant.domain.model.CallType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class CallLogEntry(
    val callLogId: Long,
    val number: String?,
    val type: CallType,
    val status: CallStatus,
    val date: Long,
    val durationSec: Long,
    val cachedName: String?,
)

/**
 * Call-log access. Available ONLY in the `sideload` flavour (READ_CALL_LOG is Play-restricted) and
 * only after the user grants the permission. In every other case [isAvailable] is false and callers
 * must fall back to manual call entry / recording-derived calls.
 */
interface CallLogDataSource {
    val isFeatureCompiledIn: Boolean
    fun isAvailable(): Boolean
    suspend fun since(sinceMillis: Long, limit: Int = 500): List<CallLogEntry>
}

@Singleton
class AndroidCallLogDataSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : CallLogDataSource {
    override val isFeatureCompiledIn: Boolean = BuildConfig.CALL_LOG_FEATURE

    override fun isAvailable(): Boolean = isFeatureCompiledIn &&
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    override suspend fun since(sinceMillis: Long, limit: Int): List<CallLogEntry> = withContext(Dispatchers.IO) {
        if (!isAvailable()) return@withContext emptyList()
        val out = mutableListOf<CallLogEntry>()
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.CACHED_NAME),
            "${CallLog.Calls.DATE} > ?", arrayOf(sinceMillis.toString()),
            "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < limit) {
                val (type, status) = mapType(c.getInt(2), c.getLong(4))
                out += CallLogEntry(c.getLong(0), c.getString(1), type, status, c.getLong(3), c.getLong(4), c.getString(5))
            }
        }
        out
    }

    companion object {
        // Referenced by string so the `play` flavour compiles without the permission declared.
        const val PERMISSION = "android.permission.READ_CALL_LOG"

        fun mapType(type: Int, duration: Long): Pair<CallType, CallStatus> = when (type) {
            CallLog.Calls.INCOMING_TYPE -> CallType.INCOMING to if (duration > 0) CallStatus.ANSWERED else CallStatus.MISSED
            CallLog.Calls.OUTGOING_TYPE -> CallType.OUTGOING to if (duration > 0) CallStatus.ANSWERED else CallStatus.UNKNOWN
            CallLog.Calls.MISSED_TYPE -> CallType.MISSED to CallStatus.MISSED
            CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> CallType.REJECTED to CallStatus.REJECTED
            else -> CallType.UNKNOWN to CallStatus.UNKNOWN
        }
    }
}
