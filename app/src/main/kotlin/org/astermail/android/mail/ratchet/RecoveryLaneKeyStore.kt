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
import org.astermail.android.crypto.ratchet.AddressIdentity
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

    private class CachedSecrets(val secrets: LaneStorageSecrets?, val fetched_at: Long)

    private class UnreadableRow(val identity_public: String, val address_form: String?, val row: OwnLaneKeyRow)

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

    internal fun on_version_change(listener: (() -> Unit)?) {
        synchronized(lock) { version_listener = listener }
    }

    fun set_deleted_address_forms(forms: Set<String>) {
        synchronized(lock) { deleted_forms = forms }
        note_version_change()
    }

    private fun holds_back_version(row: UnreadableRow, account_jwk: String?, account_public: String?): Boolean {
        if (session_key_store == null) return true
        val form = row.address_form ?: return row.identity_public == account_public
        if (form in deleted_forms) return false
        return runCatching { AddressIdentity.derive_sender_identity(account_jwk, form) }
            .getOrNull()?.identity_public == row.identity_public
    }

    private fun holds_unreadable_row(): Boolean {
        val account_jwk = session_key_store?.get_ratchet_identity_jwk()
        val account_public = session_key_store?.get_ratchet_identity_public_b64()
        return synchronized(lock) { unreadable.values.any { holds_back_version(it, account_jwk, account_public) } }
    }

    fun reopen_unreadable_rows() {
        val session = session_key_store ?: return
        val run = current_run()
        val rows = synchronized(lock) { unreadable.values.toList() }
        if (rows.isEmpty()) return
        val account_jwk = session.get_ratchet_identity_jwk()
        val account_public = session.get_ratchet_identity_public_b64()
        val secrets = LaneStorageSecrets.of_session(session)
        for (row in rows.filter { holds_back_version(it, account_jwk, account_public) }) {
            val identity_jwk = if (row.address_form == null) {
                account_jwk
            } else {
                runCatching { AddressIdentity.derive_sender_identity(account_jwk, row.address_form) }.getOrNull()?.identity_jwk
            } ?: continue
            val own = OwnLaneIdentity(identity_jwk, row.identity_public, row.address_form)
            val opened = runCatching { open_with_secrets(own, row.row, secrets, run) }.getOrNull() ?: continue
            opened.wipe()
            synchronized(lock) {
                if (run != account_run) return
                unreadable.remove(row_id(row.row))
                missed_rows.remove(row_id(row.row))
            }
        }
        note_version_change()
    }

    fun were_rows_tried(identity_public: String): Boolean = synchronized(lock) { identity_public in tried_identities }

    fun begin_address_round(): Int = current_run()

    fun note_address_rows_tried(round: Int, account_public: String) {
        val listener = synchronized(lock) {
            if (round != account_run || !tried_accounts.add(account_public)) return
            version_listener
        }
        listener?.invoke()
    }

    fun is_version_known(identity_public: String): Boolean {
        if (verified_pq_public(session_key_store?.get_ratchet_pq_identity_secret()) == null || holds_unreadable_row()) return true
        return synchronized(lock) { identity_public in tried_accounts }
    }

    private fun note_version_change() {
        if (session_key_store != null && session_key_store.get_ratchet_identity_jwk() == null) return
        val held_back = holds_unreadable_row()
        val listener = synchronized(lock) {
            if (held_back == version_held_back) return
            version_held_back = held_back
            version_listener
        }
        listener?.invoke()
    }

    private suspend fun reloaded_secrets(run: Int, row: OwnLaneKeyRow): LaneStorageSecrets? = reload_lock.withLock {
        synchronized(lock) {
            reloaded
                ?.takeIf { clock() - it.fetched_at < if (it.secrets == null) reload_retry_ms else own_refresh_ms }
                ?.let { return@withLock it.secrets }
            if (run != account_run) return@withLock null
            missed_rows[row_id(row)]?.let { if (clock() - it in 0 until missed_row_wait_ms) return@withLock null }
        }
        val secrets = try {
            server_vault()?.let { LaneStorageSecrets.of_vault(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        val cached = CachedSecrets(secrets, clock())
        synchronized(lock) {
            if (run != account_run) return@withLock null
            reloaded = cached
        }
        if (secrets != null) {
            run_later(own_refresh_ms) {
                synchronized(lock) { if (reloaded === cached) reloaded = null }
            }
        }
        secrets
    }

    private fun open_with_secrets(
        own: OwnLaneIdentity,
        row: OwnLaneKeyRow,
        secrets: LaneStorageSecrets,
        run: Int,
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
            if (run != account_run) return null
            if (unopened.size >= unopened_limit) unopened.clear()
            unopened.add(attempt)
        }
        return null
    }

    private suspend fun open_own_row(own: OwnLaneIdentity, row: OwnLaneKeyRow, run: Int): RecoveryLaneKey.Secret? {
        if (!RecoveryLaneKey.is_seal_key_sealed_private(row.sealed_private)) {
            return RecoveryLaneKey.open_private(own.identity_jwk, row.record, row.sealed_private)
        }
        val secret = session_key_store?.let { open_with_secrets(own, row, LaneStorageSecrets.of_session(it), run) }
            ?: reloaded_secrets(run, row)?.let { secrets ->
                open_with_secrets(own, row, secrets, run).also { opened ->
                    if (opened == null) note_missed_row(row, run)
                }
            }
        synchronized(lock) {
            if (run != account_run) return secret
            if (secret == null) {
                unreadable[row_id(row)] = UnreadableRow(own.identity_public, own.address_form, row)
            } else {
                unreadable.remove(row_id(row))
                missed_rows.remove(row_id(row))
            }
        }
        note_version_change()
        return secret
    }

    private fun note_missed_row(row: OwnLaneKeyRow, run: Int) {
        synchronized(lock) {
            if (run != account_run) return
            val missed_at = missed_rows[row_id(row)]
            if (missed_at == null || clock() - missed_at >= missed_row_wait_ms) missed_rows[row_id(row)] = clock()
        }
    }

    private fun row_id(row: OwnLaneKeyRow): String = "${row.record}|${row.sealed_private}"

    suspend fun fetch_recipient_lane_key(
        identity_public: String,
        recipient_email: String,
    ): RecoveryLaneKey.Public? {
        val email = recipient_email.trim().lowercase()
        val cache_id = "$identity_public:$email"
        val run = current_run()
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
        synchronized(lock) { if (run == account_run) recipient_cache[cache_id] = CachedRecipient(key, clock()) }
        return key
    }

    private suspend fun load_own_rows(identity_public: String, force: Boolean, run: Int): List<OwnLaneKeyRow> {
        val cached = synchronized(lock) { own_rows[identity_public] }
        if (cached != null && (!force || clock() - cached.fetched_at < own_refresh_ms)) return cached.rows
        val rows = ratchet_api.fetch_own_lane_keys(identity_public) ?: throw IllegalStateException("lane keys unavailable")
        val served = rows.map(::row_id).toSet()
        synchronized(lock) {
            if (run != account_run) return rows
            own_rows[identity_public] = CachedRows(rows, clock())
            unreadable.entries.removeAll { (id, row) -> row.identity_public == identity_public && id !in served }
        }
        note_version_change()
        return rows
    }

    private fun find_row(rows: List<OwnLaneKeyRow>, identity_public: String, lane_key_id: Long): OwnLaneKeyRow? =
        rows.firstOrNull { row ->
            RecoveryLaneKey.verify_signature(row.record, identity_public)?.lane_key_id == lane_key_id
        }

    private suspend fun usable_own_keys(
        rows: List<OwnLaneKeyRow>,
        own: OwnLaneIdentity,
        run: Int,
    ): List<RecoveryLaneKey.Public> = rows.mapNotNull { row ->
        val key = RecoveryLaneKey.verify_signature(row.record, own.identity_public) ?: return@mapNotNull null
        val secret = try {
            open_own_row(own, row, run)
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
        val run = current_run()
        synchronized(lock) { own_secrets[cache_key]?.let { copy_of(it) } }?.let { return it }
        return try {
            val row = find_row(load_own_rows(identity_public, false, run), identity_public, lane_key_id)
                ?: find_row(load_own_rows(identity_public, true, run), identity_public, lane_key_id)
                ?: return null
            val secret = open_own_row(OwnLaneIdentity(identity_jwk, identity_public, address_form), row, run) ?: return null
            val handed_out = copy_of(secret)
            synchronized(lock) { if (run == account_run) own_secrets.put(cache_key, secret) else secret }?.wipe()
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
        val run = current_run()
        val newest = usable_own_keys(load_own_rows(identity_public, true, run), own, run)
            .maxOfOrNull { it.not_after } ?: 0L
        synchronized(lock) { if (run == account_run) tried_identities.add(identity_public) }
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
        val run = current_run()
        val sealed_rows = load_own_rows(identity_public, false, run).filter {
            RecoveryLaneKey.is_seal_key_sealed_private(it.sealed_private) &&
                RecoveryLaneKey.verify_signature(it.record, identity_public) != null
        }
        val readable = usable_own_keys(sealed_rows, OwnLaneIdentity(identity_jwk, identity_public, null), run)
        reopen_unreadable_rows()
        val opens_every_row = readable.size == sealed_rows.size && !holds_unreadable_row() &&
            synchronized(lock) { identity_public in tried_accounts }
        return if (opens_every_row) RecoveryLaneKey.SEALED_STORAGE_VERSION else RecoveryLaneKeyed.VERSION
    }

    suspend fun has_current_lane_key(identity_jwk: String, identity_public: String): Boolean {
        val now = now_seconds()
        val run = current_run()
        return usable_own_keys(
            load_own_rows(identity_public, false, run),
            OwnLaneIdentity(identity_jwk, identity_public, null),
            run,
        )
            .any { it.not_after > now }
    }

    companion object {
        private const val recipient_cache_ms = 10L * 60 * 1000
        private const val own_refresh_ms = 60L * 1000
        private const val reload_retry_ms = 30L * 1000
        private const val missed_row_wait_ms = 10L * 60 * 1000
        private const val unopened_limit = 512
        private val lock = Any()
        private val rotation_lock = Mutex()
        private val reload_lock = Mutex()
        private val recipient_cache = HashMap<String, CachedRecipient>()
        private val own_rows = HashMap<String, CachedRows>()
        private val own_secrets = HashMap<String, RecoveryLaneKey.Secret>()
        private val unopened = HashSet<String>()
        private val unreadable = HashMap<String, UnreadableRow>()
        private val missed_rows = HashMap<String, Long>()
        private val tried_identities = HashSet<String>()
        private val tried_accounts = HashSet<String>()
        private var deleted_forms: Set<String> = emptySet()
        private var version_held_back = false
        private var version_listener: (() -> Unit)? = null
        private var account_run = 0
        private val release_scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var reloaded: CachedSecrets? = null

        private fun copy_of(secret: RecoveryLaneKey.Secret): RecoveryLaneKey.Secret =
            RecoveryLaneKey.Secret(secret.key, secret.ec_private.copyOf(), secret.pq_secret.copyOf())

        private fun current_run(): Int = synchronized(lock) { account_run }

        fun clear() {
            synchronized(lock) {
                account_run += 1
                own_secrets.values.forEach { it.wipe() }
                own_secrets.clear()
                recipient_cache.clear()
                own_rows.clear()
                unopened.clear()
                unreadable.clear()
                missed_rows.clear()
                tried_identities.clear()
                tried_accounts.clear()
                deleted_forms = emptySet()
                version_held_back = false
                reloaded = null
            }
        }
    }
}
