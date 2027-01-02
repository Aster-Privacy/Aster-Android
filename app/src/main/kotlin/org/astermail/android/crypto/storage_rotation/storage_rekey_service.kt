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

package org.astermail.android.crypto.storage_rotation

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Collections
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
import kotlinx.coroutines.withContext
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ratchet.RatchetApiImpl
import org.astermail.android.auth.RecoveryBackupVaultFields
import org.astermail.android.auth.same_account
import org.astermail.android.auth.vault_identity_key_materials
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.folders.FOLDER_KEY_PINS_FIELD
import org.astermail.android.folders.merge_folder_key_pins
import org.astermail.android.mail.ratchet.PublishOwnerSource
import org.astermail.android.mail.ratchet.collect_vault_key_fingerprints
import org.astermail.android.mail.ratchet.fold_fitting_local_ratchet_keys_into_vault
import org.astermail.android.mail.vault_has_shared_scheduled_snapshot
import org.astermail.android.mail.vault_marks_mail_legacy_retired
import org.astermail.android.mail.vault_scheduled_untagged
import org.astermail.android.mail.ratchet.vault_prekey_seal_key
import org.astermail.android.mail.ratchet.vault_prekey_seal_migrated
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

object VaultWriteLock {
    val mutex = Mutex()
}

private const val PROGRESS_PREFS_NAME = "storage_rekey_progress"
private const val PROGRESS_KEY_PREFIX = "progress_"
private const val KEY_MATERIAL_ITERATIONS = 310000
private const val MAX_KEY_MATERIAL_SALTS = 4
private const val BACKUP_REFRESH_KEY_PREFIX = "backup_refresh_"
private const val BACKUP_KEYS_KEY_PREFIX = "backup_keys_"

private const val FOLDER_CURSOR_KEY_PREFIX = "unlocked_folder_cursor_"

class PrefsFolderRekeyCursorStore(
    private val prefs: SharedPreferences?,
    private val user_id: () -> String?,
) : FolderRekeyCursorStore {
    private fun key(): String? = user_id()?.let { FOLDER_CURSOR_KEY_PREFIX + it }

    private fun read(key: String): Map<String, FolderRekeyCursor> = decode_folder_cursors(prefs?.getString(key, null))

    @Synchronized
    override fun load(folder_id: String): FolderRekeyCursor? {
        val key = key() ?: return null
        return read(key)[folder_id]
    }

    @Synchronized
    override fun save(folder_id: String, cursor: FolderRekeyCursor) {
        val key = key() ?: return
        val next = read(key).toMutableMap()
        if (cursor == FolderRekeyCursor()) next.remove(folder_id) else next[folder_id] = cursor
        val editor = prefs?.edit() ?: return
        if (next.isEmpty()) editor.remove(key) else editor.putString(key, encode_folder_cursors(next))
        editor.apply()
    }

    @Synchronized
    override fun clear() {
        val key = key() ?: return
        prefs?.edit()?.remove(key)?.apply()
    }
}

class PrefsProgressStore(
    private val prefs: SharedPreferences?,
    private val user_id: String,
) : ProgressStore {
    private val key = PROGRESS_KEY_PREFIX + user_id

    override fun load(): ResealProgress? = decode_progress(prefs?.getString(key, null))

    override fun load_checked(): ResealProgress? {
        val store = prefs ?: throw IllegalStateException("prefs_unavailable")
        val raw = store.getString(key, null)
        if (raw.isNullOrBlank()) return null
        return decode_progress(raw) ?: throw IllegalStateException("progress_unreadable")
    }

    override fun save(progress: ResealProgress) {
        prefs?.edit()?.putString(key, encode_progress(progress))?.apply()
    }

    override fun clear() {
        prefs?.edit()?.remove(key)?.apply()
    }
}

private const val BLOCKED_SWEEP_NAME_PREFIX = SETTLED_SWEEP_ID + "_blocked_"

internal fun blocked_sweep_store(prefs: SharedPreferences?, user_id: String): ProgressStore =
    PrefsProgressStore(prefs, BLOCKED_SWEEP_NAME_PREFIX + user_id)

internal fun has_blocked_sweep_entry(prefs: SharedPreferences?): Boolean =
    prefs?.all?.keys?.any { it.startsWith(PROGRESS_KEY_PREFIX + BLOCKED_SWEEP_NAME_PREFIX) } ?: true

fun storage_password_keys(
    passphrase: ByteArray,
    salts: List<ByteArray>,
    derive_v1: (ByteArray) -> ByteArray? = {
        StorageWriteKey.password_storage_key(it, CryptoNative.legacy_storage_kdf_version)
    },
    derive_v2: (ByteArray) -> ByteArray? = {
        StorageWriteKey.password_storage_key(it, CryptoNative.stretched_storage_kdf_version)
    },
    derive_key_material: (ByteArray, ByteArray) -> ByteArray = { pass, salt ->
        CryptoNative.derive_pbkdf2_hash(pass, salt, KEY_MATERIAL_ITERATIONS)
    },
): List<ByteArray> {
    val keys = ArrayList<ByteArray>()
    runCatching { derive_v1(passphrase) }.getOrNull()?.let(keys::add)
    runCatching { derive_v2(passphrase) }.getOrNull()?.let(keys::add)
    for (salt in salts.take(MAX_KEY_MATERIAL_SALTS)) {
        if (salt.isEmpty()) continue
        runCatching { derive_key_material(passphrase, salt) }.getOrNull()?.let(keys::add)
    }
    return keys.filter { raw ->
        val keep = raw.size == RESEAL_KEY_LENGTH
        if (!keep) raw.fill(0)
        keep
    }
}

