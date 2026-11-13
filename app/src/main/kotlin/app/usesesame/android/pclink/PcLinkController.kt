package app.usesesame.android.pclink

import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.ReplaceOutcome
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository

class PcLinkAuthority(
    private val sessionEpoch: () -> Long,
) {
    private val monitor = Any()
    private var generation = 0L
    private var blocked = false

    fun snapshot(): PcAuthority {
        val epoch = sessionEpoch()
        synchronized(monitor) {
            if (blocked) throw PcLinkException(PcLinkErrorKind.StaleAuthority)
            return PcAuthority(generation, epoch)
        }
    }

    fun invalidate() {
        synchronized(monitor) { generation += 1 }
    }

    fun beginForget() {
        synchronized(monitor) {
            if (blocked) throw PcLinkException(PcLinkErrorKind.StaleAuthority)
            blocked = true
            generation += 1
        }
    }

    fun endForget() {
        synchronized(monitor) { blocked = false }
    }

    fun isCurrent(authority: PcAuthority): Boolean {
        val epoch = sessionEpoch()
        return synchronized(monitor) {
            !blocked && authority.linkGeneration == generation && authority.sessionEpoch == epoch
        }
    }

    fun <T> withCurrentAtEpoch(authority: PcAuthority, epoch: Long, block: () -> T): T {
        synchronized(monitor) {
            if (blocked || authority.linkGeneration != generation || authority.sessionEpoch != epoch) {
                throw PcLinkException(PcLinkErrorKind.StaleAuthority)
            }
            return block()
        }
    }
}

