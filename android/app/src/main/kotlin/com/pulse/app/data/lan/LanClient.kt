package com.pulse.app.data.lan

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.SourceException
import com.pulse.app.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A PC found on the network or typed in. */
data class PcAddress(
    val host: String, val port: Int, val name: String = "", val shortFp: String = "", val deviceId: String = "",
    /** Every address the PC announced (it may sit on a hotspot, a USB tether and a VPN at once): the phone tries each. */
    val candidates: List<String> = listOf(host),
)

/** Announced addresses in the PC's priority order, plus the one mDNS resolved, without duplicates. */
fun parseCandidates(txtIps: String, resolved: String): List<String> =
    (txtIps.split(",").map { it.trim() }.filter { it.isNotEmpty() } + resolved).distinct()

data class Hello(val name: String, val shortFp: String, val fingerprint: String)

/** HTTPS client for the Pulse Desktop link. Stateless: every call is a short request, nothing stays connected. */
class LanClient(private val base: OkHttpClient, private val settings: SettingsStore) {
    private val json = "application/json; charset=utf-8".toMediaType()

    private fun pairingClient(tls: PinnedTls) = tls.apply(
        base.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build(),
    )

    /**
     * First address of [candidates] that really answers as a Pulse Desktop (tried in parallel, 1.5 s each).
     * A single mDNS answer is not enough: the PC may announce a VPN or tether address this phone cannot reach.
     */
    suspend fun firstReachable(candidates: List<String>, port: Int): String? = withContext(Dispatchers.IO) {
        kotlinx.coroutines.coroutineScope {
            val probes = candidates.map { host ->
                async {
                    runCatching {
                        val tls = PinnedTls(null)
                        val c = tls.apply(base.newBuilder().connectTimeout(1500, TimeUnit.MILLISECONDS).readTimeout(2, TimeUnit.SECONDS).callTimeout(3, TimeUnit.SECONDS).build())
                        c.newCall(Request.Builder().url("https://$host:$port/hello").build()).execute().use { it.isSuccessful }
                    }.getOrDefault(false).let { ok -> if (ok) host else null }
                }
            }
            // keep the PC's priority order among the hosts that answered
            probes.awaitAll().filterNotNull().firstOrNull()
        }
    }

    /** Step 1 of pairing: read the PC's identity and certificate fingerprint (nothing secret is sent). */
    suspend fun hello(host: String, port: Int): Hello = withContext(Dispatchers.IO) {
        val tls = PinnedTls(null)
        try {
            pairingClient(tls).newCall(Request.Builder().url("https://$host:$port/hello").build()).execute().use { r ->
                val o = JSONObject(r.body?.string().orEmpty())
                if (o.optString("app") != "pulse-desktop") throw SourceException(ErrorKind.UNAVAILABLE, "Ce n'est pas un Pulse Desktop")
                val fp = tls.seen ?: throw SourceException(ErrorKind.UNKNOWN, "Certificat introuvable")
                Hello(o.optString("name", host), shortFingerprint(fp), fp)
            }
        } catch (e: IOException) {
            throw SourceException(ErrorKind.NETWORK, "PC injoignable ($host:$port) : même Wi-Fi ? liaison activée sur le PC ?", e)
        }
    }

    /** Step 2: send the code only to the certificate the user verified ([pinFp]). */
    suspend fun pair(host: String, port: Int, pinFp: String, code: String, deviceName: String): SettingsStore.Pairing = withContext(Dispatchers.IO) {
        val client = pairingClient(PinnedTls(pinFp))
        val body = JSONObject().put("code", code.trim()).put("deviceId", settings.deviceId()).put("name", deviceName)
        try {
            client.newCall(Request.Builder().url("https://$host:$port/pair").post(body.toString().toRequestBody(json)).build()).execute().use { r ->
                val o = JSONObject(r.body?.string().orEmpty())
                if (!r.isSuccessful) throw SourceException(ErrorKind.PERMISSION, o.optString("error", "Code refusé"))
                SettingsStore.Pairing(host, port, o.getString("token"), pinFp, o.optString("serverId"), o.optString("serverName", host))
            }
        } catch (e: IOException) {
            throw SourceException(ErrorKind.NETWORK, "Liaison impossible : ${e.message}", e)
        }
    }

    private fun authed(p: SettingsStore.Pairing, deviceId: String, timeoutS: Long = 10): OkHttpClient =
        PinnedTls(p.fingerprint).apply(
            base.newBuilder().connectTimeout(2500, TimeUnit.MILLISECONDS).readTimeout(timeoutS, TimeUnit.SECONDS).callTimeout(timeoutS + 5, TimeUnit.SECONDS).build(),
        ).newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer ${p.token}").header("X-Pulse-Device", deviceId).build())
        }.build()

    /** Authenticated JSON call. Throws [SourceException] with a user-facing message. */
    suspend fun call(p: SettingsStore.Pairing, method: String, path: String, body: JSONObject? = null, timeoutS: Long = 10): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://${p.host}:${p.port}$path")
            .method(method, if (method == "GET") null else (body ?: JSONObject()).toString().toRequestBody(json)).build()
        try {
            authed(p, settings.deviceId(), timeoutS).newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                val o = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
                when {
                    r.code == 401 -> throw SourceException(ErrorKind.PERMISSION, "Liaison révoquée : lie à nouveau le PC")
                    !r.isSuccessful -> throw SourceException(ErrorKind.UNKNOWN, o.optString("error", "Erreur ${r.code}"))
                    else -> o
                }
            }
        } catch (e: SourceException) {
            throw e
        } catch (e: javax.net.ssl.SSLException) {
            // The pinned fingerprint no longer matches: PC reinstalled / data reset, or someone is impersonating it.
            throw SourceException(ErrorKind.PERMISSION, "Le certificat du PC a changé : délie ce PC puis lie-le à nouveau (vérifie l'empreinte)", e)
        } catch (e: IOException) {
            throw SourceException(ErrorKind.NETWORK, "PC injoignable", e)
        }
    }

    /**
     * Server-Sent Events of the PC's player. Only open while the remote screen is visible: collecting
     * starts the connection, cancelling the collector closes it (no background socket, no battery cost).
     */
    fun events(p: SettingsStore.Pairing): Flow<JSONObject> = callbackFlow {
        val client = authed(p, settings.deviceId(), 3600).newBuilder().readTimeout(0, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
        val call = client.newCall(Request.Builder().url("https://${p.host}:${p.port}/events").build())
        val thread = Thread {
            try {
                call.execute().use { r ->
                    if (!r.isSuccessful) { close(SourceException(ErrorKind.PERMISSION, "Liaison refusée (${r.code})")); return@use }
                    val src = r.body!!.source()
                    while (!src.exhausted()) {
                        val line = src.readUtf8Line() ?: break
                        if (line.startsWith("data: ")) trySend(JSONObject(line.substring(6)))
                    }
                }
                close()
            } catch (e: Exception) {
                close(if (call.isCanceled()) null else SourceException(ErrorKind.NETWORK, "Connexion au PC perdue", e))
            }
        }.also { it.isDaemon = true; it.start() }
        awaitClose { call.cancel(); thread.interrupt() }
    }.flowOn(Dispatchers.IO)
}
