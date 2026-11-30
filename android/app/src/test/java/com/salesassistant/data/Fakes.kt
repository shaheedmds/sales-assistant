package com.salesassistant.data

import android.net.Uri
import com.salesassistant.core.security.AuthTokens
import com.salesassistant.core.security.TokenStore
import com.salesassistant.data.local.calendar.CalendarDataSource
import com.salesassistant.data.local.calendar.DeviceCalendar
import com.salesassistant.data.local.contacts.ContactInfo
import com.salesassistant.data.local.contacts.ContactsDataSource
import com.salesassistant.data.local.recordings.AudioMetadata
import com.salesassistant.data.local.recordings.AudioMetadataReader
import com.salesassistant.data.local.recordings.DocumentAccess
import com.salesassistant.data.local.recordings.DocumentInfo
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.reminders.AlarmScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest

/** In-memory "files" keyed by URI string. */
class FakeDocumentAccess : DocumentAccess {
    data class FakeFile(val name: String, val bytes: ByteArray, val mime: String? = null, val modified: Long? = null)
    val files = mutableMapOf<String, FakeFile>()
    val trees = mutableMapOf<String, MutableList<String>>()
    val persisted = mutableSetOf<String>()
    val copies = mutableMapOf<String, String>() // copy -> source
    var persistAllowed = true

    fun add(uri: String, f: FakeFile, tree: String? = null) { files[uri] = f; tree?.let { trees.getOrPut(it) { mutableListOf() } += uri } }

    override fun takePersistable(uri: Uri): Boolean { if (persistAllowed) persisted += uri.toString(); return persistAllowed }
    override fun releasePersistable(uri: Uri) { persisted -= uri.toString() }
    override fun hasPersistedRead(uri: Uri) = uri.toString() in persisted
    override suspend fun listAudioInTree(treeUri: Uri, recursive: Boolean) = trees[treeUri.toString()].orEmpty().map { u ->
        val f = files.getValue(u); DocumentInfo(Uri.parse(u), f.name, f.mime, f.bytes.size.toLong(), f.modified)
    }
    override suspend fun query(uri: Uri) = files[uri.toString()]?.let { DocumentInfo(uri, it.name, it.mime, it.bytes.size.toLong(), it.modified) }
    override fun open(uri: Uri): InputStream? = files[uri.toString()]?.let { ByteArrayInputStream(it.bytes) }
    override suspend fun sha256(uri: Uri) = files[uri.toString()]?.bytes?.let { b -> MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) } }
    override suspend fun copyToPrivate(uri: Uri, targetName: String): Uri? {
        val f = files[uri.toString()] ?: return null
        val target = "file:///data/app/recordings/$targetName"
        files[target] = f.copy(); copies[target] = uri.toString(); return Uri.parse(target)
    }
    override fun deletePrivateCopy(uri: Uri): Boolean = copies.remove(uri.toString()) != null && files.remove(uri.toString()) != null
    override fun exists(uri: Uri) = uri.toString() in files
}

/** Duration by URI; a missing entry means "can't decode". */
class FakeAudioMetadata : AudioMetadataReader {
    val durations = mutableMapOf<String, Long>()
    var defaultDuration: Long? = 60_000
    override suspend fun read(uri: Uri): AudioMetadata? {
        val d = durations[uri.toString()] ?: if (uri.toString().contains("corrupt")) null else defaultDuration
        return d?.let { AudioMetadata(it, "audio/mp4", true) }
    }
}

class FakeContacts(private val byNumber: Map<String, ContactInfo> = emptyMap()) : ContactsDataSource {
    override fun hasPermission() = true
    override suspend fun lookup(phoneNumber: String) = byNumber[com.salesassistant.core.common.PhoneNumbers.normalize(phoneNumber)]
    override suspend fun findByName(name: String) = byNumber.values.filter { it.displayName == name }
}

class FakeScheduler : BackgroundScheduler {
    val analyses = mutableListOf<String>(); var syncs = 0; var periodic: Boolean? = null
    override fun schedulePeriodicScan(enabled: Boolean) { periodic = enabled }
    override fun scanSoon(delayMinutes: Long) {}
    override fun enqueueAnalysis(callId: String, fromStage: String?) { analyses += callId }
    override fun enqueueSync() { syncs++ }
}

class FakeAlarms(var exact: Boolean = true) : AlarmScheduler {
    val scheduled = mutableMapOf<String, Long>()
    override fun schedule(reminderId: String, atMillis: Long): Boolean { scheduled[reminderId] = atMillis; return exact }
    override fun cancel(reminderId: String) { scheduled.remove(reminderId) }
    override fun canScheduleExact() = exact
}

class FakeCalendar : CalendarDataSource {
    val events = mutableMapOf<Long, String>(); private var next = 1L
    override fun hasPermission() = true
    override suspend fun calendars() = listOf(DeviceCalendar(1, "Work", "me@example.com", true))
    override suspend fun upsertEvent(calendarId: Long, eventId: Long?, title: String, description: String, startMillis: Long, endMillis: Long, allDay: Boolean, zoneId: String): Long {
        val id = eventId ?: next++; events[id] = title; return id
    }
    override suspend fun deleteEvent(eventId: Long) = events.remove(eventId) != null
}

class FakeTokenStore(initial: AuthTokens? = null) : TokenStore {
    private val s = MutableStateFlow(initial)
    override val tokens: StateFlow<AuthTokens?> = s
    override fun save(tokens: AuthTokens) { s.value = tokens }
    override fun clear() { s.value = null }
}
