package com.salesassistant.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.salesassistant.core.database.AppDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Exports the user's local data as JSON (audio files are not included). */
@Singleton
class DataExporter @Inject constructor(@ApplicationContext private val context: Context, private val db: AppDatabase) {
    suspend fun export(): Uri = withContext(Dispatchers.IO) {
        val customers = db.customerDao().all()
        val json = buildJsonObject {
            put("exported_at", Instant.now().toString())
            put("note", "Sales Assistant export. Audio files are not included; they remain in your recordings folder.")
            put("customers", buildJsonArray {
                for (c in customers) add(buildJsonObject {
                    put("id", c.id); put("name", c.name); put("phone", c.phoneNumber); put("email", c.email); put("company", c.company)
                    put("address", c.address); put("location", c.location); put("status", c.status.name); put("budget", c.budget)
                    put("purchase_timeline", c.purchaseTimeline); put("notes", c.notes); put("is_demo", c.isDemo)
                    put("products", JsonArray(c.productsOfInterest.map { JsonPrimitive(it) }))
                    put("calls", buildJsonArray {
                        for (call in db.callDao().forCustomer(c.id).first()) add(buildJsonObject {
                            put("id", call.id); put("type", call.callType.name); put("start", Instant.ofEpochMilli(call.startTime).toString()); put("duration_sec", call.durationSec)
                            db.transcriptDao().forCall(call.id)?.let { put("transcript", it.fullText) }
                            db.analysisDao().forCall(call.id)?.let { put("summary", it.summary); put("analysis_json", it.structuredJson) }
                        })
                    })
                    put("actions", buildJsonArray {
                        for (a in db.actionDao().forCustomer(c.id).first()) add(buildJsonObject {
                            put("title", a.title); put("status", a.status.name); put("priority", a.priority.name); put("due_date", a.dueDate); put("due_time", a.dueTime)
                        })
                    })
                    put("timeline", buildJsonArray {
                        for (i in db.interactionDao().forCustomer(c.id).first()) add(buildJsonObject {
                            put("type", i.type.name); put("description", i.description); put("date", Instant.ofEpochMilli(i.interactionDate).toString())
                        })
                    })
                })
            })
        }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "sales-assistant-export.json").apply { writeText(json.toString()) }
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }
}