fun note_vault_written(sealed: SealedVault) {
    org.astermail.android.crypto.VaultBindingFloor.note_written(
        sealed.bound,
        encrypted_vault = decode_b64(sealed.encrypted_vault),
    )
    org.astermail.android.crypto.VaultOpenFloor.note_written(sealed.kdf_iterations)
}

fun absorb_vault_markers(store: SessionKeyStore, vault: JSONObject) {
    if (vault_marks_mail_legacy_retired(vault)) {
        store.get_user_id()?.takeIf { it.isNotBlank() }?.let(store::pin_mail_legacy_retired)
    }
    merge_folder_key_pins(vault.opt(FOLDER_KEY_PINS_FIELD))?.let { pins ->
        for (folder_id in pins.keys()) store.raise_folder_key_pin(folder_id, pins.getInt(folder_id))
    }
    store.absorb_scheduled_untagged_snapshot(
        vault_scheduled_untagged(vault),
        replace = vault_has_shared_scheduled_snapshot(vault),
    )
    store.mark_key_pins_restored_from_vault()
}

fun verify_identity_materials(local: List<String?>, vault: JSONObject): List<String?> =
    local + vault_identity_key_materials(vault) + listOf(vault.optString("identity_private_key", "")).filter { it.isNotEmpty() }

fun reseal_identity_materials(store: SessionKeyStore, vault: JSONObject): List<String?> =
    verify_identity_materials(StorageWriteKey.stored_identity_materials(store), vault)

fun reseal_extra_keks(store: SessionKeyStore): List<ByteArray> =
    store.get_legacy_keks().orEmpty().mapNotNull(StorageWriteKey::decode_legacy_key)

fun reseal_held_keks(store: SessionKeyStore): List<ByteArray> {
    val legacy = store.get_legacy_keks().orEmpty().toSet()
    return store.get_decrypt_keks().filter { it !in legacy }.mapNotNull(StorageWriteKey::decode_legacy_key)
}

fun absorb_rotated_vault(store: SessionKeyStore, vault: JSONObject, sealed: SealedVault) {
    if (is_rolled_back_vault(vault, store.vault_generation_floor())) return
    store.raise_vault_generation_floor(vault_generation(vault))
    store.put_encrypted_vault(sealed.encrypted_vault, sealed.vault_nonce, sealed.kdf_iterations)
    absorb_retired_marker(store, vault)
    absorb_vault_markers(store, vault)
    vault_prekey_seal_key(vault)?.let { key ->
        try {
            store.put_prekey_seal(key, vault_prekey_seal_migrated(vault))
        } finally {
            key.fill(0)
        }
    }
    val data_kek = vault.optString("data_kek", "")
    val incoming = ArrayList<String>()
    if (data_kek.isNotBlank()) {
        decode_b64(data_kek)?.let { raw ->
            if (raw.size == RESEAL_KEY_LENGTH) store.put_data_kek(raw)
            raw.fill(0)
        }
        incoming.add(data_kek)
    }
    val legacy = vault.optJSONArray("legacy_keks")
    for (i in 0 until (legacy?.length() ?: 0)) {
        val value = legacy?.optJSONObject(i)?.optString("k", "").orEmpty()
        if (value.isNotBlank()) incoming.add(value)
    }
    val current = store.get_legacy_keks().orEmpty()
    val merged = ArrayList<String>()
    for (value in incoming + current) {
        if (value.isNotBlank() && value !in merged) merged.add(value)
    }
    if (merged != current) store.put_legacy_keks(merged)
}

fun absorb_vault_for_owner(
    store: SessionKeyStore,
    owner: String?,
    vault: JSONObject,
    sealed: SealedVault,
): Boolean = store.write_for_owner(owner) {
    if (!sealed.from_server) note_vault_written(sealed)
    absorb_rotated_vault(store, vault, sealed)
}

fun local_storage_keys(store: SessionKeyStore): LocalStorageKeys {
    val data_kek = store.get_data_kek()
    val encoded = data_kek?.takeIf { it.size == RESEAL_KEY_LENGTH }?.let(::encode_b64)
    data_kek?.fill(0)
    return LocalStorageKeys(encoded, store.get_legacy_keks().orEmpty(), store.retired_storage_key_hashes())
}

