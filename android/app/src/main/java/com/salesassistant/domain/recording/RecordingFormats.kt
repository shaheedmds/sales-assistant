package com.salesassistant.domain.recording

/** Audio formats we accept. Validation is by extension AND by successful metadata extraction. */
object RecordingFormats {
    private val byExtension = mapOf(
        "m4a" to "audio/mp4",
        "mp4" to "audio/mp4",
        "aac" to "audio/aac",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "amr" to "audio/amr",
        "3gp" to "audio/3gpp",
        "ogg" to "audio/ogg",
        "opus" to "audio/opus",
    )

    val supportedExtensions: Set<String> = byExtension.keys

    fun extensionOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()

    fun isSupported(fileName: String, mimeType: String?): Boolean {
        val ext = extensionOf(fileName)
        if (ext in byExtension) return true
        // Some providers hide the extension; accept explicit audio MIME types we know how to play.
        return mimeType != null && mimeType.lowercase() in byExtension.values
    }

    fun mimeFor(fileName: String, fallback: String?): String? = byExtension[extensionOf(fileName)] ?: fallback

    fun formatLabel(fileName: String, mimeType: String?): String {
        val ext = extensionOf(fileName)
        if (ext.isNotEmpty()) return ext
        return byExtension.entries.firstOrNull { it.value == mimeType }?.key ?: "unknown"
    }
}
