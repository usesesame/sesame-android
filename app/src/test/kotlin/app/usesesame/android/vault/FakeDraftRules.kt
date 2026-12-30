package app.usesesame.android.vault

private val standardTexts: Map<ItemKind, Map<String, Int>> = mapOf(
    ItemKind.Identity to mapOf(
        "fullName" to 256, "email" to 320, "phone" to 64, "addressLine1" to 256, "addressLine2" to 256,
        "city" to 128, "region" to 128, "postalCode" to 32, "country" to 128,
    ),
    ItemKind.Card to mapOf(
        "cardholderName" to 256, "expiryMonth" to 8, "expiryYear" to 8, "brand" to 64, "notes" to 4_000,
    ),
    ItemKind.WifiNetwork to mapOf("ssid" to 64, "securityType" to 32, "notes" to 4_000),
    ItemKind.SshKey to mapOf("keyType" to 32, "publicKey" to 4_000, "notes" to 4_000),
    ItemKind.SoftwareLicense to mapOf(
        "productName" to 256, "purchasedFrom" to 256, "purchaseDate" to 32, "notes" to 4_000,
    ),
    ItemKind.Document to mapOf(
        "documentType" to 64, "issuingAuthority" to 256, "issueDate" to 32, "expiryDate" to 32, "notes" to 4_000,
    ),
)

private val standardSecrets: Map<ItemKind, Map<String, Int>> = mapOf(
    ItemKind.Identity to emptyMap(),
    ItemKind.Card to mapOf("number" to 32, "securityCode" to 8),
    ItemKind.WifiNetwork to mapOf("password" to 256),
    ItemKind.SshKey to mapOf("privateKey" to 16_000, "passphrase" to 256),
    ItemKind.SoftwareLicense to mapOf("licenseKey" to 512),
    ItemKind.Document to mapOf("documentNumber" to 128),
)

private val loginFields = setOf(
    "url", "urls", "username", "email", "notes", "recoveryEmail", "recoveryPhone", "recoveryNotApplicable",
    "matchRule",
)

private fun refuse(reason: ValidationReason, key: String): Nothing =
    throw VaultException(VaultErrorKind.Validation, reason = reason, fieldKey = key)

private fun checkedFields(draft: ItemDraft, accepts: (String) -> Boolean, repeatable: Set<String> = emptySet()) {
    if (draft.fields.size > 1_000) refuse(ValidationReason.TooMany, "fields")
    draft.fields.forEachIndexed { position, field ->
        if (!accepts(field.key)) refuse(ValidationReason.Unknown, "fields")
        val repeats = field.key in repeatable
        if (!repeats && draft.fields.take(position).any { it.key == field.key }) {
            refuse(ValidationReason.Duplicate, "fields")
        }
    }
}

private fun checkedSecrets(draft: ItemDraft, accepts: (String) -> Boolean) {
    draft.secrets.forEachIndexed { position, secret ->
        if (!accepts(secret.key)) refuse(ValidationReason.Unknown, "secrets")
        if (draft.secrets.take(position).any { it.key == secret.key }) refuse(ValidationReason.Duplicate, "secrets")
    }
}

private fun isHttp(url: String) = url.startsWith("http://") || url.startsWith("https://")

private fun validTotp(bytes: ByteArray): Boolean {
    val text = String(bytes, Charsets.UTF_8).trim()
    if (text.isEmpty()) return true
    if (text.startsWith("otpauth://")) return true
    return text.replace(" ", "").uppercase().let { it.length >= 8 && it.all { c -> c in 'A'..'Z' || c in '2'..'7' || c == '=' } }
}

private fun valueOf(draft: ItemDraft, key: String) = draft.fields.firstOrNull { it.key == key }?.value.orEmpty()

private fun secretLength(secret: DraftSecret): Int = secret.value?.let { String(it, Charsets.UTF_8).length } ?: 0

internal fun checkDraft(draft: ItemDraft) {
    val title = draft.title.trim()
    if (title.isEmpty()) refuse(ValidationReason.Required, "title")
    if (title.length > 160) refuse(ValidationReason.TooLong, "title")
    if (draft.tags.any { it.length > 64 }) refuse(ValidationReason.TooLong, "tags")
    when (draft.kind) {
        ItemKind.Login -> checkLogin(draft)
        ItemKind.SecureNote -> checkNote(draft)
        ItemKind.CustomRecord -> checkCustom(draft)
        else -> checkStandard(draft)
    }
}

