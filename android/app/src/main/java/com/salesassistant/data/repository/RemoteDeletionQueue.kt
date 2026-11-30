package com.salesassistant.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists IDs of customers deleted locally so the sync worker can delete them (and their uploaded
 * audio/transcripts) on the backend even if the device was offline at deletion time.
 */
@Singleton
class RemoteDeletionQueue @Inject constructor(@ApplicationContext context: Context) {
    private val file = File(context.noBackupFilesDir, "pending_deletions.txt")

    @Synchronized fun enqueueCustomer(id: String) { file.appendText("customer:$id\n") }

    @Synchronized fun pendingCustomers(): List<String> =
        if (!file.exists()) emptyList() else file.readLines().filter { it.startsWith("customer:") }.map { it.removePrefix("customer:") }.distinct()

    @Synchronized fun remove(id: String) {
        if (!file.exists()) return
        file.writeText(file.readLines().filterNot { it == "customer:$id" }.joinToString("") { "$it\n" })
    }

    @Synchronized fun clear() { file.delete() }
}
