package app.usesesame.android.vault

import uniffi.sesame_mobile.VaultSession

internal class RustAttachmentOps(private val session: VaultSession) : AttachmentOps {
    override fun documentAttachments(id: String): List<DocumentAttachment> = guarded {
        session.documentAttachments(id).map { DocumentAttachment(it.id, it.filename, it.contentType, it.sizeBytes) }
    }

    override fun addDocumentAttachment(id: String, revision: UInt, filename: String, contentType: String, content: ByteArray) {
        guarded { session.addDocumentAttachment(id, revision, filename, contentType, content) }
    }

    override fun removeDocumentAttachment(id: String, attachmentId: String, revision: UInt) {
        guarded { session.removeDocumentAttachment(id, attachmentId, revision) }
    }

    override fun readDocumentAttachment(id: String, attachmentId: String, revision: UInt): ByteArray = guarded {
        session.readDocumentAttachment(id, attachmentId, revision)
    }
}
