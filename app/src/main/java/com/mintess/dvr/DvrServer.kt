package com.mintess.dvr

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import fi.iki.elonen.NanoHTTPD.Response.Status
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Small HTTP server that exposes the DVR clips to a phone browser:
 * web UI, JSON listing, thumbnails, range-capable streaming/download and ZIP download.
 */
class DvrServer(context: Context, port: Int) : NanoHTTPD(port) {

    private val app: Context = context.applicationContext
    private val prefs = Prefs(app)
    private val rng = SecureRandom()

    private val seen = ConcurrentHashMap<String, Long>()
    private val sessions = ConcurrentHashMap<String, Long>()
    @Volatile
    private var activePin: String = prefs.pin

    private val failCount = HashMap<String, Int>()
    private val lockUntil = HashMap<String, Long>()

    private val thumbSlots = Semaphore(2)
    private val thumbFailed: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val nonThumbExt = setOf("h264", "h265")

    private val indexHtml: ByteArray by lazy {
        app.assets.open("index.html").use { it.readBytes() }
    }

    /** Number of devices that talked to the server during the last two minutes. */
    fun clientCount(): Int {
        val now = System.currentTimeMillis()
        seen.entries.removeAll { now - it.value > 120_000L }
        return seen.size
    }

    override fun serve(session: IHTTPSession): Response {
        return try {
            route(session)
        } catch (t: Throwable) {
            text(Status.INTERNAL_ERROR, "Server error")
        }
    }

    // ---------------------------------------------------------------- routing

    private fun route(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        val ip = session.remoteIpAddress ?: "?"
        val method = session.method

        // Public: the web page itself (it shows the PIN form when needed).
        if (uri == "/" || uri == "/index.html") {
            val key = session.parms["k"]
            if (key != null && prefs.pinRequired) {
                val res = tryPin(ip, key)
                val redirect = text(Status.REDIRECT_SEE_OTHER, "")
                when (res) {
                    0 -> {
                        redirect.addHeader("Location", "/")
                        setAuthCookie(redirect)
                    }
                    2 -> redirect.addHeader("Location", "/?err=lock")
                    else -> redirect.addHeader("Location", "/?err=pin")
                }
                return redirect
            }
            val page = fixed(
                Status.OK, "text/html; charset=utf-8",
                ByteArrayInputStream(indexHtml), indexHtml.size.toLong()
            )
            page.addHeader("Cache-Control", "no-cache")
            return page
        }

        if (uri == "/favicon.ico") return text(Status.NO_CONTENT, "")

        if (uri == "/api/login") {
            if (method != Method.POST) return text(Status.METHOD_NOT_ALLOWED, "POST only")
            try {
                session.parseBody(HashMap<String, String>())
            } catch (_: Exception) {
            }
            if (!prefs.pinRequired) {
                val ok = json(JSONObject().put("ok", true))
                return ok
            }
            val pin = session.parms["pin"]?.trim()
            return when (tryPin(ip, pin)) {
                0 -> {
                    val ok = json(JSONObject().put("ok", true))
                    setAuthCookie(ok)
                    ok
                }
                2 -> json(JSONObject().put("ok", false).put("locked", true), Status.FORBIDDEN)
                else -> json(JSONObject().put("ok", false), Status.UNAUTHORIZED)
            }
        }

        // Everything below needs the PIN cookie (when the PIN is enabled).
        if (!authed(session)) {
            return if (uri.startsWith("/api/")) {
                json(JSONObject().put("error", "auth"), Status.UNAUTHORIZED)
            } else {
                text(Status.UNAUTHORIZED, "Unauthorized")
            }
        }
        seen[ip] = System.currentTimeMillis()

        if (uri == "/api/list") {
            val force = session.parms["refresh"] != null
            val items = if (force) {
                VideoRepo.rescan(app)
                VideoRepo.items
            } else {
                VideoRepo.list(app)
            }
            val now = System.currentTimeMillis()
            val arr = JSONArray()
            for (v in items) {
                arr.put(
                    JSONObject()
                        .put("id", v.id)
                        .put("name", v.name)
                        .put("folder", v.folder)
                        .put("size", v.size)
                        .put("mtime", v.mtime / 1000L)
                        .put("live", now - v.mtime < 60_000L)
                )
            }
            return json(
                JSONObject()
                    .put("videos", arr)
                    .put("total", VideoRepo.totalBytes)
                    .put("free", VideoRepo.freeBytes)
                    .put("capacity", VideoRepo.capacityBytes)
            )
        }

        if (uri.startsWith("/thumb/")) {
            val v = VideoRepo.find(app, uri.substringAfterLast('/'))
                ?: return text(Status.NOT_FOUND, "Not found")
            val t = thumbnail(v) ?: return text(Status.NOT_FOUND, "No thumbnail")
            val r = fixed(Status.OK, "image/jpeg", FileInputStream(t), t.length())
            r.addHeader("Cache-Control", "private, max-age=86400")
            return r
        }

        if (uri.startsWith("/stream/")) {
            val v = VideoRepo.find(app, uri.substringAfterLast('/'))
                ?: return text(Status.NOT_FOUND, "Not found")
            return serveFile(session, v.file, VideoRepo.mimeFor(v.name), false)
        }

        if (uri.startsWith("/dl/")) {
            val v = VideoRepo.find(app, uri.substringAfterLast('/'))
                ?: return text(Status.NOT_FOUND, "Not found")
            return serveFile(session, v.file, "application/octet-stream", true, v.name)
        }

        if (uri == "/zip") {
            if (method == Method.POST) {
                try {
                    session.parseBody(HashMap<String, String>())
                } catch (_: Exception) {
                }
            }
            val ids = (session.parms["ids"] ?: "").split(',').filter { it.isNotBlank() }.take(2000)
            val files = ids.mapNotNull { VideoRepo.find(app, it)?.file }.filter { it.isFile }
            if (files.isEmpty()) return text(Status.NOT_FOUND, "Nothing selected")
            return serveZip(files)
        }

        return text(Status.NOT_FOUND, "Not found")
    }

