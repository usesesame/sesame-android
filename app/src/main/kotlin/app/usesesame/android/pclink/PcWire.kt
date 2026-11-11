package app.usesesame.android.pclink

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal sealed interface PcJsonValue {
    data class Str(val value: String) : PcJsonValue

    data class Num(val value: Long) : PcJsonValue

    data class Bool(val value: Boolean) : PcJsonValue

    data object Null : PcJsonValue
}

internal object PcJson {
    fun encode(fields: List<Pair<String, Any>>): String {
        val out = StringBuilder()
        out.append('{')
        fields.forEachIndexed { index, (key, value) ->
            if (index > 0) out.append(',')
            appendString(out, key)
            out.append(':')
            when (value) {
                is String -> appendString(out, value)
                is Int -> out.append(value)
                is Long -> out.append(value)
                is Boolean -> out.append(if (value) "true" else "false")
                else -> throw IllegalArgumentException("unsupported value")
            }
        }
        out.append('}')
        return out.toString()
    }

    fun parseObject(text: String, allowed: Set<String>): Map<String, PcJsonValue> {
        val reader = Reader(text)
        val result = reader.readObject()
        reader.skipWhitespace()
        if (!reader.atEnd()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        result.keys.forEach {
            if (it !in allowed) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        return result
    }

    private fun appendString(out: StringBuilder, value: String) {
        out.append('"')
        value.forEach { character ->
            when (character) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    if (character.code < 0x20) {
                        out.append("\\u")
                        out.append(character.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(character)
                    }
                }
            }
        }
        out.append('"')
    }

    private class Reader(private val text: String) {
        private var index = 0

        fun atEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isJsonWhitespace()) index++
        }

