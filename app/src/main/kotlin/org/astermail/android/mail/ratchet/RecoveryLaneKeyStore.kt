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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.api.ratchet.OwnLaneKeyRow
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.UploadLaneKeyRequest
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore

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

    private class CachedSealKey(val identity_public: String, val key: ByteArray?, val fetched_at: Long)

    private class CachedRows(val rows: List<OwnLaneKeyRow>, val fetched_at: Long)

    private var clock: () -> Long = { System.currentTimeMillis() }

    internal fun use_clock(now_millis: () -> Long) {
        clock = now_millis
    }

    private fun now_seconds(): Long = clock() / 1000

    private var server_seal_key: suspend () -> ByteArray? = {
        vault_updates?.get()?.session()?.latest()?.let { vault_prekey_seal_key(it.vault) }
    }

    internal fun use_server_seal_key(load: suspend () -> ByteArray?) {
        server_seal_key = load
    }

    private suspend fun reloaded_seal_key(identity_public: String): ByteArray? {
        synchronized(lock) {
            reloaded_seal
                ?.takeIf { it.identity_public == identity_public }
                ?.takeIf { clock() - it.fetched_at < if (it.key == null) seal_retry_ms else own_refresh_ms }
                ?.let { return it.key?.copyOf() }
        }
        val key = try {
            server_seal_key()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        synchronized(lock) { reloaded_seal = CachedSealKey(identity_public, key?.copyOf(), clock()) }
        return key
    }

    private fun open_with_seal_key(
        identity_jwk: String,
        row: OwnLaneKeyRow,
        seal_key: ByteArray?,
    ): RecoveryLaneKey.Secret? = try {
        RecoveryLaneKey.open_private(identity_jwk, row.record, row.sealed_private, seal_key)
    } finally {
        seal_key?.fill(0)
    }

    private suspend fun open_own_row(
        identity_jwk: String,
        identity_public: String,
        row: OwnLaneKeyRow,
    ): RecoveryLaneKey.Secret? {
        if (!RecoveryLaneKey.is_seal_key_sealed_private(row.sealed_private)) {
            return open_with_seal_key(identity_jwk, row, null)
        }
        return open_with_seal_key(identity_jwk, row, session_key_store?.get_prekey_seal_key())
            ?: open_with_seal_key(identity_jwk, row, reloaded_seal_key(identity_public))
    }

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
        synchronized(lock) { own_rows[identity_public] = CachedRows(rows, clock()) }
        return rows
    }

    private fun find_row(rows: List<OwnLaneKeyRow>, identity_public: String, lane_key_id: Long): OwnLaneKeyRow? =
        rows.firstOrNull { row ->
            RecoveryLaneKey.verify_signature(row.record, identity_public)?.lane_key_id == lane_key_id
        }

    private suspend fun usable_own_keys(
        rows: List<OwnLaneKeyRow>,
        identity_jwk: String,
        identity_public: String,
    ): List<RecoveryLaneKey.Public> = rows.mapNotNull { row ->
        val key = RecoveryLaneKey.verify_signature(row.record, identity_public) ?: return@mapNotNull null
        val secret = try {
            open_own_row(identity_jwk, identity_public, row)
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
    ): RecoveryLaneKey.Secret? {
        val cache_key = "$identity_public:$lane_key_id"
        synchronized(lock) { own_secrets[cache_key]?.let { copy_of(it) } }?.let { return it }
        return try {
            val row = find_row(load_own_rows(identity_public, false), identity_public, lane_key_id)
                ?: find_row(load_own_rows(identity_public, true), identity_public, lane_key_id)
                ?: return null
            val secret = open_own_row(identity_jwk, identity_public, row) ?: return null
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

    suspend fun ensure_lane_key_current(identity_jwk: String, identity_public: String): Boolean =
        rotation_lock.withLock { rotate_if_due(identity_jwk, identity_public) }

    private suspend fun rotate_if_due(identity_jwk: String, identity_public: String): Boolean {
        val now = now_seconds()
        val newest = usable_own_keys(load_own_rows(identity_public, true), identity_jwk, identity_public)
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

    suspend fun has_current_lane_key(identity_jwk: String, identity_public: String): Boolean {
        val now = now_seconds()
        return usable_own_keys(load_own_rows(identity_public, false), identity_jwk, identity_public)
            .any { it.not_after > now }
    }

    companion object {
        private const val recipient_cache_ms = 10L * 60 * 1000
        private const val own_refresh_ms = 60L * 1000
        private const val seal_retry_ms = 30L * 1000
        private val lock = Any()
        private val rotation_lock = Mutex()
        private val recipient_cache = HashMap<String, CachedRecipient>()
        private val own_rows = HashMap<String, CachedRows>()
        private val own_secrets = HashMap<String, RecoveryLaneKey.Secret>()
        private var reloaded_seal: CachedSealKey? = null

        private fun copy_of(secret: RecoveryLaneKey.Secret): RecoveryLaneKey.Secret =
            RecoveryLaneKey.Secret(secret.key, secret.ec_private.copyOf(), secret.pq_secret.copyOf())

        fun clear() {
            synchronized(lock) {
                own_secrets.values.forEach { it.wipe() }
                own_secrets.clear()
                recipient_cache.clear()
                own_rows.clear()
                reloaded_seal?.key?.fill(0)
                reloaded_seal = null
            }
        }
    }
}
