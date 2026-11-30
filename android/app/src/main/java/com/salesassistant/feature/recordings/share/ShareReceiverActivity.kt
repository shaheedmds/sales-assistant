package com.salesassistant.feature.recordings.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.salesassistant.MainActivity
import com.salesassistant.core.design.SalesAssistantTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.repository.ImportOutcome
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.feature.recordings.describe
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Receives recordings shared from My Files / any app. The grant on shared URIs is temporary, so
 * the repository copies the audio into app-private storage before the activity finishes.
 */
@AndroidEntryPoint
class ShareReceiverActivity : ComponentActivity() {
    @Inject lateinit var recordings: RecordingRepository

    private var status by mutableStateOf<String?>(null)
    private var openId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        setContent {
            SalesAssistantTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxWidth().padding(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Text("Import recording", style = MaterialTheme.typography.headlineSmall)
                        val s = status
                        if (s == null) CircularProgressIndicator() else Text(s, style = MaterialTheme.typography.bodyLarge)
                        if (s != null) {
                            openId?.let { id -> Button(onClick = { open("recordings/$id") }) { Text("Open recording") } }
                            TextButton(onClick = { finish() }) { Text("Done") }
                        }
                    }
                }
            }
        }
        if (uris.isEmpty()) { status = "Nothing to import — no file was shared."; return }
        lifecycleScope.launch {
            val results = uris.map { recordings.import(it.toString(), RecordingOrigin.SHARE) }
            openId = results.filterIsInstance<ImportOutcome.Imported>().singleOrNull()?.recording?.id
                ?: results.filterIsInstance<ImportOutcome.Duplicate>().singleOrNull()?.existingId
            status = results.joinToString("\n") { it.describe() }
        }
    }

    private fun open(route: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    companion object {
        @Suppress("DEPRECATION")
        fun sharedUris(intent: Intent?): List<Uri> {
            intent ?: return emptyList()
            return when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(
                    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)
                )
                Intent.ACTION_SEND_MULTIPLE ->
                    (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
                else -> emptyList()
            }
        }
    }
}
