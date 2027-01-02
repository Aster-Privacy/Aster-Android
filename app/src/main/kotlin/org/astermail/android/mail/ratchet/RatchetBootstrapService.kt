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

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.api.ApiError
import org.astermail.android.api.encryption.EncryptionApi
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.VaultHistoryEntry
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.UploadPrekeyBundleRequest
import org.astermail.android.auth.jwt_session_id
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.storage_rotation.RegistrationBackupCheck
import org.astermail.android.crypto.storage_rotation.VaultEdit
import org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore

private const val UPLOADED_FLAG_PREFS = "ratchet_bootstrap"
private const val UPLOADED_FLAG_PREFIX = "uploaded_"
private const val UPLOADED_GENERATION_PREFIX = "uploaded_generation_"
private const val BUNDLE_UPLOAD_GENERATION = 5
private val lane_report_waits_ms = listOf(5_000L, 60_000L, 600_000L)
private const val LANE_RECHECK_WAIT_MS = 600_000L

enum class KeySetSave { SAVED, REFUSED, UNREACHABLE, FAILED }

private const val KEY_SET_SAVE_WAIT_MS = 15_000L

@Singleton
class RatchetBootstrapService @Inject constructor(
    private val session_key_store: SessionKeyStore,
    private val ratchet_api: RatchetApi,
    private val keys_api: KeysApi,
    private val encryption_api: EncryptionApi,
    @ApplicationContext private val context: Context,
    private val vault_updates: VaultUpdates,
    private val state_store: RatchetStateStore,
    private val token_store: TokenStore,
    private val address_directory: javax.inject.Provider<AddressIdentityDirectory>? = null,
    private val lane_key_store: javax.inject.Provider<RecoveryLaneKeyStore>? = null,
    private val identity_pins: javax.inject.Provider<RatchetIdentityPinStore>? = null,
    private val auth_repository: dagger.Lazy<org.astermail.android.auth.AuthRepository>? = null,
) {

    private val run_lock = kotlinx.coroutines.sync.Mutex()
    private val report_lock = kotlinx.coroutines.sync.Mutex()
    private val lane_report_queued = AtomicBoolean(false)

    @Volatile
    private var unsent_lane_report_user: String? = null

    @Volatile
    private var last_lane_recheck_at_ms: Long = 0L
    internal var lane_report_scope = CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )
    internal val registration_backup = RegistrationBackupCheck()

    private val owner_source = PublishOwnerSource(session_key_store, token_store)

    private val publish_api = OwnerBoundRatchetApi(ratchet_api, owner_source, password_hash = {
        auth_repository?.get()?.stored_password_hash_b64()
    })

    private val capability_reporter by lazy {
        EnvelopeCapabilityReporter(
            store = SharedPrefsEnvelopeCapabilityStore(context),
            ratchet_api = publish_api,
        )
    }

    private val ec_one_time_prekey_store by lazy {
        EcOneTimePrekeyStore(
            storage = SessionEcOneTimeSecretStorage(session_key_store),
            ratchet_api = publish_api,
            sync_key_candidates = { state_store.state_encryption_key_candidates() },
            prekey_seal = { PrekeySeal.from_store(session_key_store) },
        )
    }

    private val ec_one_time_prekey_service by lazy {
        EcOneTimePrekeyService(
            store = ec_one_time_prekey_store,
            ratchet_api = publish_api,
            prekey_seal = { PrekeySeal.from_store(session_key_store) },
            rotate_identity = { rotate_and_republish_identity() },
            bundle_signing_key = {
                HandshakeV5.derive_bundle_signing_key(session_key_store.get_ratchet_identity_jwk())
            },
            retired_key_id = { key_id ->
                runCatching { identity_pins?.get()?.ec_prekey_consumer(key_id) != null }.getOrDefault(false)
            },
        )
    }

    private suspend fun rotate_and_republish_identity(): Boolean {
        if (!has_passphrase()) return false
        val user_id = session_key_store.get_user_id() ?: return false
        val rotated = rotate_ratchet_identity(session_key_store) { edit ->
            vault_updates.update_identity(vault_updates.session()) { draft ->
                if (edit(draft.vault)) VaultEdit.CHANGED else VaultEdit.ABORT
            } is VaultUpdateOutcome.Written
        }
        if (!rotated) return false
        debug_log("rotated the ratchet identity for user $user_id")
        val identity_public = session_key_store.get_ratchet_identity_public_b64()
            ?.takeIf { it.isNotBlank() } ?: return false
        val spk_public = session_key_store.get_ratchet_signed_prekey_public_b64()
            ?.takeIf { it.isNotBlank() } ?: return false
        val pq_public = session_key_store.get_ratchet_pq_identity_public()
            ?.takeIf { local_pq_identity_ready(session_key_store.get_ratchet_pq_identity_secret(), it) }
            ?: return false
        val blocked = upload_bundle(LocalRatchetKeys(identity_public, spk_public), pq_public)
        if (blocked != null) return false
        mark_uploaded(user_id)
        report_capability(user_id, identity_public, pq_public, force = true)
        return true
    }

    private suspend fun adopt_vault_prekey_seal() {
        val local = PrekeySeal.from_store(session_key_store)
        val present = local.has_key()
        local.wipe()
        if (present || !has_passphrase()) return
        val adopted = ensure_vault_prekey_seal(vault_updates.session()) ?: return
        try {
            session_key_store.put_prekey_seal(adopted.key, adopted.migrated)
        } finally {
            adopted.key.fill(0)
        }
    }

    private suspend fun replenish_ec_one_time_prekeys() {
        try {
            adopt_vault_prekey_seal()
            ec_one_time_prekey_service.replenish()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private data class LocalRatchetKeys(
        val identity_public_b64: String,
        val signed_prekey_public_b64: String,
    )

    private val confirmed_user_ids = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )
    private val resign_attempted_user_ids = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )
    private val retry_job_lock = Any()
    private var retry_job: Job? = null
    private var retry_user_id: String? = null
    private var last_scheduled_at_ms: Long = 0L
    private val repair_wait = RepairWait()

    fun is_bundle_confirmed(user_id: String): Boolean = confirmed_user_ids.contains(user_id)

    fun schedule_until_published(
        scope: CoroutineScope,
        is_foreground: () -> Boolean,
        bypass_debounce: Boolean = false,
        now_ms: () -> Long = { System.currentTimeMillis() },
    ) {
        val user_id = session_key_store.get_user_id() ?: return
        if (is_bundle_confirmed(user_id)) {
            recheck_lane_version(user_id, now_ms())
            return
        }
        synchronized(retry_job_lock) {
            val same_user = retry_user_id == user_id
            if (same_user && retry_job?.isActive == true) return
            val now = now_ms()
            if (bypass_debounce) repair_wait.clear()
            if (repair_wait.is_waiting(user_id, stored_vault_nonce(), now)) return
            if (same_user &&
                !bypass_debounce &&
                now - last_scheduled_at_ms in 0 until RATCHET_BOOTSTRAP_FOREGROUND_DEBOUNCE_MS
            ) {
                return
            }
            retry_job?.cancel()
            retry_user_id = user_id
            last_scheduled_at_ms = now
            retry_job = scope.launch { retry_until_published(user_id, is_foreground) }
        }
    }

    private suspend fun retry_until_published(user_id: String, is_foreground: () -> Boolean) {
        var attempt = 0
        while (session_key_store.get_user_id() == user_id) {
            val outcome = try {
                bootstrap_if_needed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                RatchetBootstrapOutcome.Failed("bootstrap threw ${error.javaClass.simpleName}")
            }
            debug_log("bootstrap attempt $attempt outcome=$outcome")
            if (outcome == RatchetBootstrapOutcome.OwnerChanged) return
            if (outcome.bundle_confirmed || !is_foreground()) return
            if (repair_wait.is_waiting(user_id, stored_vault_nonce(), System.currentTimeMillis())) return
            delay(ratchet_bootstrap_retry_delay_ms(attempt))
            attempt += 1
            if (!is_foreground()) return
        }
    }

    private fun stored_vault_nonce(): String? = session_key_store.get_encrypted_vault()?.second

    private fun note_repair_outcome(outcome: VaultUpdateOutcome) {
        val user_id = session_key_store.get_user_id() ?: return
        if (outcome is VaultUpdateOutcome.Failed && outcome.reason == key_history_full) {
            repair_wait.start(user_id, stored_vault_nonce(), System.currentTimeMillis())
            debug_log("the key history is full, so the repair waits")
        } else {
            repair_wait.clear()
        }
    }

    suspend fun bootstrap_if_needed(): RatchetBootstrapOutcome {
        if (!run_lock.tryLock()) {
            debug_log("skipped: already in flight")
            return RatchetBootstrapOutcome.InFlight
        }
        try {
            val user_id = session_key_store.get_user_id()
                ?: return RatchetBootstrapOutcome.Deferred("no user_id in session key store")
            return try {
                withContext(PublishOwner(user_id, owner_source::current)) { bootstrap_for(user_id) }
            } catch (_: PublishOwnerChangedException) {
                debug_log("dropped the publish because the account changed")
                RatchetBootstrapOutcome.OwnerChanged
            }
        } finally {
            run_lock.unlock()
        }
    }

    suspend fun save_current_key_set(): KeySetSave {
        var is_locked = false
        return try {
            withTimeoutOrNull(KEY_SET_SAVE_WAIT_MS) {
                run_lock.lock()
                is_locked = true
            }
            if (!is_locked) return KeySetSave.UNREACHABLE
            withContext(Dispatchers.Default) {
                with_publish_owner(owner_source) { save_key_set_locked() }
            }
        } finally {
            if (is_locked) run_lock.unlock()
        }
    }

    private suspend fun save_key_set_locked(): KeySetSave {
        require_publish_owner()
        val user_id = session_key_store.get_user_id() ?: return KeySetSave.UNREACHABLE
        if (session_key_store.key_recovery_pending()) return KeySetSave.UNREACHABLE
        if (!has_passphrase()) return KeySetSave.REFUSED
        if (repair_wait.is_waiting(user_id, stored_vault_nonce(), System.currentTimeMillis())) return KeySetSave.REFUSED
        when (read_server_vault()) {
            ServerVaultRead.ADOPTED -> Unit
            ServerVaultRead.UNAVAILABLE -> return KeySetSave.UNREACHABLE
            ServerVaultRead.MISSING, ServerVaultRead.UNREADABLE -> return KeySetSave.REFUSED
        }
        reconcile_session_keys_with_vault()
        return when (val outcome = persist_ratchet_identity().outcome) {
            is VaultUpdateOutcome.Written, is VaultUpdateOutcome.Unchanged -> KeySetSave.SAVED
            is VaultUpdateOutcome.Failed -> when (outcome.reason) {
                key_history_full -> KeySetSave.REFUSED
                "vault_unavailable" -> KeySetSave.UNREACHABLE
                else -> KeySetSave.FAILED
            }
            else -> KeySetSave.FAILED
        }
    }

    private suspend fun bootstrap_for(user_id: String): RatchetBootstrapOutcome {
        require_publish_owner()
        if (session_key_store.key_recovery_pending()) {
            return RatchetBootstrapOutcome.Deferred("key recovery is still running")
        }
        if (!sync_vault_with_server()) {
            return RatchetBootstrapOutcome.Deferred("could not verify the server vault")
        }
        reconcile_session_keys_with_vault()
        val ensured_keys = ensure_local_ratchet_keys()
            ?: return RatchetBootstrapOutcome.Deferred("local ratchet keys unavailable")
        debug_log("local ratchet keys ready for user $user_id")
        val published_keys_changed = persist_ratchet_identity_to_vault_if_needed()
        val keys = ensured_keys.copy(
            signed_prekey_public_b64 = session_key_store.get_ratchet_signed_prekey_public_b64()
                ?.takeIf { it.isNotBlank() }
                ?: ensured_keys.signed_prekey_public_b64,
        )

        val pq_public = session_key_store.get_ratchet_pq_identity_public()
            ?.takeIf { local_pq_identity_ready(session_key_store.get_ratchet_pq_identity_secret(), it) }
            ?: return RatchetBootstrapOutcome.Deferred("no local pq identity yet")

        val published = when (val lookup = lookup_own_published_bundle()) {
            is OwnBundleRead.Found -> lookup.view
            OwnBundleRead.Missing -> null
            OwnBundleRead.Unavailable ->
                return RatchetBootstrapOutcome.Deferred("could not read the published bundle")
        }
        val server_matches = published_bundle_matches_local(
            published,
            keys.identity_public_b64,
            keys.signed_prekey_public_b64,
            pq_public,
        )
        val keys_current = server_matches &&
            !published_keys_changed &&
            uploaded_generation(user_id) >= BUNDLE_UPLOAD_GENERATION
        val needs_upload = !keys_current || published_bundle_needs_resign(
            published,
            keys.identity_public_b64,
            keys.signed_prekey_public_b64,
            pq_public,
            resign_already_attempted = resign_attempted_user_ids.contains(user_id),
        ) || (
            !resign_attempted_user_ids.contains(user_id) && signed_by_retired_key(published)
            )

        var uploaded = false
        if (needs_upload) {
            if (keys_current) resign_attempted_user_ids.add(user_id)
            val blocked = upload_bundle(keys, pq_public)
            if (blocked != null && !keys_current) return blocked
            if (blocked == null) {
                mark_uploaded(user_id)
                uploaded = true
            }
        } else {
            debug_log("server already holds a matching pq bundle for user $user_id")
        }

        confirmed_user_ids.add(user_id)
        report_capability(user_id, keys.identity_public_b64, pq_public, force = uploaded)
        replenish_ec_one_time_prekeys()
        publish_address_entries()
        return if (uploaded) RatchetBootstrapOutcome.Published else RatchetBootstrapOutcome.AlreadyPublished
    }

    private suspend fun signed_by_retired_key(published: PublishedRatchetBundleView?): Boolean {
        val identity_key = session_key_store.get_identity_key()
        val previous_keys = vault_previous_keys() + session_key_store.get_previous_keys().orEmpty()
        if (!published_binding_signed_by_retired_key(published, identity_key, previous_keys)) return false
        return published_binding_signed_by_retired_key(
            published,
            published_signing_key(),
            previous_keys + listOfNotNull(identity_key),
        )
    }

    private suspend fun upload_bundle(keys: LocalRatchetKeys, pq_public: String): RatchetBootstrapOutcome? {
        val vault_confirms_keys = cached_vault_json()?.let {
            vault_holds_ratchet_keys(
                it,
                keys.identity_public_b64,
                keys.signed_prekey_public_b64,
                pq_public,
            )
        } ?: false
        if (!vault_confirms_keys) {
            return RatchetBootstrapOutcome.Deferred("the key vault does not hold the keys to publish")
        }
        val account_fields = if (ADVERTISE_HANDSHAKE_V5) {
            account_binding_fields(keys, pq_public)
                ?: return RatchetBootstrapOutcome.Deferred("no account signature available for the prekey bundle")
        } else {
            null
        }

        return publish_signed_bundle(
            api = publish_api,
            sign = {
                signed_prekey_signature(
                    identity_public_b64 = keys.identity_public_b64,
                    signed_prekey_public_b64 = keys.signed_prekey_public_b64,
                    pq_identity_public_b64 = pq_public,
                )
            },
            request = { signature ->
                UploadPrekeyBundleRequest(
                    kem_identity_key = keys.identity_public_b64,
                    signed_prekey = keys.signed_prekey_public_b64,
                    signed_prekey_signature = signature,
                    one_time_prekeys = emptyList(),
                    expected_version = null,
                    pq_kem_public_key = pq_public,
                    signing_public_key = account_fields?.signing_public_key,
                    account_signature = account_fields?.account_signature,
                    x3dh_max_version = account_fields?.let { HandshakeV5.VERSION },
                )
            },
        )
    }

    private suspend fun publish_address_entries() {
        try {
            address_directory?.get()?.publish_known_addresses()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private suspend fun readable_lane_version(identity_public_b64: String): Int {
        val store = lane_key_store?.get() ?: return 0
        val identity_jwk = session_key_store.get_ratchet_identity_jwk() ?: return 0
        return try {
            val own_public = RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(identity_jwk))
            if (own_public != identity_public_b64) return 0
            store.ensure_lane_key_current(identity_jwk, identity_public_b64)
            store.readable_version(identity_jwk, identity_public_b64)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            0
        }
    }

    private fun recheck_lane_version(user_id: String, now: Long) {
        val store = lane_key_store?.get() ?: return
        lane_report_scope.launch { runCatching { store.reopen_unreadable_rows() } }
        if (unsent_lane_report_user != user_id || now - last_lane_recheck_at_ms in 0 until LANE_RECHECK_WAIT_MS) return
        last_lane_recheck_at_ms = now
        report_changed_lane_version()
    }

    private fun report_changed_lane_version() {
        if (!lane_report_queued.compareAndSet(false, true)) return
        lane_report_scope.launch {
            lane_report_queued.set(false)
            try {
                send_changed_lane_version()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                debug_log("lane version report threw: ${error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun send_changed_lane_version() {
        val user_id = session_key_store.get_user_id() ?: return
        withContext(PublishOwner(user_id, owner_source::current)) {
            for (wait_ms in lane_report_waits_ms) {
                delay(wait_ms)
                require_publish_owner()
                val identity_public = session_key_store.get_ratchet_identity_public_b64()
                    ?.takeIf { it.isNotBlank() } ?: return@withContext
                val pq_public = session_key_store.get_ratchet_pq_identity_public()
                    ?.takeIf { local_pq_identity_ready(session_key_store.get_ratchet_pq_identity_secret(), it) }
                    ?: return@withContext
                val lane_version = report_capability(user_id, identity_public, pq_public, force = false, lane_change = true)
                if (lane_version != 0 && unsent_lane_report_user == null) return@withContext
            }
        }
    }

    private suspend fun report_capability(
        user_id: String,
        identity_public_b64: String,
        pq_public: String,
        force: Boolean,
        lane_change: Boolean = false,
    ): Int = report_lock.withLock {
        lane_key_store?.get()?.on_version_change(::report_changed_lane_version)
        val lane_version = readable_lane_version(identity_public_b64)
        val is_known = lane_version != 0 && lane_key_store?.get()?.is_version_known(identity_public_b64) != false
        if (lane_change && !is_known) {
            unsent_lane_report_user = user_id.takeIf { lane_version == 0 }
            return@withLock lane_version
        }
        val capability = try {
            capability_reporter.report_if_due(
                user_id,
                identity_public_b64,
                pq_public,
                !session_key_store.get_ratchet_pq_identity_secret().isNullOrBlank(),
                force,
                ec_one_time_prekey_store.storage_available(),
                jwt_session_id(token_store.refresh_token) ?: jwt_session_id(token_store.access_token),
                lane_version,
                is_known || lane_version == 0,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            debug_log("report_envelope_capability threw: ${error.javaClass.simpleName}")
            null
        }
        if (capability?.success == true) {
            registration_backup.reported(user_id, session_key_store.get_user_id())
        }
        val is_sent = lane_version != 0 && (!is_known || capability_reporter.last_lane_version(user_id) == lane_version)
        unsent_lane_report_user = user_id.takeIf { !is_sent }
        if (capability != null) {
            debug_log(
                "envelope capability reported: min=${capability.min_supported_marker} " +
                    "pq=${capability.pq_hybrid_enabled} identity=${capability.identity_verified} " +
                    "pq_attested=${capability.pq_identity_attested}",
            )
        }
        lane_version
    }

    private sealed class OwnBundleRead {
        data class Found(val view: PublishedRatchetBundleView) : OwnBundleRead()
        object Missing : OwnBundleRead()
        object Unavailable : OwnBundleRead()
    }

    private suspend fun lookup_own_published_bundle(): OwnBundleRead {
        val email = session_key_store.get_user_email()?.takeIf { it.contains('@') }
            ?: return OwnBundleRead.Unavailable
        val username = recipient_lookup_username(email).ifEmpty { return OwnBundleRead.Unavailable }
        val lookup = try {
            ratchet_api.fetch_own_ratchet_identity(username, email)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            debug_log("own bundle lookup threw: ${error.javaClass.simpleName}")
            return OwnBundleRead.Unavailable
        }
        return when (lookup) {
            is OwnRatchetIdentityLookup.Found -> OwnBundleRead.Found(
                PublishedRatchetBundleView(
                    identity_public_b64 = lookup.identity.kem_identity_key,
                    signed_prekey_public_b64 = lookup.identity.signed_prekey,
                    pq_identity_public_b64 = lookup.identity.pq_kem_public_key,
                    signed_prekey_signature = lookup.identity.signed_prekey_signature,
                ),
            )
            OwnRatchetIdentityLookup.NotFound -> OwnBundleRead.Missing
            OwnRatchetIdentityLookup.Unavailable -> OwnBundleRead.Unavailable
        }
    }

    private enum class ServerVaultRead { ADOPTED, MISSING, UNAVAILABLE, UNREADABLE }

    private suspend fun sync_vault_with_server(): Boolean = when (read_server_vault()) {
        ServerVaultRead.ADOPTED, ServerVaultRead.MISSING -> true
        ServerVaultRead.UNAVAILABLE, ServerVaultRead.UNREADABLE -> false
    }

    private suspend fun read_server_vault(): ServerVaultRead {
        val owner = session_key_store.get_user_id() ?: return ServerVaultRead.UNAVAILABLE
        val result = runCatching { keys_api.fetch_current_vault() }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .getOrDefault(CurrentVaultResult.Unavailable)
        return when (result) {
            is CurrentVaultResult.Available -> {
                val is_adopted = adopt_server_vault(
                    owner,
                    result.encrypted_vault,
                    result.vault_nonce,
                    result.vault_kdf_iterations,
                    result.vault_recovered_write_count,
                )
                if (is_adopted) ServerVaultRead.ADOPTED else ServerVaultRead.UNREADABLE
            }
            CurrentVaultResult.Missing -> ServerVaultRead.MISSING
            CurrentVaultResult.Unavailable -> ServerVaultRead.UNAVAILABLE
        }
    }

    private fun adopt_server_vault(
        owner: String,
        encrypted_vault_b64: String,
        vault_nonce_b64: String,
        reported_iterations: Int?,
        recovered_write_count: Long? = null,
    ): Boolean {
        val passphrase = session_key_store.get_passphrase() ?: return false
        val unwrapped_iterations = runCatching {
            val unwrapped = try {
                CryptoNative.unwrap_vault(
                    base64_decode(encrypted_vault_b64),
                    base64_decode(vault_nonce_b64),
                    passphrase,
                    reported_iterations,
                    recovered_write_count = recovered_write_count,
                )
            } finally {
                passphrase.fill(0)
            }
            try {
                val opened = org.json.JSONObject(String(unwrapped.plaintext, Charsets.UTF_8))
                if (owner != session_key_store.get_user_id() || !admit_generation(opened)) return false
                unwrapped.iterations
            } finally {
                unwrapped.plaintext.fill(0)
            }
        }.getOrNull()
        val decryptable = unwrapped_iterations != null
        if (!decryptable) {
            debug_log("server vault did not decrypt with the stored passphrase")
            return false
        }
        val stored = session_key_store.write_for_owner(owner) {
            session_key_store.put_encrypted_vault(encrypted_vault_b64, vault_nonce_b64, unwrapped_iterations!!)
        }
        if (!stored) return false
        debug_log("adopted newer server vault into the session cache")
        return true
    }

    private suspend fun reconcile_session_keys_with_vault() {
        val vault_state = read_vault_ratchet_identity()
        if (vault_state !is VaultRatchetIdentity.Present) return
        val local_identity_jwk = session_key_store.get_ratchet_identity_jwk()
        if (local_identity_jwk == null || local_identity_jwk == vault_state.identity_jwk) return

        retain_replaced_local_identity_in_vault(local_identity_jwk)

        val identity_public_b64 = runCatching {
            RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(vault_state.identity_jwk))
        }.getOrNull() ?: return
        val vault_spk_jwk = vault_state.signed_prekey_jwk
        val vault_spk_public = vault_state.signed_prekey_public_b64
        retain_local_ratchet_keys(
            session_key_store,
            vault_state.identity_jwk,
            vault_spk_jwk,
            vault_pq_identity_public(),
        )
        if (vault_spk_jwk != null && vault_spk_public != null) {
            session_key_store.put_ratchet_keys(
                identity_jwk = vault_state.identity_jwk,
                identity_public_b64 = identity_public_b64,
                signed_prekey_jwk = vault_spk_jwk,
                signed_prekey_public_b64 = vault_spk_public,
            )
        } else {
            val fresh_prekey = RatchetCrypto.generate_p256_keypair()
            session_key_store.put_ratchet_keys(
                identity_jwk = vault_state.identity_jwk,
                identity_public_b64 = identity_public_b64,
                signed_prekey_jwk = RatchetCrypto.p256_private_to_jwk(fresh_prekey.private_key),
                signed_prekey_public_b64 = RatchetCrypto.b64_encode(fresh_prekey.public_raw),
            )
        }
        adopt_vault_pq_identity()
        debug_log("adopted the vault ratchet identity over stale session keys")
    }

    private fun admit_generation(vault: org.json.JSONObject): Boolean {
        val generation = org.astermail.android.crypto.storage_rotation.vault_generation(vault)
        if (generation < session_key_store.vault_generation_floor()) return false
        session_key_store.raise_vault_generation_floor(generation)
        return true
    }

    private fun cached_vault_json(): org.json.JSONObject? {
        val owner = session_key_store.get_user_id() ?: return null
        val (encrypted, nonce) = session_key_store.get_encrypted_vault() ?: return null
        val passphrase = session_key_store.get_passphrase() ?: return null
        return try {
            val plain = CryptoNative.unwrap_vault(
                base64_decode(encrypted), base64_decode(nonce), passphrase, session_key_store.get_vault_kdf_iterations(),
            ).plaintext
            try {
                org.json.JSONObject(String(plain, Charsets.UTF_8)).takeIf {
                    owner == session_key_store.get_user_id() && admit_generation(it)
                }
            } finally {
                plain.fill(0)
            }
        } catch (_: Exception) {
            null
        } finally {
            passphrase.fill(0)
        }
    }

    private fun vault_pq_identity_public(): String? =
        cached_vault_json()?.optString("ratchet_pq_identity_public", "")?.takeIf { it.isNotBlank() }

    private fun adopt_vault_pq_identity() {
        val vault_json = cached_vault_json() ?: return
        val pq_secret = vault_json.optString("ratchet_pq_identity_key", "")
            .ifBlank {
                vault_json.optString("ratchet_pq_identity_seed", "")
                    .takeIf { it.isNotBlank() }
                    ?.let { expand_pq_identity_secret(it) }
                    .orEmpty()
            }
        val pq_public = vault_json.optString("ratchet_pq_identity_public", "")
        if (pq_secret.isNotBlank() && pq_public.isNotBlank()) {
            session_key_store.put_ratchet_pq_identity(pq_secret, pq_public)
        }
    }

    private suspend fun retain_replaced_local_identity_in_vault(replaced_identity_jwk: String) {
        if (!has_passphrase()) return
        val outcome = vault_updates.session().update { draft ->
            val vault_json = draft.vault
            if (vault_json.optString("ratchet_identity_key", "") == replaced_identity_jwk) {
                return@update VaultEdit.UNCHANGED
            }
            val previous = vault_json.optJSONArray("ratchet_previous_keys")
            val entry = org.json.JSONObject().put("ratchet_identity_key", replaced_identity_jwk)
            runCatching { RatchetCrypto.p256_public_raw_from_private_jwk(replaced_identity_jwk) }
                .getOrNull()
                ?.let { entry.put("ratchet_identity_public", base64_encode(it)) }
            session_key_store.get_ratchet_signed_prekey_jwk()
                ?.takeIf { it.isNotBlank() && it != vault_json.optString("ratchet_signed_prekey", "") }
                ?.let { spk ->
                    entry.put("ratchet_signed_prekey", spk)
                    session_key_store.get_ratchet_signed_prekey_public_b64()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { entry.put("ratchet_signed_prekey_public", it) }
                }
            val vault_pq_secret = vault_json.optString("ratchet_pq_identity_key", "")
            session_key_store.get_ratchet_pq_identity_secret()
                ?.takeIf { it.isNotBlank() && it != vault_pq_secret }
                ?.let { pq_secret ->
                    entry.put("ratchet_pq_identity_key", pq_secret)
                    session_key_store.get_ratchet_pq_identity_public()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { entry.put("ratchet_pq_identity_public", it) }
                }
            val merged = merge_retained_ratchet_keys(
                org.json.JSONArray().put(entry).toString(),
                previous?.toString(),
            )?.let { org.json.JSONArray(it) } ?: return@update VaultEdit.UNCHANGED
            if (retained_key_sets_equal(previous, merged)) return@update VaultEdit.UNCHANGED
            vault_json.put("ratchet_previous_keys", merged)
            VaultEdit.CHANGED
        }
        if (outcome is VaultUpdateOutcome.Written) {
            debug_log("retained the replaced local ratchet identity in the vault")
        }
    }

    private fun has_passphrase(): Boolean {
        val passphrase = session_key_store.get_passphrase() ?: return false
        passphrase.fill(0)
        return true
    }

    private fun debug_log(message: String) {
        if (org.astermail.android.BuildConfig.DEBUG) {
            android.util.Log.w("RatchetBootstrap", message)
        }
    }

    private sealed class PublishedKeySearch {
        data class Held(val keys: VaultRatchetKeys) : PublishedKeySearch()
        object NotHeld : PublishedKeySearch()
        object Unavailable : PublishedKeySearch()
    }

    private suspend fun search_published_keys(): PublishedKeySearch {
        val published = when (val lookup = lookup_own_published_bundle()) {
            is OwnBundleRead.Found -> lookup.view.identity_public_b64?.takeIf { it.isNotBlank() }
                ?: return PublishedKeySearch.Unavailable
            OwnBundleRead.Missing -> return PublishedKeySearch.NotHeld
            OwnBundleRead.Unavailable -> return PublishedKeySearch.Unavailable
        }
        val vault_json = cached_vault_json() ?: return PublishedKeySearch.Unavailable
        val held = ratchet_sets_in(vault_json) +
            ratchet_sets_of(session_key_store.get_ratchet_previous_keys_json())
        ratchet_set_holding(published, held)?.let { return PublishedKeySearch.Held(it) }

        val entries = try {
            keys_api.get_vault_history()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return PublishedKeySearch.Unavailable
        require_publish_owner()
        val passphrase = session_key_store.get_passphrase() ?: return PublishedKeySearch.Unavailable
        try {
            for (entry in entries) {
                val archived = open_archived_vault(entry, passphrase) ?: continue
                ratchet_set_holding(published, ratchet_sets_in(archived))
                    ?.let { return PublishedKeySearch.Held(it) }
            }
        } finally {
            passphrase.fill(0)
        }
        return PublishedKeySearch.NotHeld
    }

    private fun open_archived_vault(entry: VaultHistoryEntry, passphrase: ByteArray): org.json.JSONObject? =
        runCatching {
            val plain = CryptoNative.unwrap_vault(
                base64_decode(entry.encrypted_vault),
                base64_decode(entry.vault_nonce),
                passphrase,
                null,
                allow_unbound = true,
                own_vault = false,
            ).plaintext
            try {
                org.json.JSONObject(String(plain, Charsets.UTF_8))
            } finally {
                plain.fill(0)
            }
        }.getOrNull()

    private fun save_held_ratchet_set(keys: VaultRatchetKeys): LocalRatchetKeys? {
        val identity_jwk = keys.identity_jwk ?: return null
        val identity_public_b64 = public_b64_of_private_jwk(identity_jwk) ?: return null
        val held_prekey_public = public_b64_of_private_jwk(keys.signed_prekey_jwk)
        val signed_prekey_jwk: String
        val signed_prekey_public_b64: String
        if (held_prekey_public != null) {
            signed_prekey_jwk = keys.signed_prekey_jwk!!
            signed_prekey_public_b64 = held_prekey_public
        } else {
            val fresh_prekey = RatchetCrypto.generate_p256_keypair()
            signed_prekey_jwk = RatchetCrypto.p256_private_to_jwk(fresh_prekey.private_key)
            signed_prekey_public_b64 = RatchetCrypto.b64_encode(fresh_prekey.public_raw)
        }
        val pq_public_b64 = keys.pq_identity_public_b64
        val pq_secret_b64 = if (pq_public_b64 == null) {
            null
        } else {
            keys.pq_identity_secret_b64 ?: keys.pq_identity_seed_b64?.let { expand_pq_identity_secret(it) }
        }
        retain_local_ratchet_keys(
            session_key_store,
            identity_jwk,
            signed_prekey_jwk,
            pq_public_b64.takeIf { pq_secret_b64 != null },
        )
        session_key_store.put_ratchet_keys(
            identity_jwk = identity_jwk,
            identity_public_b64 = identity_public_b64,
            signed_prekey_jwk = signed_prekey_jwk,
            signed_prekey_public_b64 = signed_prekey_public_b64,
        )
        if (pq_secret_b64 != null) session_key_store.put_ratchet_pq_identity(pq_secret_b64, pq_public_b64)
        return LocalRatchetKeys(identity_public_b64, signed_prekey_public_b64)
    }

    private suspend fun ensure_local_ratchet_keys(): LocalRatchetKeys? {
        val local_identity_jwk = session_key_store.get_ratchet_identity_jwk()
        val local_spk_jwk = session_key_store.get_ratchet_signed_prekey_jwk()
        val local_spk_pub = session_key_store.get_ratchet_signed_prekey_public_b64()
        if (local_identity_jwk != null && local_spk_jwk != null && local_spk_pub != null) {
            val identity_public_b64 = runCatching {
                RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(local_identity_jwk))
            }.getOrNull() ?: return null
            return LocalRatchetKeys(identity_public_b64, local_spk_pub)
        }

        when (val vault_state = read_vault_ratchet_identity()) {
            is VaultRatchetIdentity.Present -> {
                val identity_public_b64 = runCatching {
                    RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(vault_state.identity_jwk))
                }.getOrNull() ?: return null
                val vault_spk_jwk = vault_state.signed_prekey_jwk
                val vault_spk_public = vault_state.signed_prekey_public_b64
                if (vault_spk_jwk != null && vault_spk_public != null) {
                    session_key_store.put_ratchet_keys(
                        identity_jwk = vault_state.identity_jwk,
                        identity_public_b64 = identity_public_b64,
                        signed_prekey_jwk = vault_spk_jwk,
                        signed_prekey_public_b64 = vault_spk_public,
                    )
                    return LocalRatchetKeys(identity_public_b64, vault_spk_public)
                }
                val fresh_prekey = RatchetCrypto.generate_p256_keypair()
                val fresh_prekey_jwk = RatchetCrypto.p256_private_to_jwk(fresh_prekey.private_key)
                val fresh_prekey_public = RatchetCrypto.b64_encode(fresh_prekey.public_raw)
                session_key_store.put_ratchet_keys(
                    identity_jwk = vault_state.identity_jwk,
                    identity_public_b64 = identity_public_b64,
                    signed_prekey_jwk = fresh_prekey_jwk,
                    signed_prekey_public_b64 = fresh_prekey_public,
                )
                return LocalRatchetKeys(identity_public_b64, fresh_prekey_public)
            }
            VaultRatchetIdentity.Unavailable -> return null
            VaultRatchetIdentity.Empty -> Unit
        }
        if (session_key_store.key_recovery_pending()) return null

        if (public_b64_of_private_jwk(local_identity_jwk) != null) {
            return save_held_ratchet_set(
                VaultRatchetKeys(identity_jwk = local_identity_jwk, signed_prekey_jwk = local_spk_jwk),
            )
        }

        val search = search_published_keys()
        require_publish_owner()
        if (session_key_store.key_recovery_pending()) return null
        when (search) {
            is PublishedKeySearch.Held -> return save_held_ratchet_set(search.keys)
            PublishedKeySearch.Unavailable -> return null
            PublishedKeySearch.NotHeld -> Unit
        }

        val identity_pair = RatchetCrypto.generate_p256_keypair()
        val signed_prekey_pair = RatchetCrypto.generate_p256_keypair()

        val identity_jwk = RatchetCrypto.p256_private_to_jwk(identity_pair.private_key)
        val signed_prekey_jwk = RatchetCrypto.p256_private_to_jwk(signed_prekey_pair.private_key)
        val identity_public_b64 = RatchetCrypto.b64_encode(identity_pair.public_raw)
        val signed_prekey_public_b64 = RatchetCrypto.b64_encode(signed_prekey_pair.public_raw)

        session_key_store.put_ratchet_keys(
            identity_jwk = identity_jwk,
            identity_public_b64 = identity_public_b64,
            signed_prekey_jwk = signed_prekey_jwk,
            signed_prekey_public_b64 = signed_prekey_public_b64,
        )

        return LocalRatchetKeys(identity_public_b64, signed_prekey_public_b64)
    }

    private sealed class VaultRatchetIdentity {
        data class Present(
            val identity_jwk: String,
            val signed_prekey_jwk: String?,
            val signed_prekey_public_b64: String?,
        ) : VaultRatchetIdentity()
        object Empty : VaultRatchetIdentity()
        object Unavailable : VaultRatchetIdentity()
    }

    private fun read_vault_ratchet_identity(): VaultRatchetIdentity {
        val vault_json = cached_vault_json() ?: return VaultRatchetIdentity.Unavailable
        val keys = parse_vault_ratchet_keys(vault_json)
        val identity_jwk = keys.identity_jwk ?: return VaultRatchetIdentity.Empty
        return if (keys.has_signed_prekey) {
            VaultRatchetIdentity.Present(identity_jwk, keys.signed_prekey_jwk, keys.signed_prekey_public_b64)
        } else {
            VaultRatchetIdentity.Present(identity_jwk, null, null)
        }
    }

    private class IdentityPersist(val outcome: VaultUpdateOutcome?, val is_changed: Boolean)

    internal suspend fun persist_ratchet_identity_to_vault_if_needed(): Boolean =
        persist_ratchet_identity().is_changed

    private suspend fun persist_ratchet_identity(): IdentityPersist {
        val not_tried = IdentityPersist(null, false)
        val identity_jwk = session_key_store.get_ratchet_identity_jwk() ?: return not_tried
        val local_spk_jwk = session_key_store.get_ratchet_signed_prekey_jwk() ?: return not_tried
        val local_spk_pub = session_key_store.get_ratchet_signed_prekey_public_b64() ?: return not_tried
        if (!has_passphrase()) return not_tried

        var adopted_prekey: VaultSignedPrekey? = null
        var generated: GeneratedPqIdentity? = null
        val outcome = vault_updates.update_identity(vault_updates.session()) { draft ->
            val vault_json = draft.vault
            draft.device_key_set = local_ratchet_key_entry(session_key_store)
            adopted_prekey = null
            generated = null
            val vault_identity_jwk = vault_json.optString("ratchet_identity_key", "")
            if (vault_identity_jwk.isNotBlank() && vault_identity_jwk != identity_jwk) {
                debug_log("skipped vault write: the vault holds a different ratchet identity")
                return@update_identity VaultEdit.ABORT
            }

            val previous_before = vault_json.optJSONArray("ratchet_previous_keys")
                ?.let { org.json.JSONArray(it.toString()) }
            val prekey = vault_signed_prekey_to_adopt(vault_json, session_key_store)
            adopted_prekey = prekey
            if (prekey != null) {
                fold_fitting_local_ratchet_keys_into_vault(draft, session_key_store)
            }
            val spk_jwk = prekey?.jwk ?: local_spk_jwk
            val spk_pub = prekey?.public_b64 ?: local_spk_pub

            val identity_current = vault_json.optString("ratchet_identity_key", "") == identity_jwk &&
                vault_json.optString("ratchet_signed_prekey", "") == spk_jwk &&
                vault_json.optString("ratchet_signed_prekey_public", "") == spk_pub

            val fresh_pq = generate_pq_identity_into(vault_json)
            generated = fresh_pq
            val previous_changed = !retained_key_sets_equal(
                previous_before,
                vault_json.optJSONArray("ratchet_previous_keys"),
            )

            if (identity_current && fresh_pq == null && !previous_changed) {
                return@update_identity VaultEdit.UNCHANGED
            }

            if (!identity_current) {
                retain_vault_key_set(vault_json, identity_jwk, spk_jwk)
            }

            vault_json.put("ratchet_identity_key", identity_jwk)
            vault_json.put("ratchet_signed_prekey", spk_jwk)
            vault_json.put("ratchet_signed_prekey_public", spk_pub)
            vault_json.put("ratchet_regen_v4_done", true)
            runCatching { RatchetCrypto.p256_public_raw_from_private_jwk(identity_jwk) }
                .getOrNull()
                ?.let { vault_json.put("ratchet_identity_public", base64_encode(it)) }
            VaultEdit.CHANGED
        }
        note_repair_outcome(outcome)

        val prekey = adopted_prekey
        val fresh_pq = generated
        val is_changed = when (outcome) {
            is VaultUpdateOutcome.Unchanged ->
                prekey != null && adopt_vault_signed_prekey(session_key_store, prekey)
            is VaultUpdateOutcome.Written -> {
                val prekey_adopted = prekey != null && adopt_vault_signed_prekey(session_key_store, prekey)
                if (fresh_pq == null) return IdentityPersist(outcome, prekey_adopted)
                retain_local_ratchet_keys(session_key_store, null, null, fresh_pq.public_b64)
                session_key_store.put_ratchet_pq_identity(fresh_pq.secret_b64, fresh_pq.public_b64)
                debug_log("generated pq identity for user ${session_key_store.get_user_id()}")
                true
            }
            else -> false
        }
        return IdentityPersist(outcome, is_changed)
    }

    private data class GeneratedPqIdentity(val secret_b64: String, val public_b64: String)

    private fun generate_pq_identity_into(vault_json: org.json.JSONObject): GeneratedPqIdentity? {
        val existing_public = vault_json.optString("ratchet_pq_identity_public", "")
        val existing_seed = vault_json.optString("ratchet_pq_identity_seed", "")
        val existing_secret = vault_json.optString("ratchet_pq_identity_key", "")
            .ifBlank { existing_seed.takeIf { it.isNotBlank() }?.let { expand_pq_identity_secret(it) }.orEmpty() }
        if (existing_secret.isNotBlank() && existing_public.isNotBlank()) {
            if (session_key_store.get_ratchet_pq_identity_secret().isNullOrBlank() ||
                session_key_store.get_ratchet_pq_identity_public() != existing_public
            ) {
                retain_local_pq_identity_in_vault(vault_json, session_key_store)
                retain_local_ratchet_keys(session_key_store, null, null, existing_public)
                session_key_store.put_ratchet_pq_identity(existing_secret, existing_public)
            }
            return null
        }

        val pair = runCatching { RatchetCrypto.ml_kem_768_generate_keypair() }
            .onFailure { debug_log("ml_kem keygen threw: ${it.javaClass.simpleName}: ${it.message}") }
            .getOrNull() ?: return null

        val secret_b64 = RatchetCrypto.b64_encode(pair.secret_key)
        val public_b64 = RatchetCrypto.b64_encode(pair.public_key)
        val seed_b64 = RatchetCrypto.b64_encode(pair.seed)
        pair.secret_key.fill(0)
        pair.seed.fill(0)

        retain_vault_pq_identity(vault_json)
        retain_local_pq_identity_in_vault(vault_json, session_key_store)
        vault_json.put("ratchet_pq_identity_key", secret_b64)
        vault_json.put("ratchet_pq_identity_public", public_b64)
        vault_json.put("ratchet_pq_identity_seed", seed_b64)

        return GeneratedPqIdentity(secret_b64, public_b64)
    }

    private suspend fun signed_prekey_signature(
        identity_public_b64: String,
        signed_prekey_public_b64: String,
        pq_identity_public_b64: String?,
    ): String? {
        val signing_key = published_signing_key() ?: return null
        return pgp_prekey_signature(
            signing_key,
            identity_public_b64,
            signed_prekey_public_b64,
            pq_identity_public_b64,
        )
    }

    private data class AccountBindingFields(
        val signing_public_key: String,
        val account_signature: String,
    )

    private suspend fun account_binding_fields(keys: LocalRatchetKeys, pq_public: String): AccountBindingFields? {
        val bundle_key = HandshakeV5.derive_bundle_signing_key(session_key_store.get_ratchet_identity_jwk())
            ?: return null
        val signing_key = published_signing_key() ?: return null
        val passphrase_bytes = session_key_store.get_passphrase() ?: return null
        val passphrase = org.astermail.android.util.passphrase_chars(passphrase_bytes)
        passphrase_bytes.fill(0)
        return runCatching {
            val armored = PrekeyBindingSigner.sign_cleartext(
                armored_secret_key = signing_key,
                passphrase = passphrase,
                text = PrekeyBindingSigner.canonical_binding_v3(
                    kem_identity_key_b64 = keys.identity_public_b64,
                    signed_prekey_b64 = keys.signed_prekey_public_b64,
                    pq_identity_key_b64 = pq_public,
                    signing_public_key_b64 = bundle_key.identity_public,
                    x3dh_max_version = HandshakeV5.VERSION,
                ),
            )
            AccountBindingFields(
                signing_public_key = bundle_key.identity_public,
                account_signature = base64_encode(armored.toByteArray(Charsets.UTF_8)),
            )
        }
            .onFailure { debug_log("account binding signature threw: ${it.javaClass.simpleName}") }
            .also { passphrase.fill('\u0000') }
            .getOrNull()
    }

    private suspend fun published_signing_key(): String? {
        val candidates = PublishedSigningKey.candidates(
            identity_key = session_key_store.get_identity_key(),
            previous_keys = vault_previous_keys() + session_key_store.get_previous_keys().orEmpty(),
        )
        val published_fingerprint = try {
            encryption_api.get_pgp_key_info().let {
                org.astermail.android.auth.internal_pgp_fingerprint_or_blank(it.fingerprint, it.role)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: ApiError.NotFoundError) {
            ""
        } catch (error: Throwable) {
            debug_log("published pgp key lookup threw: ${error.javaClass.simpleName}")
            return null
        }
        return when (val choice = PublishedSigningKey.choose(candidates, published_fingerprint)) {
            is PublishedSigningKeyChoice.Selected -> choice.armored_secret_key
            PublishedSigningKeyChoice.NotHeld -> {
                debug_log("deferred upload: the vault does not hold the published pgp key")
                null
            }
            PublishedSigningKeyChoice.NoCandidates -> null
        }
    }

    private fun vault_previous_keys(): List<String> {
        val (encrypted_vault_b64, vault_nonce_b64) = session_key_store.get_encrypted_vault()
            ?: return emptyList()
        val passphrase = session_key_store.get_passphrase() ?: return emptyList()
        return runCatching {
            val plain = CryptoNative.unwrap_vault(
                base64_decode(encrypted_vault_b64),
                base64_decode(vault_nonce_b64),
                passphrase,
                session_key_store.get_vault_kdf_iterations(),
            ).plaintext
            val json = org.json.JSONObject(String(plain, Charsets.UTF_8))
            plain.fill(0)
            val keys = mutableListOf<String>()
            json.optString("identity_key").takeIf { it.isNotBlank() }?.let { keys.add(it) }
            val previous = json.optJSONArray("previous_keys")
            if (previous != null) {
                for (index in 0 until previous.length()) {
                    previous.optString(index).takeIf { it.isNotBlank() }?.let { keys.add(it) }
                }
            }
            keys.toList()
        }.getOrDefault(emptyList())
    }

    private fun pgp_prekey_signature(
        signing_key: String,
        identity_public_b64: String,
        signed_prekey_public_b64: String,
        pq_identity_public_b64: String?,
    ): String? = signed_text_b64(
        signing_key,
        PrekeyBindingSigner.binding_for_bundle(
            identity_public_b64,
            signed_prekey_public_b64,
            pq_identity_public_b64,
        ),
    )

    suspend fun sign_owner_text(text: String): String? {
        val signing_key = published_signing_key()
            ?: session_key_store.get_identity_key()?.takeIf { it.isNotBlank() }
            ?: return null
        return signed_text_b64(signing_key, text)
    }

    private fun signed_text_b64(signing_key: String, text: String): String? {
        val passphrase_bytes = session_key_store.get_passphrase() ?: return null
        val passphrase = org.astermail.android.util.passphrase_chars(passphrase_bytes)
        passphrase_bytes.fill(0)
        return runCatching {
            val armored = PrekeyBindingSigner.sign_cleartext(
                armored_secret_key = signing_key,
                passphrase = passphrase,
                text = text,
            )
            base64_encode(armored.toByteArray(Charsets.UTF_8))
        }
            .onFailure { debug_log("pgp prekey signature threw: ${it.javaClass.simpleName}: ${it.message}") }
            .also { passphrase.fill('\u0000') }
            .getOrNull()
    }

    private fun uploaded_generation(user_id: String): Int {
        val prefs = context.getSharedPreferences(UPLOADED_FLAG_PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getInt(UPLOADED_GENERATION_PREFIX + user_id, 0)
        if (stored > 0) {
            return stored
        }
        return if (prefs.getBoolean(UPLOADED_FLAG_PREFIX + user_id, false)) 1 else 0
    }

    private fun mark_uploaded(user_id: String) {
        val prefs = context.getSharedPreferences(UPLOADED_FLAG_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(UPLOADED_FLAG_PREFIX + user_id, true)
            .putInt(UPLOADED_GENERATION_PREFIX + user_id, BUNDLE_UPLOAD_GENERATION)
            .apply()
    }

    private fun base64_decode(s: String): ByteArray = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
    private fun base64_encode(bytes: ByteArray): String = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
}
