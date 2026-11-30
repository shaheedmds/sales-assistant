package com.salesassistant.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Copies this installed app's APK to a shareable cache file (for passing the beta to colleagues). */
@Singleton
class AppSharer @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun prepareApk(): Uri = withContext(Dispatchers.IO) {
        val src = File(context.applicationInfo.sourceDir)
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "beta"
        val out = File(dir, "SalesAssistant-$version.apk")
        if (!out.exists() || out.length() != src.length() || out.lastModified() < src.lastModified()) src.copyTo(out, overwrite = true)
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", out)
    }
}
