//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.mail.ratchet

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.api.ratchet.OwnLaneKeyRow
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.UploadLaneKeyRequest
import org.astermail.android.crypto.ratchet.OwnLaneIdentity
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.crypto.ratchet.RecoveryLaneKeyed
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.json.JSONObject

@Singleton
class RecoveryLaneKeyStore @Inject constructor(
    private val ratchet_api: RatchetApi,
    private val session_key_store: SessionKeyStore? = null,
    private val token_store: TokenStore? = null,
    private val vault_updates: javax.inject.Provider<VaultUpdates>? = null,
) {
    private val publish_api = OwnerBoundRatchetApi(
        ratchet_api,
        session_key_store?.let { PublishOwnerSource(it, token_store) },
    )

    private class CachedRecipient(val key: RecoveryLaneKey.Public?, val fetched_at: Long)

    private class CachedSecrets(
        val identity_public: String,
        val secrets: LaneStorageSecrets?,
        val fetched_at: Long,
    )

    private class CachedRows(val rows: List<OwnLaneKeyRow>, val fetched_at: Long)

    private var clock: () -> Long = { System.currentTimeMillis() }

    internal fun use_clock(now_millis: () -> Long) {
        clock = now_millis
    }

    private var run_later: (Long, () -> Unit) -> Unit = { wait_ms, action ->
        release_scope.launch {
            delay(wait_ms)
            action()
        }
    }

    internal fun use_timer(schedule: (Long, () -> Unit) -> Unit) {
        run_later = schedule
    }

    private fun now_seconds(): Long = clock() / 1000

    private var server_vault: suspend () -> JSONObject? = {
        vault_updates?.get()?.session()?.latest()?.vault
    }

    internal fun use_server_vault(load: suspend () -> JSONObject?) {
        server_vault = load
    }

    private suspend fun reloaded_secrets(identity_public: String): LaneStorageSecrets? {
        synchronized(lock) {
            reloaded
                ?.takeIf { it.identity_public == identity_public }
                ?.takeIf { clock() - it.fetched_at < if (it.secrets == null) reload_retry_ms else own_refresh_ms }
                ?.let { return it.secrets }
        }
        val secrets = try {
            server_vault()?.let { LaneStorageSecrets.of_vault(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        val cached = CachedSecrets(identity_public, secrets, clock())
        synchronized(lock) { reloaded = cached }
        if (secrets != null) {
            run_later(own_refresh_ms) {
                synchronized(lock) { if (reloaded === cached) reloaded = null }
            }
        }
        return secrets
    }

    private fun open_with_secrets(
        own: OwnLaneIdentity,
        row: OwnLaneKeyRow,
        secrets: LaneStorageSecrets,
    ): RecoveryLaneKey.Secret? {
        val attempt = secrets.attempt_id(own, row.record, row.sealed_private)
        if (synchronized(lock) { attempt in unopened }) return null
        for (pq_secret in secrets.pq_secrets(own)) {
            val seal_key = try {
                RecoveryLaneKey.derive_storage_seal_key(pq_secret, row.record)
            } finally {
                pq_secret.fill(0)
            } ?: continue
            try {
                RecoveryLaneKey.open_private(own.identity_jwk, row.record, row.sealed_private, seal_key)
                    ?.let { return it }
            } finally {
                seal_key.fill(0)
            }
        }
        synchronized(lock) {
            if (unopened.size >= unopened_limit) unopened.clear()
            unopened.add(attempt)
        }
        return null
    }

    private suspend fun open_own_row(own: OwnLaneIdentity, row: OwnLaneKeyRow): RecoveryLaneKey.Secret? {
        if (!RecoveryLaneKey.is_seal_key_sealed_private(row.sealed_private)) {
            return RecoveryLaneKey.open_private(own.identity_jwk, row.record, row.sealed_private)
        }
        val secret = session_key_store?.let { open_with_secrets(own, row, LaneStorageSecrets.of_session(it)) }
            ?: reloaded_secrets(own.identity_public)?.let { open_with_secrets(own, row, it) }
        synchronized(lock) {
            if (secret == null) unreadable[row_id(row)] = own.identity_public else unreadable.remove(row_id(row))
        }
        return secret
    }

    private fun row_id(row: OwnLaneKeyRow): String = "${row.record}|${row.sealed_private}"

    suspend fun fetch_recipient_lane_key(
        identity_public: String,
        recipient_email: String,
    ): RecoveryLaneKey.Public? {
        val email = recipient_email.trim().lowercase()
        val cache_id = "$identity_public:$email"
        val cached = synchronized(lock) { recipient_cache[cache_id] }
        if (cached != null && clock() - cached.fetched_at < recipient_cache_ms) {
            return cached.key?.takeIf { it.not_after > now_seconds() }
        }
        val record = try {
            ratchet_api.fetch_lane_key(identity_public, email)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            throw RecipientLookupUnavailableException(recipient_email, t)
        }
        val key = record?.takeIf { it.isNotBlank() }?.let {
            runCatching { RecoveryLaneKey.verify_record(it, identity_public, now_seconds()) }.getOrNull()
                ?: throw RecipientLaneKeyRejectedException(recipient_email)
        }
        synchronized(lock) { recipient_cache[cache_id] = CachedRecipient(key, clock()) }
        return key
    }

    private suspend fun load_own_rows(identity_public: String, force: Boolean): List<OwnLaneKeyRow> {
        val cached = synchronized(lock) { own_rows[identity_public] }
        if (cached != null && (!force || clock() - cached.fetched_at < own_refresh_ms)) return cached.rows
        val rows = ratchet_api.fetch_own_lane_keys(identity_public) ?: throw IllegalStateException("lane keys unavailable")
        val served = rows.map(::row_id).toSet()
        synchronized(lock) {
            own_rows[identity_public] = CachedRows(rows, clock())
            unreadable.entries.removeAll { (id, owner) -> owner == identity_public && id !in served }
        }
        return rows
    }

    private fun find_row(rows: List<OwnLaneKeyRow>, identity_public: String, lane_key_id: Long): OwnLaneKeyRow? =
        rows.firstOrNull { row ->
            RecoveryLaneKey.verify_signature(row.record, identity_public)?.lane_key_id == lane_key_id
        }

    private suspend fun usable_own_keys(
        rows: List<OwnLaneKeyRow>,
        own: OwnLaneIdentity,
    ): List<RecoveryLaneKey.Public> = rows.mapNotNull { row ->
        val key = RecoveryLaneKey.verify_signature(row.record, own.identity_public) ?: return@mapNotNull null
        val secret = try {
            open_own_row(own, row)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return@mapNotNull null
        secret.wipe()
        key
    }

    suspend fun own_lane_key_secret(
        identity_jwk: String,
        identity_public: String,
        lane_key_id: Long,
        address_form: String? = null,
    ): RecoveryLaneKey.Secret? {
        val cache_key = "$identity_public:$lane_key_id"
        synchronized(lock) { own_secrets[cache_key]?.let { copy_of(it) } }?.let { return it }
        return try {
            val row = find_row(load_own_rows(identity_public, false), identity_public, lane_key_id)
                ?: find_row(load_own_rows(identity_public, true), identity_public, lane_key_id)
                ?: return null
            val secret = open_own_row(OwnLaneIdentity(identity_jwk, identity_public, address_form), row) ?: return null
            val handed_out = copy_of(secret)
            synchronized(lock) { own_secrets.put(cache_key, secret) }?.let { previous ->
                if (previous !== secret) previous.wipe()
            }
            handed_out
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun ensure_lane_key_current(
        identity_jwk: String,
        identity_public: String,
        address_form: String? = null,
    ): Boolean = rotation_lock.withLock { rotate_if_due(OwnLaneIdentity(identity_jwk, identity_public, address_form)) }

    private suspend fun rotate_if_due(own: OwnLaneIdentity): Boolean {
        val (identity_jwk, identity_public) = own
        val now = now_seconds()
        val newest = usable_own_keys(load_own_rows(identity_public, true), own)
            .maxOfOrNull { it.not_after } ?: 0L
        if (newest - RecoveryLaneKey.LIFETIME_SECONDS + RecoveryLaneKey.ROTATE_AFTER_SECONDS > now) return false
        val built = RecoveryLaneKey.generate(identity_jwk, identity_public, now)
        return try {
            val sealed_private = RecoveryLaneKey.seal_private(identity_jwk, built.record, built.secret)
            val stored = publish_api.put_lane_key(UploadLaneKeyRequest(built.record, sealed_private))
            synchronized(lock) { own_rows.remove(identity_public) }
            stored
        } finally {
            built.secret.wipe()
        }
    }

    suspend fun readable_version(identity_jwk: String, identity_public: String): Int {
        if (!has_current_lane_key(identity_jwk, identity_public)) return 0
        if (verified_pq_public(session_key_store?.get_ratchet_pq_identity_secret()) == null) return RecoveryLaneKeyed.VERSION
        val sealed_rows = load_own_rows(identity_public, false).filter {
            RecoveryLaneKey.is_seal_key_sealed_private(it.sealed_private) &&
                RecoveryLaneKey.verify_signature(it.record, identity_public) != null
        }
        val readable = usable_own_keys(sealed_rows, OwnLaneIdentity(identity_jwk, identity_public, null))
        val opens_every_row = readable.size == sealed_rows.size && synchronized(lock) { unreadable.isEmpty() }
        return if (opens_every_row) RecoveryLaneKey.SEALED_STORAGE_VERSION else RecoveryLaneKeyed.VERSION
    }

    suspend fun has_current_lane_key(identity_jwk: String, identity_public: String): Boolean {
        val now = now_seconds()
        return usable_own_keys(
            load_own_rows(identity_public, false),
            OwnLaneIdentity(identity_jwk, identity_public, null),
        )
            .any { it.not_after > now }
    }

    companion object {
        private const val recipient_cache_ms = 10L * 60 * 1000
        private const val own_refresh_ms = 60L * 1000
        private const val reload_retry_ms = 30L * 1000
        private const val unopened_limit = 512
        private val lock = Any()
        private val rotation_lock = Mutex()
        private val recipient_cache = HashMap<String, CachedRecipient>()
        private val own_rows = HashMap<String, CachedRows>()
        private val own_secrets = HashMap<String, RecoveryLaneKey.Secret>()
        private val unopened = HashSet<String>()
        private val unreadable = HashMap<String, String>()
        private val release_scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var reloaded: CachedSecrets? = null

        private fun copy_of(secret: RecoveryLaneKey.Secret): RecoveryLaneKey.Secret =
            RecoveryLaneKey.Secret(secret.key, secret.ec_private.copyOf(), secret.pq_secret.copyOf())

        fun clear() {
            synchronized(lock) {
                own_secrets.values.forEach { it.wipe() }
                own_secrets.clear()
                recipient_cache.clear()
                own_rows.clear()
                unopened.clear()
                unreadable.clear()
                reloaded = null
            }
        }
    }
}
