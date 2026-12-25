package com.mintess.dvr

import android.content.Context
import android.os.Environment
import java.io.File
import java.security.MessageDigest
import java.util.Locale

data class VideoItem(
    val id: String,
    val file: File,
    val name: String,
    val folder: String,
    val size: Long,
    val mtime: Long
)

/** Finds the DVR clips on the car's external storage and keeps an in-memory index. */
object VideoRepo {

    private val extensions = setOf(
        "mp4", "mov", "avi", "mkv", "ts", "3gp", "mpg", "mpeg", "m4v",
        "flv", "wmv", "mts", "m2ts", "h264", "h265"
    )
    private const val MAX_DEPTH = 8
    private const val MAX_FILES = 20000

    private val lock = Any()

    @Volatile
    var items: List<VideoItem> = emptyList()
        private set

    @Volatile
    var sources: List<String> = emptyList()
        private set

    @Volatile
    var totalBytes: Long = 0L
        private set

    @Volatile
    var freeBytes: Long = 0L
        private set

    @Volatile
    var capacityBytes: Long = 0L
        private set

    @Volatile
    private var index: Map<String, VideoItem> = emptyMap()

    @Volatile
    private var scannedAt = 0L

    @Volatile
    private var scanning = false

    fun list(ctx: Context, maxAgeMs: Long = 10_000): List<VideoItem> {
        if (scannedAt == 0L) {
            rescan(ctx)
        } else if (System.currentTimeMillis() - scannedAt > maxAgeMs) {
            rescanAsync(ctx)
        }
        return items
    }

    fun find(ctx: Context, id: String): VideoItem? {
        val hit = index[id]
        if (hit != null) return hit
        if (scannedAt == 0L) {
            rescan(ctx)
            return index[id]
        }
        if (System.currentTimeMillis() - scannedAt > 10_000) rescanAsync(ctx)
        return index[id]
    }

    fun rescanAsync(ctx: Context, onDone: (() -> Unit)? = null) {
        if (scanning) return
        scanning = true
        val app = ctx.applicationContext
        Thread {
            try {
                rescan(app)
            } catch (_: Throwable) {
            } finally {
                scanning = false
                onDone?.invoke()
            }
        }.start()
    }

    fun rescan(ctx: Context) {
        synchronized(lock) {
            val app = ctx.applicationContext
            val roots = roots(app, Prefs(app))
            val found = ArrayList<VideoItem>()
            for (root in roots) walk(root, root, 0, found)
            val unique = found.distinctBy { it.id }.sortedByDescending { it.mtime }
            items = unique
            index = unique.associateBy { it.id }
            sources = roots.map { it.absolutePath }
            totalBytes = unique.sumOf { it.size }
            val primary = roots.firstOrNull()
            freeBytes = try { primary?.usableSpace ?: 0L } catch (_: Exception) { 0L }
            capacityBytes = try { primary?.totalSpace ?: 0L } catch (_: Exception) { 0L }
            scannedAt = System.currentTimeMillis()
            pruneThumbs(app, unique)
        }
    }

    private fun pruneThumbs(ctx: Context, current: List<VideoItem>) {
        try {
            val dir = File(ctx.cacheDir, "thumbs")
            if (!dir.isDirectory) return
            val files = dir.listFiles() ?: return
            val validNames = HashSet<String>(current.size)
            for (v in current) validNames.add(v.id + "_" + v.mtime + ".jpg")

            val kept = ArrayList<File>()
            var total = 0L
            for (f in files) {
                if (f.name !in validNames) {
                    f.delete()
                } else {
                    kept.add(f)
                    total += f.length()
                }
            }
            val maxBytes = 20L * 1024L * 1024L
            if (total > maxBytes) {
                kept.sortBy { it.lastModified() }
                for (f in kept) {
                    if (total <= maxBytes) break
                    val len = f.length()
                    if (f.delete()) total -= len
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun mimeFor(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "mkv" -> "video/x-matroska"
            "ts", "mts", "m2ts" -> "video/mp2t"
            "3gp" -> "video/3gpp"
            "mpg", "mpeg" -> "video/mpeg"
            "wmv" -> "video/x-ms-wmv"
            "flv" -> "video/x-flv"
            else -> "application/octet-stream"
        }
    }

    private fun roots(ctx: Context, prefs: Prefs): List<File> {
        val custom = prefs.customFolders.map { File(it) }.filter { it.isDirectory }
        if (custom.isNotEmpty()) return dedupe(custom)

        val out = ArrayList<File>()

        // Removable volumes, derived from the app-specific directories Android hands out.
        try {
            val dirs = ctx.getExternalFilesDirs(null)
            for ((i, d) in dirs.withIndex()) {
                if (d == null) continue
                val path = d.absolutePath
                val cut = path.indexOf("/Android/data")
                if (cut > 0 && (i > 0 || prefs.includeInternal)) {
                    out.add(File(path.substring(0, cut)))
                }
            }
        } catch (_: Exception) {
        }

        // Anything else mounted under /storage (SD cards, USB sticks).
        File("/storage").listFiles()?.forEach { f ->
            val n = f.name
            val internal = n == "emulated" || n == "self" || n == "sdcard0"
            if (f.isDirectory && (!internal || (prefs.includeInternal && n != "self"))) out.add(f)
        }

        // Common mount points used by head units.
        for (p in listOf("/mnt/extsd", "/mnt/sdcard2", "/mnt/external_sd", "/mnt/ext_sdcard", "/mnt/usb_storage")) {
            val f = File(p)
            if (f.isDirectory && (f.list()?.isNotEmpty() == true)) out.add(f)
        }

        if (prefs.includeInternal) {
            try {
                out.add(Environment.getExternalStorageDirectory())
            } catch (_: Exception) {
            }
        }
        return dedupe(out)
    }

    private fun dedupe(files: List<File>): List<File> {
        val seen = HashSet<String>()
        val out = ArrayList<File>()
        for (f in files) {
            val key = try {
                f.canonicalPath
            } catch (_: Exception) {
                f.absolutePath
            }
            if (seen.add(key)) out.add(f)
        }
        return out
    }

    private fun walk(root: File, dir: File, depth: Int, out: MutableList<VideoItem>) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = dir.listFiles() ?: return
        for (f in children) {
            val n = f.name
            if (n.startsWith(".")) continue
            if (f.isDirectory) {
                if (n == "Android" || n == "LOST.DIR" || n == "System Volume Information") continue
                walk(root, f, depth + 1, out)
            } else {
                val ext = n.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext !in extensions) continue
                val size = f.length()
                if (size <= 0L) continue
                val rel = dir.absolutePath.removePrefix(root.absolutePath).trim('/')
                val folder = if (rel.isEmpty()) root.name else root.name + "/" + rel
                out.add(VideoItem(idOf(f.absolutePath), f, n, folder, size, f.lastModified()))
            }
        }
    }

    private fun idOf(path: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(path.toByteArray())
        val sb = StringBuilder()
        for (i in 0 until 6) sb.append(String.format(Locale.US, "%02x", digest[i]))
        return sb.toString()
    }
}
