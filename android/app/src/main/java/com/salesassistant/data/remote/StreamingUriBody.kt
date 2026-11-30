package com.salesassistant.data.remote

import android.content.Context
import android.net.Uri
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

/** Streams a content:// or file:// URI into the request without loading it into memory. */
class StreamingUriBody(
    private val context: Context,
    private val uri: Uri,
    private val mime: String?,
    private val length: Long,
) : RequestBody() {
    override fun contentType(): MediaType? = (mime ?: "application/octet-stream").toMediaTypeOrNull()
    override fun contentLength(): Long = if (length > 0) length else -1
    override fun writeTo(sink: BufferedSink) {
        val input = context.contentResolver.openInputStream(uri) ?: error("Recording is no longer readable")
        input.source().use { sink.writeAll(it) }
    }
}