class PcLinkController(
    private val store: PcLinkStore,
    private val keys: PcLinkKeys,
    private val transport: PcLinkTransport,
    private val discovery: PcDiscovery,
    private val candidates: PcCandidateStore,
    private val sessions: SessionHolder,
    private val repository: VaultRepository,
    private val authority: PcLinkAuthority,
    private val elapsed: () -> Long,
    private val wallClock: () -> Long,
    private val maxSnapshotBytes: Long = PC_LINK_MAX_SNAPSHOT_BYTES,
) {
    fun load(): PcLinkLoad {
        val loaded = store.load()
        return when (loaded) {
            PcLinkLoad.None -> {
                val anyKey = try {
                    keys.hasAnySigningKey()
                } catch (_: Exception) {
                    return PcLinkLoad.Broken(PcLinkBrokenReason.InvalidatedKey)
                }
                if (anyKey) PcLinkLoad.Broken(PcLinkBrokenReason.MissingRecord) else PcLinkLoad.None
            }
            is PcLinkLoad.Linked -> {
                val present = try {
                    keys.hasSigningKey(loaded.record.signingKeyAlias)
                } catch (_: Exception) {
                    return PcLinkLoad.Broken(PcLinkBrokenReason.InvalidatedKey)
                }
                if (present) loaded else PcLinkLoad.Broken(PcLinkBrokenReason.MissingKey)
            }
            is PcLinkLoad.Broken -> loaded
        }
    }

    fun authoritySnapshot(): PcAuthority = authority.snapshot()

    fun discover(timeoutMs: Long = PC_LINK_DISCOVERY_TIMEOUT_MS): List<PcDiscoveredPc> =
        try {
            discovery.discover(timeoutMs)
        } catch (error: PcLinkException) {
            throw error
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.DiscoveryUnavailable, error)
        }

    fun startPairing(
        endpoint: PcEndpoint,
        pin: String,
        label: String,
        code: ByteArray,
    ): PcPairingAttempt {
        try {
            PcEndpointPolicy.validate(endpoint)
            val checkedPin = PcWire.requireFingerprint(pin)
            val checkedLabel = PcWire.requireLabel(label)
            val checkedCode = PcWire.requirePairingCode(code)
            val pairingAuthority = authority.snapshot()
            val alias = PcLinkAliases.SIGNING_PREFIX + PcWire.randomIdentifier()
            try {
                withAuthorityEpoch(pairingAuthority) {
                    if (store.load() != PcLinkLoad.None) throw PcLinkException(PcLinkErrorKind.LinkMissing)
                    keys.ensureSigningKey(alias)
                }
                val publicPoint = keys.publicPoint(alias)
                val enrollmentId = PcWire.randomIdentifier()
                val request = PcEnrollRequest(
                    enrollmentId = enrollmentId,
                    code = checkedCode,
                    label = checkedLabel,
                    phonePublicKey = PcWire.publicKey(publicPoint),
                )
                val response = transport.enroll(endpoint, checkedPin, request)
                if (response.enrollmentId != enrollmentId) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                if (!authority.isCurrent(pairingAuthority)) {
                    throw PcLinkException(PcLinkErrorKind.StaleAuthority)
                }
                return PcPairingAttempt(
                    alias = alias,
                    endpoint = endpoint,
                    pin = checkedPin,
                    label = checkedLabel,
                    code = checkedCode.toByteArray(Charsets.US_ASCII),
                    publicPoint = publicPoint,
                    enrollmentId = enrollmentId,
                    expiresAtElapsed = elapsed() + PC_LINK_PAIRING_WINDOW_MS,
                    authority = pairingAuthority,
                )
            } catch (error: Exception) {
                runCatching { keys.deleteSigningKey(alias) }
                throw error
            }
        } finally {
            code.fill(0)
        }
    }

    fun pairingSecondsLeft(attempt: PcPairingAttempt): Int =
        ((attempt.expiresAtElapsed - elapsed()).coerceAtLeast(0) / 1000).toInt()

    fun pollPairing(attempt: PcPairingAttempt): PcPairingPoll {
        if (!authority.isCurrent(attempt.authority)) throw PcLinkException(PcLinkErrorKind.StaleAuthority)
        if (elapsed() >= attempt.expiresAtElapsed) return PcPairingPoll.Expired
        val code = attempt.code.toString(Charsets.US_ASCII)
        val response = transport.status(
            attempt.endpoint,
            attempt.pin,
            PcStatusRequest(attempt.enrollmentId, code),
        )
        return when (response.state) {
            "pending_confirmation" -> PcPairingPoll.Pending
            "confirmed" -> {
                val certificate = response.clientCertificate
                    ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                val ca = response.clientCa ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                val port = response.retrievalPort ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                PcIssuedChainValidator.validate(ca, certificate, attempt.publicPoint, wallClock())
                PcPairingPoll.Confirmed(PcIssuedCertificate(ca, certificate, port))
            }
            "rejected" -> PcPairingPoll.Rejected
            "expired" -> PcPairingPoll.Expired
            else -> throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
    }

    fun completePairing(attempt: PcPairingAttempt, issued: PcIssuedCertificate): PcPairingOutcome {
        if (!authority.isCurrent(attempt.authority)) {
            cancelPairing(attempt)
            throw PcLinkException(PcLinkErrorKind.StaleAuthority)
        }
        val identity = PcClientIdentity(attempt.alias, issued.caCertificate, issued.leafCertificate)
        val activated = transport.activate(
            attempt.endpoint,
            attempt.pin,
            identity,
            PcActivateRequest(attempt.enrollmentId),
        )
        val pending = PcLinkRecord(
            active = false,
            linkId = activated.linkId,
            vaultId = activated.vaultId,
            vaultName = activated.vaultName,
            desktopPin = attempt.pin,
            caCertificate = issued.caCertificate,
            leafCertificate = issued.leafCertificate,
            signingKeyAlias = attempt.alias,
            host = attempt.endpoint.host,
            retrievalPort = issued.retrievalPort,
            pairingPort = attempt.endpoint.port,
            scope = attempt.endpoint.scope,
            lastRetrievedAt = null,
        )
        try {
            withAuthorityEpoch(attempt.authority) {
                requireEmptyForPairing(attempt.alias)
                store.save(pending)
            }
        } catch (error: Exception) {
            deleteStoredIfMatches(pending)
            deleteKeyIfUnreferenced(attempt.alias)
            throw error
        }
        val committed = try {
            transport.commit(
                attempt.endpoint,
                attempt.pin,
                identity,
                PcCommitRequest(activated.linkId),
            )
        } catch (error: PcLinkException) {
            if (error.kind in definitivePairingFailures) {
                deleteStoredIfMatches(pending)
                deleteKeyIfUnreferenced(attempt.alias)
                throw error
            }
            try {
                withAuthorityEpoch(attempt.authority) {
                    requireStored(pending, active = false)
                }
            } catch (gate: Exception) {
                deleteStoredIfMatches(pending)
                deleteKeyIfUnreferenced(attempt.alias)
                throw gate
            }
            return PcPairingOutcome.PendingCommit(pending)
        }
        if (committed.state != "active") {
            deleteStoredIfMatches(pending)
            deleteKeyIfUnreferenced(attempt.alias)
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        val active = try {
            withAuthorityEpoch(attempt.authority) {
                val current = requireStored(pending, active = false)
                val updated = current.activeRecord()
                store.save(updated)
                updated
            }
        } catch (error: PcLinkException) {
            if (error.kind == PcLinkErrorKind.LinkStorageFailed) {
                return PcPairingOutcome.PendingCommit(pending)
            }
            deleteStoredIfMatches(pending)
            deleteKeyIfUnreferenced(attempt.alias)
            throw error
        } catch (error: VaultException) {
            deleteStoredIfMatches(pending)
            deleteKeyIfUnreferenced(attempt.alias)
            throw error
        }
        attempt.wipe()
        authority.invalidate()
        return PcPairingOutcome.Active(active)
    }

    fun retryCommit(record: PcLinkRecord): PcLinkRecord {
        val captured = authority.snapshot()
        val pending = withAuthorityEpoch(captured) {
            requireStored(record, active = false)
        }
        val pairingPort = pending.pairingPort ?: throw PcLinkException(PcLinkErrorKind.LinkMissing)
        val endpoint = PcEndpoint(pending.host, pairingPort, pending.scope)
        val identity = PcClientIdentity(pending.signingKeyAlias, pending.caCertificate, pending.leafCertificate)
        transport.commit(endpoint, pending.desktopPin, identity, PcCommitRequest(pending.linkId))
        val active = withAuthorityEpoch(captured) {
            val current = requireStored(pending, active = false)
            val updated = current.activeRecord()
            store.save(updated)
            updated
        }
        authority.invalidate()
        return active
    }

    fun cancelPairing(attempt: PcPairingAttempt) {
        attempt.wipe()
        runCatching {
            withAuthorityEpoch(attempt.authority) {
                val current = storedRecord()
                if (current?.signingKeyAlias == attempt.alias && current.active) return@withAuthorityEpoch
                authority.invalidate()
                if (current?.signingKeyAlias == attempt.alias) {
                    store.delete()
                    keys.deleteSigningKey(attempt.alias)
                }
            }
        }
        deleteKeyIfUnreferenced(attempt.alias)
    }

    fun discardPending(record: PcLinkRecord): Boolean {
        authority.beginForget()
        try {
            val current = storedRecord()
            val matches = current == null ||
                (current.binding() == record.binding() && current.active == record.active)
            val removed = if (current != null && !matches) {
                false
            } else {
                runCatching { store.delete() }.getOrDefault(false)
            }
            val keyRemoved = if (current != null && !matches && current.signingKeyAlias == record.signingKeyAlias) {
                false
            } else {
                runCatching { keys.deleteSigningKey(record.signingKeyAlias) }.getOrDefault(false)
            }
            candidates.deleteAll()
            return removed && keyRemoved
        } finally {
            authority.endForget()
        }
    }

    fun retrieve(record: PcLinkRecord, control: PcTransferControl = PcTransferControl()): PcCandidate {
        if (!record.active) throw PcLinkException(PcLinkErrorKind.CommitPending)
        val snapshotAuthority = authority.snapshot()
        withAuthorityEpoch(snapshotAuthority) {
            requireStored(record, active = true)
        }
        val deadline = PcDeadline(elapsed() + PC_LINK_RETRIEVAL_TIMEOUT_MS, elapsed)
        var writer = candidates.create()
        var endpoint = record.endpoint()
        var size = 0L
        try {
            try {
                size = transport.snapshot(
                    endpoint,
                    record.desktopPin,
                    PcClientIdentity(record.signingKeyAlias, record.caCertificate, record.leafCertificate),
                    record.linkId,
                    maxSnapshotBytes,
                    deadline,
                    control,
                    writer.output(),
                )
            } catch (error: PcLinkException) {
                if (error.kind !in discoveryRecoverable) throw error
                val moved = discoverFor(record.desktopPin) ?: throw error
                writer.abort()
                writer = candidates.create()
                endpoint = moved.endpoint
                size = transport.snapshot(
                    endpoint,
                    record.desktopPin,
                    PcClientIdentity(record.signingKeyAlias, record.caCertificate, record.leafCertificate),
                    record.linkId,
                    maxSnapshotBytes,
                    deadline,
                    control,
                    writer.output(),
                )
            }
            if (size <= 0) throw PcLinkException(PcLinkErrorKind.SnapshotInvalid)
            if (size > maxSnapshotBytes) throw PcLinkException(PcLinkErrorKind.SnapshotTooLarge)
            writer.finish(size)
            if (control.isCancelled()) throw PcLinkException(PcLinkErrorKind.Cancelled)
            if (endpoint != record.endpoint()) {
                runCatching {
                    withAuthorityEpoch(snapshotAuthority) {
                        val current = requireStored(record, active = true)
                        store.save(current.withEndpoint(endpoint))
                    }
                }
            }
            withAuthorityEpoch(snapshotAuthority) {
                requireStored(record, active = true)
            }
            return PcCandidate(
                id = writer.id,
                sizeBytes = size,
                receivedAt = wallClock(),
                linkId = record.linkId,
                expectedVaultId = record.vaultId,
                authority = snapshotAuthority,
            )
        } catch (error: Exception) {
            writer.abort()
            throw error
        }
    }

    fun discardCandidate(candidate: PcCandidate) {
        candidates.delete(candidate)
    }

    fun cleanupStaleCandidates() {
        candidates.deleteAll()
    }

    fun inspectCandidate(
        record: PcLinkRecord,
        candidate: PcCandidate,
        password: ByteArray,
        snapshotAuthority: PcAuthority,
    ): PcCandidateAuthentication {
        if (record.vaultId != candidate.expectedVaultId || record.linkId != candidate.linkId) {
            candidates.delete(candidate)
            password.fill(0)
            throw PcLinkException(PcLinkErrorKind.WrongVault)
        }
        val content = try {
            candidates.read(candidate)
        } catch (error: Exception) {
            password.fill(0)
            throw error
        }
        val epoch = candidate.authority.sessionEpoch ?: run {
            content.fill(0)
            password.fill(0)
            throw VaultException(VaultErrorKind.Locked)
        }
        try {
            val inspection = sessions.withSessionAtEpoch(epoch) {
                authority.withCurrentAtEpoch(candidate.authority, epoch) {
                    val current = requireStored(record, active = true)
                    if (current.linkId != candidate.linkId) {
                        throw PcLinkException(PcLinkErrorKind.StaleAuthority)
                    }
                    it.inspectPcBackup(content, password, current.vaultId)
                }
            }
            if (!authority.isCurrent(candidate.authority)) {
                candidates.delete(candidate)
                throw PcLinkException(PcLinkErrorKind.StaleAuthority)
            }
            val recorded = recordRetrievalTime(record, candidate.authority)
            return PcCandidateAuthentication(inspection, recorded)
        } catch (error: VaultException) {
            if (error.kind in discardOnAuthenticationFailure) candidates.delete(candidate)
            throw error
        } catch (error: PcLinkException) {
            if (error.kind == PcLinkErrorKind.StaleAuthority) candidates.delete(candidate)
            throw error
        } finally {
            content.fill(0)
            password.fill(0)
        }
    }

    fun replaceCandidate(
        candidate: PcCandidate,
        inspection: BackupInspection,
        snapshotAuthority: PcAuthority,
    ): ReplaceOutcome {
        val epoch = candidate.authority.sessionEpoch ?: throw VaultException(VaultErrorKind.Locked)
        try {
            val outcome = sessions.withSessionAtEpoch(epoch) {
                authority.withCurrentAtEpoch(candidate.authority, epoch) {
                    requireStoredBinding(candidate.linkId, candidate.expectedVaultId, active = true)
                    it.replaceFromBackup(inspection.token, inspection.case)
                }
            }
            candidates.delete(candidate)
            return outcome
        } catch (error: VaultException) {
            if (error.kind in discardOnAuthenticationFailure) candidates.delete(candidate)
            throw error
        } catch (error: PcLinkException) {
            if (error.kind == PcLinkErrorKind.StaleAuthority) candidates.delete(candidate)
            throw error
        }
    }

    fun importFirst(
        record: PcLinkRecord,
        candidate: PcCandidate,
        password: ByteArray,
        snapshotAuthority: PcAuthority,
    ): PcFirstImport {
        try {
            if (repository.hasVault()) throw VaultException(VaultErrorKind.DestinationExists)
            if (record.vaultId != candidate.expectedVaultId || record.linkId != candidate.linkId) {
                candidates.delete(candidate)
                throw PcLinkException(PcLinkErrorKind.WrongVault)
            }
            val content = try {
                candidates.read(candidate)
            } catch (error: Exception) {
                throw error
            }
            try {
                val forImport = password.copyOf()
                try {
                    val epoch = candidate.authority.sessionEpoch ?: throw VaultException(VaultErrorKind.Locked)
                    val imported = sessions.withEpoch(epoch) {
                        authority.withCurrentAtEpoch(candidate.authority, epoch) {
                            val current = requireStored(record, active = true)
                            repository.importPcVault(content, forImport, current.vaultId)
                        }
                    }
                    candidates.delete(candidate)
                    val recorded = recordRetrievalTime(record, candidate.authority)
                    return PcFirstImport(imported, recorded)
                } finally {
                    forImport.fill(0)
                }
            } catch (error: VaultException) {
                if (error.kind == VaultErrorKind.PcVaultMismatch || error.kind == VaultErrorKind.Locked) {
                    candidates.delete(candidate)
                }
                throw error
            } catch (error: PcLinkException) {
                if (error.kind == PcLinkErrorKind.StaleAuthority) candidates.delete(candidate)
                throw error
            } finally {
                content.fill(0)
            }
        } finally {
            password.fill(0)
        }
    }

    fun forget(record: PcLinkRecord, remote: Boolean): PcForgetOutcome {
        authority.beginForget()
        try {
            val current = storedRecord()
            val matches = current == null ||
                (current.binding() == record.binding() && current.active == record.active)
            var remoteConfirmed = false
            var remoteAttempted = false
            if (remote && record.active && matches) {
                remoteAttempted = true
                val endpoint = PcEndpoint(record.host, record.retrievalPort, record.scope)
                remoteConfirmed = try {
                    val response = transport.revoke(
                        endpoint,
                        record.desktopPin,
                        PcClientIdentity(record.signingKeyAlias, record.caCertificate, record.leafCertificate),
                        PcRevokeRequest(record.linkId),
                    )
                    response.state == "revoked"
                } catch (_: Exception) {
                    false
                }
            }
            val fileRemoved = if (current != null && !matches) {
                false
            } else {
                runCatching { store.delete() }.getOrDefault(false)
            }
            val signingRemoved = if (current != null && !matches && current.signingKeyAlias == record.signingKeyAlias) {
                false
            } else {
                runCatching { keys.deleteSigningKey(record.signingKeyAlias) }.getOrDefault(false)
            }
            val storeRemoved = if (current != null && !matches) {
                false
            } else {
                runCatching { keys.deleteStoreKey() }.getOrDefault(false)
            }
            candidates.deleteAll()
            return PcForgetOutcome(
                localRemoved = fileRemoved && signingRemoved && storeRemoved,
                remoteAttempted = remoteAttempted,
                remoteConfirmed = remoteConfirmed,
            )
        } finally {
            authority.endForget()
        }
    }

    fun forgetVault(vaultId: String?): Boolean {
        val record = (store.load() as? PcLinkLoad.Linked)?.record ?: return false
        if (vaultId == null || record.vaultId != vaultId) return false
        forget(record, remote = false)
        return (store.load() as? PcLinkLoad.Linked)?.record?.vaultId != vaultId
    }

    fun forgetBroken(): PcForgetOutcome {
        authority.beginForget()
        try {
            if (storedRecord() != null) {
                return PcForgetOutcome(false, false, false)
            }
            val fileRemoved = runCatching { store.delete() }.getOrDefault(false)
            val signingRemoved = runCatching { keys.deleteAllSigningKeys() }.getOrDefault(false)
            val storeRemoved = runCatching { keys.deleteStoreKey() }.getOrDefault(false)
            candidates.deleteAll()
            return PcForgetOutcome(fileRemoved && signingRemoved && storeRemoved, false, false)
        } finally {
            authority.endForget()
        }
    }

    fun updateEndpoint(record: PcLinkRecord, endpoint: PcEndpoint): PcLinkRecord {
        PcEndpointPolicy.validate(endpoint)
        val captured = authority.snapshot()
        return withAuthorityEpoch(captured) {
            val current = requireStored(record, active = true)
            val updated = current.withEndpoint(endpoint)
            store.save(updated)
            updated
        }
    }

    private fun recordRetrievalTime(record: PcLinkRecord, snapshotAuthority: PcAuthority): Boolean =
        try {
            withAuthorityEpoch(snapshotAuthority) {
                val current = requireStored(record, active = true)
                store.save(current.withLastRetrievedAt(wallClock()))
            }
            true
        } catch (_: Exception) {
            false
        }

    private fun <T> withAuthorityEpoch(snapshot: PcAuthority, block: () -> T): T {
        val epoch = snapshot.sessionEpoch ?: throw VaultException(VaultErrorKind.Locked)
        return sessions.withEpoch(epoch) {
            authority.withCurrentAtEpoch(snapshot, epoch) { block() }
        }
    }

    private fun storedRecord(): PcLinkRecord? = (store.load() as? PcLinkLoad.Linked)?.record

    private fun requireStored(record: PcLinkRecord, active: Boolean? = null): PcLinkRecord {
        val current = storedRecord() ?: throw PcLinkException(PcLinkErrorKind.LinkMissing)
        if (current.binding() != record.binding()) throw PcLinkException(PcLinkErrorKind.StaleAuthority)
        if (active != null && current.active != active) throw PcLinkException(PcLinkErrorKind.StaleAuthority)
        requireSigningKey(current.signingKeyAlias)
        return current
    }

    private fun requireStoredBinding(linkId: String, vaultId: String, active: Boolean): PcLinkRecord {
        val current = storedRecord() ?: throw PcLinkException(PcLinkErrorKind.LinkMissing)
        if (current.linkId != linkId || current.vaultId != vaultId || current.active != active) {
            throw PcLinkException(PcLinkErrorKind.StaleAuthority)
        }
        requireSigningKey(current.signingKeyAlias)
        return current
    }

    private fun requireEmptyForPairing(alias: String) {
        if (store.load() != PcLinkLoad.None) throw PcLinkException(PcLinkErrorKind.LinkMissing)
        requireSigningKey(alias)
    }

    private fun requireSigningKey(alias: String) {
        val present = try {
            keys.hasSigningKey(alias)
        } catch (_: Exception) {
            throw PcLinkException(PcLinkErrorKind.KeyInvalidated)
        }
        if (!present) throw PcLinkException(PcLinkErrorKind.KeyInvalidated)
    }

    private fun deleteStoredIfMatches(record: PcLinkRecord) {
        runCatching {
            val current = storedRecord() ?: return@runCatching
            if (current.binding() == record.binding() && current.active == record.active) store.delete()
        }
    }

    private fun deleteKeyIfUnreferenced(alias: String) {
        if (storedRecord()?.signingKeyAlias != alias) {
            runCatching { keys.deleteSigningKey(alias) }
        }
    }

    private fun PcLinkRecord.binding(): PcStoredBinding = PcStoredBinding(
        linkId = linkId,
        vaultId = vaultId,
        signingKeyAlias = signingKeyAlias,
        desktopPin = desktopPin,
        caCertificate = caCertificate,
        leafCertificate = leafCertificate,
    )

    private data class PcStoredBinding(
        val linkId: String,
        val vaultId: String,
        val signingKeyAlias: String,
        val desktopPin: String,
        val caCertificate: String,
        val leafCertificate: String,
    )

    private fun discoverFor(pin: String): PcDiscoveredPc? =
        runCatching { discover() }.getOrDefault(emptyList()).firstOrNull { it.desktopPin == pin }

    private companion object {
        val definitivePairingFailures = setOf(
            PcLinkErrorKind.PcRevoked,
            PcLinkErrorKind.PcDenied,
            PcLinkErrorKind.LinkExpired,
            PcLinkErrorKind.PcNotFound,
            PcLinkErrorKind.WrongVault,
            PcLinkErrorKind.InvalidState,
            PcLinkErrorKind.MalformedResponse,
        )
        val discoveryRecoverable = setOf(
            PcLinkErrorKind.Unreachable,
            PcLinkErrorKind.PcNotFound,
            PcLinkErrorKind.InvalidEndpoint,
            PcLinkErrorKind.PublicEndpoint,
        )
        val discardOnAuthenticationFailure = setOf(
            VaultErrorKind.PcVaultMismatch,
            VaultErrorKind.BackupUnreadable,
            VaultErrorKind.BackupNewerFormat,
            VaultErrorKind.BackupNotUpgradable,
            VaultErrorKind.BackupStale,
            VaultErrorKind.BackupCaseMismatch,
            VaultErrorKind.Locked,
            VaultErrorKind.TooLarge,
        )
    }
}