class SessionVaultCodec(
    private val store: SessionKeyStore,
    private val passphrase_source: () -> ByteArray? = { store.get_passphrase() },
) : StorageVaultCodec {

    private fun passphrase(): ByteArray = passphrase_source() ?: throw IllegalStateException("locked")

    override fun decrypt(encrypted_vault: String, vault_nonce: String): JSONObject? =
        decrypt_at(encrypted_vault, vault_nonce, VaultKdf.DEFAULT_ITERATIONS)

    override fun encrypt(vault: JSONObject): SealedVault? = encrypt_at(vault, VaultKdf.DEFAULT_ITERATIONS)

    override suspend fun before_write() {
        org.astermail.android.api.keys.BoundWriteSwitches.refresh_for_vault_write()
    }

    override fun decrypt_at(encrypted_vault: String, vault_nonce: String, iterations: Int): JSONObject? =
        open(encrypted_vault, vault_nonce, iterations, null)

    override fun decrypt_sealed(sealed: SealedVault): JSONObject? =
        open(sealed.encrypted_vault, sealed.vault_nonce, sealed.kdf_iterations, allow_unbound = !sealed.bound)

    private fun open(encrypted_vault: String, vault_nonce: String, iterations: Int, allow_unbound: Boolean?): JSONObject? {
        val pass = passphrase()
        val plain = try {
            CryptoNative.decrypt_vault_with_password(
                decode_b64(encrypted_vault) ?: return null,
                decode_b64(vault_nonce) ?: return null,
                pass,
                iterations,
                allow_unbound,
            )
        } finally {
            pass.fill(0)
        }
        return try {
            JSONObject(String(plain, Charsets.UTF_8)).takeUnless { is_rolled_back_vault(it, store.vault_generation_floor()) }
        } finally {
            plain.fill(0)
        }
    }

    override fun encrypt_at(vault: JSONObject, iterations: Int): SealedVault? {
        val pass = passphrase()
        val plain = vault.toString().toByteArray(Charsets.UTF_8)
        return try {
            val envelope = CryptoNative.encrypt_vault_with_password(
                plain,
                pass,
                iterations,
                org.astermail.android.api.keys.BoundWriteSwitches.vault(),
            )
            SealedVault(encode_b64(envelope.encrypted_vault), encode_b64(envelope.vault_nonce), iterations, envelope.bound)
        } finally {
            plain.fill(0)
            pass.fill(0)
        }
    }

    override fun password_keys(vault: JSONObject): List<ByteArray> {
        val pass = passphrase()
        val salts = listOfNotNull(store.get_password_salt()) + store.get_retired_password_salts()
        return try {
            storage_password_keys(pass, salts)
        } finally {
            pass.fill(0)
            salts.forEach { it.fill(0) }
        }
    }

    override fun generate_key(): ByteArray = StorageWriteKey.random_data_kek()

    override fun fingerprints(vault: JSONObject): List<String> = collect_vault_key_fingerprints(vault)
}

fun session_vault_updater(
    api: ResealApi,
    store: SessionKeyStore,
    passphrase_source: () -> ByteArray? = { store.get_passphrase() },
    token_store: TokenStore? = null,
    owner: String? = store.get_user_id(),
): VaultUpdater = VaultUpdater(
    api = api,
    codec = SessionVaultCodec(store, passphrase_source),
    user_id = PublishOwnerSource(store, token_store)::current,
    lock = VaultWriteLock.mutex,
    on_vault_changed = { vault, sealed ->
        val absorbed = absorb_vault_for_owner(store, owner, vault, sealed)
        if (absorbed && !sealed.from_server) StorageRekeyService.note_vault_keys(vault)
    },
    local_keys = { local_storage_keys(store) },
    generation_floor = { store.vault_generation_floor() },
    owner = owner,
)

@Singleton
class VaultUpdates @Inject constructor(
    private val api_client: ApiClient,
    private val session_key_store: SessionKeyStore,
    private val token_store: TokenStore? = null,
) {
    fun session(): VaultUpdater =
        session_vault_updater(KtorResealApi(api_client), session_key_store, token_store = token_store)

    fun with_passphrase(passphrase: ByteArray): VaultUpdater =
        session_vault_updater(KtorResealApi(api_client), session_key_store, { passphrase.copyOf() }, token_store)

    suspend fun update_identity(
        updater: VaultUpdater,
        edit: suspend (VaultDraft) -> VaultEdit,
    ): VaultUpdateOutcome = update_identity_with_side_copy(
        updater,
        KtorResealApi(api_client),
        PgpStorageKeyWrapCrypto { session_key_store.get_passphrase() },
        edit,
    )
}

const val PUBLIC_CONSTANT_ENVELOPE_CLEAN = "public_constant_envelope_clean"

internal fun public_constant_verify_due(
    constants_retired: Boolean,
    legacy_retired: Boolean,
    data_kek_random: Boolean,
    key_matches: Boolean,
    envelope_clean: Boolean,
    mail_retired: Boolean,
): Boolean = !constants_retired && legacy_retired && data_kek_random && key_matches && envelope_clean && mail_retired

internal fun public_constant_verify_due_for(
    store: SessionKeyStore,
    data_kek_random: Boolean,
    key_matches: Boolean,
    envelope_clean: Boolean,
): Boolean = public_constant_verify_due(
    constants_retired = store.public_constants_retired(),
    legacy_retired = store.legacy_storage_keys_retired(),
    data_kek_random = data_kek_random,
    key_matches = key_matches,
    envelope_clean = envelope_clean,
    mail_retired = store.mail_legacy_retirement_readable() && store.mail_legacy_retired(),
)

internal fun envelope_pass_clean(previous: Boolean, sweep: ResealRunResult): Boolean = when {
    sweep.status != ResealRunStatus.DONE -> previous && sweep.blocked_total == 0
    sweep.reason == ENVELOPE_V2_NOT_DUE_REASON -> previous
    sweep.blocked_total > 0 -> false
    sweep.full_pass && sweep.incomplete.isEmpty() -> true
    else -> previous
}

internal fun record_envelope_pass(prefs: SharedPreferences?, key: String, sweep: ResealRunResult): Boolean {
    val store = prefs ?: return false
    val previous = runCatching { store.getBoolean(key, false) }.getOrDefault(false)
    val clean = envelope_pass_clean(previous, sweep)
    if (clean != previous) runCatching { store.edit().putBoolean(key, clean).commit() }
    return clean
}

