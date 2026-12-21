package com.example.torrent

import android.content.Context
import com.frostwire.jlibtorrent.AnnounceEntry
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import com.frostwire.jlibtorrent.swig.add_torrent_params
import com.frostwire.jlibtorrent.swig.error_code
import java.io.File

data class TorrentItem(
    val hash: String,
    val name: String,
    val progress: Float,
    val downKBps: Int,
    val peers: Int,
    val paused: Boolean,
    val status: String
)

data class TrackerRow(val url: String, val status: String, val seeds: Int, val leechers: Int)
data class PeerRow(val ip: String, val client: String, val downKBps: Int, val upKBps: Int, val progress: Float)
data class FileRow(val name: String, val size: Long, val progress: Float)

data class SessionInfo(
    val dhtRunning: Boolean,
    val dhtNodes: Long,
    val externalIp: String,
    val firewalled: Boolean,
    val downKBps: Long,
    val upKBps: Long
)

data class TorrentDetail(
    val name: String,
    val hash: String,
    val status: String,
    val diagnosis: String,
    val paused: Boolean,
    val hasMetadata: Boolean,
    val progress: Float,
    val totalDone: Long,
    val totalWanted: Long,
    val downloaded: Long,
    val uploaded: Long,
    val downKBps: Int,
    val upKBps: Int,
    val connectedPeers: Int,
    val connectedSeeds: Int,
    val knownPeers: Int,
    val swarmSeeds: Int,
    val swarmLeechers: Int,
    val announcingDht: Boolean,
    val announcingTrackers: Boolean,
    val announcingLsd: Boolean,
    val activeSeconds: Long,
    val savePath: String,
    val trackers: List<TrackerRow>,
    val peers: List<PeerRow>,
    val files: List<FileRow>,
    val session: SessionInfo
)

class TorrentManager(context: Context) {
    private val session = SessionManager()
    val saveDir: File = (context.getExternalFilesDir("Downloads") ?: context.filesDir)
        .also { it.mkdirs() }

    fun start() { if (!session.isRunning) session.start() }
    fun stop() { session.stop() }

    /** Run immediately instead of waiting in libtorrent's paused/auto-managed queue. */
    private fun startImmediately(p: add_torrent_params) {
        p.setFlags(
            p.getFlags()
                .and_(TorrentFlags.PAUSED.inv())
                .and_(TorrentFlags.AUTO_MANAGED.inv())
        )
    }

    fun addMagnet(uri: String): Boolean {
        val ec = error_code()
        val params = add_torrent_params.parse_magnet_uri(uri.trim(), ec)
        if (ec.value() != 0) return false
        params.setSave_path(saveDir.absolutePath)
        startImmediately(params)
        session.swig().async_add_torrent(params)
        return true
    }

    /** Adds a .torrent file's bytes, or a text file containing a magnet link. */
    fun addFromBytes(bytes: ByteArray, cacheDir: File): Boolean {
        if (bytes.isEmpty()) return false
        // .torrent files are bencoded dictionaries, which start with 'd'
        if (bytes[0] == 'd'.code.toByte()) {
            val tmp = File(cacheDir, "import-${System.nanoTime()}.torrent")
            return try {
                tmp.writeBytes(bytes)
                val ti = TorrentInfo(tmp)
                val p = add_torrent_params.create_instance()
                p.set_ti(ti.swig())
                p.setSave_path(saveDir.absolutePath)
                startImmediately(p)
                session.swig().async_add_torrent(p)
                true
            } catch (e: Exception) {
                false
            } finally {
                tmp.delete()
            }
        }
        val magnet = String(bytes, Charsets.UTF_8).lineSequence()
            .map { it.trim() }.firstOrNull { it.startsWith("magnet:", ignoreCase = true) }
        return magnet != null && addMagnet(magnet)
    }

    private fun handles(): List<TorrentHandle> {
        val v = session.swig().get_torrents()
        val n = v.size().toInt()
        val out = ArrayList<TorrentHandle>(n)
        for (i in 0 until n) {
            val h = TorrentHandle(v.get(i))
            if (h.isValid) out.add(h)
        }
        return out
    }

    private fun statusLabel(state: String, hasMeta: Boolean, paused: Boolean): String = when {
        paused -> "Paused"
        !hasMeta -> "Fetching metadata"
        state == "DOWNLOADING" -> "Downloading"
        state == "FINISHED" -> "Finished"
        state == "SEEDING" -> "Seeding"
        state == "CHECKING_FILES" || state == "CHECKING_RESUME_DATA" -> "Checking files"
        else -> state
    }

    fun list(): List<TorrentItem> = handles().map {
        val s = it.status()
        val paused = s.flags().and_(TorrentFlags.PAUSED).nonZero()
        TorrentItem(
            hash = it.infoHash().toHex(),
            name = s.name().ifBlank { "Fetching metadata…" },
            progress = s.progress(),
            downKBps = s.downloadRate() / 1024,
            peers = s.numPeers(),
            paused = paused,
            status = statusLabel(s.state().name, s.hasMetadata(), paused)
        )
    }

    fun sessionInfo(): SessionInfo = try {
        SessionInfo(
            dhtRunning = session.isDhtRunning,
            dhtNodes = session.dhtNodes(),
            externalIp = session.externalAddress() ?: "",
            firewalled = session.isFirewalled,
            downKBps = session.downloadRate() / 1024,
            upKBps = session.uploadRate() / 1024
        )
    } catch (e: Exception) {
        SessionInfo(false, 0, "", false, 0, 0)
    }

