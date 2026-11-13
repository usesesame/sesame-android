package app.usesesame.android.sync

import java.net.InetAddress
import java.net.MalformedURLException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.Locale

object SyncUrlPolicy {
    fun parse(rawUrl: String, allowLoopback: Boolean): URL {
        val uri = try {
            URI(rawUrl)
        } catch (_: URISyntaxException) {
            throw SyncHttpException.InvalidRequest("malformed url")
        }
        if (!uri.isAbsolute) throw SyncHttpException.InvalidRequest("url is not absolute")
        if (uri.rawUserInfo != null) throw SyncHttpException.InvalidRequest("url has credentials")
        if (uri.rawFragment != null) throw SyncHttpException.InvalidRequest("url has a fragment")
        val scheme = uri.scheme?.lowercase(Locale.US)
            ?: throw SyncHttpException.InvalidRequest("url has no scheme")
        if (scheme != "https" && scheme != "http") {
            throw SyncHttpException.InsecureUrl("url scheme is not https")
        }
        val host = uri.host ?: throw SyncHttpException.InvalidRequest("url has no host")
        if (host.isEmpty()) throw SyncHttpException.InvalidRequest("url has no host")
        val port = uri.port
        if (port != -1 && port !in 1..65535) throw SyncHttpException.InvalidRequest("url port is invalid")
        if (scheme == "http" && (!allowLoopback || !isLoopback(host))) {
            throw SyncHttpException.InsecureUrl("http is allowed only on loopback")
        }
        return try {
            uri.toURL()
        } catch (_: MalformedURLException) {
            throw SyncHttpException.InvalidRequest("malformed url")
        }
    }

    private fun isLoopback(host: String): Boolean {
        val bare = host.removePrefix("[").removeSuffix("]")
        if (bare.equals("localhost", ignoreCase = true)) return true
        if (bare.isEmpty() || bare.contains('%')) return false
        val literal = if (bare.contains(':')) {
            bare.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        } else {
            val parts = bare.split('.')
            parts.size == 4 && parts.all { part ->
                part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                    part.toIntOrNull()?.let { it in 0..255 } == true
            }
        }
        if (!literal) return false
        return try {
            InetAddress.getByName(bare).isLoopbackAddress
        } catch (_: Exception) {
            false
        }
    }
}
