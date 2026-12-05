package com.pulse.app.data.lan

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * mDNS lookup of Pulse Desktop (`_pulse._tcp`). Runs only on demand and stops after [timeoutMs]:
 * no background discovery, so it costs no battery while idle.
 */
object NsdDiscovery {
    @Suppress("DEPRECATION")
    suspend fun discover(context: Context, timeoutMs: Long = 4000, stopAfterFirst: Boolean = false): List<PcAddress> {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val found = java.util.concurrent.CopyOnWriteArrayList<PcAddress>()
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { first.complete(Unit) }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, code: Int) {}
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        val host = i.host?.hostAddress ?: return
                        val attrs = i.attributes
                        fun a(k: String) = attrs[k]?.toString(Charsets.UTF_8).orEmpty()
                        found += PcAddress(host, i.port, a("name").ifEmpty { i.serviceName }, a("fp"), a("id"), parseCandidates(a("ips"), host))
                        if (stopAfterFirst) first.complete(Unit)
                    }
                })
            }
        }
        return try {
            nsd.discoverServices("_pulse._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            withTimeoutOrNull(timeoutMs) { if (stopAfterFirst) first.await() else kotlinx.coroutines.delay(timeoutMs) }
            found.distinctBy { it.host to it.port }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }
}