    private fun trackerRow(e: AnnounceEntry): TrackerRow {
        val eps = e.endpoints()
        val ep = eps.firstOrNull { it.isWorking() } ?: eps.firstOrNull()
        val status = when {
            ep == null -> "Waiting"
            ep.isWorking() -> "Working"
            ep.updating() -> "Contacting…"
            ep.fails() > 0 -> {
                val msg = ep.message().ifBlank {
                    runCatching { ep.lastError().message() }.getOrDefault("")
                }
                "Failed (${ep.fails()}x)" + if (msg.isBlank()) "" else ": $msg"
            }
            else -> "Not contacted yet"
        }
        return TrackerRow(
            url = e.url(),
            status = status,
            seeds = ep?.scrapeComplete() ?: -1,
            leechers = ep?.scrapeIncomplete() ?: -1
        )
    }

    private fun diagnose(
        paused: Boolean, hasMeta: Boolean, state: String, peers: Int, rate: Int,
        swarmSeeds: Int, sess: SessionInfo, trackerWorking: Boolean
    ): String = when {
        paused -> "Paused. Tap Resume to continue."
        state == "FINISHED" || state == "SEEDING" -> "Download complete."
        state == "CHECKING_FILES" || state == "CHECKING_RESUME_DATA" -> "Checking existing files on disk…"
        !hasMeta && peers == 0 && !trackerWorking && (!sess.dhtRunning || sess.dhtNodes == 0L) ->
            "Connecting to the network. DHT has 0 nodes so far. Check your internet connection."
        !hasMeta && peers == 0 ->
            "Searching for peers to fetch the torrent info. This can take a minute or two. If it never finds any, the magnet is probably dead."
        !hasMeta -> "Found $peers peer(s). Fetching torrent info…"
        peers == 0 && swarmSeeds > 0 ->
            "Trackers report $swarmSeeds seeder(s) but none are connected yet. Still trying."
        peers == 0 -> "No peers connected. They may still be found, or nobody is sharing this torrent."
        rate == 0 -> "Connected to $peers peer(s) but no data is flowing yet. They may be choking or lack the pieces we need."
        else -> "Downloading from $peers peer(s)."
    }

    fun detail(hash: String): TorrentDetail? {
        val h = find(hash) ?: return null
        val s = h.status()
        val sess = sessionInfo()
        val paused = s.flags().and_(TorrentFlags.PAUSED).nonZero()
        val hasMeta = s.hasMetadata()

        val trackers = runCatching { h.trackers().map { trackerRow(it) } }.getOrDefault(emptyList())
        val peers = runCatching {
            h.peerInfo().sortedByDescending { it.downSpeed() }.take(50).map {
                PeerRow(it.ip(), it.client(), it.downSpeed() / 1024, it.upSpeed() / 1024, it.progress())
            }
        }.getOrDefault(emptyList())
        val files = if (!hasMeta) emptyList() else runCatching {
            val fs = h.torrentFile().files()
            val prog = h.fileProgress()
            (0 until fs.numFiles()).map { i ->
                val size = fs.fileSize(i)
                val done = if (i < prog.size) prog[i] else 0L
                FileRow(fs.fileName(i), size, if (size > 0) done.toFloat() / size else 1f)
            }
        }.getOrDefault(emptyList())

        val swarmSeeds = maxOf(s.numComplete(), trackers.maxOfOrNull { it.seeds } ?: -1)
        val swarmLeechers = maxOf(s.numIncomplete(), trackers.maxOfOrNull { it.leechers } ?: -1)
        val state = s.state().name

        return TorrentDetail(
            name = s.name().ifBlank { "Fetching metadata…" },
            hash = hash,
            status = statusLabel(state, hasMeta, paused),
            diagnosis = diagnose(
                paused, hasMeta, state, s.numPeers(), s.downloadRate(), swarmSeeds, sess,
                trackers.any { it.status == "Working" }
            ),
            paused = paused,
            hasMetadata = hasMeta,
            progress = s.progress(),
            totalDone = s.totalDone(),
            totalWanted = s.totalWanted(),
            downloaded = s.allTimeDownload(),
            uploaded = s.allTimeUpload(),
            downKBps = s.downloadRate() / 1024,
            upKBps = s.uploadRate() / 1024,
            connectedPeers = s.numPeers(),
            connectedSeeds = s.numSeeds(),
            knownPeers = s.listPeers(),
            swarmSeeds = swarmSeeds,
            swarmLeechers = swarmLeechers,
            announcingDht = s.announcingToDht(),
            announcingTrackers = s.announcingToTrackers(),
            announcingLsd = s.announcingToLsd(),
            activeSeconds = s.activeDuration() / 1000,
            savePath = saveDir.absolutePath,
            trackers = trackers,
            peers = peers,
            files = files,
            session = sess
        )
    }

    private fun find(hash: String) = handles().firstOrNull { it.infoHash().toHex() == hash }

    fun pause(hash: String) { find(hash)?.pause() }
    fun resume(hash: String) { find(hash)?.resume() }
    fun remove(hash: String) { find(hash)?.let { session.remove(it) } }
    fun reannounce(hash: String) {
        find(hash)?.let {
            runCatching { it.forceReannounce() }
            runCatching { it.forceDHTAnnounce() }
        }
    }
}
