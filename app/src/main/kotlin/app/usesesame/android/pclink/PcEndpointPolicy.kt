package app.usesesame.android.pclink

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

object PcEndpointPolicy {
    fun parse(host: String, port: String, scope: String? = null, allowLoopback: Boolean = false): PcEndpoint {
        val trimmedHost = host.trim()
        val portNumber = port.trim().toIntOrNull() ?: throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        if (portNumber !in 1..65535) throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        val withoutBrackets = trimmedHost.removePrefix("[").removeSuffix("]")
        val zoneSplit = withoutBrackets.split('%', limit = 2)
        val address = zoneSplit[0]
        val zone = when {
            zoneSplit.size == 2 -> zoneSplit[1]
            scope != null && scope.isNotBlank() -> scope.trim()
            else -> null
        }
        val resolved = resolveLiteral(address, zone, allowLoopback)
        val normalized = when (resolved) {
            is Inet6Address -> address.lowercase()
            else -> address
        }
        return PcEndpoint(normalized, portNumber, if (resolved is Inet6Address) zone else null)
    }

    fun validate(endpoint: PcEndpoint, allowLoopback: Boolean = false): InetAddress {
        if (endpoint.port !in 1..65535) throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        return resolveLiteral(endpoint.host, endpoint.scope, allowLoopback)
    }

    fun resolve(endpoint: PcEndpoint, allowLoopback: Boolean = false): InetAddress {
        val address = validate(endpoint, allowLoopback)
        if (address is Inet6Address && !address.isAnyLocalAddress && address.scopeId == 0) {
            val scope = endpoint.scope
            if (scope != null && scope.isNotBlank()) {
                val index = scopeIndex(scope)
                return Inet6Address.getByAddress(null, address.address, index)
            }
        }
        return address
    }

    private fun resolveLiteral(host: String, scope: String?, allowLoopback: Boolean): InetAddress {
        if (host.isEmpty()) throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        if (!isLiteral(host)) throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        val address = try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        }
        if (address.isMulticastAddress || address.isAnyLocalAddress) {
            throw PcLinkException(PcLinkErrorKind.PublicEndpoint)
        }
        if (address.isLoopbackAddress && !allowLoopback) throw PcLinkException(PcLinkErrorKind.PublicEndpoint)
        when (address) {
            is Inet4Address -> if (!isPrivateV4(address.address) && !address.isLoopbackAddress) {
                throw PcLinkException(PcLinkErrorKind.PublicEndpoint)
            }
            is Inet6Address -> {
                if (isMappedV4(address.address) || !isPrivateV6(address.address)) {
                    if (!address.isLoopbackAddress) throw PcLinkException(PcLinkErrorKind.PublicEndpoint)
                }
            }
            else -> throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        }
        if (scope != null && scope.isNotBlank() && address !is Inet6Address) {
            throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
        }
        return address
    }

    fun isLiteralHost(host: String): Boolean = isLiteral(host.removePrefix("[").removeSuffix("]").substringBefore('%'))

    private fun isLiteral(host: String): Boolean {
        if (host.contains(':')) {
            return host.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        }
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    private fun isPrivateV4(bytes: ByteArray): Boolean {
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return first == 10 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            (first == 169 && second == 254)
    }

    private fun isPrivateV6(bytes: ByteArray): Boolean {
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return (first and 0xfe) == 0xfc || (first == 0xfe && (second and 0xc0) == 0x80)
    }

    private fun isMappedV4(bytes: ByteArray): Boolean {
        for (index in 0 until 10) if (bytes[index].toInt() != 0) return false
        return bytes[10].toInt() == 0xff && bytes[11].toInt() == 0xff
    }

    private fun scopeIndex(scope: String): Int {
        scope.toIntOrNull()?.let { if (it >= 0) return it }
        return NetworkInterface.getByName(scope)?.index
            ?: throw PcLinkException(PcLinkErrorKind.InvalidEndpoint)
    }
}