        fun readObject(): Map<String, PcJsonValue> {
            val result = LinkedHashMap<String, PcJsonValue>()
            skipWhitespace()
            expect('{')
            skipWhitespace()
            if (peek() == '}') {
                index++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                if (result.containsKey(key)) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                skipWhitespace()
                expect(':')
                skipWhitespace()
                result[key] = readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return result
                    }
                    else -> throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                }
            }
        }

        private fun readValue(): PcJsonValue {
            skipWhitespace()
            return when (val character = peek()) {
                '"' -> PcJsonValue.Str(readString())
                't' -> {
                    expectLiteral("true")
                    PcJsonValue.Bool(true)
                }
                'f' -> {
                    expectLiteral("false")
                    PcJsonValue.Bool(false)
                }
                'n' -> {
                    expectLiteral("null")
                    PcJsonValue.Null
                }
                '-', in '0'..'9' -> PcJsonValue.Num(readNumber())
                else -> throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            }
        }

        private fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (atEnd()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                val character = text[index++]
                when (character) {
                    '"' -> return out.toString()
                    '\\' -> out.append(readEscape())
                    else -> {
                        if (character.code < 0x20) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                        out.append(character)
                    }
                }
            }
        }

        private fun readEscape(): Char {
            if (atEnd()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            return when (val escape = text[index++]) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> readUnicode()
                else -> throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            }
        }

        private fun readUnicode(): Char {
            if (index + 4 > text.length) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            var value = 0
            repeat(4) {
                val digit = text[index++].digitToIntOrNull(16)
                    ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                value = value * 16 + digit
            }
            return value.toChar()
        }

        private fun readNumber(): Long {
            val start = index
            if (peek() == '-') index++
            if (atEnd()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            if (peek() == '0') {
                index++
                if (!atEnd() && peek().isDigit()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            } else {
                if (!peek().isDigit()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                while (!atEnd() && peek().isDigit()) index++
            }
            if (!atEnd() && (peek() == '.' || peek() == 'e' || peek() == 'E')) {
                throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            }
            return text.substring(start, index).toLongOrNull()
                ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }

        private fun expectLiteral(literal: String) {
            if (index + literal.length > text.length) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            if (text.regionMatches(index, literal, 0, literal.length)) {
                index += literal.length
            } else {
                throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            }
        }

        private fun expect(character: Char) {
            if (atEnd() || text[index] != character) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            index++
        }

        private fun peek(): Char {
            if (atEnd()) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            return text[index]
        }
    }

    private fun Char.isJsonWhitespace(): Boolean =
        this == ' ' || this == '\t' || this == '\n' || this == '\r'
}

data class PcEnrollRequest(
    val enrollmentId: String,
    val code: String,
    val label: String,
    val phonePublicKey: String,
)

data class PcEnrollResponse(
    val enrollmentId: String,
    val state: String,
    val expiresAt: Long,
)

data class PcStatusRequest(
    val enrollmentId: String,
    val code: String,
)

data class PcStatusResponse(
    val state: String,
    val clientCertificate: String?,
    val clientCa: String?,
    val retrievalPort: Int?,
)

data class PcActivateRequest(val enrollmentId: String)

data class PcActivateResponse(
    val linkId: String,
    val vaultId: String,
    val vaultName: String,
    val state: String,
)

data class PcCommitRequest(val linkId: String)

data class PcCommitResponse(val state: String)

data class PcRevokeRequest(val linkId: String)

data class PcRevokeResponse(val state: String)

object PcWire {
    private const val MAX_CERTIFICATE_BYTES = 16 * 1024
    private const val MAX_PUBLIC_KEY_BYTES = 65
    private const val MAX_VAULT_NAME = 1024
    private const val MAX_LABEL_CODE_POINTS = 64
    private const val PAIRING_CODE_LENGTH = 10
    private const val PAIRING_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val identifierChars = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf('-', '_')

    fun randomIdentifier(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun isIdentifier(value: String): Boolean {
        if (value.length != 22) return false
        if (!value.all { it in identifierChars }) return false
        val decoded = runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull() ?: return false
        return decoded.size == 16 &&
            Base64.getUrlEncoder().withoutPadding().encodeToString(decoded) == value
    }

    fun requireIdentifier(value: String?): String {
        if (value == null || !isIdentifier(value)) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return value
    }

    fun isVaultId(value: String): Boolean =
        value.codePointCount(0, value.length) in 1..128 &&
            value.codePoints().noneMatch { Character.isISOControl(it) || it in 0xd800..0xdfff }

    fun requireVaultId(value: String?): String {
        if (value == null || !isVaultId(value)) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return value
    }

    fun requireFingerprint(value: String?): String {
        if (value == null || value.length != 64) throw PcLinkException(PcLinkErrorKind.InvalidPin)
        if (!value.all { it in '0'..'9' || it in 'a'..'f' }) throw PcLinkException(PcLinkErrorKind.InvalidPin)
        return value
    }

    fun requirePublicKey(value: String?): String {
        val key = value ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        val bytes = decodeBase64Url(key, MAX_PUBLIC_KEY_BYTES)
        if (bytes.size != 65 || bytes[0] != 0x04.toByte()) {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        return key
    }

    fun publicKey(publicPoint: ByteArray): String {
        if (publicPoint.size != 65 || publicPoint[0] != 0x04.toByte()) {
            throw PcLinkException(PcLinkErrorKind.KeyInvalidated)
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(publicPoint)
    }

    fun requireLabel(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) throw PcLinkException(PcLinkErrorKind.InvalidLabel)
        if (trimmed.codePointCount(0, trimmed.length) > MAX_LABEL_CODE_POINTS) {
            throw PcLinkException(PcLinkErrorKind.InvalidLabel)
        }
        if (trimmed.any { it.isISOControl() }) throw PcLinkException(PcLinkErrorKind.InvalidLabel)
        return trimmed
    }

    fun requirePairingCode(code: ByteArray): String {
        if (code.size != PAIRING_CODE_LENGTH) throw PcLinkException(PcLinkErrorKind.InvalidCode)
        val text = StringBuilder(PAIRING_CODE_LENGTH)
        code.forEach { byte ->
            val character = byte.toInt().toChar().uppercaseChar()
            if (character !in PAIRING_ALPHABET) throw PcLinkException(PcLinkErrorKind.InvalidCode)
            text.append(character)
        }
        return text.toString()
    }

    fun requirePort(value: Long?): Int {
        if (value == null || value < 1 || value > 65535) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return value.toInt()
    }

    fun requireVaultName(value: String?): String {
        if (value == null || value.isEmpty() || value.length > MAX_VAULT_NAME) {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        if (value.any { it.isISOControl() }) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return value
    }

    fun decodeCertificate(value: String?): ByteArray =
        decodeBase64Url(value ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse), MAX_CERTIFICATE_BYTES)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun encodeEnroll(request: PcEnrollRequest): String = boundedRequest(
        PcJson.encode(
            listOf(
                "v" to PC_LINK_VERSION,
                "enrollment_id" to request.enrollmentId,
                "code" to request.code,
                "label" to request.label,
                "phone_public_key" to request.phonePublicKey,
            ),
        ),
    )

    fun parseEnrollResponse(text: String): PcEnrollResponse {
        val fields = parse(text, setOf("v", "enrollment_id", "state", "expires_at"))
        requireVersion(fields)
        val state = requireState(fields, setOf("pending_confirmation"))
        return PcEnrollResponse(
            enrollmentId = requireIdentifier(fields.string("enrollment_id")),
            state = state,
            expiresAt = requireLong(fields, "expires_at"),
        )
    }

    fun encodeStatus(request: PcStatusRequest): String = boundedRequest(
        PcJson.encode(
            listOf(
                "v" to PC_LINK_VERSION,
                "enrollment_id" to request.enrollmentId,
                "code" to request.code,
            ),
        ),
    )

    fun parseStatusResponse(text: String): PcStatusResponse {
        val fields = parse(
            text,
            setOf("v", "state", "client_certificate", "client_ca", "retrieval_port"),
        )
        requireVersion(fields)
        val state = requireState(
            fields,
            setOf("pending_confirmation", "confirmed", "pending_commit", "active", "rejected", "expired"),
        )
        if (state != "confirmed") {
            if (fields.size != 2) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            return PcStatusResponse(state, null, null, null)
        }
        val certificate = fields.string("client_certificate")
        val ca = fields.string("client_ca")
        decodeCertificate(certificate)
        decodeCertificate(ca)
        return PcStatusResponse(
            state = state,
            clientCertificate = certificate,
            clientCa = ca,
            retrievalPort = requirePort(fields.number("retrieval_port")),
        )
    }

    fun encodeActivate(request: PcActivateRequest): String = boundedRequest(
        PcJson.encode(
            listOf(
                "v" to PC_LINK_VERSION,
                "enrollment_id" to request.enrollmentId,
            ),
        ),
    )

    fun parseActivateResponse(text: String): PcActivateResponse {
        val fields = parse(text, setOf("v", "link_id", "vault_id", "vault_name", "state"))
        requireVersion(fields)
        val state = requireState(fields, setOf("pending_commit"))
        return PcActivateResponse(
            linkId = requireIdentifier(fields.string("link_id")),
            vaultId = requireVaultId(fields.string("vault_id")),
            vaultName = requireVaultName(fields.string("vault_name")),
            state = state,
        )
    }

    fun encodeCommit(request: PcCommitRequest): String = boundedRequest(
        PcJson.encode(
            listOf(
                "v" to PC_LINK_VERSION,
                "link_id" to request.linkId,
            ),
        ),
    )

    fun parseCommitResponse(text: String): PcCommitResponse {
        val fields = parse(text, setOf("v", "state"))
        requireVersion(fields)
        return PcCommitResponse(requireState(fields, setOf("active")))
    }

    fun encodeRevoke(request: PcRevokeRequest): String = boundedRequest(
        PcJson.encode(
            listOf(
                "v" to PC_LINK_VERSION,
                "link_id" to request.linkId,
            ),
        ),
    )

    fun parseRevokeResponse(text: String): PcRevokeResponse {
        val fields = parse(text, setOf("v", "state"))
        requireVersion(fields)
        return PcRevokeResponse(requireState(fields, setOf("revoked")))
    }

    fun parseError(text: String): String {
        val fields = parse(text, setOf("v", "error"))
        requireVersion(fields)
        val error = fields.string("error")
        if (error.isEmpty() || error.length > 64) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (!error.all { it in 'a'..'z' || it == '_' }) {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        return error
    }

    private fun parse(text: String, allowed: Set<String>): Map<String, PcJsonValue> {
        if (text.length > PC_LINK_MAX_JSON_BYTES) throw PcLinkException(PcLinkErrorKind.ResponseTooLarge)
        return PcJson.parseObject(text, allowed)
    }

    private fun boundedRequest(text: String): String {
        if (text.toByteArray(Charsets.UTF_8).size > PC_LINK_MAX_REQUEST_BYTES) {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        return text
    }

    private fun requireVersion(fields: Map<String, PcJsonValue>) {
        val version = fields.number("v")
        if (version != PC_LINK_VERSION.toLong()) throw PcLinkException(PcLinkErrorKind.UnsupportedVersion)
    }

    private fun requireState(fields: Map<String, PcJsonValue>, allowed: Set<String>): String {
        val state = fields.string("state")
        if (state !in allowed) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return state
    }

    private fun requireLong(fields: Map<String, PcJsonValue>, key: String): Long =
        fields.number(key) ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)

    private fun Map<String, PcJsonValue>.string(key: String): String {
        val value = this[key] as? PcJsonValue.Str ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return value.value
    }

    private fun Map<String, PcJsonValue>.number(key: String): Long? =
        (this[key] as? PcJsonValue.Num)?.value

    private fun decodeBase64Url(value: String, maxBytes: Int): ByteArray {
        if (value.isEmpty() || value.length % 4 == 1) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (!value.all { it in identifierChars }) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        val decoded = try {
            Base64.getUrlDecoder().decode(value)
        } catch (_: IllegalArgumentException) {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        if (decoded.size > maxBytes) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (Base64.getUrlEncoder().withoutPadding().encodeToString(decoded) != value) {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        return decoded
    }
}
