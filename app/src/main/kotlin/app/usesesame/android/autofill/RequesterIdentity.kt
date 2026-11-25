package app.usesesame.android.autofill

import android.app.assist.AssistStructure
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.usesesame.android.vault.FillTarget
import java.security.MessageDigest

enum class RefusalReason {
    NoPackage,
    OwnPackage,
    UnknownPackage,
    NoSigningCertificate,
}

data class WebSite(val origin: String, val host: String)

class Requester(
    val target: FillTarget,
    val label: String,
    val site: WebSite? = null,
)

sealed interface RequesterResult {
    data class Allowed(val requester: Requester) : RequesterResult
    data class Refused(val reason: RefusalReason) : RequesterResult
}

object RequesterRules {
    private const val MAX_PACKAGE_NAME_LENGTH = 255
    private const val MAX_LABEL_LENGTH = 64
    private val packageNamePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun toLowerHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            out.append(digits[value ushr 4]).append(digits[value and 0x0f])
        }
        return out.toString()
    }

    fun sha256Hex(certificate: ByteArray): String =
        toLowerHex(MessageDigest.getInstance("SHA-256").digest(certificate))

    fun refusalFor(packageName: String?, ownPackage: String): RefusalReason? = when {
        packageName.isNullOrEmpty() -> RefusalReason.NoPackage
        packageName.length > MAX_PACKAGE_NAME_LENGTH -> RefusalReason.NoPackage
        !packageNamePattern.matches(packageName) -> RefusalReason.NoPackage
        packageName == ownPackage -> RefusalReason.OwnPackage
        else -> null
    }

    private const val MONGOLIAN_VOWEL_SEPARATOR = 0x180e
    private val hiddenTypes = setOf(
        Character.CONTROL.toInt(),
        Character.FORMAT.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(),
    )

    fun displayText(raw: String): String {
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val codePoint = raw.codePointAt(index)
            index += Character.charCount(codePoint)
            if (codePoint != MONGOLIAN_VOWEL_SEPARATOR && Character.getType(codePoint) !in hiddenTypes) {
                out.appendCodePoint(codePoint)
            }
        }
        return out.toString()
    }

    fun displayLabel(rawLabel: String, packageName: String): String {
        val cleaned = displayText(rawLabel).trim().take(MAX_LABEL_LENGTH)
        return cleaned.ifEmpty { packageName }
    }

    fun currentSignerDigests(
        hasMultipleSigners: Boolean,
        contentsSigners: List<ByteArray>?,
        certificateHistory: List<ByteArray>?,
    ): List<String>? {
        val current = if (hasMultipleSigners) {
            contentsSigners
        } else {
            certificateHistory?.lastOrNull()?.let { listOf(it) }
        }
        if (current.isNullOrEmpty()) return null
        return current.map(::sha256Hex).distinct().sorted()
    }
}

class RequesterResolver(private val context: Context) {
    fun resolve(structure: AssistStructure): RequesterResult {
        val packageName = structure.activityComponent?.packageName
        RequesterRules.refusalFor(packageName, context.packageName)?.let {
            return RequesterResult.Refused(it)
        }
        val name = packageName ?: return RequesterResult.Refused(RefusalReason.NoPackage)
        val manager = context.packageManager
        val info = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.getPackageInfo(
                    name,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                manager.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            return RequesterResult.Refused(RefusalReason.UnknownPackage)
        }
        if (info.packageName != name) return RequesterResult.Refused(RefusalReason.UnknownPackage)
        val signing = info.signingInfo
            ?: return RequesterResult.Refused(RefusalReason.NoSigningCertificate)
        val digests = RequesterRules.currentSignerDigests(
            hasMultipleSigners = signing.hasMultipleSigners(),
            contentsSigners = signing.apkContentsSigners?.map { it.toByteArray() },
            certificateHistory = signing.signingCertificateHistory?.map { it.toByteArray() },
        ) ?: return RequesterResult.Refused(RefusalReason.NoSigningCertificate)
        val label = info.applicationInfo?.let { manager.getApplicationLabel(it).toString() }.orEmpty()
        return RequesterResult.Allowed(
            Requester(FillTarget(name, digests), RequesterRules.displayLabel(label, name)),
        )
    }
}