    // ------------------------------------------------------------------- auth

    /** 0 = ok, 1 = wrong PIN, 2 = temporarily locked after too many attempts. */
    @Synchronized
    private fun tryPin(ip: String, pin: String?): Int {
        val now = System.currentTimeMillis()
        lockUntil.entries.removeAll { it.value <= now }
        if (failCount.size > 256) failCount.clear()
        if ((lockUntil[ip] ?: 0L) > now) return 2
        val currentPin = currentPin()
        val ok = pin != null && MessageDigest.isEqual(pin.toByteArray(), currentPin.toByteArray())
        if (ok) {
            failCount.remove(ip)
            return 0
        }
        val c = (failCount[ip] ?: 0) + 1
        if (c >= 5) {
            lockUntil[ip] = now + 60_000L
            failCount.remove(ip)
        } else {
            failCount[ip] = c
        }
        return 1
    }

    private fun currentPin(): String {
        val p = prefs.pin
        if (p != activePin) {
            activePin = p
            sessions.clear()
        }
        return p
    }

    private fun newSessionToken(): String {
        currentPin()
        val now = System.currentTimeMillis()
        sessions.entries.removeAll { it.value <= now }
        if (sessions.size > 128) sessions.clear()
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        sessions[token] = now + 86_400_000L // 24 hours
        return token
    }

    private fun setAuthCookie(r: Response) {
        val token = newSessionToken()
        r.addHeader("Set-Cookie", "dvr_auth=$token; Path=/; Max-Age=86400; HttpOnly; SameSite=Lax")
    }

    private fun cookie(session: IHTTPSession, name: String): String? {
        val raw = session.headers["cookie"] ?: return null
        for (part in raw.split(';')) {
            val kv = part.trim().split('=', limit = 2)
            if (kv.size == 2 && kv[0] == name) return kv[1]
        }
        return null
    }

    private fun authed(session: IHTTPSession): Boolean {
        if (!prefs.pinRequired) return true
        currentPin()
        val c = cookie(session, "dvr_auth") ?: return false
        val exp = sessions[c] ?: return false
        val now = System.currentTimeMillis()
        if (exp <= now) {
            sessions.remove(c)
            return false
        }
        return true
    }

    // ---------------------------------------------------------------- helpers

    private fun fixed(status: Status, mime: String, data: InputStream, len: Long): Response =
        NanoHTTPD.newFixedLengthResponse(status, mime, data, len)

    private fun text(status: Status, body: String): Response =
        NanoHTTPD.newFixedLengthResponse(status, "text/plain; charset=utf-8", body)

    private fun json(obj: JSONObject, status: Status = Status.OK): Response {
        val r = NanoHTTPD.newFixedLengthResponse(status, "application/json; charset=utf-8", obj.toString())
        r.addHeader("Cache-Control", "no-store")
        return r
    }

