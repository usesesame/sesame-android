package app.usesesame.android.vault

data class DocumentAttachment(val id: String, val filename: String, val contentType: String, val sizeBytes: ULong)

interface AttachmentOps {
    fun documentAttachments(id: String): List<DocumentAttachment> = throw VaultException(VaultErrorKind.Internal)
    fun addDocumentAttachment(id: String, revision: UInt, filename: String, contentType: String, content: ByteArray) {
        throw VaultException(VaultErrorKind.Internal)
    }
    fun removeDocumentAttachment(id: String, attachmentId: String, revision: UInt) {
        throw VaultException(VaultErrorKind.Internal)
    }
    fun readDocumentAttachment(id: String, attachmentId: String, revision: UInt): ByteArray =
        throw VaultException(VaultErrorKind.Internal)
}
