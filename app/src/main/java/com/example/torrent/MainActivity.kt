package com.example.torrent

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var manager: TorrentManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = TorrentManager(this).also { it.start() }
        val incoming: Uri? = intent?.data
        setContent { MaterialTheme { Screen(manager, incoming) } }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) manager.stop()
    }
}

/** Handles magnet: links and content/file URIs pointing at .torrent or magnet text files. */
fun importUri(ctx: Context, manager: TorrentManager, uri: Uri): Boolean {
    return try {
        if (uri.scheme == "magnet") {
            manager.addMagnet(uri.toString())
        } else {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.size > 5_000_000) false
            else manager.addFromBytes(bytes, ctx.cacheDir)
        }
    } catch (e: Exception) {
        false
    }
}

@Composable
fun Screen(manager: TorrentManager, initialUri: Uri?) {
    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf(emptyList<TorrentItem>()) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val ok = importUri(ctx, manager, uri)
            error = if (ok) null else "Couldn't read that file. Pick a .torrent or a text file with a magnet link."
        }
    }

    LaunchedEffect(Unit) {
        if (initialUri != null) {
            val ok = importUri(ctx, manager, initialUri)
            if (!ok) error = "Couldn't open that torrent."
        }
        while (true) {
            items = withContext(Dispatchers.IO) { manager.list() }
            delay(1000)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
        Text("Torrent", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = input, onValueChange = { input = it; error = null },
            label = { Text("Magnet link") }, isError = error != null,
            supportingText = { error?.let { Text(it) } },
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (manager.addMagnet(input)) input = "" else error = "Invalid magnet link"
                },
                modifier = Modifier.weight(1f)
            ) { Text("Add magnet") }
            OutlinedButton(
                onClick = { picker.launch(arrayOf("*/*")) },
                modifier = Modifier.weight(1f)
            ) { Text("Choose file") }
        }
        Spacer(Modifier.height(12.dp))
        Text("Saving to: ${manager.saveDir.absolutePath}", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.hash }) { t -> TorrentRow(t, manager) }
        }
    }
}

@Composable
fun TorrentRow(t: TorrentItem, manager: TorrentManager) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(t.name, maxLines = 2, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            Text(
                "${(t.progress * 100).toInt()}% · ${t.downKBps} KB/s · ${t.peers} peers · ${t.state}",
                style = MaterialTheme.typography.bodySmall
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (t.paused) manager.resume(t.hash) else manager.pause(t.hash) }) {
                    Text(if (t.paused) "Resume" else "Pause")
                }
                TextButton(onClick = { manager.remove(t.hash) }) { Text("Remove") }
            }
        }
    }
}
