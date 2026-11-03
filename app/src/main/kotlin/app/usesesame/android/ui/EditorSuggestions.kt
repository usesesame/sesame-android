package app.usesesame.android.ui

val wifiSecuritySuggestions = listOf("WPA3", "WPA2/WPA3", "WPA2", "WPA", "WEP", "Open")

fun detectSshKeyType(publicKey: CharSequence, privateKey: CharSequence): String? {
    val start = publicKey.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) publicKey.length else it }
    val prefixes = listOf(
        "sk-ssh-ed25519@openssh.com" to "ed25519-sk",
        "sk-ecdsa-sha2-nistp256@openssh.com" to "ecdsa-sk",
        "ssh-ed25519" to "ed25519",
        "ecdsa-sha2-" to "ecdsa",
        "ssh-rsa" to "rsa",
        "ssh-dss" to "dsa",
    )
    prefixes.firstOrNull { (prefix, _) -> publicKey.matchesAt(start, prefix) }?.let { return it.second }
    return listOf("RSA" to "rsa", "EC" to "ecdsa", "DSA" to "dsa")
        .firstOrNull { (header, _) -> privateKey.containsSequence("BEGIN $header PRIVATE KEY") }?.second
}

private fun CharSequence.matchesAt(start: Int, value: String): Boolean =
    start >= 0 && start + value.length <= length && value.indices.all { this[start + it] == value[it] }

private fun CharSequence.containsSequence(value: String): Boolean =
    (0..length - value.length).any { matchesAt(it, value) }