private fun checkLogin(draft: ItemDraft) {
    checkedFields(draft, { it in loginFields }, setOf("urls"))
    checkedSecrets(draft) { it == "password" || it == "backupCodes" }
    val flag = valueOf(draft, "recoveryNotApplicable")
    if (flag.isNotEmpty() && flag != "true" && flag != "false") refuse(ValidationReason.Invalid, "recoveryNotApplicable")
    val url = valueOf(draft, "url")
    if (url.isNotEmpty() && !isHttp(url)) refuse(ValidationReason.Invalid, "url")
    if (draft.fields.filter { it.key == "urls" }.any { !isHttp(it.value) }) refuse(ValidationReason.Invalid, "urls")
    if (draft.totp?.let(::validTotp) == false) refuse(ValidationReason.Invalid, "totp")
}

private fun checkStandard(draft: ItemDraft) {
    val texts = standardTexts.getValue(draft.kind)
    val secrets = standardSecrets.getValue(draft.kind)
    if (draft.totp != null) refuse(ValidationReason.Unknown, "totp")
    checkedFields(draft, { it in texts })
    draft.fields.forEach { if (it.value.length > texts.getValue(it.key)) refuse(ValidationReason.TooLong, it.key) }
    checkedSecrets(draft) { it in secrets }
    draft.secrets.forEach { if (secretLength(it) > secrets.getValue(it.key)) refuse(ValidationReason.TooLong, it.key) }
}

private fun checkNote(draft: ItemDraft) {
    if (draft.totp != null) refuse(ValidationReason.Unknown, "totp")
    checkedFields(draft, { it == "content" || it == "locked" })
    val locked = valueOf(draft, "locked") == "true"
    if (locked && draft.fields.any { it.key == "content" }) refuse(ValidationReason.Unknown, "content")
    checkedSecrets(draft) { locked && it == "content" }
    if (!locked && valueOf(draft, "content").length > 20_000) refuse(ValidationReason.TooLong, "content")
}

private val customFieldKey = Regex("field:(\\d+):(label|kind|value)")
private val customSecretKey = Regex("field:(\\d+)(?:<-(\\d+))?")

private fun checkCustom(draft: ItemDraft) {
    if (draft.totp != null) refuse(ValidationReason.Unknown, "totp")
    checkedFields(draft, { it == "notes" || customFieldKey.matches(it) })
    if (valueOf(draft, "notes").length > 4_000) refuse(ValidationReason.TooLong, "notes")
    val indexes = draft.fields.mapNotNull { customFieldKey.matchEntire(it.key)?.groupValues?.get(1)?.toInt() }
        .toSortedSet()
    if (indexes.size > 50) refuse(ValidationReason.TooMany, "fields")
    if (indexes.toList() != (0 until indexes.size).toList()) refuse(ValidationReason.Invalid, "fields")
    val kinds = indexes.map { index ->
        val label = valueOf(draft, "field:$index:label").trim()
        if (label.isEmpty()) refuse(ValidationReason.Required, "field:$index:label")
        if (label.length > 160) refuse(ValidationReason.TooLong, "field:$index:label")
        val kind = valueOf(draft, "field:$index:kind").takeIf { it in setOf("text", "secret", "date") } ?: "text"
        if (kind == "secret" && draft.fields.any { it.key == "field:$index:value" }) {
            refuse(ValidationReason.Unknown, "field:$index:value")
        }
        if (valueOf(draft, "field:$index:value").length > 4_000) refuse(ValidationReason.TooLong, "field:$index:value")
        kind
    }
    val targets = mutableSetOf<Int>()
    draft.secrets.forEach { secret ->
        val match = customSecretKey.matchEntire(secret.key) ?: refuse(ValidationReason.Unknown, "secrets")
        val target = match.groupValues[1].toInt()
        if (kinds.getOrNull(target) != "secret") refuse(ValidationReason.Unknown, "secrets")
        if (!targets.add(target)) refuse(ValidationReason.Duplicate, "secrets")
        if (secretLength(secret) > 4_000) refuse(ValidationReason.TooLong, secret.key)
    }
}