    private fun serveFile(
        session: IHTTPSession,
        file: File,
        mime: String,
        download: Boolean,
        downloadName: String = file.name
    ): Response {
        if (!file.isFile) return text(Status.NOT_FOUND, "Not found")
        val len = file.length()
        var start = 0L
        var end = len - 1
        var partial = false

        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.substring(6).split(',')[0].trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val a = spec.substring(0, dash).trim()
                val b = spec.substring(dash + 1).trim()
                try {
                    if (a.isEmpty()) {
                        val n = b.toLong()
                        if (n <= 0L) return unsatisfiable(len)
                        start = maxOf(0L, len - n)
                        end = len - 1
                    } else {
                        start = a.toLong()
                        end = if (b.isEmpty()) len - 1 else minOf(b.toLong(), len - 1)
                    }
                    partial = true
                } catch (_: NumberFormatException) {
                    partial = false
                    start = 0L
                    end = len - 1
                }
            }
        }
        if (partial && (start > end || start >= len)) return unsatisfiable(len)
        if (len == 0L) return text(Status.OK, "")

        val input = FileInputStream(file)
        if (start > 0L) input.channel.position(start)
        val count = end - start + 1
        val r = fixed(if (partial) Status.PARTIAL_CONTENT else Status.OK, mime, input, count)
        r.addHeader("Accept-Ranges", "bytes")
        if (partial) r.addHeader("Content-Range", "bytes $start-$end/$len")
        if (download) r.addHeader("Content-Disposition", disposition(downloadName))
        return r
    }

    private fun unsatisfiable(len: Long): Response {
        val r = text(Status.RANGE_NOT_SATISFIABLE, "")
        r.addHeader("Content-Range", "bytes */$len")
        return r
    }

    private fun disposition(name: String): String {
        val ascii = name.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("")
        val encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }

    private fun serveZip(files: List<File>): Response {
        val pipeOut = PipedOutputStream()
        val pipeIn = PipedInputStream(pipeOut, 256 * 1024)
        Thread {
            try {
                ZipOutputStream(BufferedOutputStream(pipeOut, 64 * 1024)).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION) // videos do not compress
                    val used = HashSet<String>()
                    for (f in files) {
                        var name = f.name
                        var n = 1
                        while (!used.add(name)) {
                            name = f.nameWithoutExtension + "_" + n + "." + f.extension
                            n++
                        }
                        val entry = ZipEntry(name)
                        entry.time = f.lastModified()
                        zip.putNextEntry(entry)
                        FileInputStream(f).use { it.copyTo(zip, 64 * 1024) }
                        zip.closeEntry()
                    }
                }
            } catch (_: Throwable) {
                try {
                    pipeOut.close()
                } catch (_: Throwable) {
                }
            }
        }.start()
        val r = NanoHTTPD.newChunkedResponse(Status.OK, "application/zip", pipeIn)
        r.addHeader("Content-Disposition", "attachment; filename=\"DVR_videos.zip\"")
        return r
    }

    // ------------------------------------------------------------- thumbnails

    private fun thumbnail(v: VideoItem): File? {
        val ext = v.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in nonThumbExt) return null
        // Skip files actively being written to avoid futile retries & high CPU.
        if (System.currentTimeMillis() - v.mtime < 15_000L) return null

        val dir = File(app.cacheDir, "thumbs")
        dir.mkdirs()
        val out = File(dir, v.id + "_" + v.mtime + ".jpg")
        if (out.exists() && out.length() > 0L) return out
        if (thumbFailed.contains(out.name)) return null
        if (thumbFailed.size > 500) thumbFailed.clear()

        if (!thumbSlots.tryAcquire(2, TimeUnit.SECONDS)) return null
        return try {
            if (out.exists() && out.length() > 0L) out else generateThumbnail(v, out)
        } finally {
            thumbSlots.release()
        }
    }

    private fun generateThumbnail(v: VideoItem, out: File): File? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(v.file.absolutePath)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
            if (frame == null || frame.width <= 0) {
                thumbFailed.add(out.name)
                return null
            }
            val w = 480
            val h = maxOf(1, frame.height * w / frame.width)
            val scaled = Bitmap.createScaledBitmap(frame, w, h, true)
            FileOutputStream(out).use { scaled.compress(Bitmap.CompressFormat.JPEG, 72, it) }
            if (scaled !== frame) scaled.recycle()
            frame.recycle()
            return out
        } catch (_: Throwable) {
            thumbFailed.add(out.name)
            return null
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {
            }
        }
    }
}
