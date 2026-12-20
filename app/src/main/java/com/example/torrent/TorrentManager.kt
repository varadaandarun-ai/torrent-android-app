package com.example.torrent

import android.content.Context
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
    val state: String
)

class TorrentManager(context: Context) {
    private val session = SessionManager()
    val saveDir: File = (context.getExternalFilesDir("Downloads") ?: context.filesDir)
        .also { it.mkdirs() }

    fun start() { if (!session.isRunning) session.start() }
    fun stop() { session.stop() }

    fun addMagnet(uri: String): Boolean {
        val ec = error_code()
        val params = add_torrent_params.parse_magnet_uri(uri.trim(), ec)
        if (ec.value() != 0) return false
        params.setSave_path(saveDir.absolutePath)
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
                session.download(TorrentInfo(tmp), saveDir)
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

    fun list(): List<TorrentItem> = handles().map {
        val s = it.status()
        TorrentItem(
            hash = it.infoHash().toHex(),
            name = s.name().ifBlank { "Fetching metadata…" },
            progress = s.progress(),
            downKBps = s.downloadPayloadRate() / 1024,
            peers = s.numPeers(),
            paused = s.flags().and_(TorrentFlags.PAUSED).nonZero(),
            state = s.state().name
        )
    }

    private fun find(hash: String) = handles().firstOrNull { it.infoHash().toHex() == hash }

    fun pause(hash: String) { find(hash)?.pause() }
    fun resume(hash: String) { find(hash)?.resume() }
    fun remove(hash: String) { find(hash)?.let { session.remove(it) } }
}
