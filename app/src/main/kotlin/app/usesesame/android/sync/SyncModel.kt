package app.usesesame.android.sync

import uniffi.sesame_mobile.SyncOutcome

enum class SyncErrorKind {
    NotConfigured,
    NotEnrolled,
    IdentityLost,
    Locked,
    InvalidInput,
    VaultChanged,
    Offline,
    ServerRefused,
    Incompatible,
    Fork,
    Cancelled,
    StorageFailed,
    Internal,
    Busy,
    Stale,
    TryLater,
    TooLarge,
    LinkEnded,
    LinkNotSaved,
    OtherVault,
    KeyChangeUnfinished,
    OtherKey,
    SyncedDataUnopenable,
    KeysUnusable,
    HistoryNotKept,
    JoinOvertaken,
}

class SyncException(
    val kind: SyncErrorKind,
    cause: Throwable? = null,
) : Exception(kind.name, cause)

enum class SyncBlocker {
    None,
    Conflict,
    NeedsNewKey,
    IdentityLost,
    Removed,
    OtherVault,
    OtherKey,
    KeysUnusable,
    HistoryNotKept,
}

data class SyncOverview(
    val configured: Boolean,
    val joined: Boolean,
    val identityPresent: Boolean,
    val official: Boolean,
    val serverAddress: String?,
    val serverName: String?,
    val serverFingerprint: String?,
    val connectionState: String,
    val deviceName: String?,
    val syncAvailable: Boolean,
    val blocker: SyncBlocker,
    val phoneItemCount: Int? = null,
)

data class SyncRunSummary(
    val outcome: SyncOutcome,
    val revision: ULong,
    val deviceCount: Int,
    val lastConfirmedAt: ULong?,
    val peerConfirmedAt: ULong?,
    val retryAfterSecs: ULong? = null,
)

data class SyncAuthorityToken(
    val generation: Long,
    val sessionEpoch: Long,
)

class SyncAuthority(
    private val sessionEpoch: () -> Long,
) {
    private val monitor = Any()
    private var generation = 0L

    fun snapshot(): SyncAuthorityToken {
        val epoch = sessionEpoch()
        return synchronized(monitor) { SyncAuthorityToken(generation, epoch) }
    }

    fun invalidate() {
        synchronized(monitor) { generation += 1 }
    }

    fun isCurrent(token: SyncAuthorityToken): Boolean {
        val epoch = sessionEpoch()
        return synchronized(monitor) {
            token.generation == generation && token.sessionEpoch == epoch
        }
    }

    fun requireCurrent(token: SyncAuthorityToken) {
        val epoch = sessionEpoch()
        synchronized(monitor) {
            if (token.generation != generation || token.sessionEpoch != epoch) {
                throw SyncException(SyncErrorKind.Stale)
            }
        }
    }

    fun requireCurrentGeneration(token: SyncAuthorityToken) {
        synchronized(monitor) {
            if (token.generation != generation) throw SyncException(SyncErrorKind.Stale)
        }
    }
}

fun SyncOutcome.blocker(): SyncBlocker = when (this) {
    SyncOutcome.CONFLICT -> SyncBlocker.Conflict
    SyncOutcome.NEEDS_NEW_KEY -> SyncBlocker.NeedsNewKey
    SyncOutcome.IDENTITY_LOST -> SyncBlocker.IdentityLost
    SyncOutcome.LEFT_OR_REMOVED -> SyncBlocker.Removed
    SyncOutcome.OTHER_VAULT -> SyncBlocker.OtherVault
    SyncOutcome.OTHER_KEY -> SyncBlocker.OtherKey
    SyncOutcome.KEYS_UNUSABLE -> SyncBlocker.KeysUnusable
    SyncOutcome.HISTORY_NOT_KEPT -> SyncBlocker.HistoryNotKept
    else -> SyncBlocker.None
}

fun Throwable.toSyncErrorKind(): SyncErrorKind = when (this) {
    is SyncException -> kind
    is uniffi.sesame_mobile.SyncFailure.NotConfigured -> SyncErrorKind.NotConfigured
    is uniffi.sesame_mobile.SyncFailure.NotEnrolled -> SyncErrorKind.NotEnrolled
    is uniffi.sesame_mobile.SyncFailure.IdentityLost -> SyncErrorKind.IdentityLost
    is uniffi.sesame_mobile.SyncFailure.Locked -> SyncErrorKind.Locked
    is uniffi.sesame_mobile.SyncFailure.InvalidInput -> SyncErrorKind.InvalidInput
    is uniffi.sesame_mobile.SyncFailure.VaultChanged -> SyncErrorKind.VaultChanged
    is uniffi.sesame_mobile.SyncFailure.Offline -> SyncErrorKind.Offline
    is uniffi.sesame_mobile.SyncFailure.ServerRefused -> SyncErrorKind.ServerRefused
    is uniffi.sesame_mobile.SyncFailure.Incompatible -> SyncErrorKind.Incompatible
    is uniffi.sesame_mobile.SyncFailure.Fork -> SyncErrorKind.Fork
    is uniffi.sesame_mobile.SyncFailure.Cancelled -> SyncErrorKind.Cancelled
    is uniffi.sesame_mobile.SyncFailure.StorageFailed -> SyncErrorKind.StorageFailed
    is uniffi.sesame_mobile.SyncFailure.Internal -> SyncErrorKind.Internal
    is uniffi.sesame_mobile.SyncFailure.TryLater -> SyncErrorKind.TryLater
    is uniffi.sesame_mobile.SyncFailure.TooLarge -> SyncErrorKind.TooLarge
    is uniffi.sesame_mobile.SyncFailure.LinkEnded -> SyncErrorKind.LinkEnded
    is uniffi.sesame_mobile.SyncFailure.LinkNotSaved -> SyncErrorKind.LinkNotSaved
    is uniffi.sesame_mobile.SyncFailure.OtherVault -> SyncErrorKind.OtherVault
    is uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished -> SyncErrorKind.KeyChangeUnfinished
    is uniffi.sesame_mobile.SyncFailure.OtherKey -> SyncErrorKind.OtherKey
    is uniffi.sesame_mobile.SyncFailure.SyncedDataUnopenable -> SyncErrorKind.SyncedDataUnopenable
    is uniffi.sesame_mobile.SyncFailure.KeysUnusable -> SyncErrorKind.KeysUnusable
    is uniffi.sesame_mobile.SyncFailure.HistoryNotKept -> SyncErrorKind.HistoryNotKept
    is uniffi.sesame_mobile.SyncFailure.JoinOvertaken -> SyncErrorKind.JoinOvertaken
    is app.usesesame.android.vault.VaultException ->
        if (kind == app.usesesame.android.vault.VaultErrorKind.Locked) {
            SyncErrorKind.Locked
        } else {
            SyncErrorKind.Internal
        }
    is IllegalStateException -> SyncErrorKind.Locked
    else -> SyncErrorKind.Internal
}
