package com.salesassistant.data.local.recordings

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.salesassistant.core.common.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class DocumentInfo(
    val uri: Uri,
    val displayName: String,
    val mimeType: String?,
    val size: Long,
    val lastModified: Long?,
)

/** Storage Access Framework helpers. Everything here works only with user-granted URIs. */
interface DocumentAccess {
    fun takePersistable(uri: Uri): Boolean
    fun releasePersistable(uri: Uri)
    fun hasPersistedRead(uri: Uri): Boolean
    suspend fun listAudioInTree(treeUri: Uri, recursive: Boolean = true): List<DocumentInfo>
    suspend fun query(uri: Uri): DocumentInfo?
    fun open(uri: Uri): InputStream?
    suspend fun sha256(uri: Uri): String?
    /** Copies a (temporary-grant) shared file into app-private storage and returns its file URI. */
    suspend fun copyToPrivate(uri: Uri, targetName: String): Uri?
    fun deletePrivateCopy(uri: Uri): Boolean
    fun exists(uri: Uri): Boolean
}

@Singleton
class SafDocumentAccess @Inject constructor(
    @ApplicationContext private val context: Context,
) : DocumentAccess {
    private val resolver: ContentResolver get() = context.contentResolver

    override fun takePersistable(uri: Uri): Boolean = runCatching {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    }.getOrElse { AppLog.w(TAG, "Could not persist permission", it); false }

    override fun releasePersistable(uri: Uri) {
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    override fun hasPersistedRead(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    override suspend fun listAudioInTree(treeUri: Uri, recursive: Boolean): List<DocumentInfo> = withContext(Dispatchers.IO) {
        val out = mutableListOf<DocumentInfo>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val stack = ArrayDeque(listOf(rootDocId))
        var visitedDirs = 0
        while (stack.isNotEmpty() && visitedDirs < MAX_DIRS) {
            val docId = stack.removeLast()
            visitedDirs++
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (recursive) stack.addLast(id)
                        continue
                    }
                    out += DocumentInfo(
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                        displayName = name,
                        mimeType = mime,
                        size = if (c.isNull(3)) 0 else c.getLong(3),
                        lastModified = if (c.isNull(4)) null else c.getLong(4),
                    )
                }
            }
        }
        out
    }

    override suspend fun query(uri: Uri): DocumentInfo? = withContext(Dispatchers.IO) {
        runCatching {
            if (uri.scheme == ContentResolver.SCHEME_FILE) {
                val f = File(requireNotNull(uri.path))
                return@runCatching if (f.exists()) DocumentInfo(uri, f.name, null, f.length(), f.lastModified()) else null
            }
            var name: String? = null
            var size = 0L
            var modified: Long? = null
            resolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                    c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 && !c.isNull(it) }?.let { modified = c.getLong(it) }
                }
            }
            DocumentInfo(uri, name ?: uri.lastPathSegment ?: "recording", resolver.getType(uri), size, modified)
        }.onFailure { AppLog.w(TAG, "query failed", it) }.getOrNull()
    }

    override fun open(uri: Uri): InputStream? = runCatching { resolver.openInputStream(uri) }.getOrNull()

    override suspend fun sha256(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            open(uri)?.use { input -> Checksums.sha256(input) }
        }.onFailure { AppLog.w(TAG, "checksum failed", it) }.getOrNull()
    }

    override suspend fun copyToPrivate(uri: Uri, targetName: String): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "recordings").apply { mkdirs() }
            val target = File(dir, targetName)
            open(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
            Uri.fromFile(target)
        }.onFailure { AppLog.w(TAG, "copy failed", it) }.getOrNull()
    }

    override fun deletePrivateCopy(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_FILE) return false
        val f = File(uri.path ?: return false)
        // Only ever delete inside our own private recordings directory.
        val dir = File(context.filesDir, "recordings").canonicalPath
        return f.canonicalPath.startsWith(dir) && f.delete()
    }

    override fun exists(uri: Uri): Boolean = runCatching {
        if (uri.scheme == ContentResolver.SCHEME_FILE) File(uri.path!!).exists()
        else resolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    }.getOrDefault(false)

    private companion object {
        const val TAG = "DocumentAccess"
        const val MAX_DIRS = 64
    }
}

object Checksums {
    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
