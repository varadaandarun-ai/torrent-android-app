package com.example.torrent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

fun fmtBytes(b: Long): String {
    if (b < 1024) return "$b B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = b.toDouble()
    var i = -1
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    return String.format("%.1f %s", v, units[i])
}

fun fmtDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "${h}h ${m}m" else if (m > 0) "${m}m ${s}s" else "${s}s"
}

private fun count(n: Int): String = if (n < 0) "?" else n.toString()

@Composable
private fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            k, Modifier.weight(0.4f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(v, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

@Composable
fun DetailScreen(manager: TorrentManager, hash: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var d by remember { mutableStateOf<TorrentDetail?>(null) }

    LaunchedEffect(hash) {
        while (true) {
            val r = withContext(Dispatchers.IO) { manager.detail(hash) }
            if (r == null) { onBack(); return@LaunchedEffect }
            d = r
            delay(1000)
        }
    }

    val det = d
    if (det == null) {
        Box(Modifier.fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
        return
    }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        item {
            Column {
                TextButton(onClick = onBack) { Text("← Back") }
                Text(det.name, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(det.status, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(det.diagnosis, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { det.progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text("${(det.progress * 100).toInt()}%  ·  ${fmtBytes(det.totalDone)} of ${if (det.hasMetadata) fmtBytes(det.totalWanted) else "?"}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { if (det.paused) manager.resume(hash) else manager.pause(hash) }) {
                        Text(if (det.paused) "Resume" else "Pause")
                    }
                    OutlinedButton(onClick = { manager.reannounce(hash) }) { Text("Find peers") }
                    OutlinedButton(onClick = { manager.remove(hash); onBack() }) { Text("Remove") }
                }
            }
        }

        item {
            Column {
                SectionTitle("Transfer")
                KV("Download speed", "${det.downKBps} KB/s")
                KV("Upload speed", "${det.upKBps} KB/s")
                KV("Downloaded", fmtBytes(det.downloaded))
                KV("Uploaded", fmtBytes(det.uploaded))
                KV("Active for", fmtDuration(det.activeSeconds))
                KV("Save path", det.savePath)
                KV("Info hash", det.hash)

                SectionTitle("Peers")
                KV("Connected", "${det.connectedPeers} (${det.connectedSeeds} seeds)")
                KV("Known, not connected", det.knownPeers.toString())
                KV("Swarm (from trackers)", "${count(det.swarmSeeds)} seeders, ${count(det.swarmLeechers)} leechers")

                SectionTitle("Network")
                KV("DHT", if (det.session.dhtRunning) "Running, ${det.session.dhtNodes} nodes" else "Not running")
                KV("Announcing to", listOfNotNull(
                    if (det.announcingDht) "DHT" else null,
                    if (det.announcingTrackers) "Trackers" else null,
                    if (det.announcingLsd) "Local network" else null
                ).ifEmpty { listOf("Nothing yet") }.joinToString(", "))
                KV("External IP", det.session.externalIp.ifBlank { "Unknown yet" })
                KV("Incoming", if (det.session.firewalled) "Firewalled or unknown" else "Reachable")
                KV("Session speed", "↓ ${det.session.downKBps} KB/s  ↑ ${det.session.upKBps} KB/s")

                SectionTitle("Trackers (${det.trackers.size})")
                if (det.trackers.isEmpty()) {
                    Text("No trackers. This torrent relies on DHT only.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        items(det.trackers) { t ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(t.url, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                Text(
                    "${t.status}  ·  seeders ${count(t.seeds)}, leechers ${count(t.leechers)}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        item { SectionTitle("Connected peers (${det.peers.size})") }
        if (det.peers.isEmpty()) {
            item { Text("None yet", style = MaterialTheme.typography.bodyMedium) }
        }
        items(det.peers) { p ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text("${p.ip}  ·  ${p.client.ifBlank { "unknown client" }}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "↓ ${p.downKBps} KB/s  ↑ ${p.upKBps} KB/s  ·  has ${(p.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        item { SectionTitle("Files (${det.files.size})") }
        if (det.files.isEmpty()) {
            item { Text("Available once torrent info is fetched.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(det.files) { f ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                LinearProgressIndicator(progress = { f.progress }, modifier = Modifier.fillMaxWidth())
                Text("${(f.progress * 100).toInt()}%  ·  ${fmtBytes(f.size)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}
