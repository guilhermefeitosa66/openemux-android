package com.openemux.mobile.data

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A buildbot on 127.0.0.1 for the update tests (issue 1361): serves [files] by path, answers `Range: bytes=-N` with
 * a 206 unless [ignoreRanges], HEAD with the size, [failing] paths with a 500. [requests] records "METHOD path range".
 */
class FakeBuildbot : AutoCloseable {
    val files = mutableMapOf<String, ByteArray>()
    val failing = mutableSetOf<String>()
    /** Paths answered with a 429 carrying this `Retry-After` (issue 1423). */
    val rateLimited = mutableMapOf<String, String>()
    /** Paths whose HEAD alone fails (404). */
    val noHead = mutableSetOf<String>()
    var ignoreRanges = false
    /** Called before a whole file is sent; a test can block here to cancel a download midway. */
    var beforeBody: (String) -> Unit = {}
    /** Bytes per write and pause between writes of a whole file, to make a download slow. */
    var slowChunk = 0
    val requests = CopyOnWriteArrayList<String>()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val path = ex.requestURI.path
            val range = ex.requestHeaders.getFirst("Range")
            requests += "${ex.requestMethod} $path ${range ?: ""}".trim()
            val body = files[path]
            when {
                path in failing -> { ex.sendResponseHeaders(500, -1); ex.close() }
                path in rateLimited -> {
                    ex.responseHeaders.add("Retry-After", rateLimited.getValue(path))
                    ex.sendResponseHeaders(429, -1)
                    ex.close()
                }
                body == null || (ex.requestMethod == "HEAD" && path in noHead) -> { ex.sendResponseHeaders(404, -1); ex.close() }
                ex.requestMethod == "HEAD" -> {
                    ex.responseHeaders.add("Content-Length", body.size.toString())
                    ex.sendResponseHeaders(200, -1)
                    ex.close()
                }
                range != null && !ignoreRanges -> {
                    val n = range.removePrefix("bytes=-").toInt().coerceAtMost(body.size)
                    ex.responseHeaders.add("Content-Range", "bytes ${body.size - n}-${body.size - 1}/${body.size}")
                    ex.sendResponseHeaders(206, n.toLong())
                    ex.responseBody.use { it.write(body, body.size - n, n) }
                }
                else -> {
                    beforeBody(path)
                    ex.sendResponseHeaders(200, body.size.toLong())
                    try {
                        ex.responseBody.use { out ->
                            if (slowChunk <= 0) out.write(body) else {
                                var at = 0
                                while (at < body.size) {
                                    val n = minOf(slowChunk, body.size - at)
                                    out.write(body, at, n)
                                    out.flush()
                                    at += n
                                    Thread.sleep(20)
                                }
                            }
                        }
                    } catch (_: java.io.IOException) {
                        // The client went away (a cancelled download).
                    }
                }
            }
        }
        start()
    }

    val base = "http://127.0.0.1:${server.address.port}"

    /** Whole-file downloads made so far. */
    fun downloads() = requests.count { it.startsWith("GET ") && !it.contains("bytes=") && !it.endsWith(".index-extended") }

    override fun close() = server.stop(0)

    companion object {
        /** A zip of [entries] (name to content; a name ending in / is a folder), with an optional [comment]. */
        fun zip(entries: Map<String, ByteArray>, comment: String? = null): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                for ((name, data) in entries) {
                    z.putNextEntry(ZipEntry(name))
                    if (!name.endsWith("/")) z.write(data)
                    z.closeEntry()
                }
                if (comment != null) z.setComment(comment)
            }
            return out.toByteArray()
        }

        fun crc(data: ByteArray) = java.util.zip.CRC32().apply { update(data) }.value
    }
}
