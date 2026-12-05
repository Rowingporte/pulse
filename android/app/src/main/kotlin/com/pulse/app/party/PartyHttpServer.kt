package com.pulse.app.party

import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

private const val MAX_BODY = 4096
private const val MAX_LINE = 4096
private const val MAX_HEADERS = 60
private const val TIMEOUT_MS = 15_000

data class Found(val id: String, val title: String, val artist: String)
data class Queued(val title: String, val artist: String, val by: String)

interface PartyBackend {
    fun search(client: String, query: String): Result<List<Found>>
    fun add(client: String, name: String, trackId: String): String
    fun state(): Pair<Found?, List<Queued>>
}

class PartyHttpServer(private val host: InetAddress, private val page: String, private val backend: PartyBackend) {
    private val token = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val socket = ServerSocket(0, 50, host)
    private val workers = ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, ArrayBlockingQueue(32))
    val url = "http://${host.hostAddress}:${socket.localPort}/$token"

    fun start() {
        thread(isDaemon = true, name = "party-http") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                runCatching { workers.execute { client.use { runCatching { serve(it) } } } }.onFailure { client.close() }
            }
        }
    }

    fun stop() {
        runCatching { socket.close() }
        workers.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.soTimeout = TIMEOUT_MS
        val input = BufferedInputStream(client.getInputStream())
        val request = readLine(input)?.split(" ") ?: return
        if (request.size < 2) return
        var length = 0
        for (i in 0 until MAX_HEADERS) {
            val header = readLine(input) ?: return
            if (header.isEmpty()) break
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: -1
        }
        val method = request[0]
        val path = request[1].substringBefore('?')
        val prefix = "/$token"
        if (path != prefix && !path.startsWith("$prefix/")) return reply(client, 404, error("introuvable"))
        val route = path.removePrefix(prefix).trim('/')
        val who = client.inetAddress.hostAddress.orEmpty()
        when {
            method == "GET" && route == "" -> reply(client, 200, page, "text/html; charset=utf-8")
            method == "GET" && route == "api/state" -> reply(client, 200, stateJson())
            method == "GET" && route == "api/search" -> reply(client, 200, searchJson(who, queryParam(request[1], "q")))
            method == "POST" && route == "api/add" -> add(client, input, length, who)
            else -> reply(client, 404, error("introuvable"))
        }
    }

    private fun add(client: Socket, input: InputStream, length: Int, who: String) {
        if (length !in 1..MAX_BODY) return reply(client, 400, error("demande invalide"))
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return
            read += n
        }
        val data = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
        val id = data?.optString("id").orEmpty()
        if (data == null || id.isEmpty()) return reply(client, 400, error("demande invalide"))
        val name = data.optString("name").trim().take(20).ifEmpty { "Invité" }
        reply(client, 200, error(backend.add(who, name, id)))
    }

    private fun searchJson(who: String, query: String): String {
        if (query.isBlank()) return JSONObject().put("tracks", JSONArray()).toString()
        return backend.search(who, query.trim().take(100)).fold(
            onSuccess = { found -> JSONObject().put("tracks", JSONArray(found.map { JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist) })).toString() },
            onFailure = { error(it.message ?: "Recherche impossible") },
        )
    }

    private fun stateJson(): String {
        val (now, queue) = backend.state()
        return JSONObject()
            .put("now", now?.let { JSONObject().put("title", it.title).put("artist", it.artist) } ?: JSONObject.NULL)
            .put("queue", JSONArray(queue.map { JSONObject().put("title", it.title).put("artist", it.artist).put("by", it.by) }))
            .toString()
    }

    private fun error(message: String) = JSONObject().put("error", message).toString()

    private fun queryParam(target: String, key: String): String =
        target.substringAfter('?', "").split('&').firstOrNull { it.substringBefore('=') == key }
            ?.let { runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrNull() }.orEmpty()

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (line.length <= MAX_LINE) {
            val c = input.read()
            if (c < 0) return null
            if (c == '\n'.code) return line.toString().trimEnd('\r')
            line.append(c.toChar())
        }
        return null
    }

    private fun reply(client: Socket, code: Int, body: String, type: String = "application/json") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val status = if (code == 200) "OK" else "Error"
        client.getOutputStream().apply {
            write("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }
}