@Singleton
class StorageRekeyService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api_client: ApiClient,
    private val session_key_store: SessionKeyStore,
) {
    private val prefs: SharedPreferences? by lazy {
        runCatching { SecurePrefs.open(context, PROGRESS_PREFS_NAME) }.getOrNull()
    }

    private val healed_users = Collections.synchronizedSet(HashSet<String>())
    private val side_copied = Collections.synchronizedSet(HashSet<String>())
    private val wraps_throttle = StorageKeyWrapsThrottle()

    companion object {
        @Volatile private var backup_builder: RecoveryBackupBuilder? = null

        fun install_backup_builder(builder: RecoveryBackupBuilder?) {
            backup_builder = builder
        }

        @Volatile private var vault_keys_listener: ((JSONObject) -> Unit)? = null
        private val backup_refresh_mutex = Mutex()
        private val run_mutex = Mutex()
        private val backup_scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val backup_retry_at = Collections.synchronizedMap(HashMap<String, Long>())
        private val memory_backup_keys = Collections.synchronizedMap(HashMap<String, Set<String>>())

        @Volatile private var backup_written_listener: ((String?, Collection<String>?) -> Unit)? = null

        fun note_vault_keys(vault: JSONObject) {
            runCatching { vault_keys_listener?.invoke(vault) }
        }

        fun note_backup_written(user_id: String?, keys: Collection<String>?) {
            runCatching { backup_written_listener?.invoke(user_id, keys) }
        }
    }

    fun watch_vault_keys() {
        vault_keys_listener = { vault -> offer_vault_keys(vault) }
        backup_written_listener = { user_id, keys ->
            val owner = user_id?.takeIf { it.isNotBlank() }
            if (owner != null) record_backup_keys(owner, written_backup_keys(keys))
        }
    }

    private fun vault_backup_keys(vault: JSONObject): Set<String> =
        runCatching { collect_vault_key_fingerprints(vault).toSet() }.getOrDefault(emptySet())

    private fun recorded_backup_keys(user_id: String): Set<String>? =
        decode_backup_keys(prefs?.getString(BACKUP_KEYS_KEY_PREFIX + user_id, null)) ?: memory_backup_keys[user_id]

    private fun record_backup_keys(user_id: String, keys: Set<String>) {
        memory_backup_keys[user_id] = keys
        prefs?.edit()?.putString(BACKUP_KEYS_KEY_PREFIX + user_id, encode_backup_keys(keys))?.apply()
    }

    private fun pending_storage_key_id(vault: JSONObject): String? {
        if (!needs_storage_reseal(VaultKeyView.of(vault))) return null
        val key = vault_random_storage_key(vault) ?: return null
        val key_id = wrap_key_id(key)
        key.fill(0)
        return key_id
    }

    private fun offer_vault_keys(vault: JSONObject) {
        if (backup_builder == null) return
        val user_id = session_key_store.get_user_id() ?: return
        val coverage =
            backup_coverage(recorded_backup_keys(user_id), vault_backup_keys(vault), vault_at_key_cap(vault))
        if (coverage != BackupCoverage.STALE) return
        if (!backup_retry_allowed(backup_retry_at[user_id], System.currentTimeMillis())) return
        val snapshot = JSONObject(vault.toString())
        backup_scope.launch { runCatching { refresh_backup_for(KtorResealApi(api_client), snapshot, user_id) } }
    }

    private val folder_queue by lazy {
        UnlockedFolderRekeyQueue(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            session_marker = { org.astermail.android.folders.folder_lock_store.unlock_session_marker(it) },
            run_batch = { items, still_unlocked, max_items -> rekey_unlocked_items(items, still_unlocked, max_items) },
            fetch_page = { folder_id, offset, trashed -> fetch_unlocked_folder_page(folder_id, offset, trashed) },
            cursors = PrefsFolderRekeyCursorStore(prefs) { session_key_store.get_user_id() },
        )
    }

    fun forget_session() {
        healed_users.clear()
        side_copied.clear()
        wraps_throttle.forget()
        coverage_asked.clear()
        folder_queue.forget()
    }

    fun offer_unlocked_folder_items(folder_id: String, items: List<JsonObject>) {
        if (!session_key_store.is_level2_admitted() || !is_unlocked()) return
        folder_queue.offer(folder_id, items)
    }

    private suspend fun rekey_unlocked_items(
        items: List<JsonObject>,
        still_unlocked: () -> Boolean,
        max_items: Int,
    ): ResealRunResult {
        val ready = { still_unlocked() && is_unlocked() && session_key_store.is_level2_admitted() }
        if (!ready()) return ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts(), "locked")
        return run_unlocked_folder_rekey(
            keys_source = { session_reseal_keys() },
            api = GatedResealApi(KtorResealApi(api_client), sleep = { delay(it) }, is_cancelled = { !ready() }),
            crypto = SessionEnvelopeV2Crypto(session_key_store),
            items = items,
            still_unlocked = ready,
            draft_in_use = { org.astermail.android.mail.LocalDraftActivity.is_in_use(it) },
            max_items = max_items,
        )
    }

    private suspend fun fetch_unlocked_folder_page(folder_id: String, offset: Int, trashed: Boolean): FolderRekeyPage? {
        if (!is_unlocked() || !session_key_store.is_level2_admitted()) return null
        val token = org.astermail.android.folders.folder_lock_store.unlocked_folder_label_token(folder_id) ?: return null
        val reply = KtorResealApi(api_client).get(unlocked_folder_page_path(token, offset, trashed))
        if (reply.status != 200) return null
        val data = reply.data as? JsonObject ?: return null
        return FolderRekeyPage(items = data.objects("items"), has_more = data.bool("has_more") == true)
    }

    private fun session_reseal_keys(): ResealKeys? {
        val raw = session_key_store.get_data_kek() ?: return null
        if (raw.size != RESEAL_KEY_LENGTH) {
            raw.fill(0)
            return null
        }
        return ResealKeys(raw, emptyList())
    }

    private fun wrap_crypto(): StorageKeyWrapCrypto =
        PgpStorageKeyWrapCrypto { session_key_store.get_passphrase() }

    private suspend fun heal_once(api: ResealApi, force: Boolean) {
        val user_id = session_key_store.get_user_id() ?: return
        if (!force && user_id in healed_users) return
        val gated = ThrottledWrapsApi(api, wraps_throttle, user_id)
        val result = heal_storage_key_from_side_copy(gated, session_vault_updater(api, session_key_store), wrap_crypto())
        if (result !is StorageKeyHeal.Skipped) {
            healed_users.add(user_id)
            wraps_throttle.note_settled(user_id)
        } else if (gated.fetched_ok) {
            wraps_throttle.note_unsettled(user_id)
        }
    }

    private suspend fun keep_side_copy(api: ResealApi, vault: JSONObject, user_id: String) {
        val still_owned = { same_account(session_key_store.get_user_id(), user_id) }
        if (!still_owned()) return
        val key = vault_random_storage_key(vault) ?: return
        val marker = user_id + ":" + wrap_key_id(key) + ":" + vault_identity_marker(vault).hashCode()
        key.fill(0)
        if (marker in side_copied) return
        val gated = ThrottledWrapsApi(api, wraps_throttle, user_id)
        val wraps = runCatching { list_storage_key_wraps(gated) }.getOrNull()
        val stored = wraps?.let {
            runCatching { store_side_copy(gated, wrap_crypto(), vault, it, may_write = still_owned) }.getOrNull()
        }
        if (stored == SideCopyStore.STORED || stored == SideCopyStore.CURRENT) {
            side_copied.add(marker)
            wraps_throttle.note_settled(user_id)
        } else if (gated.fetched_ok) {
            wraps_throttle.note_unsettled(user_id)
        }
    }

    private val coverage_asked = Collections.synchronizedSet(HashSet<String>())

    private suspend fun server_reports_stale(
        api: ResealApi,
        user_id: String,
        builder: RecoveryBackupBuilder,
        bound_before: Boolean,
        registration_only: Boolean,
    ): Boolean {
        if (!registration_only && user_id in coverage_asked) return false
        val reply = try {
            api.get(RECOVERY_CODES_STATUS_PATH)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (reply == null || reply.error || session_key_store.get_user_id() != user_id) return false
        server_backup_generation(reply)?.let(builder::note_server_generation)
        if (registration_only) return registration_backup_due(reply, user_id) { session_key_store.get_user_id() }
        val stale = needs_backup_refresh(reply, user_id, bound_before) { session_key_store.get_user_id() }
        if (!stale && !server_backup_unbound(reply)) coverage_asked.add(user_id)
        return stale
    }

    internal suspend fun merge_local_ratchet_keys(updater: VaultUpdater) {
        updater.update { draft ->
            val before = draft.vault.optJSONArray("ratchet_previous_keys")?.toString()
            fold_fitting_local_ratchet_keys_into_vault(draft, session_key_store)
            if (draft.vault.optJSONArray("ratchet_previous_keys")?.toString() == before) {
                VaultEdit.UNCHANGED
            } else {
                VaultEdit.CHANGED
            }
        }
    }

    internal fun recheck_registered_backup(user_id: String) {
        backup_scope.launch {
            runCatching { refresh_backup_for(KtorResealApi(api_client), null, user_id, ask_server = true) }
        }
    }

    private suspend fun refresh_backup_for(
        api: ResealApi,
        vault: JSONObject?,
        user_id: String,
        ask_server: Boolean = false,
    ) = backup_refresh_mutex.withLock {
        val builder = backup_builder ?: return@withLock
        if (session_key_store.get_user_id() != user_id) return@withLock
        val marker_key = BACKUP_REFRESH_KEY_PREFIX + user_id
        val key_id = vault?.let(::pending_storage_key_id)
        val key_due = key_id != null && prefs?.getString(marker_key, null) != key_id
        val keys = vault?.let(::vault_backup_keys).orEmpty()
        val keys_due = vault != null &&
            backup_coverage(recorded_backup_keys(user_id), keys, vault_at_key_cap(vault)) == BackupCoverage.STALE
        sync_format_readiness.install_api_if_absent { RatchetApiImpl(api_client) }
        val bound_before = vault != null && (RecoveryBackupVaultFields.format_v2(vault) ||
            RecoveryBackupVaultFields.generation(vault) > 0)
        val server_stale = !key_due && !keys_due && ask_server &&
            server_reports_stale(api, user_id, builder, bound_before, registration_only = vault == null)
        if (!key_due && !keys_due && !server_stale) return@withLock
        val guarded = CoverageBackupBuilder(
            inner = builder,
            vault_keys = { loaded -> vault_backup_keys(loaded) },
            recorded = { recorded_backup_keys(user_id) },
            record = { covered -> record_backup_keys(user_id, covered) },
            storage_key_due = { key_due },
            server_stale = server_stale,
            vault_at_cap = { loaded -> vault_at_key_cap(loaded) },
        )
        val updater = session_vault_updater(api, session_key_store)
        refresh_readiness_for(user_id) { session_key_store.get_user_id() }
        if (session_key_store.get_user_id() != user_id) return@withLock
        val attempt: suspend () -> BackupRefresh? = {
            try {
                refresh_recovery_backup(
                    api = api,
                    load = {
                        if (session_key_store.get_user_id() != user_id) null
                        else updater.latest()?.takeIf { session_key_store.get_user_id() == user_id }
                    },
                    update = { edit ->
                        session_key_store.get_user_id() == user_id && vault_recorded(updater.update(edit = edit))
                    },
                    builder = guarded,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        var result = attempt()
        if (session_key_store.get_user_id() != user_id) return@withLock
        if (result == BackupRefresh.DROPS_PUBLISHED_KEY) {
            try {
                merge_local_ratchet_keys(updater)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
            result = attempt()
            if (session_key_store.get_user_id() != user_id) return@withLock
        }
        when (result) {
            BackupRefresh.REFRESHED -> {
                if (key_due) prefs?.edit()?.putString(marker_key, key_id)?.apply()
                backup_retry_at.remove(user_id)
            }
            BackupRefresh.NO_CODES -> {
                if (key_due) prefs?.edit()?.putString(marker_key, key_id)?.apply()
                if (keys_due) record_backup_keys(user_id, keys)
                backup_retry_at.remove(user_id)
            }
            BackupRefresh.CODES_CHANGED -> {
                if (key_due) prefs?.edit()?.putString(marker_key, key_id)?.apply()
                backup_retry_at[user_id] = System.currentTimeMillis() + BACKUP_RETRY_DELAY_MS
            }
            BackupRefresh.VAULT_NOT_RECORDED -> backup_retry_at.remove(user_id)
            else -> if (!guarded.declined) {
                backup_retry_at[user_id] = System.currentTimeMillis() + BACKUP_RETRY_DELAY_MS
            }
        }
        Unit
    }

    private fun vault_recorded(outcome: VaultUpdateOutcome): Boolean =
        outcome is VaultUpdateOutcome.Written || outcome is VaultUpdateOutcome.Unchanged

    private fun outcome_vault(outcome: StorageVaultOutcome): JSONObject? = when (outcome) {
        is StorageVaultOutcome.Rotated -> outcome.vault
        is StorageVaultOutcome.Adopted -> outcome.vault
        is StorageVaultOutcome.Current -> outcome.vault
        is StorageVaultOutcome.Skipped -> null
    }

    private fun rotator(
        api: ResealApi,
        owner: String,
    ): StorageVaultRotator = StorageVaultRotator(
        api = api,
        codec = SessionVaultCodec(session_key_store),
        user_id = { session_key_store.get_user_id() },
        lock = VaultWriteLock.mutex,
        on_vault_changed = { vault, sealed ->
            absorb_vault_for_owner(session_key_store, owner, vault, sealed)
        },
        local_keys = { local_storage_keys(session_key_store) },
        upgrade_on_rotation = true,
        generation_floor = { session_key_store.vault_generation_floor() },
        owner = owner,
    )

    fun is_unlocked(): Boolean {
        val pass = session_key_store.get_passphrase() ?: return false
        pass.fill(0)
        return session_key_store.get_user_id() != null
    }

    suspend fun ensure_random_storage_key(): StorageVaultOutcome = withContext(Dispatchers.Default) {
        val user_id = session_key_store.get_user_id()
        if (user_id == null || !is_unlocked()) return@withContext StorageVaultOutcome.Skipped("locked")
        val api = KtorResealApi(api_client)
        runCatching { heal_once(api, force = false) }
        val outcome = rotator(api, user_id).ensure_random_storage_key()
        StorageKeyPendingNotice.observe(outcome)
        if (is_storage_key_pending(outcome)) runCatching { StorageRekeyWorker.enqueue(context) }
        outcome_vault(outcome)?.let { vault -> runCatching { keep_side_copy(api, vault, user_id) } }
        outcome
    }

    fun has_blocked_sweep(): Boolean = has_blocked_sweep_entry(prefs)

    fun current_user_id(): String? = session_key_store.get_user_id()

    suspend fun run(is_cancelled: () -> Boolean = { false }): ResealRunResult = run_mutex.withLock {
        run_now(is_cancelled)
    }

    private suspend fun run_now(is_cancelled: () -> Boolean): ResealRunResult = withContext(Dispatchers.Default) {
        val user_id = session_key_store.get_user_id()
        if (user_id == null || !is_unlocked()) {
            return@withContext ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts(), "locked")
        }
        val api = KtorResealApi(api_client)
        runCatching { heal_once(api, force = true) }
        val vault_rotator = rotator(api, user_id)
        val outcome = vault_rotator.ensure_random_storage_key()
        StorageKeyPendingNotice.observe(outcome)
        val vault = outcome_vault(outcome)
            ?: return@withContext ResealRunResult(
                ResealRunStatus.INTERRUPTED,
                StepCounts(),
                (outcome as? StorageVaultOutcome.Skipped)?.reason,
            )
        runCatching { keep_side_copy(api, vault, user_id) }
        runCatching { refresh_backup_for(api, vault, user_id, ask_server = true) }
        val proof_ids = current_login_proof_ids()
        val view = VaultKeyView.of(vault).let {
            it.copy(
                server_known_kek_ids = it.server_known_kek_ids + proof_ids,
                retired_key_hashes = it.retired_key_hashes + session_key_store.retired_storage_key_hashes(),
            )
        }
        val expected = view.data_kek.orEmpty()
        val materials = { reseal_identity_materials(session_key_store, vault) }
        val refused_old = listOfNotNull(session_key_store.get())
        val after_legacy = try {
            var extra_old: List<ByteArray> = emptyList()
            var held_old: List<ByteArray> = emptyList()
            val reseal = try {
                extra_old = reseal_extra_keks(session_key_store)
                held_old = reseal_held_keks(session_key_store)
                run_storage_reseal(
                    view = view,
                    api = GatedResealApi(api, sleep = { delay(it) }, is_cancelled = is_cancelled),
                    store = PrefsProgressStore(prefs, user_id),
                    finish = { data_kek -> vault_rotator.mark_storage_rekey_done(data_kek) },
                    still_current = { vault_rotator.server_storage_key_matches(expected) },
                    is_cancelled = is_cancelled,
                    extra_old_keys = extra_old,
                    gate = { check_rekey_gate(api) },
                    refused_old_keys = refused_old,
                    constant_materials = materials,
                    held_old_keys = held_old,
                    owner_id = user_id,
                )
            } finally {
                extra_old.forEach { it.fill(0) }
                held_old.forEach { it.fill(0) }
            }
            if (reseal.status != ResealRunStatus.NOT_NEEDED && reseal.status != ResealRunStatus.DONE) {
                return@withContext reseal
            }
            if (!view.data_kek_random || !local_key_matches(view)) return@withContext reseal
            val retired_before = session_key_store.legacy_storage_keys_retired()
            val sweep_step = if (retired_before) SETTLED_SWEEP_ID + "_repeat" else LEGACY_KEY_SWEEP_STEP
            val settled_sweep = PrefsProgressStore(prefs, SETTLED_SWEEP_ID + "_" + user_id)
            val legacy_keys = if (retired_before) {
                repeat_sweep_keys(session_key_store, settled_sweep)
            } else {
                StorageWriteKey.sweep_keys(session_key_store)
            }
            val key_set = legacy_keys?.map(StorageWriteKey::retired_key_hash)?.sorted()?.joinToString(",").orEmpty()
            val legacy = if (legacy_keys == null) {
                ResealRunResult(ResealRunStatus.INTERRUPTED, StepCounts(), LEGACY_KEY_RETIRE_PENDING)
            } else {
                var sweep_extra_old: List<ByteArray> = emptyList()
                var sweep_held_old: List<ByteArray> = emptyList()
                try {
                    sweep_extra_old = reseal_extra_keks(session_key_store)
                    sweep_held_old = reseal_held_keks(session_key_store)
                    run_legacy_key_sweep(
                        view = view,
                        api = GatedResealApi(api, sleep = { delay(it) }, is_cancelled = is_cancelled),
                        store = PrefsProgressStore(prefs, sweep_step + "_" + user_id),
                        legacy_keys = legacy_keys,
                        retire = {
                            retired_before ||
                                session_key_store.get_user_id() == user_id &&
                                StorageWriteKey.retire_legacy_keys(session_key_store, legacy_keys)
                        },
                        steps = if (retired_before) listOf(ratchet_states_step) else DEFAULT_RESEAL_STEPS,
                        still_current = { vault_rotator.server_storage_key_matches(expected) },
                        is_cancelled = is_cancelled,
                        gate = { check_rekey_gate(api) },
                        refused_old_keys = refused_old,
                        constant_materials = materials,
                        extra_old_keys = sweep_extra_old,
                        held_old_keys = sweep_held_old,
                        held_moves = PrefsProgressStore(prefs, sweep_step + "_moves_" + user_id),
                        owner_id = user_id,
                        settled_sweep = settled_sweep,
                        blocked_sweep = blocked_sweep_store(prefs, user_id),
                        key_in_use = !retired_before,
                        set_aside = { keys -> set_aside_legacy_keys(api, keys, user_id) },
                    )
                } finally {
                    legacy_keys.forEach { it.fill(0) }
                    sweep_extra_old.forEach { it.fill(0) }
                    sweep_held_old.forEach { it.fill(0) }
                }
            }
            if (!retired_before) {
                StorageKeyPendingNotice.observe_sweep(
                    legacy,
                    user_id,
                    key_set,
                    PrefsProgressStore(prefs, SAVED_CHATS_NOTICE_STEP + "_" + user_id),
                    PrefsProgressStore(prefs, SAVED_ITEMS_NOTICE_STEP + "_" + user_id),
                )
            }
            if (legacy.reason in KEY_KEPT_RECHECK_REASONS) StorageRekeyWorker.enqueue_recheck(context)
            if (legacy.status !in INCOMPLETE_SWEEP_STATUSES) {
                StorageRekeyWorker.record_first_run(context, user_id)
            }
            if (legacy.status in INCOMPLETE_SWEEP_STATUSES) legacy else reseal
        } finally {
            refused_old.forEach { it.fill(0) }
        }
        runCatching { publish_retired_marker(api, vault) }
        val recorded = JSONObject(vault.toString())
        val ids_changed = record_server_known_ids(recorded, proof_ids)
        val session_proof = listOfNotNull(session_key_store.get())
        val pending_keys = pending_storage_keys(recorded, session_proof)
        val resealed_ids = try {
            settle_pending_ids(
                view = view,
                pending_keys = if (local_key_matches(view)) pending_keys else emptyList(),
                reseal = after_legacy,
                attempts = PrefsProgressStore(prefs, PENDING_ID_SWEEP_STEP + "_attempts_" + user_id),
            ) { keys ->
                var held_keys: List<ByteArray> = emptyList()
                try {
                    held_keys = reseal_held_keks(session_key_store)
                    run_storage_reseal(
                        view = view,
                        api = GatedResealApi(api, sleep = { delay(it) }, is_cancelled = is_cancelled),
                        store = PrefsProgressStore(prefs, PENDING_ID_SWEEP_STEP + "_" + user_id),
                        finish = { StorageRekeyFinish.DONE },
                        still_current = { vault_rotator.server_storage_key_matches(expected) },
                        is_cancelled = is_cancelled,
                        extra_old_keys = keys,
                        gate = { check_rekey_gate(api) },
                        sweep = true,
                        refused_old_keys = session_proof,
                        constant_materials = materials,
                        tally = true,
                        held_old_keys = held_keys,
                        blocking = ::pending_blocked_rows,
                        owner_id = user_id,
                    )
                } finally {
                    held_keys.forEach { it.fill(0) }
                }
            }
        } finally {
            pending_keys.forEach { it.fill(0) }
            session_proof.forEach { it.fill(0) }
        }
        if (ids_changed || resealed_ids.isNotEmpty()) {
            runCatching {
                publish_server_known_ids(
                    session_vault_updater(api, session_key_store),
                    proof_ids,
                    resealed_ids,
                    expected,
                )
            }
        }
        val refusal_key = LEVEL2_REFUSED_UNTIL_KEY + user_id
        val pause_admission: (Long) -> Unit = { until -> prefs?.edit()?.putLong(refusal_key, until)?.apply() }
        val admitted = request_level2_admission_paced(
            api = api,
            paused_until = { prefs?.getLong(refusal_key, 0L) ?: 0L },
            pause_until = pause_admission,
        )
        session_key_store.set_level2_admitted(admitted)
        if (!admitted) return@withContext after_legacy
        run_vault_work_factor_step(
            admitted = admitted,
            password_ready = { is_unlocked() },
            store = PrefsProgressStore(prefs, VAULT_WORK_FACTOR_STEP + "_" + user_id),
            raise = { session_vault_updater(api, session_key_store).raise_work_factor() },
        )
        val sweep = run_envelope_v2_sweep(
            view = view,
            api = GatedResealApi(api, sleep = { delay(it) }, is_cancelled = is_cancelled),
            store = PrefsProgressStore(prefs, ENVELOPE_V2_STEP + "_" + user_id),
            crypto = SessionEnvelopeV2Crypto(session_key_store),
            is_cancelled = is_cancelled,
            draft_in_use = { org.astermail.android.mail.LocalDraftActivity.is_in_use(it) },
            on_not_admitted = {
                session_key_store.set_level2_admitted(false)
                pause_admission(System.currentTimeMillis() + REKEY_NOT_ADMITTED_WAIT_SECS * 1000L)
            },
        )
        val envelope_clean_key = PUBLIC_CONSTANT_ENVELOPE_CLEAN + "_" + user_id
        val envelope_clean = record_envelope_pass(prefs, envelope_clean_key, sweep)
        when (sweep.status) {
            ResealRunStatus.INTERRUPTED, ResealRunStatus.DEFERRED, ResealRunStatus.FAILED -> return@withContext sweep
            else -> Unit
        }
        if (!public_constant_verify_due_for(
                store = session_key_store,
                data_kek_random = view.data_kek_random,
                key_matches = local_key_matches(view),
                envelope_clean = envelope_clean,
            )
        ) {
            return@withContext after_legacy
        }
        val verify_refused = listOfNotNull(session_key_store.get())
        val verify = try {
            var verify_extra_old: List<ByteArray> = emptyList()
            var verify_held_old: List<ByteArray> = emptyList()
            try {
                verify_extra_old = reseal_extra_keks(session_key_store)
                verify_held_old = reseal_held_keks(session_key_store)
                run_public_constant_verify(
                    view = view,
                    owner_id = user_id,
                    api = GatedResealApi(api, sleep = { delay(it) }, is_cancelled = is_cancelled),
                    store = PrefsProgressStore(prefs, PUBLIC_CONSTANT_VERIFY_STEP + "_" + user_id),
                    use_pending = { session_key_store.public_constant_use_pending() },
                    use_seq = { session_key_store.public_constant_use_seq() },
                    clear_use = { session_key_store.clear_public_constant_use(it) },
                    retire = { session_key_store.retire_public_constants() },
                    still_current = { vault_rotator.server_storage_key_matches(expected) },
                    is_cancelled = is_cancelled,
                    identity_materials = materials,
                    gate = { check_rekey_gate(api) },
                    refused_old_keys = verify_refused,
                    escrow_holds = EscrowHoldTracker(
                        store = PrefsHoldLedgerStore(prefs, PUBLIC_CONSTANT_ESCROW_HOLDS + "_" + user_id),
                        vault_fresh = true,
                    ),
                    extra_old_keys = verify_extra_old,
                    held_old_keys = verify_held_old,
                )
            } finally {
                verify_extra_old.forEach { it.fill(0) }
                verify_held_old.forEach { it.fill(0) }
            }
        } finally {
            verify_refused.forEach { it.fill(0) }
        }
        if (verify.status == ResealRunStatus.DONE || verify.status == ResealRunStatus.NOT_NEEDED) after_legacy else verify
    }

    private fun current_login_proof_ids(): List<String> {
        val passphrase = session_key_store.get_passphrase() ?: return emptyList()
        return try {
            session_login_proof_ids(session_key_store, passphrase)
        } finally {
            passphrase.fill(0)
        }
    }

    private suspend fun set_aside_legacy_keys(api: ResealApi, keys: List<ByteArray>, user_id: String): Boolean {
        if (session_key_store.get_user_id() != user_id) return false
        val login_proof = session_key_store.get()
        val retiring = (keys + listOfNotNull(login_proof)).map(StorageWriteKey::retired_key_hash)
        login_proof?.fill(0)
        return session_vault_updater(api, session_key_store, owner = user_id)
            .set_aside_storage_keys(keys.map(::encode_b64), retiring)
    }

    private suspend fun publish_retired_marker(api: ResealApi, vault: JSONObject) {
        if (!session_key_store.legacy_storage_keys_retired()) return
        val local = session_key_store.retired_storage_key_hashes()
        if (!vault_lacks_retired_marker(vault, local)) return
        session_vault_updater(api, session_key_store).update { draft ->
            if (vault_lacks_retired_marker(draft.vault, local)) VaultEdit.CHANGED else VaultEdit.UNCHANGED
        }
    }

    private fun local_key_matches(view: VaultKeyView): Boolean {
        val server = decode_b64(view.data_kek.orEmpty()) ?: return false
        val local = session_key_store.get_data_kek()
        if (local == null) {
            server.fill(0)
            return false
        }
        val same = java.security.MessageDigest.isEqual(server, local)
        server.fill(0)
        local.fill(0)
        return same
    }
}
