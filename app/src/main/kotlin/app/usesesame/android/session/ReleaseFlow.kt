package app.usesesame.android.session

import app.usesesame.android.vault.FillTarget
import app.usesesame.android.vault.ReleasedLogin
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

class ReleaseFlow(private val sessions: SessionHolder) {
    private val monitor = Any()
    private var pendingTicket: String? = null
    private var cancelled = false

    fun release(itemId: String, target: FillTarget): ReleasedLogin {
        throwIfCancelled()
        val ticket = sessions.withSession { it.beginRelease(itemId, target) }
        val stillWanted = synchronized(monitor) {
            if (cancelled) {
                false
            } else {
                pendingTicket = ticket
                true
            }
        }
        if (!stillWanted) {
            cancelTicket(ticket)
            throw VaultException(VaultErrorKind.ReleaseRefused)
        }
        val released = try {
            sessions.withSession { it.redeem(ticket, target) }
        } finally {
            synchronized(monitor) { pendingTicket = null }
        }
        if (synchronized(monitor) { cancelled }) {
            released.wipe()
            throw VaultException(VaultErrorKind.ReleaseRefused)
        }
        recordUse(itemId)
        return released
    }

    private fun recordUse(itemId: String) {
        runCatching { sessions.withSession { it.recordItemUse(itemId) } }
    }

    fun cancel() {
        val ticket = synchronized(monitor) {
            cancelled = true
            pendingTicket.also { pendingTicket = null }
        }
        ticket?.let { cancelTicket(it) }
    }

    private fun throwIfCancelled() {
        if (synchronized(monitor) { cancelled }) throw VaultException(VaultErrorKind.ReleaseRefused)
    }

    private fun cancelTicket(ticket: String) {
        runCatching { sessions.withSession { it.cancel(ticket) } }
    }
}
