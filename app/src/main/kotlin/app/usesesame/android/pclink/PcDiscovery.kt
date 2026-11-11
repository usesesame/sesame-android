package app.usesesame.android.pclink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AndroidPcDiscovery(context: Context) : PcDiscovery {
    private val manager = context.getSystemService(NsdManager::class.java)

    override fun discover(timeoutMs: Long): List<PcDiscoveredPc> {
        val nsd = manager ?: throw PcLinkException(PcLinkErrorKind.DiscoveryUnavailable)
        val results = ConcurrentHashMap<String, PcDiscoveredPc>()
        val latch = CountDownLatch(1)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.trimEnd('.') != PC_LINK_SERVICE_TYPE.trimEnd('.')) return
                runCatching {
                    nsd.resolveService(serviceInfo, resolveListener(results))
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                results.remove(serviceInfo.serviceName)
            }

            override fun onDiscoveryStopped(serviceType: String) {
                latch.countDown()
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                latch.countDown()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                latch.countDown()
            }
        }
        try {
            nsd.discoverServices(PC_LINK_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.DiscoveryUnavailable, error)
        }
        try {
            latch.await(timeoutMs.coerceAtLeast(1), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        return results.values.sortedBy { it.serviceName }
    }

    private fun resolveListener(results: MutableMap<String, PcDiscoveredPc>) = object : NsdManager.ResolveListener {
        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit

        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            runCatching {
                parse(serviceInfo)?.let { results[it.serviceName] = it }
            }
        }
    }

    private fun parse(info: NsdServiceInfo): PcDiscoveredPc? {
        val attributes = info.attributes ?: return null
        val version = attributes["v"]?.toString(Charsets.UTF_8) ?: return null
        if (version != PC_LINK_VERSION.toString()) return null
        val pin = attributes["pc"]?.toString(Charsets.UTF_8) ?: return null
        PcWire.requireFingerprint(pin)
        val pairingPort = attributes["pair"]?.toString(Charsets.UTF_8)?.toIntOrNull()?.let {
            if (it in 1..65535) it else null
        }
        val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else emptyList()
        val candidates = if (addresses.isNotEmpty()) {
            addresses
        } else {
            val host = info.host ?: return null
            val literal = host.hostAddress?.substringBefore('%') ?: return null
            if (!PcEndpointPolicy.isLiteralHost(literal)) return null
            listOf(host)
        }
        for (address in candidates) {
            val host = literal(address) ?: continue
            val scope = if (address is Inet6Address) scopeOf(address) else null
            val endpoint = runCatching {
                PcEndpointPolicy.parse(host, info.port.toString(), scope)
            }.getOrNull() ?: continue
            return PcDiscoveredPc(info.serviceName, endpoint, pairingPort, pin)
        }
        return null
    }

    private fun literal(address: InetAddress): String? =
        address.hostAddress?.substringBefore('%')?.takeIf { PcEndpointPolicy.isLiteralHost(it) }

    private fun scopeOf(address: Inet6Address): String? {
        if (!address.isLinkLocalAddress) return null
        return NetworkInterface.getByInetAddress(address)?.name
            ?: address.scopeId.takeIf { it > 0 }?.toString()
    }
}
