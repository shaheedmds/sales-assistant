package com.salesassistant.data.local.recordings

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.salesassistant.core.common.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class AudioMetadata(val durationMs: Long?, val mimeType: String?, val hasAudio: Boolean)

interface AudioMetadataReader {
    /** Returns null if the file cannot be parsed as audio (corrupt / unsupported). */
    suspend fun read(uri: Uri): AudioMetadata?
}

@Singleton
class AndroidAudioMetadataReader @Inject constructor(
    @ApplicationContext private val context: Context,
) : AudioMetadataReader {
    override suspend fun read(uri: Uri): AudioMetadata? = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val mime = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null || duration != null
            AudioMetadata(duration, mime, hasAudio)
        } catch (e: Exception) {
            AppLog.w("AudioMeta", "Unreadable audio", e)
            null
        } finally {
            runCatching { r.release() }
        }
    }
}
