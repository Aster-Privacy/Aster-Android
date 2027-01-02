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

package org.astermail.android.auth

import org.astermail.android.BuildConfig
import org.astermail.android.guard.guard_step_up_rejection
import org.astermail.android.is_rejected_second_factor_code
import org.astermail.android.settings.account_proof_prompts
import org.astermail.android.settings.reauth_demand_of
import org.astermail.android.settings.run_with_reauth
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.astermail.android.R
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Locale
import org.astermail.android.util.keep_finished_work
import org.astermail.android.util.passphrase_chars
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.AuthSaltCollisionException
import org.astermail.android.crypto.AuthSaltGuard
import org.astermail.android.crypto.PasswordKdf
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError
import org.astermail.android.api.auth.Argon2Params
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.ClientPgpKeyData
import org.astermail.android.api.auth.DeleteAccountRequest
import org.astermail.android.api.auth.EnrollPasswordV2Request
import org.astermail.android.api.auth.LoginRequest
import org.astermail.android.api.auth.LoginV3StartRequest
import org.astermail.android.api.auth.LoginResponse
import org.astermail.android.api.auth.LoginResult
import org.astermail.android.api.auth.RefreshOutcome
import org.astermail.android.api.auth.RegisterRequest
import org.astermail.android.api.auth.RotateLoginSaltRequest
import org.astermail.android.api.auth.SessionRefresher
import org.astermail.android.api.auth.TotpLoginVerifyRequest
import org.astermail.android.api.keys.BoundWriteSwitches
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.recovery.ConsumeInactiveKeySetRequest
import org.astermail.android.api.recovery.FetchInactiveKeySetRequest
import org.astermail.android.api.recovery.RecoveryApi
import org.astermail.android.api.recovery.RecoveryShareData
import org.astermail.android.api.recovery.SaveRecoveryBackupRequest
import org.astermail.android.api.recovery.UnlockInactiveWithCodeRequest
import org.astermail.android.api.security.StepUpKeyAssertion
import org.astermail.android.api.settings.ChangePasswordRequest
import org.astermail.android.api.settings.SettingsApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.PgpKeyPairResult
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.StoredAccount
import org.astermail.android.notifications.UnifiedPushState
import org.astermail.android.security.LockdownStore
import org.astermail.android.crypto.storage_rotation.VaultEdit
import org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome
import org.astermail.android.mail.ratchet.PublishOwner
import org.astermail.android.mail.ratchet.PublishOwnerChangedException
import org.astermail.android.mail.ratchet.PublishOwnerSource
import org.astermail.android.mail.ratchet.require_publish_owner
import org.astermail.android.storage.ThemeStore
import org.astermail.android.storage.TokenStore
import org.astermail.android.storage.TrustedDeviceStore

data class RegisterSuccess(val recovery_codes: List<String>, val recovery_backup_saved: Boolean = true, val recovery_email_required: Boolean = false)

data class TotpChallenge(
    val pending_login_token: String,
    val available_methods: List<String>,
    val password_hash_bytes: ByteArray,
    val password_bytes: ByteArray,
    val salt_bytes: ByteArray,
    val email: String,
    val remember_me: Boolean,
    val user_hash: String = "",
    val login_enrollment: PendingLoginEnrollment? = null,
    val login_v3_enroll_input: ByteArray? = null,
)

private const val UNAUTHORIZED_CHECK_COOLDOWN_MS = 10_000L
private const val VAULT_STEP_INLINE_TIMEOUT_MS = 15_000L
private const val RECOVERY_BACKUP_ATTEMPTS = 3
private const val SIGNUP_PGP_KEYGEN_ATTEMPTS = 3
private const val PUBLISHED_PGP_KEY_LOOKUP_ATTEMPTS = 3
private const val PUBLISHED_PGP_KEY_LOOKUP_BACKOFF_MS = 750L
private const val RECOVERY_BACKUP_RETRY_DELAY_MS = 1_200L
private const val ACCOUNT_SLOT_TIMEOUT_MS = 10_000L
private const val ACCOUNT_SLOT_RELEASE_TIMEOUT_MS = 3_000L
private const val SIGN_OUT_REQUEST_TIMEOUT_MS = 5_000L
private const val SIGN_OUT_RETRY_TIMEOUT_MS = 20_000L

class GuardLoginCredentials(
    val password_bytes: ByteArray,
    val password_hash_bytes: ByteArray,
    val salt_bytes: ByteArray,
    val user_hash: String,
) {
    fun wipe() {
        password_bytes.fill(0)
        password_hash_bytes.fill(0)
    }
}

class GuardSignInChallenge(
    val request_id: String,
    val guard_token: String,
    val expires_at: String,
    val methods: List<String>,
    val email: String,
    val user_id: String?,
    val credentials: GuardLoginCredentials?,
)

class GuardSignInRequired(val challenge: GuardSignInChallenge) : Exception("guard approval required")

class GuardCredentialsMissing : IllegalStateException("guard sign-in needs the password again")

sealed interface LoginOutcome {
    data object Success : LoginOutcome
    data class NeedsTotp(val challenge: TotpChallenge) : LoginOutcome
}

@Singleton
class AuthRepository @Inject constructor(
    private val auth_api: AuthApi,
    private val recovery_api: RecoveryApi,
    private val keys_api: org.astermail.android.api.keys.KeysApi,
    private val recovery_email_api: org.astermail.android.api.recovery_email.RecoveryEmailApi,
    private val settings_api: SettingsApi,
    private val encryption_api: org.astermail.android.api.encryption.EncryptionApi,
    private val api_client: ApiClient,
    private val session_refresher: SessionRefresher,
    private val token_store: TokenStore,
    private val session_key_store: SessionKeyStore,
    private val account_store: AccountStore,
    private val database_provider: dagger.Lazy<org.astermail.android.storage.search.AsterDatabase>,
    private val session_snapshot_store: SessionSnapshotStore,
    private val trusted_device_store: TrustedDeviceStore,
    private val mail_repository: org.astermail.android.mail.MailRepository,
    private val theme_store: ThemeStore,
    private val ratchet_bootstrap_service: org.astermail.android.mail.ratchet.RatchetBootstrapService,
    private val system_folder_bootstrap: org.astermail.android.mail.SystemFolderBootstrap,
    private val password_change_sent_mail: org.astermail.android.mail.PasswordChangeSentMail,
    private val identity_pins: dagger.Lazy<org.astermail.android.mail.ratchet.RatchetIdentityPinStore>,
    private val offer_preferences_store: org.astermail.android.ui.upgrade.OfferPreferencesStore,
    private val login_pins: LoginProofPinStore,
    private val external_pgp_key_store: dagger.Lazy<org.astermail.android.crypto.ExternalPgpKeyStore>,
    private val guard_device_store: dagger.Lazy<org.astermail.android.guard.GuardDeviceStore>,
    private val app_lock_store: dagger.Lazy<org.astermail.android.security.AppLockStore>,
    private val family_invites: dagger.Lazy<org.astermail.android.family.FamilyInvitesController>,
    @ApplicationContext private val context: Context,
) {

    private suspend fun database(): org.astermail.android.storage.search.AsterDatabase =
        org.astermail.android.di.database_open_gate.await("auth", database_provider)

    private val login_salt_records: LoginSaltRecordSource
        get() = login_pins

    private val recovery_backup_floors by lazy { RecoveryBackupFloors.of(context) }
    internal var move_archived_code_wraps: () -> Boolean = { org.astermail.android.BuildConfig.MOVE_ARCHIVED_CODE_WRAPS }
    internal var fold_vault_history: () -> Boolean = { org.astermail.android.BuildConfig.FOLD_VAULT_HISTORY }
    internal var sign_out_base_url: String = org.astermail.android.api.BuildConfig.API_BASE_URL
    internal var notify_removed_session: suspend (SignOutTokens) -> Unit = { tokens ->
        notify_server_of_sign_out(tokens, remove_account = true)
    }
    private val pending_sign_outs by lazy { PendingSignOutStore(context) }
    private val active_sign_outs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    internal var schedule_sign_out_retry: (String) -> Unit = { entry_id ->
        PendingSignOutWorker.enqueue(androidx.work.WorkManager.getInstance(context), entry_id)
    }
    internal var send_sign_out: suspend (SignOutTokens, SignOutPlan) -> SignOutOutcome = { tokens, plan ->
        SignOutRequest(
            tokens = tokens,
            base_url = sign_out_base_url,
            device_id = org.astermail.android.api.DeviceIdStore.get(context),
            save_tokens = { renewed -> runCatching { pending_sign_outs.update(renewed) } },
        ).send(plan)
    }
    private val preferences_cache by lazy { org.astermail.android.storage.PreferencesCacheStore(context) }

    private val _is_signed_in = MutableStateFlow(token_store.access_token != null)
    val is_signed_in: StateFlow<Boolean> = _is_signed_in.asStateFlow()
    private val _active_account_id = MutableStateFlow(
        if (token_store.access_token != null) account_store.get_current_id() else null,
    )
    val active_account_id: StateFlow<String?> = _active_account_id.asStateFlow()

    private val _session_expired = MutableStateFlow(false)
    val session_expired: StateFlow<Boolean> = _session_expired.asStateFlow()

    private val _forced_account_switch = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val forced_account_switch: SharedFlow<String> = _forced_account_switch.asSharedFlow()

    fun consume_session_expired() {
        _session_expired.value = false
    }

    private fun saved_vault_notice(entry: String): VaultOpenNotice {
        val prefs = { context.getSharedPreferences("vault_open_notice", android.content.Context.MODE_PRIVATE) }
        return VaultOpenNotice(
            load = { runCatching { prefs().getStringSet(entry, null)?.toSet() }.getOrNull().orEmpty() },
            save = { runCatching { prefs().edit().putStringSet(entry, it).apply() } },
        )
    }
    private val vault_open_notice by lazy { saved_vault_notice("accounts") }
    private val vault_older_copy_notice by lazy { saved_vault_notice("older_copy_accounts") }
    private val vault_older_copy_dismissed by lazy { saved_vault_notice("older_copy_dismissed") }
    val vault_open_failed: StateFlow<Set<String>> get() = vault_open_notice.failed
    val vault_older_copy: StateFlow<Set<String>> get() = vault_older_copy_notice.failed

    private fun clear_vault_notices(account_id: String) {
        vault_open_notice.report_opened(account_id)
        vault_older_copy_notice.report_opened(account_id)
        vault_older_copy_dismissed.report_opened(account_id)
    }

    private fun report_vault_open_failed(account_id: String) {
        vault_older_copy_notice.dismiss(account_id)
        vault_open_notice.report_failed(account_id)
    }

    private fun report_older_vault_copy(account_id: String) {
        vault_open_notice.dismiss(account_id)
        vault_older_copy_notice.report_failed(account_id)
    }

    private fun report_older_vault_copy_without_keys(account_id: String) {
        if (session_key_store.get_identity_key() != null) return
        if (account_id in vault_older_copy_dismissed.failed.value) return
        report_older_vault_copy(account_id)
    }

    internal fun require_current_vault(vault: org.json.JSONObject, account_id: String) {
        val floor = session_key_store.vault_generation_floor()
        if (!org.astermail.android.crypto.storage_rotation.is_rolled_back_vault(vault, floor)) return
        vault_older_copy_dismissed.dismiss(account_id)
        report_older_vault_copy(account_id)
        throw OlderVaultCopyException()
    }

    fun dismiss_vault_open_failed() {
        val account_id = session_key_store.get_user_id().orEmpty()
        if (account_id in vault_older_copy_notice.failed.value) vault_older_copy_dismissed.report_failed(account_id)
        vault_open_notice.dismiss(account_id)
        vault_older_copy_notice.dismiss(account_id)
    }

    private val unauthorized_check_running = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var last_unauthorized_check_ms = 0L

    private val background_scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    private val compact_key_uploads = CompactKeyUploadSchedule(background_scope, ::upload_missing_compact_keys)

    private val dead_session_mutex = kotlinx.coroutines.sync.Mutex()
    private val vault_commit_mutex = org.astermail.android.crypto.storage_rotation.VaultWriteLock.mutex
    private val vault_updates by lazy {
        org.astermail.android.crypto.storage_rotation.VaultUpdates(api_client, session_key_store, token_store)
    }
    private val storage_rekey_service by lazy {
        org.astermail.android.crypto.storage_rotation.StorageRekeyService(context, api_client, session_key_store)
    }

    @Volatile
    private var restore_deferred_by_lock = false

    private fun secrets_locked(): Boolean =
        !LockKeyHolder.is_open() &&
            (session_key_store.has_sealed_values() || session_snapshot_store.has_sealed_values())

    private suspend fun restore_first_candidate(excluded_id: String?): Boolean {
        val candidates = runCatching {
            account_store.get_all().filter { it.id != excluded_id && session_snapshot_store.has(it.id) }
        }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return false
        if (secrets_locked()) {
            restore_deferred_by_lock = true
            return false
        }
        for (candidate in candidates) {
            if (runCatching { try_restore_session(candidate.id) }.getOrDefault(false)) return true
        }
        return false
    }

    private fun resume_after_unlock() {
        if (_is_signed_in.value) {
            background_scope.launch { runCatching { ensure_pgp_key_published(KeyPublishMoment.UNLOCKED) } }
            schedule_ratchet_bootstrap(bypass_debounce = true)
            return
        }
        if (!restore_deferred_by_lock) return
        restore_deferred_by_lock = false
        background_scope.launch { runCatching { restore_first_candidate(null) } }
    }

    init {
        session_refresher.on_auth_failure { presented ->
            handle_refresh_auth_failure(presented)
        }
        session_refresher.on_revoked { presented ->
            handle_refresh_revoked(presented)
        }
        LockKeyHolder.add_open_listener { resume_after_unlock() }
        org.astermail.android.crypto.sync_format_readiness.install_api_if_absent {
            org.astermail.android.api.ratchet.RatchetApiImpl(api_client)
        }
        org.astermail.android.crypto.StorageKeyGate.install {
            storage_rekey_service.ensure_random_storage_key()
            val key = org.astermail.android.crypto.StorageWriteKey.write_key(session_key_store)
            key?.fill(0)
            key != null
        }
        org.astermail.android.crypto.storage_rotation.StorageRekeyService.install_backup_builder(
            object : org.astermail.android.crypto.storage_rotation.RecoveryBackupBuilder {
                override fun build(vault: org.json.JSONObject) = build_refresh_backup(vault)

                override fun saved(built: kotlinx.serialization.json.JsonObject) = note_saved_refresh_backup(built)

                override fun note_server_generation(generation: Long) = note_server_backup_generation(generation)

                override fun reaches_server_floor(vault: org.json.JSONObject, generation: Long) =
                    recovery_backup_floors.reaches_server_floor(
                        session_key_store.get_user_id(),
                        session_key_store.get_user_email(),
                        RecoveryBackupVaultFields.generation(vault),
                        generation,
                    )
            },
        )
        storage_rekey_service.watch_vault_keys()
    }

    private fun build_refresh_backup(vault: org.json.JSONObject): kotlinx.serialization.json.JsonObject? {
        val codes = org.astermail.android.crypto.storage_rotation.vault_recovery_codes(vault)
        if (codes.isEmpty()) return null
        val passphrase = session_key_store.get_passphrase() ?: return null
        val recovery_key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        try {
            val user_id = session_key_store.get_user_id()
            val email = session_key_store.get_user_email()
            val server_generation = user_id?.let { server_backup_generations[it] } ?: 0L
            val binding = recovery_backup_floors.next_binding(
                user_id,
                email,
                RecoveryBackupVaultFields.generation(vault),
                server_generation,
            )
            val format_v2 = try {
                choose_backup_format(
                    recovery_backup_floors.shows_bound_backup(user_id, email, vault, server_generation),
                    org.astermail.android.crypto.sync_format_readiness.peek(user_id).recovery_backup_v2_or_unknown,
                    binding,
                )
            } catch (_: RecoveryBackupBindingUnavailableException) {
                return null
            }
            val backup_plain = backup_vault_bytes(vault, passphrase.copyOf())
            val vault_backup = try {
                encrypt_vault_backup(backup_plain, recovery_key, binding, format_v2)
            } finally {
                backup_plain.fill(0)
            }
            val verifier_salt = generate_verifier_salt()
            val shares = codes.map { generate_recovery_share(it, recovery_key, verifier_salt) }
            val request = SaveRecoveryBackupRequest(
                recovery_shares = shares,
                encrypted_vault_backup = vault_backup.encrypted_data,
                vault_backup_nonce = vault_backup.nonce,
                recovery_key_salt = vault_backup.salt,
                refresh_only = true,
                backup_key_fingerprints =
                    org.astermail.android.crypto.storage_rotation.backup_key_fingerprints(vault),
            )
            return refresh_backup_json.encodeToJsonElement(SaveRecoveryBackupRequest.serializer(), request)
                as? kotlinx.serialization.json.JsonObject
        } finally {
            recovery_key.fill(0)
            passphrase.fill(0)
        }
    }

    private fun note_saved_refresh_backup(built: kotlinx.serialization.json.JsonObject) {
        val encoded = (built["encrypted_vault_backup"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return
        val binding = runCatching { recovery_backup_binding_of(base64_decode(encoded)) }.getOrNull() ?: return
        if (binding.user_id != session_key_store.get_user_id()) return
        recovery_backup_floors.raise(binding.user_id, binding.generation, session_key_store.get_user_email())
        recovery_backup_floors.mark_v2(binding.user_id, session_key_store.get_user_email())
    }

    private val server_backup_generations = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun note_server_backup_generation(generation: Long) {
        val user_id = session_key_store.get_user_id() ?: return
        server_backup_generations[user_id] = server_side_backup_generation(generation)
    }

    private val refresh_backup_json = kotlinx.serialization.json.Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private suspend fun run_vault_step_inline() {
        try {
            withTimeoutOrNull(VAULT_STEP_INLINE_TIMEOUT_MS) { storage_rekey_service.ensure_random_storage_key() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }
    private val publish_owner_source = PublishOwnerSource(session_key_store, token_store)
    private val pgp_publish_attempted_user_ids =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pgp_publish_waiting_user_ids =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pgp_proof_refused_user_ids =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val pgp_address_heal_attempted =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val system_folder_heal_attempted_user_ids =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())
    fun trigger_system_folder_bootstrap() {
        if (!_is_signed_in.value) return
        val user_id = session_key_store.get_user_id() ?: return
        if (!system_folder_heal_attempted_user_ids.add(user_id)) return
        background_scope.launch {
            val complete = runCatching { system_folder_bootstrap.ensure_system_folders() }
                .map { org.astermail.android.mail.SystemFolderBootstrap.has_every_system_folder(it) }
                .getOrDefault(false)
            if (!complete) system_folder_heal_attempted_user_ids.remove(user_id)
        }
    }

    private val account_key_loader = AccountKeyLoader(keys_api, session_key_store)

    private fun load_account_keks() {
        background_scope.launch { runCatching { account_key_loader.load() } }
        background_scope.launch {
            try {
                external_pgp_key_store.get().load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            }
        }
    }

    fun trigger_ratchet_bootstrap() {
        if (!_is_signed_in.value) return
        load_account_keks()
        if (BuildConfig.DEBUG) android.util.Log.w("RatchetBootstrap", "trigger_ratchet_bootstrap firing")
        schedule_ratchet_bootstrap(bypass_debounce = false)
    }

    private fun schedule_ratchet_bootstrap(bypass_debounce: Boolean) {
        ratchet_bootstrap_service.schedule_until_published(
            scope = background_scope,
            is_foreground = ::app_in_foreground,
            bypass_debounce = bypass_debounce,
        )
    }

    private fun app_in_foreground(): Boolean = runCatching {
        androidx.lifecycle.ProcessLifecycleOwner.get()
            .lifecycle.currentState
            .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    }.getOrDefault(true)

    suspend fun handle_unauthorized_signal(force: Boolean = false) {
        if (!_is_signed_in.value) return
        val now = System.currentTimeMillis()
        if (!force && now - last_unauthorized_check_ms < UNAUTHORIZED_CHECK_COOLDOWN_MS) return
        if (!unauthorized_check_running.compareAndSet(false, true)) return
        last_unauthorized_check_ms = now
        try {
            auth_api.me()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError.UnauthorizedError) {
            val presented = token_store.refresh_token
            when (try_refresh_session()) {
                RefreshOutcome.Success -> {
                    val refreshed = token_store.refresh_token
                    try {
                        auth_api.me()
                    } catch (e2: CancellationException) {
                        throw e2
                    } catch (e2: ApiError.UnauthorizedError) {
                        sign_out_dead_session(refreshed)
                    } catch (_: Throwable) {
                    }
                }
                RefreshOutcome.AuthFailed, RefreshOutcome.Revoked -> sign_out_dead_session(presented)
                RefreshOutcome.Transient -> {
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        } finally {
            unauthorized_check_running.set(false)
        }
    }

    private suspend fun handle_refresh_auth_failure(presented: String?) {
        if (presented.isNullOrEmpty()) return
        if (!_is_signed_in.value || presented != token_store.refresh_token) return
        if (!org.astermail.android.api.auth.confirm_session_rejected { auth_api.me() }) return
        sign_out_dead_session(presented)
    }

    private suspend fun handle_refresh_revoked(presented: String?) {
        if (presented.isNullOrEmpty()) return
        if (!_is_signed_in.value || presented != token_store.refresh_token) return
        sign_out_dead_session(presented)
    }

    private suspend fun sign_out_dead_session(presented: String?) {
        dead_session_mutex.withLock {
            if (!_is_signed_in.value) return
            if (presented != token_store.refresh_token) return
            val owner = resolve_account_id(session_token_owner(presented, null)) ?: session_key_store.get_user_id()
            withContext(NonCancellable) { force_sign_out(owner) }
        }
    }

    private fun resolve_account_id(subject: String?): String? {
        if (subject == null) return null
        return account_store.get_all().firstOrNull { same_account(it.id, subject) }?.id ?: subject
    }

    private fun current_tokens_belong_to(account_id: String): Boolean {
        val owner = session_token_owner(token_store.refresh_token, token_store.access_token) ?: return true
        return same_account(owner, account_id)
    }

    private fun persist_current_session_locked(csrf: String?) {
        val access = token_store.access_token
        val refresh = token_store.refresh_token
        if (access.isNullOrEmpty() && refresh.isNullOrEmpty()) return
        val owner = resolve_account_id(session_token_owner(refresh, access))
            ?: session_key_store.get_user_id()
            ?: return
        runCatching { session_snapshot_store.update_tokens(owner, null, access, refresh, csrf) }
    }

    private suspend fun install_session_tokens(access: String, refresh: String?, csrf: String?) {
        SessionRefreshGate.mutex.withLock {
            persist_current_session_locked(null)
            token_store.save(access, refresh ?: access)
            csrf?.let { api_client.set_csrf(it) }
            api_client.invalidate_bearer_cache()
        }
    }

    suspend fun refresh_session(): RefreshOutcome = try_refresh_session()

    suspend fun refresh_session_if_expiring() {
        if (!_is_signed_in.value) return
        val needs_refresh = org.astermail.android.api.auth.access_token_needs_refresh(
            token_store.access_token,
            System.currentTimeMillis() / 1000L,
            org.astermail.android.api.auth.RefreshTrigger.Foreground,
        )
        if (!needs_refresh) return
        try_refresh_session()
    }

    private suspend fun try_refresh_session(): RefreshOutcome {
        if (token_store.refresh_token == null) return RefreshOutcome.AuthFailed
        val outcome = session_refresher.refresh()
        if (outcome == RefreshOutcome.Success) {
            runCatching { refresh_session_snapshot() }
        }
        return outcome
    }

    suspend fun login(
        email: String,
        password: String,
        captcha_token: String? = null,
        remember_me: Boolean = true,
        fresh_captcha: (suspend () -> String?)? = null,
        sign_in_group: String? = null,
    ): Result<LoginOutcome> =
        PasswordForms.first_accepted(
            SignInAddress.clamp_password(password),
            captcha_token,
            fresh_captcha,
        ) { form, token ->
            login_with_form(email, SignInAddress.clamp_password(form), token, remember_me, sign_in_group)
        }

    private suspend fun login_with_form(
        email: String,
        password: String,
        captcha_token: String?,
        remember_me: Boolean,
        sign_in_group: String?,
    ): Result<LoginOutcome> = runCatching {
        val normalized = normalize_email(email)
        val trusted_token = trusted_device_store.get_token(normalized)
        val dotless_hash = CryptoNative.hash_email(normalized)
        val dotted_hash = CryptoNative.hash_email_keeping_dots(normalized)
        val (user_hash, salt_resp) = runCatching {
            dotless_hash to auth_api.get_user_salt(dotless_hash)
        }.getOrElse { error ->
            if (dotted_hash == dotless_hash) throw error
            dotted_hash to auth_api.get_user_salt(dotted_hash)
        }
        val kdf_version = LoginProof.read_kdf_version(salt_resp.kdf_version)
        val salt_bytes = base64_decode(salt_resp.salt)
        require_usable_auth_salt(salt_bytes)
        LoginSaltRule.require_v1_proof_allowed(
            salt_bytes,
            kdf_version,
            login_salt_records.find(LoginSaltRule.record_keys(user_hash, dotless_hash, dotted_hash)),
            LoginSaltCheck.sign_in,
        )
        val password_bytes = password.toByteArray(Charsets.UTF_8)
        val v1_bytes = derive_login_hash(password_bytes, salt_bytes)
        var login_v3_input: ByteArray? = null
        val v3_pin_keys = LoginProof.pin_keys(null, user_hash)
        val v3_seen = runCatching {
            login_pins.is_v3_seen(
                LoginProof.pin_keys(null, dotless_hash) + LoginProof.pin_keys(null, dotted_hash),
                salt_resp.login_v3,
            )
        }.getOrDefault(salt_resp.login_v3)
        val sign_in_proof = try {
            LoginV3.require_offered(v3_seen, salt_resp.login_v3)
            val selected = LoginProof.select_sign_in_proof(
                v1_bytes,
                kdf_version,
                v3_pin_keys,
                login_pins,
            )
            if (salt_resp.login_v3 || salt_resp.login_v3_enroll) {
                login_v3_input = runCatching { LoginV3.derive_input(v1_bytes) }.getOrNull()
            }
            selected
        } catch (refused: Throwable) {
            password_bytes.fill(0)
            throw refused
        } finally {
            v1_bytes.fill(0)
        }
        if (v3_seen && login_v3_input == null) {
            password_bytes.fill(0)
            sign_in_proof.proof.fill(0)
            sign_in_proof.enrollment?.wipe()
            throw AuthSaltCollisionException("login v3 input unavailable for an account that signs in with login v3")
        }
        val password_hash_bytes = sign_in_proof.proof
        val login_enrollment = sign_in_proof.enrollment
        val login_result = try {
            val password_hash_b64 = base64_encode(password_hash_bytes)
            val integrity = PlayIntegrityLogin.fetch(context, user_hash)
            val v3_input = login_v3_input?.takeIf { salt_resp.login_v3 }
            val v3_result = v3_input?.let { input ->
                LoginV3.sign_in(
                    auth_api,
                    input,
                    LoginV3StartRequest(
                        user_hash = user_hash,
                        captcha_token = captcha_token,
                        remember_me = remember_me,
                        integrity_token = integrity?.token,
                        integrity_nonce = integrity?.nonce,
                        device_label = login_device_label(),
                        sign_in_group = sign_in_group,
                    ),
                    trusted_token,
                )
            }
            if (v3_result != null) {
                runCatching { login_pins.pin_v3(v3_pin_keys) }
                v3_result
            } else {
                LoginV3.require_offered(v3_seen, offered = false)
                auth_api.login(
                    LoginRequest(
                        user_hash = user_hash,
                        password_hash = password_hash_b64,
                        captcha_token = captcha_token,
                        remember_me = remember_me,
                        integrity_token = integrity?.token,
                        integrity_nonce = integrity?.nonce,
                        device_label = login_device_label(),
                        sign_in_group = sign_in_group,
                    ),
                    trusted_device_token = trusted_token,
                )
            }
        } catch (failed: Throwable) {
            login_enrollment?.wipe()
            login_v3_input?.fill(0)
            if (failed is ApiError.GuardRequired) {
                throw GuardSignInRequired(
                    guard_challenge(
                        failed,
                        normalized,
                        GuardLoginCredentials(password_bytes, password_hash_bytes, salt_bytes, user_hash),
                    ),
                )
            }
            password_bytes.fill(0)
            password_hash_bytes.fill(0)
            throw failed
        }
        val login_v3_enroll_input = login_v3_input?.takeIf {
            login_enrollment == null && LoginV3.should_enroll(salt_resp.login_v3_enroll, salt_resp.login_v3)
        }
        if (login_v3_enroll_input == null) login_v3_input?.fill(0)

        when (login_result) {
            is LoginResult.TotpRequired -> {
                LoginOutcome.NeedsTotp(
                    TotpChallenge(
                        pending_login_token = login_result.challenge.pending_login_token,
                        available_methods = login_result.challenge.available_methods,
                        password_hash_bytes = password_hash_bytes,
                        password_bytes = password_bytes,
                        salt_bytes = salt_bytes,
                        email = normalized,
                        remember_me = remember_me,
                        user_hash = user_hash,
                        login_enrollment = login_enrollment,
                        login_v3_enroll_input = login_v3_enroll_input,
                    ),
                )
            }
            is LoginResult.Success -> {
                val enroll_proof = login_v3_enroll_input?.let { password_hash_bytes.copyOf() }
                try {
                    login_result.trusted_device_token?.takeIf { it.isNotBlank() }?.let { token ->
                        trusted_device_store.put_token(normalized, token)
                    }
                    complete_login(
                        login_result.response,
                        password_bytes,
                        password_hash_bytes,
                        salt_bytes,
                        user_hash,
                        login_enrollment,
                    )
                } catch (failed: Throwable) {
                    login_v3_enroll_input?.fill(0)
                    enroll_proof?.fill(0)
                    password_bytes.fill(0)
                    password_hash_bytes.fill(0)
                    throw failed
                }
                start_login_v3_enrollment(login_result.response.user_id, user_hash, login_v3_enroll_input, enroll_proof)
                LoginOutcome.Success
            }
        }
    }

    suspend fun verify_totp(
        code: String,
        challenge: TotpChallenge,
        trust_device: Boolean,
        use_backup_code: Boolean = false,
    ): Result<Unit> = runCatching {
        val request = TotpLoginVerifyRequest(
            code = code.trim(),
            pending_login_token = challenge.pending_login_token,
            trust_device = trust_device,
            remember_me = challenge.remember_me,
            device_label = login_device_label(),
        )
        val outcome = guard_aware(challenge) {
            if (use_backup_code) {
                auth_api.verify_backup_code_login(request)
            } else {
                auth_api.verify_totp_login(request)
            }
        }
        finish_second_factor_login(outcome, challenge, trust_device)
    }

    suspend fun begin_webauthn(
        challenge: TotpChallenge,
    ): Result<org.astermail.android.api.auth.WebAuthnAssertionOptions> = runCatching {
        auth_api.initiate_webauthn_assertion(
            org.astermail.android.api.auth.WebAuthnAssertionInitiateRequest(
                pending_login_token = challenge.pending_login_token,
            ),
        )
    }

    suspend fun verify_webauthn(
        request: org.astermail.android.api.auth.WebAuthnAssertionVerifyRequest,
        challenge: TotpChallenge,
        trust_device: Boolean,
    ): Result<Unit> = runCatching {
        val outcome = guard_aware(challenge) { auth_api.verify_webauthn_assertion(request) }
        finish_second_factor_login(outcome, challenge, trust_device)
    }

    private suspend fun <T> guard_aware(challenge: TotpChallenge, call: suspend () -> T): T = try {
        call()
    } catch (required: ApiError.GuardRequired) {
        challenge.login_v3_enroll_input?.fill(0)
        challenge.login_enrollment?.wipe()
        throw GuardSignInRequired(
            guard_challenge(
                required,
                challenge.email,
                GuardLoginCredentials(
                    challenge.password_bytes,
                    challenge.password_hash_bytes,
                    challenge.salt_bytes,
                    challenge.user_hash,
                ),
            ),
        )
    }

    private fun guard_challenge(
        required: ApiError.GuardRequired,
        email: String,
        credentials: GuardLoginCredentials?,
    ): GuardSignInChallenge = GuardSignInChallenge(
        request_id = required.request_id,
        guard_token = required.guard_token,
        expires_at = required.expires_at,
        methods = required.methods,
        email = email,
        user_id = required.user_id ?: runCatching {
            account_store.get_all().firstOrNull { it.email.equals(email, ignoreCase = true) }?.id
        }.getOrNull(),
        credentials = credentials,
    )

    suspend fun complete_guard_sign_in(
        challenge: GuardSignInChallenge,
        complete: org.astermail.android.api.guard.GuardSignInComplete,
        passphrase: ByteArray?,
    ) {
        val credentials = challenge.credentials ?: run {
            passphrase?.fill(0)
            throw GuardCredentialsMissing()
        }
        var handed_over = false
        try {
            complete.trusted_device_token?.takeIf { it.isNotBlank() }?.let { token ->
                remember_trusted_device(challenge.email, token)
            }
            val vault_secret = passphrase ?: credentials.password_bytes
            if (vault_secret !== credentials.password_bytes) credentials.password_bytes.fill(0)
            handed_over = true
            complete_login(
                complete.login,
                vault_secret,
                credentials.password_hash_bytes,
                credentials.salt_bytes,
                credentials.user_hash,
                null,
            )
        } finally {
            if (!handed_over) passphrase?.fill(0)
        }
    }

    private suspend fun remember_trusted_device(email: String, token: String) {
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { trusted_device_store.put_token(email, token) }
        }
    }

    fun webauthn_origin(): String = api_client.webauthn_origin.trimEnd('/')

    fun login_device_label(): String = org.astermail.android.guard.guard_device_label()

    private suspend fun finish_second_factor_login(
        outcome: org.astermail.android.api.auth.TotpVerifyOutcome,
        challenge: TotpChallenge,
        trust_device: Boolean,
    ) {
        if (trust_device) {
            outcome.trusted_device_token?.takeIf { it.isNotBlank() }?.let { token ->
                remember_trusted_device(challenge.email, token)
            }
        }
        val enroll_input = challenge.login_v3_enroll_input
        val enroll_proof = enroll_input?.let { challenge.password_hash_bytes.copyOf() }
        try {
            complete_login(
                outcome.response,
                challenge.password_bytes,
                challenge.password_hash_bytes,
                challenge.salt_bytes,
                challenge.user_hash,
                challenge.login_enrollment,
            )
        } catch (failed: Throwable) {
            enroll_input?.fill(0)
            enroll_proof?.fill(0)
            throw failed
        }
        start_login_v3_enrollment(outcome.response.user_id, challenge.user_hash, enroll_input, enroll_proof)
    }

    private suspend fun complete_login(
        login_resp: LoginResponse,
        password_bytes: ByteArray,
        password_hash_bytes: ByteArray,
        salt_bytes: ByteArray,
        user_hash: String,
        login_enrollment: PendingLoginEnrollment?,
    ) = with_wiped_login_secrets(password_bytes, password_hash_bytes) {
        try {
            keep_finished_work(Dispatchers.IO) {
                mail_repository.pause_pending_drain()
                try {
                    complete_login_while_drain_paused(
                        login_resp,
                        password_bytes,
                        password_hash_bytes,
                        salt_bytes,
                        user_hash,
                        login_enrollment,
                    )
                } finally {
                    mail_repository.resume_pending_drain()
                }
            }
        } catch (failed: Throwable) {
            login_enrollment?.wipe()
            throw failed
        }
    }

    private suspend fun complete_login_while_drain_paused(
        login_resp: LoginResponse,
        password_bytes: ByteArray,
        password_hash_bytes: ByteArray,
        salt_bytes: ByteArray,
        user_hash: String,
        login_enrollment: PendingLoginEnrollment?,
    ) {
        var rotation_password: ByteArray? = null
        try {
            finish_login_session(
                login_resp,
                password_bytes,
                password_hash_bytes,
                salt_bytes,
                user_hash,
                login_enrollment,
            ) { kept -> rotation_password = kept }
        } catch (failed: Throwable) {
            rotation_password?.fill(0)
            throw failed
        }
        val password_for_rotation = rotation_password
        val session_pin_keys = LoginProof.pin_keys(login_resp.user_id, user_hash)
        runCatching { login_pins.remember_v3_owner(login_resp.user_id, LoginProof.pin_keys(null, user_hash)) }
        start_retired_login_salt_refresh(login_resp.user_id)
        when {
            login_enrollment == null -> {
                password_for_rotation?.fill(0)
                runCatching { login_pins.pin(session_pin_keys) }
            }
            password_for_rotation != null -> start_login_salt_rotation(
                login_resp.user_id,
                login_record_keys(user_hash, login_resp.email),
                session_pin_keys,
                login_enrollment,
                password_for_rotation,
            )
            else -> start_login_enrollment(login_resp.user_id, session_pin_keys, login_enrollment)
        }
    }

    private suspend fun finish_login_session(
        login_resp: LoginResponse,
        password_bytes: ByteArray,
        password_hash_bytes: ByteArray,
        salt_bytes: ByteArray,
        user_hash: String,
        login_enrollment: PendingLoginEnrollment?,
        keep_for_rotation: (ByteArray) -> Unit,
    ) {
        val access = login_resp.access_token ?: throw ApiError.UnknownError(context.getString(R.string.error_generic))
        val previous_user_id = session_key_store.get_user_id()
        claim_account_slot(
            access = access,
            refresh = login_resp.refresh_token,
            csrf = api_client.get_csrf(),
            previous_user_id = previous_user_id,
            account_known = account_store.account_exists(login_resp.user_id),
        )
        if (previous_user_id != null && previous_user_id != login_resp.user_id) {
            SessionRefreshGate.mutex.withLock {
                persist_current_session_locked(null)
                session_key_store.clear()
                account_proof_prompts.clear()
            }
            if (!clear_decrypted_mail_cache_blocking()) {
                throw ApiError.UnknownError(context.getString(R.string.auth_previous_account_data_not_cleared))
            }
            mail_repository.clear_account_data()
            cancel_all_notifications()
            runCatching { org.astermail.android.notifications.MailPollingWorker.reset_new_mail_baseline(context) }
            runCatching { org.astermail.android.notifications.NotificationDedupe.clear(context) }
        }
        val served_vault_bytes = runCatching { base64_decode(login_resp.encrypted_vault) }.getOrNull()
        if (AuthSaltGuard.collides_with_vault_salt(salt_bytes, served_vault_bytes)) {
            runCatching { session_key_store.clear() }
            account_proof_prompts.clear()
            runCatching { token_store.clear() }
            throw AuthSaltCollisionException("auth salt equals the vault key salt")
        }
        withContext(NonCancellable) {
            prepare_account_change()
            install_session_tokens(access, login_resp.refresh_token, null)
            session_key_store.put(password_hash_bytes)
            session_key_store.put_passphrase(password_bytes)
            session_key_store.put_password_salt(salt_bytes)
            runCatching { login_salt_records.put(login_record_keys(user_hash, login_resp.email), salt_bytes) }
            runCatching { identity_pins.get().remember_sign_in_address(login_resp.user_id, user_hash) }
            session_key_store.put_user_id(login_resp.user_id)
            mail_repository.mark_account_live(login_resp.user_id)
            session_key_store.put_user_email(login_resp.email)


            try {
                open_sign_in_vault(login_resp, password_bytes, salt_bytes, login_enrollment, keep_for_rotation)
            } finally {
                password_bytes.fill(0)
                password_hash_bytes.fill(0)
            }

            val profile = runCatching { withTimeoutOrNull(8_000L) { auth_api.me() } }.getOrNull()
            profile?.takeIf { it.user_id == login_resp.user_id }?.let { LockdownStore.set_enabled(context, it.lockdown_mode_enabled) }
            val previous_account = if (profile == null) {
                account_store.get_all().firstOrNull { it.id == login_resp.user_id }
            } else {
                null
            }
            account_store.add_or_update(
                StoredAccount(
                    id = login_resp.user_id,
                    email = login_resp.email,
                    display_name = profile?.display_name ?: previous_account?.display_name,
                    profile_color = profile?.profile_color ?: previous_account?.profile_color,
                    profile_picture = profile?.profile_picture ?: previous_account?.profile_picture,
                    added_at = System.currentTimeMillis(),
                ),
                max_accounts = AccountStore.unlimited_accounts,
            )
            run_vault_step_inline()
            runCatching { save_session_snapshot(login_resp.user_id) }
            _active_account_id.value = login_resp.user_id
            _is_signed_in.value = true
            _session_expired.value = false
        }
        runCatching { UnifiedPushState.clear_backend_registration(context) }
        runCatching { UnifiedPushState.sync_registration(context) }
        runCatching { org.astermail.android.notifications.PersistentPushService.start_if_enabled(context, account_changed = true) }
        background_scope.launch { runCatching { ensure_pgp_key_published(KeyPublishMoment.SIGNED_IN) } }
        background_scope.launch { runCatching { system_folder_bootstrap.ensure_system_folders() } }
        schedule_ratchet_bootstrap(bypass_debounce = true)
        load_account_keks()
    }

    internal suspend fun open_sign_in_vault(
        login_resp: LoginResponse,
        password_bytes: ByteArray,
        salt_bytes: ByteArray,
        login_enrollment: PendingLoginEnrollment?,
        keep_for_rotation: (ByteArray) -> Unit,
    ) {
        try {
            val vault_bytes = base64_decode(login_resp.encrypted_vault)
            val nonce_bytes = base64_decode(login_resp.vault_nonce)
            BoundWriteSwitches.refresh_for_vault_write()
            val unwrapped = try {
                CryptoNative.unwrap_vault_after_password_sign_in(
                    vault_bytes,
                    nonce_bytes,
                    password_bytes,
                    login_resp.vault_kdf_iterations,
                    login_resp.vault_recovered_write_count,
                )
            } catch (failed: Exception) {
                if (is_definite_vault_open_failure(failed)) report_vault_open_failed(login_resp.user_id)
                throw failed
            }

            val vault_plain = unwrapped.plaintext
            val vault_json = String(vault_plain, Charsets.UTF_8)
            vault_plain.fill(0)
            val vault_obj = org.json.JSONObject(vault_json)
            require_current_vault(vault_obj, login_resp.user_id)
            session_key_store.put_encrypted_vault(login_resp.encrypted_vault, login_resp.vault_nonce, unwrapped.iterations)
            val identity_key = vault_obj.optString("identity_key", "")
                .ifBlank { vault_obj.optString("identity_private_key", "") }
            if (identity_key.isNotBlank()) {
                session_key_store.put_identity_key(identity_key)
            } else {
                if (BuildConfig.DEBUG) android.util.Log.w("AuthRepository", "vault decrypted but no identity_key field present")
            }
            val codes_array = vault_obj.optJSONArray("recovery_codes")
            if (codes_array != null) {
                val codes = (0 until codes_array.length()).map { codes_array.getString(it) }
                session_key_store.put_recovery_codes(codes)
            }
            absorb_previous_keys_and_keks(vault_obj)
            absorb_data_kek(vault_obj)
            extract_ratchet_keys(vault_obj)
            absorb_stretched_storage_keys(vault_obj, password_bytes)
            schedule_storage_rekey()
            if (login_enrollment != null && LoginSaltRule.needs_rotation(1, salt_bytes)) {
                keep_for_rotation(password_bytes.copyOf())
            }
            clear_vault_notices(login_resp.user_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) android.util.Log.w("AuthRepository", "vault decryption failed: ${t.javaClass.simpleName}")
        }
    }

    private fun scoped_session_client(access: String, refresh: String?, csrf: String?): ApiClient {
        val tokens = io.ktor.client.plugins.auth.providers.BearerTokens(access, refresh ?: access)
        val provider = object : org.astermail.android.api.TokenProvider {
            override suspend fun load(): io.ktor.client.plugins.auth.providers.BearerTokens = tokens
            override suspend fun refresh(): io.ktor.client.plugins.auth.providers.BearerTokens? = null
            override suspend fun clear() {}
        }
        return ApiClient(
            base_url = org.astermail.android.api.BuildConfig.API_BASE_URL,
            token_provider = provider,
            initial_csrf = csrf,
            allow_cleartext_for_test = org.astermail.android.api.BuildConfig.API_BASE_URL.startsWith("http://"),
            device_id = org.astermail.android.api.DeviceIdStore.get(context),
        )
    }

    private suspend fun claim_account_slot(
        access: String,
        refresh: String?,
        csrf: String?,
        previous_user_id: String?,
        account_known: Boolean,
    ) {
        val client = scoped_session_client(access, refresh, csrf)
        try {
            val billing = org.astermail.android.api.billing.BillingApiImpl(client)
            val link = try {
                withTimeoutOrNull(ACCOUNT_SLOT_TIMEOUT_MS) { billing.link_account_device() }
                    ?.let { AccountSlotLink.Linked(it.max_accounts) }
                    ?: AccountSlotLink.Unknown
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiError.PlanLimitExceeded) {
                AccountSlotLink.LimitReached
            } catch (_: Throwable) {
                AccountSlotLink.Unknown
            }
            if (link is AccountSlotLink.Linked && link.max_accounts != 0) {
                runCatching { account_store.set_max_accounts(link.max_accounts) }
            }
            if (decide_account_slot(link, account_known, account_store.can_add()) == AccountSlotDecision.Allow) return
            val max_accounts = if (link == AccountSlotLink.LimitReached) {
                runCatching {
                    withTimeoutOrNull(ACCOUNT_SLOT_TIMEOUT_MS) { billing.get_account_limit().max_accounts }
                }.getOrNull()
            } else {
                account_store.get_max_accounts()
            }
            reject_new_session(client, previous_user_id)
            throw AccountLimitReachedException(max_accounts?.takeIf { it > 0 })
        } finally {
            runCatching { client.close() }
        }
    }

    private suspend fun reject_new_session(client: ApiClient, previous_user_id: String?) {
        withContext(NonCancellable) {
            runCatching {
                withTimeoutOrNull(ACCOUNT_SLOT_TIMEOUT_MS) {
                    org.astermail.android.api.auth.AuthApiImpl(client).logout()
                }
            }
            restore_previous_csrf(previous_user_id)
        }
    }

    private suspend fun restore_previous_csrf(previous_user_id: String?) {
        SessionRefreshGate.mutex.withLock {
            if (token_store.access_token.isNullOrEmpty() && token_store.refresh_token.isNullOrEmpty()) {
                api_client.clear_csrf()
                return@withLock
            }
            val owner = resolve_account_id(session_token_owner(token_store.refresh_token, token_store.access_token))
                ?: previous_user_id
                ?: return@withLock
            val snapshot = runCatching { session_snapshot_store.load(owner) }.getOrNull() ?: return@withLock
            snapshot.passphrase?.fill(0)
            snapshot.session_key?.fill(0)
            snapshot.password_salt?.fill(0)
            snapshot.csrf_token?.let { api_client.set_csrf(it) }
        }
    }

    private fun start_login_enrollment(
        user_id: String,
        pin_keys: List<String>,
        enrollment: PendingLoginEnrollment,
    ) {
        background_scope.launch {
            try {
                flush_login_enrollment(user_id, pin_keys, enrollment)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            } finally {
                enrollment.wipe()
            }
        }
    }

    private fun start_login_v3_enrollment(user_id: String, user_hash: String, input: ByteArray?, proof: ByteArray?) {
        if (input == null || proof == null) {
            input?.fill(0)
            proof?.fill(0)
            return
        }
        background_scope.launch {
            try {
                if (ensure_csrf_ready() && session_key_store.get_user_id() == user_id &&
                    LoginV3.enroll(auth_api, input, proof)
                ) {
                    login_pins.pin_v3(LoginProof.pin_keys(null, user_hash))
                    login_pins.remember_v3_owner(user_id, LoginProof.pin_keys(null, user_hash))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            } finally {
                input.fill(0)
                proof.fill(0)
            }
        }
    }

    private suspend fun flush_login_enrollment(
        user_id: String,
        pin_keys: List<String>,
        enrollment: PendingLoginEnrollment,
    ) {
        val enrolled = LoginProof.flush_enrollment(enrollment, pin_keys, login_pins) { v1, v2 ->
            enroll_login_v2(v1, v2)
        }
        if (enrolled && session_key_store.get_user_id() == user_id) {
            session_key_store.put(enrollment.v2)
            runCatching { save_session_snapshot(user_id) }
            record_login_proofs(user_id, listOf(enrollment.v1, enrollment.v2))
        }
    }

    private suspend fun record_login_proofs(user_id: String, proofs: List<ByteArray>) {
        val ids = proofs.mapNotNull { org.astermail.android.crypto.storage_rotation.server_known_kek_id(it) }
        if (session_key_store.get_user_id() != user_id) return
        try {
            org.astermail.android.crypto.storage_rotation.publish_server_known_ids(vault_updates.session(), ids)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    private fun start_retired_login_salt_refresh(user_id: String) {
        background_scope.launch {
            try {
                refresh_retired_login_salts(user_id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun refresh_retired_login_salts(user_id: String) {
        val encoded = auth_api.get_retired_login_salts().retired_salts
        val salts = org.astermail.android.storage.RetiredLoginSalts.decode_base64(encoded)
        try {
            if (salts.isNotEmpty()) session_key_store.retire_password_salts(user_id, salts)
        } finally {
            salts.forEach { it.fill(0) }
        }
    }

    private fun start_login_salt_rotation(
        user_id: String,
        record_keys: List<String>,
        pin_keys: List<String>,
        enrollment: PendingLoginEnrollment,
        password_bytes: ByteArray,
    ) {
        background_scope.launch {
            try {
                val rotated = try {
                    rotate_login_salt(user_id, record_keys, pin_keys, enrollment.v1, password_bytes)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    false
                }
                if (!rotated) flush_login_enrollment(user_id, pin_keys, enrollment)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            } finally {
                password_bytes.fill(0)
                enrollment.wipe()
            }
        }
    }

    private suspend fun rotate_login_salt(
        user_id: String,
        record_keys: List<String>,
        pin_keys: List<String>,
        current_v1: ByteArray,
        password_bytes: ByteArray,
    ): Boolean {
        val new_salt = ByteArray(LoginSaltRule.min_v1_login_salt_bytes).also { SecureRandom().nextBytes(it) }
        val new_v1 = withContext(Dispatchers.Default) {
            CryptoNative.derive_pbkdf2_hash(password_bytes, new_salt, pbkdf2_iterations)
        }
        val new_v2 = LoginProof.derive_v2(new_v1)
        try {
            ensure_csrf_ready()
            val response = auth_api.rotate_login_salt(
                RotateLoginSaltRequest(
                    password_hash = base64_encode(current_v1),
                    new_password_salt = base64_encode(new_salt),
                    new_password_hash = base64_encode(new_v1),
                    new_password_hash_v2 = base64_encode(new_v2),
                ),
            )
            if (LoginProof.read_kdf_version(response.kdf_version) != 2) return false
            withContext(NonCancellable) {
                runCatching { login_pins.pin(pin_keys) }
                runCatching { login_salt_records.put(record_keys, new_salt) }
                if (session_key_store.get_user_id() == user_id) {
                    session_key_store.get_password_salt()?.let { previous ->
                        try {
                            if (!previous.contentEquals(new_salt)) {
                                session_key_store.retire_password_salts(user_id, listOf(previous))
                            }
                        } finally {
                            previous.fill(0)
                        }
                    }
                    session_key_store.put(new_v2)
                    session_key_store.put_password_salt(new_salt)
                    runCatching { save_session_snapshot(user_id) }
                }
            }
            record_login_proofs(user_id, listOf(current_v1, new_v1, new_v2))
            return true
        } finally {
            new_v1.fill(0)
            new_v2.fill(0)
        }
    }

    private fun login_record_keys(user_hash: String?, account_email: String?): List<String> {
        val email = account_email?.takeIf { it.isNotBlank() }?.let(::normalize_email)
        return LoginSaltRule.record_keys(
            user_hash,
            email?.let { runCatching { CryptoNative.hash_email(it) }.getOrNull() },
            email?.let { runCatching { CryptoNative.hash_email_keeping_dots(it) }.getOrNull() },
        )
    }

    private class StepUpAccount(
        val user_id: String?,
        val email: String?,
        val auth_api: AuthApi,
        val password_salt: () -> ByteArray?,
        val vault_bytes: () -> ByteArray?,
    )

    private fun session_step_up_account() = StepUpAccount(
        user_id = session_key_store.get_user_id(),
        email = session_key_store.get_user_email(),
        auth_api = auth_api,
        password_salt = { session_key_store.get_password_salt() },
        vault_bytes = ::cached_vault_bytes,
    )

    private fun seed_login_salt_record_from_session() {
        runCatching { seed_login_salt_record(session_step_up_account()) }
    }

    private fun seed_login_salt_record(account: StepUpAccount) {
        runCatching {
            val keys = login_record_keys(null, account.email)
            if (keys.isEmpty() || login_salt_records.find(keys) != null) return@runCatching
            val salt = account.password_salt() ?: return@runCatching
            try {
                login_salt_records.put(keys, salt)
            } finally {
                salt.fill(0)
            }
        }
    }

    private suspend fun enroll_login_v2(v1: ByteArray, v2: ByteArray): Boolean {
        ensure_csrf_ready()
        val response = auth_api.enroll_password_v2(
            EnrollPasswordV2Request(
                password_hash = base64_encode(v1),
                password_hash_v2 = base64_encode(v2),
            ),
        )
        return LoginProof.read_kdf_version(response.kdf_version) == 2
    }

    private class StepUpSalt(
        val salt: ByteArray,
        val kdf_version: Int,
        val pin_keys: List<String>,
        val record_keys: List<String>,
    )

    private suspend fun <T> on_pin_thread(block: () -> T): T =
        withContext(Dispatchers.IO) { block() }

    private suspend fun step_up_salt(account: StepUpAccount = session_step_up_account()): StepUpSalt? {
        val user_hash = account.email?.let { CryptoNative.hash_email(it) }
        val pin_keys = LoginProof.pin_keys(account.user_id, user_hash)
        val record_keys = (LoginSaltRule.record_keys(user_hash) + login_record_keys(null, account.email)).distinct()
        val served = user_hash?.let { hash ->
            runCatching {
                val response = account.auth_api.get_user_salt(hash)
                base64_decode(response.salt) to LoginProof.read_kdf_version(response.kdf_version)
            }.getOrNull()
        }
        if (served != null) return StepUpSalt(served.first, served.second, pin_keys, record_keys)
        val stored = account.password_salt() ?: return null
        val kdf_version = if (on_pin_thread { login_pins.is_pinned(pin_keys) }) 2 else 1
        return StepUpSalt(stored, kdf_version, pin_keys, record_keys)
    }

    private suspend fun derive_step_up_proof(
        password_bytes: ByteArray,
        step_up: StepUpSalt,
        account: StepUpAccount = session_step_up_account(),
    ): ByteArray {
        seed_login_salt_record(account)
        LoginSaltRule.require_v1_proof_allowed(
            step_up.salt,
            step_up.kdf_version,
            login_salt_records.find(step_up.record_keys),
            LoginSaltCheck.step_up,
        )
        val v1 = derive_login_hash(password_bytes, step_up.salt, account.vault_bytes())
        try {
            return LoginProof.select_step_up_proof(v1, step_up.kdf_version, step_up.pin_keys, login_pins)
        } finally {
            v1.fill(0)
        }
    }

    private val pending_recovery_backup = java.util.concurrent.atomic.AtomicReference<SaveRecoveryBackupRequest?>(null)

    private suspend fun upload_recovery_backup(request: SaveRecoveryBackupRequest): Boolean {
        repeat(RECOVERY_BACKUP_ATTEMPTS) { attempt ->
            val uploaded = runCatching { recovery_api.backup(request) }
            if (uploaded.isSuccess) {
                org.astermail.android.crypto.storage_rotation.StorageRekeyService.note_backup_written(
                    session_key_store.get_user_id(),
                    request.backup_key_fingerprints,
                )
                pending_recovery_backup.set(null)
                return true
            }
            val failure = uploaded.exceptionOrNull()
            if (failure is CancellationException) throw failure
            if (attempt < RECOVERY_BACKUP_ATTEMPTS - 1) {
                delay(RECOVERY_BACKUP_RETRY_DELAY_MS * (attempt + 1))
            }
        }
        pending_recovery_backup.set(request)
        return false
    }

    suspend fun retry_recovery_backup(): Boolean {
        val pending = pending_recovery_backup.get() ?: return true
        return upload_recovery_backup(pending)
    }

    private val registration_extension: RegistrationExtension by lazy {
        locate_registration_extension(context, api_client)
    }

    private val vault_marker_queue by lazy {
        org.astermail.android.crypto.storage_rotation.VaultMarkerQueue(background_scope, ::write_vault_markers)
    }

    suspend fun record_folder_key_pin(folder_id: String, level: Int) {
        session_key_store.raise_folder_key_pin(folder_id, level)
        vault_marker_queue.add_folder_pin(folder_id, level)
    }

    suspend fun record_scheduled_untagged_snapshot(snapshot: org.astermail.android.storage.ScheduledUntaggedSnapshot) {
        vault_marker_queue.add_scheduled_untagged(snapshot)
    }

    private fun migrate_scheduled_untagged_snapshot(vault_obj: org.json.JSONObject) {
        if (!org.astermail.android.mail.vault_needs_scheduled_snapshot_migration(vault_obj)) return
        val snapshot = session_key_store.scheduled_untagged_snapshot() ?: return
        if (snapshot == org.astermail.android.storage.ScheduledUntaggedSnapshot.EMPTY) return
        background_scope.launch {
            try {
                record_scheduled_untagged_snapshot(snapshot)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private suspend fun write_vault_markers(
        pins: Map<String, Int>,
        scheduled_untagged: org.astermail.android.storage.ScheduledUntaggedSnapshot?,
    ): Boolean {
        if (session_key_store.get_passphrase()?.also { it.fill(0) } == null) return false
        var shared_snapshot: org.astermail.android.storage.ScheduledUntaggedSnapshot? = null
        val outcome = vault_updates.session().update { draft ->
            var changed = false
            var merged = draft.vault.optJSONObject(org.astermail.android.folders.FOLDER_KEY_PINS_FIELD)
            for ((folder_id, level) in pins) {
                org.astermail.android.folders.with_folder_key_pin(merged, folder_id, level)?.let {
                    merged = it
                    changed = true
                }
            }
            if (changed) draft.vault.put(org.astermail.android.folders.FOLDER_KEY_PINS_FIELD, merged)
            if (scheduled_untagged != null) {
                if (org.astermail.android.mail.with_scheduled_untagged_snapshot(draft.vault, scheduled_untagged)) {
                    changed = true
                }
                shared_snapshot = org.astermail.android.mail.vault_scheduled_untagged(draft.vault)
            }
            if (changed) {
                org.astermail.android.crypto.storage_rotation.VaultEdit.CHANGED
            } else {
                org.astermail.android.crypto.storage_rotation.VaultEdit.UNCHANGED
            }
        }
        val written = outcome is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written ||
            outcome is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Unchanged
        if (written) session_key_store.absorb_scheduled_untagged_snapshot(shared_snapshot, replace = true)
        return written
    }

    suspend fun restore_key_pins_from_vault(): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (session_key_store.key_pins_readable()) return@withContext true
        val (encrypted_vault_b64, vault_nonce_b64) = session_key_store.get_encrypted_vault() ?: return@withContext false
        val passphrase = session_key_store.get_passphrase() ?: return@withContext false
        try {
            val vault_plain = CryptoNative.unwrap_vault(
                base64_decode(encrypted_vault_b64),
                base64_decode(vault_nonce_b64),
                passphrase,
                session_key_store.get_vault_kdf_iterations(),
            ).plaintext
            val vault_json = String(vault_plain, Charsets.UTF_8)
            vault_plain.fill(0)
            org.astermail.android.crypto.storage_rotation.absorb_vault_markers(
                session_key_store,
                org.json.JSONObject(vault_json),
            )
            session_key_store.key_pins_readable()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false
        } finally {
            passphrase.fill(0)
        }
    }

    suspend fun check_username_availability(username: String, domain: String): Result<Boolean> =
        runCatching { auth_api.check_username_availability(username, domain) }

    suspend fun register(
        email: String,
        password: String,
        captcha_token: String? = null,
        remember_me: Boolean = true,
        display_name: String? = null,
    ): Result<RegisterSuccess> {
        mail_repository.pause_pending_drain()
        try {
            return register_while_drain_paused(email, password, captcha_token, remember_me, display_name)
        } finally {
            mail_repository.resume_pending_drain()
        }
    }

    private suspend fun register_while_drain_paused(
        email: String,
        password: String,
        captcha_token: String?,
        remember_me: Boolean,
        display_name: String?,
    ): Result<RegisterSuccess> = runCatching {
        val trimmed = email.trim().lowercase(java.util.Locale.ROOT)
        val at_index = trimmed.indexOf('@')
        val username = if (at_index > 0) trimmed.substring(0, at_index) else trimmed
        val email_domain = if (at_index > 0) trimmed.substring(at_index + 1) else "astermail.org"
        if (email_domain != "astermail.org" && email_domain != "aster.cx" && email_domain != "aster.me") {
            throw ApiError.ValidationError(
                listOf(context.getString(R.string.error_unsupported_email_domain)),
                "CLIENT_MESSAGE",
            )
        }
        val canonical_email = "$username@$email_domain"

        val user_hash = CryptoNative.hash_email(canonical_email)

        val salt_bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val password_bytes = password.toByteArray(Charsets.UTF_8)
        val password_hash_bytes = CryptoNative.derive_pbkdf2_hash(
            password_bytes,
            salt_bytes,
            pbkdf2_iterations,
        )
        password_bytes.fill(0)
        val password_hash_v2_bytes = LoginProof.derive_v2(password_hash_bytes)

        val identity = CryptoNative.generate_identity_keypair_struct()
        val prekey = CryptoNative.generate_identity_keypair_struct()
        val signature = CryptoNative.sign_with_identity(identity.private_key, prekey.public_key)

        val pgp_keys = generate_signup_pgp_keys(username, canonical_email, password)
            ?: throw ApiError.ValidationError(
                listOf(context.getString(R.string.error_generic)),
                "CLIENT_MESSAGE",
            )

        val recovery_codes = generate_recovery_codes()
        val recovery_key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }

        val signup_data_kek = org.astermail.android.crypto.StorageWriteKey.random_data_kek()
        val vault_json = build_vault_json(
            identity_private_b64 = base64_encode(identity.private_key),
            prekey_private_b64 = base64_encode(prekey.private_key),
            recovery_codes = recovery_codes,
            pgp_private_key = pgp_keys.armored_private_key,
            data_kek_b64 = base64_encode(signup_data_kek),
        )
        val vault_plaintext = vault_json.toByteArray(Charsets.UTF_8)
        val raw_password_bytes = password.toByteArray(Charsets.UTF_8)
        val vault_envelope = CryptoNative.encrypt_vault_with_password(
            vault_plaintext,
            raw_password_bytes,
            bound = BoundWriteSwitches.refresh_for_vault_write(),
        )
        raw_password_bytes.fill(0)
        vault_plaintext.fill(0)

        val client_pgp_key = pgp_keys.let { keys ->
            runCatching {
                val (encrypted_private_key, private_key_nonce) =
                    encrypt_pgp_private_key_for_server(keys.armored_private_key, password)
                ClientPgpKeyData(
                    fingerprint = keys.fingerprint.uppercase(java.util.Locale.ROOT),
                    key_id = keys.key_id.uppercase(java.util.Locale.ROOT),
                    public_key_armored = keys.armored_public_key,
                    encrypted_private_key = encrypted_private_key,
                    private_key_nonce = private_key_nonce,
                )
            }.getOrNull()
        }

        val vault_for_backup = backup_vault_bytes(
            org.json.JSONObject(vault_json),
            password.toByteArray(Charsets.UTF_8),
        )
        val vault_backup = encrypt_vault_backup(vault_for_backup, recovery_key, recovery_backup_floors.next_binding(null), false)
        vault_for_backup.fill(0)
        val verifier_salt = generate_verifier_salt()
        val recovery_shares = recovery_codes.map { code ->
            generate_recovery_share(code, recovery_key, verifier_salt)
        }
        recovery_key.fill(0)

        val register_request =
            RegisterRequest(
                username = username,
                display_name = display_name?.trim()?.takeIf { it.isNotEmpty() },
                user_hash = user_hash,
                password_hash = base64_encode(password_hash_bytes),
                password_hash_v2 = base64_encode(password_hash_v2_bytes),
                password_salt = base64_encode(salt_bytes),
                argon2_params = Argon2Params(memory = 65536, iterations = 3, parallelism = 4),
                identity_key = base64_encode(pgp_keys.armored_public_key.toByteArray(Charsets.UTF_8)),
                signed_prekey = base64_encode(prekey.public_key),
                signed_prekey_signature = base64_encode(signature),
                encrypted_vault = base64_encode(vault_envelope.encrypted_vault),
                vault_nonce = base64_encode(vault_envelope.vault_nonce),
                email_domain = email_domain,
                remember_me = remember_me,
                captcha_token = captcha_token,
                pgp_key = client_pgp_key,
                encrypted_vault_backup = vault_backup.encrypted_data,
                vault_backup_nonce = vault_backup.nonce,
                recovery_key_salt = vault_backup.salt,
                recovery_shares = recovery_shares,
                vault_format = MASTER_KEY_VAULT_FORMAT,
            )
        val register_resp = try {
            registration_extension.around_register(RegistrationWaitState::set) { extras ->
                auth_api.register(register_request, extras)
            }
        } finally {
            RegistrationWaitState.set(false)
        }

        val access = register_resp.access_token
            ?: throw ApiError.UnknownError(context.getString(R.string.error_generic))
        val previous_user_id = session_key_store.get_user_id()
        if (previous_user_id != null && previous_user_id != register_resp.user_id) {
            SessionRefreshGate.mutex.withLock {
                persist_current_session_locked(null)
                session_key_store.clear()
                account_proof_prompts.clear()
            }
            runCatching {
                withTimeoutOrNull(3_000L) {
                    database().decrypted_mail_dao().clear_all()
                    database().folder_row_dao().clear_all()
                    database().message_body_dao().clear_all()
                    database().message_body_index_dao().clear_all()
                    database().thread_snapshot_dao().clear_all()
                }
            }
            mail_repository.clear_account_data()
            cancel_all_notifications()
            runCatching { org.astermail.android.notifications.MailPollingWorker.reset_new_mail_baseline(context) }
            runCatching { org.astermail.android.notifications.NotificationDedupe.clear(context) }
        }
        prepare_account_change()
        install_session_tokens(access, register_resp.refresh_token, null)
        session_key_store.put(password_hash_bytes)
        session_key_store.put_passphrase(password.toByteArray(Charsets.UTF_8))
        session_key_store.put_password_salt(salt_bytes)
        session_key_store.put_user_id(register_resp.user_id)
        mail_repository.mark_account_live(register_resp.user_id)
        org.astermail.android.crypto.VaultBindingFloor.note_written(
            vault_envelope.bound,
            register_resp.user_id,
            vault_envelope.encrypted_vault,
        )
        org.astermail.android.crypto.VaultOpenFloor.note_written(VaultKdf.DEFAULT_ITERATIONS, register_resp.user_id)
        session_key_store.put_user_email(canonical_email)
        val stored_identity = pgp_keys.armored_private_key
        session_key_store.put_identity_key(stored_identity)
        session_key_store.put_encrypted_vault(
            base64_encode(vault_envelope.encrypted_vault),
            base64_encode(vault_envelope.vault_nonce),
        )
        absorb_data_kek(org.json.JSONObject(vault_json))
        signup_data_kek.fill(0)

        save_signup_preferences(stored_identity) { request ->
            val client = scoped_session_client(access, null, null)
            try {
                org.astermail.android.api.preferences.PreferencesApiImpl(client)
                    .save_encrypted_preferences_if_version(request)
            } finally {
                client.close()
            }
        }

        background_scope.launch { runCatching { system_folder_bootstrap.ensure_system_folders() } }

        runCatching { login_salt_records.put(login_record_keys(user_hash, canonical_email), salt_bytes) }
        start_login_enrollment(
            register_resp.user_id,
            LoginProof.pin_keys(register_resp.user_id, user_hash),
            PendingLoginEnrollment(password_hash_bytes, password_hash_v2_bytes),
        )

        identity.private_key.fill(0)
        prekey.private_key.fill(0)
        signature.fill(0)
        password_hash_bytes.fill(0)
        password_hash_v2_bytes.fill(0)

        session_key_store.put_recovery_codes(recovery_codes)

        val profile = runCatching { auth_api.me() }.getOrNull()
        profile?.takeIf { it.user_id == register_resp.user_id }?.let { LockdownStore.set_enabled(context, it.lockdown_mode_enabled) }
        account_store.add_or_update(
            StoredAccount(
                id = register_resp.user_id,
                email = canonical_email,
                display_name = profile?.display_name,
                profile_color = profile?.profile_color,
                profile_picture = profile?.profile_picture,
                added_at = System.currentTimeMillis(),
            ),
            max_accounts = AccountStore.unlimited_accounts,
        )
        save_session_snapshot(register_resp.user_id)
        ratchet_bootstrap_service.registration_backup.expect(
            register_resp.user_id,
            storage_rekey_service::recheck_registered_backup,
        )
        _active_account_id.value = register_resp.user_id
        _is_signed_in.value = true
        _session_expired.value = false
        runCatching { UnifiedPushState.clear_backend_registration(context) }
        runCatching { UnifiedPushState.sync_registration(context) }
        runCatching { org.astermail.android.notifications.PersistentPushService.start_if_enabled(context, account_changed = true) }
        schedule_ratchet_bootstrap(bypass_debounce = true)
        load_account_keks()
        schedule_storage_rekey()
        compact_key_uploads.schedule()
        RegisterSuccess(
            recovery_codes = recovery_codes,
            recovery_email_required = register_resp.recovery_email_required,
        )
    }

    fun refresh_session_snapshot() {
        runCatching { session_key_store.get_user_id()?.let { save_session_snapshot(it) } }
    }

    private fun save_session_snapshot(account_id: String) {
        if (!current_tokens_belong_to(account_id)) return
        if (session_key_store.get_user_id()?.let { same_account(it, account_id) } == false) return
        runCatching {
            session_snapshot_store.save(
                account_id = account_id,
                token_access = token_store.access_token,
                token_refresh = token_store.refresh_token,
                csrf_token = api_client.get_csrf(),
                session_key = session_key_store.get(),
                passphrase = session_key_store.get_passphrase(),
                identity_key = session_key_store.get_identity_key(),
                encrypted_vault = session_key_store.get_encrypted_vault()?.first,
                vault_nonce = session_key_store.get_encrypted_vault()?.second,
                vault_kdf_iterations = session_key_store.get_vault_kdf_iterations(),
                password_salt = session_key_store.get_password_salt(),
                user_id = session_key_store.get_user_id(),
                user_email = session_key_store.get_user_email(),
                recovery_codes = session_key_store.get_recovery_codes(),
                previous_keys = session_key_store.get_previous_keys(),
                legacy_keks = session_key_store.get_legacy_keks(),
            )
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun try_restore_session(account_id: String): Boolean = keep_finished_work(Dispatchers.IO) {
        if (secrets_locked()) return@keep_finished_work false
        mail_repository.pause_pending_drain()
        try {
            restore_session_while_drain_paused(account_id)
        } finally {
            mail_repository.resume_pending_drain()
        }
    }

    private suspend fun restore_session_while_drain_paused(account_id: String): Boolean {
        val restored = withContext(NonCancellable) {
            SessionRefreshGate.mutex.withLock {
                if (!account_store.account_exists(account_id)) return@withLock false
                if (secrets_locked()) return@withLock false
                val snapshot = session_snapshot_store.load(account_id) ?: return@withLock false
                if (!same_account(session_token_owner(snapshot.token_refresh, snapshot.token_access) ?: account_id, account_id)) {
                    return@withLock false
                }
                persist_current_session_locked(api_client.get_csrf())
                if (!clear_decrypted_mail_cache_blocking()) return@withLock false
                mail_repository.clear_account_data()
                cancel_all_notifications()
                runCatching { org.astermail.android.notifications.AccountSwitchNotifications.reset_for_new_account(context) }
                prepare_account_change()
                token_store.save(snapshot.token_access, snapshot.token_refresh)
                api_client.set_csrf(snapshot.csrf_token)
                api_client.invalidate_bearer_cache()
                session_key_store.clear()
                account_proof_prompts.clear()
                org.astermail.android.security.SenderTrustStore.clear_contacts()
                snapshot.session_key?.let { session_key_store.put(it) }
                snapshot.passphrase?.let { session_key_store.put_passphrase(it) }
                snapshot.identity_key?.let { session_key_store.put_identity_key(it) }
                snapshot.password_salt?.let { session_key_store.put_password_salt(it) }
                session_key_store.put_user_id(snapshot.user_id ?: account_id)
                mail_repository.mark_account_live(snapshot.user_id ?: account_id)
                snapshot.user_email?.let { session_key_store.put_user_email(it) }
                seed_login_salt_record_from_session()
                val ev = snapshot.encrypted_vault
                val vn = snapshot.vault_nonce
                if (ev != null && vn != null) {
                    session_key_store.put_encrypted_vault(ev, vn, snapshot.vault_kdf_iterations)
                }
                snapshot.recovery_codes?.let { session_key_store.put_recovery_codes(it) }
                snapshot.previous_keys?.let { session_key_store.put_previous_keys(it) }
                snapshot.legacy_keks?.let { session_key_store.put_legacy_keks(it) }
                account_store.set_current(account_id)
                true
            }
        }
        if (!restored) return false
        background_scope.launch {
            val profile = runCatching { auth_api.me() }.getOrNull() ?: return@launch
            if (profile.user_id == account_id && session_key_store.get_user_id() == account_id) {
                LockdownStore.set_enabled(context, profile.lockdown_mode_enabled)
            }
        }
        runCatching { org.astermail.android.notifications.PersistentPushService.start_if_enabled(context, account_changed = true) }
        runCatching { try_recover_identity_key() }
        run_vault_step_inline()
        runCatching { offer_preferences_store.reset() }
        runCatching {
            val loader = coil.Coil.imageLoader(context)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        org.astermail.android.billing.AttachmentLimits.reset()
        org.astermail.android.billing.AvailablePlansCache.reset()
        org.astermail.android.billing.PlanLimitsCache.reset()
        org.astermail.android.contacts.ContactPhotoDirectory.clear()
        org.astermail.android.notifications.NotificationAvatars.clear()
        _active_account_id.value = account_id
        _is_signed_in.value = true
        _session_expired.value = false
        background_scope.launch { runCatching { ensure_csrf_ready() } }
        background_scope.launch { runCatching { refresh_session_if_expiring() } }
        background_scope.launch { runCatching { ensure_pgp_key_published(KeyPublishMoment.BACKGROUND) } }
        schedule_ratchet_bootstrap(bypass_debounce = true)
        load_account_keks()
        background_scope.launch { runCatching { system_folder_bootstrap.ensure_system_folders() } }
        background_scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { org.astermail.android.notifications.AccountSwitchNotifications.resubscribe_for_new_account(context) }
        }
        background_scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { mail_repository.on_account_restored(account_id) }
        }
        return true
    }

    suspend fun ensure_csrf_ready(): Boolean {
        if (!_is_signed_in.value) return true
        if (api_client.get_csrf() != null) return true
        return when (try_refresh_session()) {
            RefreshOutcome.Success -> api_client.get_csrf() != null
            RefreshOutcome.AuthFailed, RefreshOutcome.Transient, RefreshOutcome.Revoked -> false
        }
    }

    fun has_stored_session(account_id: String): Boolean = session_snapshot_store.has(account_id)

    private suspend fun clear_account_caches(id: String?) {
        runCatching { org.astermail.android.mail.ratchet.RatchetStateStore.clear_account(context, id) }
        runCatching { if (id == null) preferences_cache.clear_all() else preferences_cache.clear(id) }
        runCatching {
            val unsubscribe_info = database().unsubscribe_info_dao()
            if (id == null) unsubscribe_info.clear_all() else unsubscribe_info.clear_for_account(id)
        }
        runCatching { org.astermail.android.ui.mail.favicon_miss_store.clear() }
        runCatching { org.astermail.android.ui.mail.remote_image_cache.clear_account(context, id) }
        runCatching { coil.Coil.imageLoader(context).memoryCache?.clear() }
    }

    private fun prepare_account_change() {
        runCatching { org.astermail.android.notifications.PersistentPushService.stop(context) }
        reset_folder_visibility()
        LockdownStore.set_enabled(context, true)
    }

    private fun reset_folder_visibility() {
        context.getSharedPreferences("mail_polling_prefs", android.content.Context.MODE_PRIVATE).edit()
            .remove("protected_folder_tokens").remove("protected_folder_tokens_known")
            .remove("protected_folder_tokens_account").apply()
    }

    private fun remove_inactive_session(account_id: String) {
        session_snapshot_store.remove(account_id)
        runCatching { UnifiedPushState.remove_account(context, account_id) }
        account_store.remove(account_id)
        runCatching { clear_vault_notices(account_id) }
    }

    private fun inactive_session_tokens(account_id: String): SignOutTokens? = runCatching {
        if (same_account(account_id, session_key_store.get_user_id())) return@runCatching null
        val saved = session_snapshot_store.load(account_id) ?: return@runCatching null
        saved.session_key?.fill(0)
        saved.passphrase?.fill(0)
        saved.password_salt?.fill(0)
        val access = saved.token_access.takeIf { it.isNotEmpty() } ?: return@runCatching null
        val refresh = saved.token_refresh.takeIf { it.isNotEmpty() }
        val subjects = listOfNotNull(jwt_subject(access), jwt_subject(refresh))
        if (subjects.isEmpty() || subjects.any { !same_account(it, account_id) }) return@runCatching null
        if (access == token_store.access_token) return@runCatching null
        if (refresh != null && refresh == token_store.refresh_token) return@runCatching null
        SignOutTokens(access, refresh, saved.csrf_token)
    }.getOrNull()

    private fun sign_out_removed_sessions(sessions: List<SignOutTokens>) {
        if (sessions.isEmpty()) return
        background_scope.launch {
            sessions.forEach { tokens -> runCatching { notify_removed_session(tokens) } }
        }
    }

    private suspend fun clear_inactive_account_data(account_id: String, email: String?) = withContext(NonCancellable) {
        clear_account_caches(account_id)
        email?.let { runCatching { trusted_device_store.clear(it) } }
        email?.let { runCatching { org.astermail.android.ui.common.display_address_store.forget(context, it) } }
        email?.let { runCatching { org.astermail.android.subscriptions.forget_deleted_subscriptions(context, it) } }
        runCatching { identity_pins.get().clear_account(account_id) }
        runCatching { org.astermail.android.mail.ratchet.RecoveryLaneDrops.clear_account(account_id) }
        runCatching { session_key_store.put_lane_replay_queue(account_id, null) }
        runCatching { mail_repository.forget_own_authored(account_id) }
        runCatching { mail_repository.forget_seal_marks(account_id) }
        runCatching { database().contact_cache_dao().clear_for_account(account_id) }
        runCatching { database().contact_group_cache_dao().clear_for_account(account_id) }
        runCatching { org.astermail.android.mail.clear_folder_cache_stats(context, account_id) }
        runCatching { forget_deleted_account_device_recovery(context, account_id) }
        val outbox_ids = runCatching {
            database().pending_send_dao().get_owned_by(account_id).map { it.id }
        }.getOrNull()
        runCatching { database().pending_send_dao().clear_for_account(account_id) }
        runCatching { wipe_outbox_attachments(context.filesDir, outbox_ids.orEmpty()) }
        runCatching { forget_guard_device(account_id) }
        runCatching { org.astermail.android.ui.drawer.folder_expansion_store.clear(context, account_id) }
        runCatching { org.astermail.android.ui.drawer.sidebar_show_all_store.clear(context, account_id) }
        Unit
    }

    private fun drop_removed_contact_sync(account_id: String) {
        background_scope.launch {
            runCatching {
                val sync_accounts = org.astermail.android.contacts.sync.ContactSyncAccounts
                if (sync_accounts.system_account_for(context, account_id) != null) sync_accounts.reconcile(context)
            }
        }
    }

    suspend fun remove_stored_account(account_id: String): Unit = keep_finished_work(Dispatchers.IO) {
        if (same_account(account_id, session_key_store.get_user_id())) return@keep_finished_work
        val tokens = if (same_account(account_id, account_store.get_current_id())) {
            null
        } else {
            inactive_session_tokens(account_id)
        }
        tokens?.let { hold_sign_out(it) }
        val email = account_store.get_all().firstOrNull { it.id == account_id }?.email
        withContext(NonCancellable) {
            clear_inactive_account_data(account_id, email)
            runCatching { mail_repository.clear_pending_actions(account_id) }
            remove_inactive_session(account_id)
            runCatching { org.astermail.android.crypto.VaultOpenFloor.forget(account_id) }
        }
        sign_out_removed_sessions(listOfNotNull(tokens))
        drop_removed_contact_sync(account_id)
    }

    private fun key_history_limit(): Int {
        val account = session_key_store.get_user_id()?.takeIf { it.isNotBlank() }
            ?: account_store.get_current_id()?.takeIf { it.isNotBlank() }
        val raw = runCatching { preferences_cache.read(account) }.getOrNull() ?: return 0
        return runCatching { org.json.JSONObject(raw).optInt("key_history_limit", 0).coerceAtLeast(0) }.getOrDefault(0)
    }

    private suspend fun open_vault_history(password: ByteArray): List<OpenedHistoryRow>? {
        val entries = try {
            keys_api.get_vault_history()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        return open_history_rows(entries) { entry ->
            val plain = CryptoNative.unwrap_vault(
                base64_decode(entry.encrypted_vault),
                base64_decode(entry.vault_nonce),
                password,
                null,
                allow_unbound = true,
                own_vault = false,
            ).plaintext
            try {
                org.json.JSONObject(String(plain, Charsets.UTF_8))
            } finally {
                plain.fill(0)
            }
        }
    }

    suspend fun change_password(
        current_password: String,
        new_password: String,
        totp_code: String? = null,
        key_assertion: (suspend () -> org.astermail.android.api.security.StepUpKeyAssertion)? = null,
    ): Result<org.astermail.android.mail.SentMailResealSummary> = runCatching {
        keep_finished_work(Dispatchers.Default) {
            require(new_password.length >= 12) { "new password must be at least 12 characters" }
            require(new_password.length <= 128) { "new password must be at most 128 characters" }

            val current_password_bytes = current_password.toByteArray(Charsets.UTF_8)
            val new_password_bytes = new_password.toByteArray(Charsets.UTF_8)

            val owner_id = session_key_store.get_user_id()
            val step_up = step_up_salt()
                ?: throw ApiError.UnknownError(context.getString(R.string.session_expired_sign_in))
            val stored_salt = step_up.salt

            val current_password_hash = try {
                derive_step_up_proof(current_password_bytes, step_up)
            } catch (refused: SecurityException) {
                current_password_bytes.fill(0)
                new_password_bytes.fill(0)
                throw refused
            }
            val account_on_v2 = on_pin_thread { login_pins.is_pinned(step_up.pin_keys) }

            vault_commit_mutex.lock()
            var vault_lock_held = true
            val release_vault_lock = {
                if (vault_lock_held) {
                    vault_lock_held = false
                    vault_commit_mutex.unlock()
                }
            }
            try {
                val server_vault = try {
                    keys_api.fetch_current_vault()
                } catch (cancelled: CancellationException) {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw cancelled
                } catch (_: Throwable) {
                    CurrentVaultResult.Unavailable
                }
                val (encrypted_vault_b64, vault_nonce_b64) = when (server_vault) {
                    is CurrentVaultResult.Available -> server_vault.encrypted_vault to server_vault.vault_nonce
                    CurrentVaultResult.Missing -> session_key_store.get_encrypted_vault()
                    CurrentVaultResult.Unavailable -> null
                } ?: run {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw if (server_vault == CurrentVaultResult.Unavailable) {
                        ApiError.NetworkError
                    } else {
                        ApiError.UnknownError(context.getString(R.string.session_unavailable_sign_in_again))
                    }
                }

                val reported_iterations = when (server_vault) {
                    is CurrentVaultResult.Available -> server_vault.vault_kdf_iterations
                    else -> session_key_store.get_vault_kdf_iterations()
                }
                var opened_iterations = VaultKdf.DEFAULT_ITERATIONS
                val vault_plain = try {
                    CryptoNative.unwrap_vault(
                        base64_decode(encrypted_vault_b64),
                        base64_decode(vault_nonce_b64),
                        current_password_bytes,
                        reported_iterations,
                        recovered_write_count = (server_vault as? CurrentVaultResult.Available)?.vault_recovered_write_count,
                    ).also { opened_iterations = it.iterations }.plaintext
                } catch (cancelled: CancellationException) {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw cancelled
                } catch (_: org.astermail.android.crypto.VaultOpenRefusedException) {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw ApiError.ValidationError(
                        listOf(context.getString(R.string.password_change_vault_refused)),
                        "CLIENT_MESSAGE",
                    )
                } catch (_: Throwable) {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw ApiError.ValidationError(
                        listOf(context.getString(R.string.current_password_incorrect)),
                        "CLIENT_MESSAGE",
                    )
                }

                val vault_obj = org.json.JSONObject(String(vault_plain, Charsets.UTF_8))
                vault_plain.fill(0)
                val generation_floor = session_key_store.vault_generation_floor()
                if (org.astermail.android.crypto.storage_rotation.is_rolled_back_vault(vault_obj, generation_floor)) {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw ApiError.ValidationError(
                        listOf(context.getString(R.string.password_change_vault_refused)),
                        "CLIENT_MESSAGE",
                    )
                }
                val replaced_storage_key = org.astermail.android.crypto.storage_rotation.replaced_storage_key(vault_obj)
                prepare_password_change_vault(
                    vault_obj,
                    org.astermail.android.crypto.storage_rotation.local_storage_keys(session_key_store),
                    java.time.Instant.now().toString(),
                    generation_floor,
                )

                val opened_history_rows = vault_history_for_change(fold_vault_history()) { open_vault_history(current_password_bytes) }
                val covered_history_rows = opened_history_rows?.let { rows ->
                    val history_passphrase = passphrase_chars(current_password_bytes)
                    try {
                        fold_and_cover_history_rows(
                            vault_obj,
                            rows,
                            java.time.Instant.now().toString(),
                            { key -> pgp_key_unlocks(key, history_passphrase) },
                            key_history_limit(),
                        )
                    } finally {
                        history_passphrase.fill(' ')
                    }
                }.orEmpty()

                val sent_mail_conversion = password_change_sent_mail.convert_before_change(
                    vault_obj.optString("identity_key", "").ifBlank { vault_obj.optString("identity_private_key", "") },
                    current_password_bytes,
                )

                val current_identity = vault_obj.optString("identity_private_key", "")
                if (current_identity.isNotBlank()) {
                    retire_identity_key_into_history(vault_obj, current_identity)
                }

                val old_pgp_passphrase = passphrase_chars(current_password_bytes)
                val new_pgp_passphrase = passphrase_chars(new_password_bytes)
                try {
                    reprotect_vault_pgp_keys(vault_obj, old_pgp_passphrase, new_pgp_passphrase)
                } finally {
                    old_pgp_passphrase.fill(' ')
                    new_pgp_passphrase.fill(' ')
                }

                val preserved_data_kek = try {
                    ensure_master_key_vault(vault_obj, current_password_bytes)
                } catch (_: UnsupportedVaultKdfException) {
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    throw ApiError.ValidationError(
                        listOf(context.getString(R.string.password_change_web_required)),
                        "CLIENT_MESSAGE",
                    )
                }

                retain_password_storage_keys(
                    vault_obj,
                    current_password_bytes,
                    ::base64_encode,
                    retired_hashes = session_key_store.retired_storage_key_hashes(),
                )
                org.astermail.android.crypto.storage_rotation.record_server_known_ids(
                    vault_obj,
                    org.astermail.android.crypto.storage_rotation.session_login_proof_ids(
                        session_key_store,
                        current_password_bytes,
                        listOf(stored_salt),
                    ) + listOfNotNull(
                        org.astermail.android.crypto.storage_rotation.server_known_kek_id(current_password_hash),
                    ),
                )

                org.astermail.android.mail.ratchet.fold_fitting_local_ratchet_keys_into_vault(vault_obj, session_key_store)
                val vault_key_fingerprints = org.astermail.android.mail.ratchet.collect_vault_key_fingerprints(vault_obj)
                val history_reader = org.astermail.android.mail.ratchet.PqSecretReader()
                val absorbed_history_digests = absorbed_history_rows_field(covered_history_rows) { row ->
                    history_kept_by(vault_obj, listOf(row), history_reader)
                }

                val updated_vault_bytes = vault_obj.toString().toByteArray(Charsets.UTF_8)
                var vault_iterations = VaultKdf.LEVEL2_ITERATIONS
                var new_envelope = CryptoNative.encrypt_vault_with_password(
                    updated_vault_bytes,
                    new_password_bytes,
                    vault_iterations,
                    BoundWriteSwitches.refresh_for_vault_write(),
                )
                updated_vault_bytes.fill(0)

                val new_salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val new_password_hash = CryptoNative.derive_pbkdf2_hash(
                    new_password_bytes, new_salt, pbkdf2_iterations,
                )
                val new_password_hash_v2 = LoginProof.derive_v2(new_password_hash)

                val second_factor_code = totp_code?.trim()?.takeIf { it.isNotEmpty() }
                var key_proof: org.astermail.android.api.security.StepUpKeyAssertion? = null
                suspend fun send_change(body: ChangePasswordRequest): org.astermail.android.api.settings.ChangePasswordResponse {
                    val attempt = body.copy(totp_code = second_factor_code, hardware_key_assertion = key_proof)
                    return try {
                        settings_api.change_password(attempt)
                    } catch (error: Throwable) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        val wants_key = org.astermail.android.settings.reauth_demand_of(error) ==
                            org.astermail.android.settings.ReauthDemand.security_key
                        if (!wants_key || second_factor_code != null || key_proof != null || key_assertion == null) throw error
                        val proof = withContext(Dispatchers.Main) { key_assertion() }
                        key_proof = proof
                        settings_api.change_password(attempt.copy(hardware_key_assertion = proof))
                    }
                }
                withContext(NonCancellable) {
                    if (session_key_store.get_user_id() != owner_id) {
                        current_password_bytes.fill(0)
                        new_password_bytes.fill(0)
                        throw ApiError.UnknownError(context.getString(R.string.session_unavailable_sign_in_again))
                    }
                    val request = ChangePasswordRequest(
                        current_password_hash = base64_encode(current_password_hash),
                        new_password_hash = base64_encode(new_password_hash),
                        new_password_hash_v2 = base64_encode(new_password_hash_v2),
                        new_password_salt = base64_encode(new_salt),
                        new_encrypted_vault = base64_encode(new_envelope.encrypted_vault),
                        new_vault_nonce = base64_encode(new_envelope.vault_nonce),
                        vault_format = MASTER_KEY_VAULT_FORMAT,
                        vault_key_fingerprints = vault_key_fingerprints.takeIf { it.isNotEmpty() },
                        vault_kdf_iterations = VaultKdf.to_server(vault_iterations),
                        expected_vault_sha256 = expected_vault_sha256(server_vault),
                        storage_key_ids = org.astermail.android.crypto.storage_rotation.collect_storage_key_ids(
                            vault_obj,
                            replaced_storage_key,
                        ),
                        storage_key_ids_version = org.astermail.android.crypto.storage_rotation.STORAGE_KEY_IDS_VERSION,
                        vault_history_absorbed = vault_history_absorbed_field(absorbed_history_digests != null),
                        vault_history_absorbed_sha256 = absorbed_history_digests,
                    )
                    val response = try {
                        send_change(request)
                    } catch (error: ApiError.Conflict) {
                        if (!org.astermail.android.crypto.storage_rotation.is_level2_not_admitted(error)) throw error
                        if (opened_iterations == VaultKdf.LEVEL2_ITERATIONS) throw error
                        vault_iterations = VaultKdf.DEFAULT_ITERATIONS
                        val fallback_bytes = vault_obj.toString().toByteArray(Charsets.UTF_8)
                        new_envelope = try {
                            CryptoNative.encrypt_vault_with_password(
                                fallback_bytes,
                                new_password_bytes,
                                vault_iterations,
                                BoundWriteSwitches.vault(),
                            )
                        } finally {
                            fallback_bytes.fill(0)
                        }
                        send_change(
                            request.copy(
                                new_encrypted_vault = base64_encode(new_envelope.encrypted_vault),
                                new_vault_nonce = base64_encode(new_envelope.vault_nonce),
                                vault_kdf_iterations = null,
                            ),
                        )
                    }
                    org.astermail.android.crypto.VaultBindingFloor.note_written(
                        new_envelope.bound,
                        owner_id,
                        new_envelope.encrypted_vault,
                    )
                    org.astermail.android.crypto.VaultOpenFloor.note_written(vault_iterations, owner_id)
                    if (owner_id != null && !stored_salt.contentEquals(new_salt)) {
                        session_key_store.retire_password_salts(owner_id, listOf(stored_salt))
                    }
                    runCatching { login_salt_records.put(step_up.record_keys, new_salt) }

                    val session_hash = if (account_on_v2) new_password_hash_v2 else new_password_hash
                    val saved_vault = base64_encode(new_envelope.encrypted_vault)
                    val saved_nonce = base64_encode(new_envelope.vault_nonce)
                    val still_active = SessionRefreshGate.mutex.withLock {
                        if (session_key_store.get_user_id() != owner_id) {
                            owner_id?.let { owner ->
                                runCatching {
                                    val saved = session_snapshot_store.load(owner) ?: return@runCatching
                                    val access = response.access_token ?: saved.token_access
                                    session_snapshot_store.save(
                                        account_id = owner,
                                        token_access = access,
                                        token_refresh = response.refresh_token ?: saved.token_refresh,
                                        csrf_token = response.csrf_token ?: saved.csrf_token,
                                        session_key = session_hash,
                                        passphrase = new_password_bytes,
                                        identity_key = vault_identity_key(vault_obj).ifBlank { saved.identity_key },
                                        encrypted_vault = saved_vault,
                                        vault_nonce = saved_nonce,
                                        password_salt = new_salt,
                                        user_id = saved.user_id,
                                        user_email = saved.user_email,
                                        recovery_codes = saved.recovery_codes,
                                        previous_keys = vault_older_identity_keys(vault_obj),
                                        legacy_keks = append_storage_keks(
                                            saved.legacy_keks.orEmpty(),
                                            listOf(base64_encode(preserved_data_kek)) + vault_legacy_kek_values(vault_obj),
                                        ),
                                        vault_kdf_iterations = vault_iterations,
                                    )
                                }
                            }
                            return@withLock false
                        }
                        session_key_store.put_data_kek(preserved_data_kek)
                        session_key_store.put_legacy_keks(
                            append_storage_keks(session_key_store.get_legacy_keks().orEmpty(), vault_legacy_kek_values(vault_obj)),
                        )
                        session_key_store.put(session_hash)
                        session_key_store.put_passphrase(new_password_bytes)
                        session_key_store.put_password_salt(new_salt)
                        session_key_store.put_encrypted_vault(saved_vault, saved_nonce, vault_iterations)
                        vault_identity_key(vault_obj).takeIf { it.isNotBlank() }?.let {
                            session_key_store.put_identity_key(it)
                        }
                        absorb_previous_keys_and_keks(vault_obj)
                        response.csrf_token?.let { api_client.set_csrf(it) }
                        response.access_token?.let {
                            token_store.save(it, response.refresh_token ?: token_store.refresh_token ?: it)
                            api_client.invalidate_bearer_cache()
                        }
                        true
                    }
                    org.astermail.android.crypto.PgpDecryptor.clear_caches()
                    release_vault_lock()
                    if (!still_active) {
                        current_password_hash.fill(0)
                        new_password_hash.fill(0)
                        new_password_hash_v2.fill(0)
                        current_password_bytes.fill(0)
                        new_password_bytes.fill(0)
                        stored_salt.fill(0)
                        preserved_data_kek.fill(0)
                        return@withContext org.astermail.android.mail.SentMailResealSummary(failed = 1)
                    }
                    schedule_storage_rekey()

                    val pgp_rewrapped = runCatching { rewrap_server_pgp_key(owner_id, new_password) }.isSuccess

                    runCatching { session_key_store.get_user_id()?.let { save_session_snapshot(it) } }

                    val reseal = password_change_sent_mail.reseal_after_change(
                        sent_mail_conversion,
                        current_password_bytes,
                        new_password_bytes,
                        pgp_rewrapped,
                    )

                    mail_repository.clear_caches()
                    database().decrypted_mail_dao().clear_all()
                    database().folder_row_dao().clear_all()
                    database().message_body_dao().clear_all()
                    database().message_body_index_dao().clear_all()
                    database().thread_snapshot_dao().clear_all()
                    session_key_store.get_user_email()?.let { trusted_device_store.clear(it) }
                    schedule_ratchet_bootstrap(bypass_debounce = true)

                    current_password_hash.fill(0)
                    new_password_hash.fill(0)
                    new_password_hash_v2.fill(0)
                    current_password_bytes.fill(0)
                    new_password_bytes.fill(0)
                    stored_salt.fill(0)
                    preserved_data_kek.fill(0)
                    reseal
                }
            } finally {
                release_vault_lock()
            }
        }
    }

    private fun cancel_all_notifications() {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            nm?.cancelAll()
        }
        org.astermail.android.notifications.clear_sender_shortcuts(context)
    }

    suspend fun is_recovery_email_verified(): Boolean =
        runCatching { recovery_email_api.get_state().verified }.getOrDefault(false)

    suspend fun resend_recovery_email(email: String): Result<Unit> = runCatching {
        recovery_email_api.resend(org.astermail.android.recovery.normalize_recovery_email(email))
        Unit
    }

    suspend fun save_recovery_email(email: String): Result<Unit> = runCatching {
        val normalized = org.astermail.android.recovery.normalize_recovery_email(email)
        val identity_key = session_key_store.get_identity_key()
            ?: throw IllegalStateException(context.getString(R.string.something_went_wrong))
        val encrypted = org.astermail.android.recovery.encrypt_recovery_email(normalized, identity_key)
        recovery_email_api.save(
            org.astermail.android.api.recovery_email.SaveRecoveryEmailRequest(
                encrypted_email = encrypted.ciphertext_b64,
                email_nonce = encrypted.nonce_b64,
                email_hash = org.astermail.android.recovery.hash_recovery_email(normalized),
                plaintext_email = normalized,
                password_hash = null,
                totp_code = null,
            ),
        )
        Unit
    }

    suspend fun logout(): Result<Unit> {
        forget_family_link()
        return sign_out(remove_account = true)
    }

    suspend fun logout_keeping_contact_records(): Result<Unit> {
        forget_family_link()
        return sign_out(remove_account = true, keeps_contact_records = true)
    }

    private suspend fun forget_family_link() {
        withContext(NonCancellable) { runCatching { family_invites.get().forget_link() } }
    }

    suspend fun force_sign_out(expected_account_id: String? = null): Result<Unit> {
        val previous_id = session_key_store.get_user_id()
        if (expected_account_id != null && !same_account(expected_account_id, previous_id)) return Result.success(Unit)
        previous_id?.let { ended_id ->
            withContext(NonCancellable) { runCatching { family_invites.get().end_session(ended_id) } }
        }
        val result = sign_out(remove_account = false, expected_account_id = expected_account_id)
        if (!_is_signed_in.value) {
            _session_expired.value = true
        } else {
            _active_account_id.value?.takeIf { it != previous_id }?.let { _forced_account_switch.tryEmit(it) }
        }
        return result
    }

    suspend fun logout_all(): Result<Unit> = withContext(NonCancellable) {
        forget_family_link()
        withContext(Dispatchers.IO) {
            runCatching {
                var remaining = account_store.count() + 1
                while (remaining-- > 0) {
                    sign_out(remove_account = true)
                    if (!_is_signed_in.value) break
                }
                val leftover_accounts = mutableListOf<StoredAccount>()
                val leftover_sessions = mutableListOf<SignOutTokens>()
                SessionRefreshGate.mutex.withLock {
                    restore_deferred_by_lock = false
                    account_store.get_all().forEach { account ->
                        inactive_session_tokens(account.id)?.let {
                            hold_sign_out(it)
                            leftover_sessions += it
                        }
                        leftover_accounts += account
                        remove_inactive_session(account.id)
                    }
                }
                sign_out_removed_sessions(leftover_sessions)
                leftover_accounts.forEach { account ->
                    clear_inactive_account_data(account.id, account.email)
                    runCatching { mail_repository.clear_pending_actions(account.id) }
                }
                clear_account_caches(null)
                runCatching { identity_pins.get().clear() }
                runCatching { org.astermail.android.mail.clear_folder_cache_stats(context, null) }
                _active_account_id.value = null
                _is_signed_in.value = false
                runCatching { app_lock_store.get().forget_after_last_sign_out() }
                Unit
            }
        }
    }

    private suspend fun sign_out(
        remove_account: Boolean,
        expected_account_id: String? = null,
        keeps_contact_records: Boolean = !remove_account,
    ): Result<Unit> = run_sign_out(
        wipe = { sign_out_internal(remove_account, expected_account_id, keeps_contact_records) },
        notify_server = { tokens -> notify_server_of_sign_out(tokens, remove_account) },
    )

    private fun hold_sign_out(tokens: SignOutTokens) {
        val held = runCatching { pending_sign_outs.hold(tokens) }.getOrDefault(false)
        if (held) runCatching { schedule_sign_out_retry(tokens.id) }
    }

    private suspend fun settle_sign_out(tokens: SignOutTokens, plan: SignOutPlan): SignOutOutcome {
        if (!active_sign_outs.add(tokens.id)) return SignOutOutcome.TryAgain
        return try {
            val latest = runCatching { pending_sign_outs.find(tokens.id) }.getOrNull() ?: tokens
            val outcome = send_sign_out(latest, plan)
            if (outcome == SignOutOutcome.Ended) runCatching { pending_sign_outs.remove(tokens.id) }
            outcome
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            SignOutOutcome.TryAgain
        } finally {
            active_sign_outs.remove(tokens.id)
        }
    }

    private suspend fun notify_server_of_sign_out(tokens: SignOutTokens, remove_account: Boolean) {
        settle_sign_out(
            tokens,
            SignOutPlan(
                release_slot = true,
                release_timeout_ms = if (remove_account) SIGN_OUT_REQUEST_TIMEOUT_MS else ACCOUNT_SLOT_RELEASE_TIMEOUT_MS,
                end_timeout_ms = SIGN_OUT_REQUEST_TIMEOUT_MS,
            ),
        )
    }

    private fun is_signed_in_here(account_id: String): Boolean =
        same_account(account_id, session_key_store.get_user_id()) ||
            same_account(account_id, jwt_subject(token_store.access_token)) ||
            session_snapshot_store.has(account_id)

    internal suspend fun retry_pending_sign_outs(entry_id: String? = null): Boolean = withContext(Dispatchers.IO) {
        var finished = true
        pending_sign_outs.all().filter { entry_id == null || it.id == entry_id }.forEach { tokens ->
            val owner = jwt_subject(tokens.access)
            val may_release = {
                owner != null && runCatching { !is_signed_in_here(owner) }.getOrDefault(false)
            }
            val outcome = settle_sign_out(
                tokens,
                SignOutPlan(
                    release_slot = may_release(),
                    release_timeout_ms = SIGN_OUT_RETRY_TIMEOUT_MS,
                    end_timeout_ms = SIGN_OUT_RETRY_TIMEOUT_MS,
                    may_release = may_release,
                ),
            )
            if (outcome != SignOutOutcome.Ended) finished = false
        }
        finished
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun sign_out_internal(
        remove_account: Boolean,
        expected_account_id: String? = null,
        keeps_contact_records: Boolean = false,
    ): SignOutTokens? {
        val current_id = session_key_store.get_user_id()
        if (expected_account_id != null && !same_account(expected_account_id, current_id)) return null
        val current_email = session_key_store.get_user_email()
        if (remove_account) {
            current_email?.let { runCatching { trusted_device_store.clear(it) } }
        }
        org.astermail.android.crypto.storage_rotation.StorageKeyPendingNotice.reset()
        var tokens: SignOutTokens? = null
        val cleared = SessionRefreshGate.mutex.withLock {
            if (session_key_store.get_user_id() != current_id) return@withLock false
            tokens = runCatching {
                token_store.access_token?.takeIf { it.isNotEmpty() }?.let { access ->
                    SignOutTokens(access, token_store.refresh_token, api_client.get_csrf())
                }
            }.getOrNull()
            tokens?.let { hold_sign_out(it) }
            runCatching { seed_login_salt_record_from_session() }
            runCatching { token_store.clear() }
            runCatching { api_client.clear_csrf() }
            runCatching { api_client.invalidate_bearer_cache() }
            runCatching { session_key_store.clear() }
            account_proof_prompts.clear()
            runCatching { storage_rekey_service.forget_session() }
            true
        }
        if (!cleared) return null
        runCatching { org.astermail.android.notifications.PersistentPushService.stop(context) }
        reset_folder_visibility()
        clear_account_caches(current_id)
        runCatching { org.astermail.android.folders.folder_lock_store.lock_all() }
        runCatching { mail_repository.clear_account_data() }
        runCatching { current_id?.let { mail_repository.forget_own_authored(it) } }
        runCatching { current_id?.let { mail_repository.forget_seal_marks(it) } }
        runCatching {
            current_id?.let {
                if (keeps_contact_records) {
                    val own_email = current_email ?: account_store.get_all().firstOrNull { saved -> saved.id == it }?.email
                    identity_pins.get().keep_for_return(it, own_email)
                } else {
                    identity_pins.get().clear_account(it)
                }
            }
        }
        runCatching { org.astermail.android.util.purge_sensitive_export_files(context, 0L) }
        runCatching { org.astermail.android.ui.mail.evict_email_image_cache() }
        runCatching { org.astermail.android.ui.mail.clear_inbox_memory_caches() }
        runCatching { wipe_decrypted_caches(context.cacheDir) }
        runCatching { org.astermail.android.mail.extraction.clear_receipt_review(context) }
        runCatching { org.astermail.android.billing.AttachmentLimits.reset() }
        runCatching { org.astermail.android.billing.AvailablePlansCache.reset() }
        runCatching { org.astermail.android.billing.PlanLimitsCache.reset() }
        runCatching { theme_store.clear() }
        runCatching { org.astermail.android.ui.theme.custom_theme_image.delete(context) }
        runCatching { offer_preferences_store.reset() }
        runCatching { org.astermail.android.ui.compose.compose_seed_store.clear(context) }
        runCatching { org.astermail.android.ui.common.display_address_store.forget(context, current_email) }
        runCatching { org.astermail.android.notifications.MutedFolderSync.reset(context) }
        runCatching { org.astermail.android.notifications.QuietHoursSync.reset(context) }
        runCatching { org.astermail.android.imports.ExternalAccountHealthStore.reset(context) }
        runCatching { org.astermail.android.subscriptions.forget_deleted_subscriptions(context, current_email) }
        cancel_all_notifications()
        runCatching {
            val loader = coil.Coil.imageLoader(context)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        runCatching {
            org.astermail.android.mail.AsterProfileResolverHolder.shared?.clear()
            org.astermail.android.mail.OwnAddressAvatars.clear()
            org.astermail.android.security.SenderTrustStore.clear()
            org.astermail.android.mail.ratchet.RecoveryLaneKeyStore.clear()
            org.astermail.android.mail.ratchet.RecoveryLaneDrops.clear_account(current_id)
            runCatching { current_id?.let { session_key_store.put_lane_replay_queue(it, null) } }
            org.astermail.android.mail.ratchet.SenderKeyInvalidation.invalidate_all()
            org.astermail.android.contacts.ContactPhotoDirectory.clear()
            org.astermail.android.notifications.NotificationAvatars.clear()
        }
        runCatching { database().decrypted_mail_dao().clear_all() }
        runCatching { database().folder_row_dao().clear_all() }
        runCatching { database().message_body_dao().clear_all() }
        runCatching { database().message_body_index_dao().clear_all() }
        runCatching { database().thread_snapshot_dao().clear_all() }
        current_id?.let { id ->
            runCatching { database().contact_cache_dao().clear_for_account(id) }
            runCatching { database().contact_group_cache_dao().clear_for_account(id) }
        }
        current_id?.let { runCatching { org.astermail.android.mail.clear_folder_cache_stats(context, it) } }
        if (remove_account) {
            current_id?.let { runCatching { forget_deleted_account_device_recovery(context, it) } }
            val outbox_ids = runCatching {
                current_id?.let { id -> database().pending_send_dao().get_owned_by(id).map { it.id } }
            }.getOrNull()
            runCatching {
                current_id?.let { database().pending_send_dao().clear_for_account(it) }
                    ?: database().pending_send_dao().clear_all()
            }
            runCatching {
                wipe_outbox_attachments(context.filesDir, if (current_id == null) null else outbox_ids.orEmpty())
            }
            if (current_id == null) runCatching { mail_repository.forget_all_held_drafts() }
            current_id?.let { runCatching { mail_repository.clear_pending_actions(it) } }
        }
        runCatching {
            wipe_orphaned_outbox_attachments(context.filesDir, database().pending_send_dao().get_all().map { it.id })
        }
        if (current_id != null) {
            runCatching { clear_vault_notices(current_id) }
            runCatching { session_snapshot_store.remove(current_id) }
            runCatching { UnifiedPushState.remove_account(context, current_id) }
            if (remove_account) runCatching { forget_guard_device(current_id) }
            if (remove_account) runCatching { account_store.remove(current_id) }
            if (remove_account) {
                runCatching { org.astermail.android.ui.drawer.folder_expansion_store.clear(context, current_id) }
                runCatching { org.astermail.android.ui.drawer.sidebar_show_all_store.clear(context, current_id) }
            }
        }
        if (restore_first_candidate(current_id)) return tokens
        _active_account_id.value = null
        _is_signed_in.value = false
        runCatching { app_lock_store.get().forget_after_last_sign_out() }
        return tokens
    }

    private fun forget_guard_device(account_id: String) {
        val user = runCatching { java.util.UUID.fromString(account_id) }.getOrNull() ?: return
        val alias = runCatching { guard_device_store.get().clear(user) }.getOrNull()
            ?: org.astermail.android.guard.GuardActionKey.default_alias(user)
        runCatching { org.astermail.android.guard.GuardActionKey.delete(alias) }
        runCatching { org.astermail.android.guard.guard_local_approvals.clear_account(account_id) }
        runCatching { org.astermail.android.notifications.LoginAlertNotifier.cancel_guard_for_account(context, account_id) }
    }

    private var uid_update_attempted_for: String? = null

    private fun uid_form(address: String): String {
        val lowered = address.trim().lowercase(java.util.Locale.ROOT)
        val at = lowered.lastIndexOf('@')

        if (at <= 0) return lowered

        return lowered.substring(0, at).replace(".", "") + lowered.substring(at)
    }

    suspend fun refresh_profile(): Result<Unit> = runCatching {
        val owner_id = session_key_store.get_user_id()
        val epoch = session_key_store.account_session_epoch()
        val profile = auth_api.me()
        if (owner_id != null && !profile_belongs_to(profile, owner_id)) return@runCatching
        var adopted_email: String? = null
        val adopted = write_for_account(owner_id, epoch) {
            adopted_email = adopt_server_email(profile)?.let { uid_form(it) }
            absorb_profile(profile)
        }
        if (!adopted || owner_id == null) return@runCatching
        val email = adopted_email
        if (profile.pgp_uid_update_required &&
            !email.isNullOrBlank() &&
            uid_update_attempted_for != email &&
            !secrets_locked()
        ) {
            uid_update_attempted_for = email
            val uid_updated = runCatching {
                add_address_to_identity_key(owner_id, email, profile.display_name.orEmpty())
            }.getOrDefault(false)
            if (!uid_updated) uid_update_attempted_for = null
        }
        val account_email = profile.email?.trim()
        if (!account_email.isNullOrBlank()) {
            runCatching {
                heal_identity_key_account_addresses(owner_id, account_email, profile.display_name.orEmpty())
            }
        }
    }

    private fun profile_belongs_to(
        profile: org.astermail.android.api.auth.UserInfo,
        owner_id: String,
    ): Boolean = session_key_store.get_user_id() == owner_id &&
        (profile.user_id.isBlank() || same_account(profile.user_id, owner_id))

    private fun profile_matches_session(
        profile: org.astermail.android.api.auth.UserInfo,
    ): Boolean {
        val session_id = session_key_store.get_user_id() ?: return true

        return profile.user_id.isBlank() || profile.user_id == session_id
    }

    private fun adopt_server_email(profile: org.astermail.android.api.auth.UserInfo): String? {
        val server_email = profile.email?.trim()?.takeIf { it.isNotBlank() }
        val stored_email = session_key_store.get_user_email()

        if (server_email == null) return stored_email
        if (server_email.equals(stored_email, ignoreCase = true)) return stored_email
        if (!profile_matches_session(profile)) return stored_email

        session_key_store.put_user_email(server_email)
        refresh_session_snapshot()

        return server_email
    }

    fun absorb_profile(profile: org.astermail.android.api.auth.UserInfo) {
        val current_id = session_key_store.get_user_id() ?: profile.user_id
        val server_email = profile.email?.trim()
            ?.takeIf { it.isNotBlank() && profile_matches_session(profile) }
        val email = server_email ?: session_key_store.get_user_email() ?: return
        if (account_store.get_current_id() != current_id) return
        if (profile.user_id.isNotBlank() && !same_account(profile.user_id, current_id)) return
        account_store.add_or_update(
            StoredAccount(
                id = current_id,
                email = email,
                display_name = profile.display_name,
                profile_color = profile.profile_color,
                profile_picture = profile.profile_picture,
                added_at = System.currentTimeMillis(),
            ),
        )
        org.astermail.android.mail.AsterProfileResolverHolder.shared?.prime(
            email = email,
            display_name = profile.display_name,
            profile_picture = profile.profile_picture,
            profile_color = profile.profile_color,
        )
    }

    suspend fun restore_inactive_key_sets(old_password: String): CodeRestoreResult {
        val sets = runCatching { recovery_api.list_inactive_key_sets().inactive_key_sets }
            .getOrDefault(emptyList())
        if (sets.isEmpty()) return CodeRestoreResult()

        val user_id = session_key_store.get_user_id() ?: return CodeRestoreResult()
        val stored_vault = session_key_store.get_encrypted_vault() ?: return CodeRestoreResult()
        val passphrase = session_key_store.get_passphrase() ?: return CodeRestoreResult()

        try {
            val vault_plain = runCatching {
                CryptoNative.unwrap_vault(
                    base64_decode(stored_vault.first),
                    base64_decode(stored_vault.second),
                    passphrase,
                    session_key_store.get_vault_kdf_iterations(),
                ).plaintext
            }.getOrNull() ?: return CodeRestoreResult()
            val vault_obj = runCatching {
                org.json.JSONObject(String(vault_plain, Charsets.UTF_8))
            }.getOrNull()
            vault_plain.fill(0)
            if (vault_obj == null) return CodeRestoreResult()

            val old_password_bytes = old_password.toByteArray(Charsets.UTF_8)
            val recovered_keks = mutableListOf<String>()
            val recovered_ratchet = mutableListOf<List<org.json.JSONObject>>()
            val unlocked = mutableListOf<String>()
            val old_vaults = mutableListOf<org.json.JSONObject>()

            try {
                for (set in sets) {
                    val fetched = runCatching {
                        recovery_api.fetch_inactive_key_set(FetchInactiveKeySetRequest(set.id))
                    }.getOrNull() ?: continue

                    val old_plain = runCatching {
                        CryptoNative.unwrap_vault(
                            base64_decode(fetched.encrypted_vault),
                            base64_decode(fetched.vault_nonce),
                            old_password_bytes,
                            fetched.vault_kdf_iterations,
                            allow_unbound = true,
                            own_vault = false,
                        ).plaintext
                    }.getOrNull() ?: continue

                    val old_vault = runCatching {
                        org.json.JSONObject(String(old_plain, Charsets.UTF_8))
                    }.getOrNull()
                    old_plain.fill(0)
                    if (old_vault == null) continue

                    recovered_keks.addAll(
                        harvest_storage_keks(old_vault) { kdf_version ->
                            runCatching {
                                encoded_password_storage_keys(
                                    old_password_bytes,
                                    kdf_version,
                                    retired_hashes = session_key_store.retired_storage_key_hashes(),
                                )
                            }.getOrDefault(emptyList())
                        },
                    )
                    recovered_ratchet.add(archived_ratchet_keys(old_vault))
                    unlocked.add(set.id)
                    old_vaults.add(old_vault)
                }
            } finally {
                old_password_bytes.fill(0)
            }

            if (unlocked.isEmpty()) return CodeRestoreResult()

            val old_password_chars = old_password.toCharArray()
            val current_chars = passphrase_chars(passphrase)
            val identity_keys = try {
                merge_recovered_identity_keys(vault_obj, old_vaults, old_password_chars, current_chars)
            } finally {
                old_password_chars.fill(' ')
                current_chars.fill(' ')
            }
            val committed = commit_recovered_keys(
                user_id = user_id,
                passphrase = passphrase,
                vault_obj = vault_obj,
                identity_keys = identity_keys,
                recovered_keks = recovered_keks,
                recovered_ratchet = newest_sets_first(recovered_ratchet),
                base_encrypted_vault = stored_vault.first,
                old_vaults = old_vaults,
            )
            if (!committed.written) return CodeRestoreResult()
            if (committed.dropped_any) {
                return CodeRestoreResult(unlocked.size, unlocked.size, no_room = committed.dropped_ratchet_keys > 0)
            }

            val absorbed = unlocked.filterIndexed { index, _ -> identity_keys.absorbed.getOrElse(index) { false } }
            absorbed.forEach { id ->
                runCatching { recovery_api.consume_inactive_key_set(ConsumeInactiveKeySetRequest(id)) }
            }

            return CodeRestoreResult(restored = absorbed.size)
        } finally {
            passphrase.fill(0)
        }
    }

    suspend fun restore_inactive_key_sets_with_code(code: String): CodeRestoreResult {
        val code_hash = hash_recovery_code(canonicalize_recovery_code(code))
        val listed = try {
            recovery_api.list_inactive_key_sets()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
        val candidates = withContext(Dispatchers.Default) {
            build_verifier_candidates(code, listed?.verifier_salts.orEmpty())
        }
        val omit_code_hash = candidates.isNotEmpty() && listed?.code_hash_optional == true
        val key_sets = recovery_api
            .unlock_inactive_key_sets_with_code(
                UnlockInactiveWithCodeRequest(
                    code_hash = if (omit_code_hash) "" else code_hash,
                    candidates = candidates,
                ),
            )
            .key_sets
        if (key_sets.isEmpty()) return CodeRestoreResult()

        val user_id = session_key_store.get_user_id() ?: return CodeRestoreResult()
        val stored_vault = session_key_store.get_encrypted_vault() ?: return CodeRestoreResult()
        val passphrase = session_key_store.get_passphrase() ?: return CodeRestoreResult()

        try {
            val vault_plain = runCatching {
                CryptoNative.unwrap_vault(
                    base64_decode(stored_vault.first),
                    base64_decode(stored_vault.second),
                    passphrase,
                    session_key_store.get_vault_kdf_iterations(),
                ).plaintext
            }.getOrNull() ?: return CodeRestoreResult()
            val vault_obj = runCatching {
                org.json.JSONObject(String(vault_plain, Charsets.UTF_8))
            }.getOrNull()
            vault_plain.fill(0)
            if (vault_obj == null) return CodeRestoreResult()

            val recovered_keks = mutableListOf<String>()
            val recovered_ratchet = mutableListOf<List<org.json.JSONObject>>()
            val opened = mutableListOf<String>()
            val password_bound = mutableListOf<Boolean>()
            val old_vaults = mutableListOf<org.json.JSONObject>()
            val unlocked_keys = mutableMapOf<String, String>()

            for (key_set in key_sets) {
                val backup = runCatching {
                    open_recovery_vault_backup(
                        code = code,
                        encrypted_recovery_key = base64_decode(key_set.encrypted_recovery_key),
                        recovery_key_nonce = base64_decode(key_set.recovery_key_nonce),
                        code_salt = base64_decode(key_set.code_salt),
                        encrypted_vault_backup = base64_decode(key_set.encrypted_vault_backup),
                        vault_backup_nonce = base64_decode(key_set.vault_backup_nonce),
                        recovery_key_salt = base64_decode(key_set.recovery_key_salt),
                    )
                }.getOrNull() ?: continue

                unlocked_keys.putAll(read_unlocked_keys(backup))
                val old_vault = strip_backup_fields(backup)
                recovered_keks.addAll(harvest_storage_keks(old_vault))
                recovered_ratchet.add(archived_ratchet_keys(old_vault))
                opened.add(key_set.inactive_vault_id)
                password_bound.add(!carries_master_key(old_vault))
                old_vaults.add(old_vault)
            }

            if (opened.isEmpty()) return CodeRestoreResult()

            val current_chars = passphrase_chars(passphrase)
            val identity_keys = try {
                merge_identity_keys_with(
                    vault_obj,
                    old_vaults,
                    relock_with_unlocked_keys(unlocked_keys, current_chars),
                )
            } finally {
                current_chars.fill('\u0000')
                unlocked_keys.clear()
            }
            val committed = commit_recovered_keys(
                user_id = user_id,
                passphrase = passphrase,
                vault_obj = vault_obj,
                identity_keys = identity_keys,
                recovered_keks = recovered_keks,
                recovered_ratchet = newest_sets_first(recovered_ratchet),
                base_encrypted_vault = stored_vault.first,
                old_vaults = old_vaults,
            )
            if (!committed.written) return CodeRestoreResult(restored = 0, incomplete = opened.size)

            val absorbed = if (committed.dropped_any) {
                emptyList()
            } else {
                opened.filterIndexed { index, _ ->
                    identity_keys.absorbed.getOrElse(index) { false } && !password_bound[index]
                }
            }
            absorbed.forEach { id ->
                runCatching { recovery_api.consume_inactive_key_set(ConsumeInactiveKeySetRequest(id)) }
            }

            return CodeRestoreResult(
                restored = opened.size,
                incomplete = opened.size - absorbed.size,
                no_room = committed.dropped_ratchet_keys > 0,
            )
        } finally {
            passphrase.fill(0)
        }
    }

    suspend fun commit_recovered_keys(
        user_id: String,
        passphrase: ByteArray,
        vault_obj: org.json.JSONObject,
        identity_keys: RecoveredIdentityKeys,
        recovered_keks: List<String>,
        recovered_ratchet: List<org.json.JSONObject>,
        base_encrypted_vault: String,
        old_vaults: List<org.json.JSONObject> = emptyList(),
    ): RecoveredKeyCommitResult {
        if (session_key_store.get_user_id() != user_id) return RECOVERED_KEYS_NOT_WRITTEN
        val local_vault = session_key_store.get_encrypted_vault()
        if (local_vault == null || !same_vault_ciphertext(local_vault.first, base_encrypted_vault)) {
            return RECOVERED_KEYS_NOT_WRITTEN
        }
        var merged_keks: MergedLegacyKeks? = null
        var merged_ratchet: MergedRatchetKeys? = null
        val outcome = vault_updates.with_passphrase(passphrase).update { draft ->
            if (!same_vault_ciphertext(draft.snapshot.encrypted_vault, base_encrypted_vault)) {
                return@update org.astermail.android.crypto.storage_rotation.VaultEdit.ABORT
            }
            val vault = draft.vault
            val before = vault.toString()
            val keks = merge_legacy_keks_reporting(
                vault.optJSONArray("legacy_keks"),
                recovered_keks,
                java.time.Instant.now().toString(),
            )
            vault.put("previous_keys", org.json.JSONArray(identity_keys.previous_keys))
            vault.put("legacy_identity_keys", org.json.JSONArray(identity_keys.legacy_identity_keys))
            vault.put("legacy_keks", keks.keks)
            val ratchet = merge_previous_ratchet_keys_reporting(
                vault.optJSONArray("ratchet_previous_keys"),
                recovered_ratchet,
            )
            vault.put("ratchet_previous_keys", ratchet.keys)
            org.astermail.android.crypto.storage_rotation.merge_set_aside_storage_keks(vault, old_vaults)
            org.astermail.android.crypto.storage_rotation.merge_unswept_server_known_keks(vault, old_vaults)
            merged_keks = keks
            merged_ratchet = ratchet
            if (ratchet.dropped > 0 && vault.toString() == before) {
                org.astermail.android.crypto.storage_rotation.VaultEdit.UNCHANGED
            } else {
                org.astermail.android.crypto.storage_rotation.VaultEdit.CHANGED
            }
        }
        return when (outcome) {
            is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written -> {
                val keks = merged_keks ?: return RECOVERED_KEYS_NOT_WRITTEN
                val ratchet = merged_ratchet ?: return RECOVERED_KEYS_NOT_WRITTEN
                write_for_account(user_id) {
                    absorb_previous_keys_and_keks(outcome.vault)
                    absorb_recovered_ratchet_keys(ratchet.keys)
                }
                val stored = vault_updates.with_passphrase(passphrase).latest()?.vault
                if (!holds_recovered_keys(stored, outcome.vault)) return RECOVERED_KEYS_NOT_WRITTEN
                RecoveredKeyCommitResult(
                    written = true,
                    dropped_keks = keks.dropped,
                    dropped_ratchet_keys = ratchet.dropped,
                )
            }
            is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Unchanged ->
                RecoveredKeyCommitResult(
                    written = true,
                    dropped_keks = merged_keks?.dropped ?: 0,
                    dropped_ratchet_keys = merged_ratchet?.dropped ?: 0,
                )
            is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Failed ->
                if (outcome.reason == "encrypt_failed" || outcome.reason == "roundtrip_failed") {
                    RECOVERED_KEYS_ROUNDTRIP_FAILED
                } else {
                    RECOVERED_KEYS_NOT_WRITTEN
                }
            else -> RECOVERED_KEYS_NOT_WRITTEN
        }
    }

    private suspend fun write_for_account(owner_id: String?, epoch: Long? = null, write: () -> Unit): Boolean =
        SessionRefreshGate.mutex.withLock {
            if (session_key_store.get_user_id() != owner_id) return@withLock false
            if (epoch != null && session_key_store.account_session_epoch() != epoch) return@withLock false
            write()
            true
        }

    private suspend fun <T> bound_to_account(
        owner_id: String?,
        same_session: Boolean = true,
        block: suspend () -> T,
    ): T {
        if (currentCoroutineContext()[PublishOwner] != null) return block()
        val epoch = session_key_store.account_session_epoch()
        if (session_key_store.get_user_id() != owner_id) throw PublishOwnerChangedException()
        val current_owner = {
            when {
                same_session && session_key_store.account_session_epoch() != epoch -> null
                session_key_store.get_user_id() != owner_id -> null
                owner_id.isNullOrBlank() -> owner_id.orEmpty()
                else -> publish_owner_source.current()
            }
        }
        return withContext(PublishOwner(owner_id.orEmpty(), current_owner)) { block() }
    }

    private fun absorb_recovered_ratchet_keys(vault_ratchet_keys: org.json.JSONArray) {
        org.astermail.android.mail.ratchet.merge_retained_ratchet_keys(
            session_key_store.get_ratchet_previous_keys_json(),
            vault_ratchet_keys.toString(),
            limit = Int.MAX_VALUE,
        )?.let { session_key_store.put_ratchet_previous_keys(it) }
    }

    private fun absorb_previous_keys_and_keks(vault_obj: org.json.JSONObject) {
        org.astermail.android.crypto.storage_rotation.absorb_retired_marker(session_key_store, vault_obj)
        if (vault_obj.has("previous_keys") || vault_obj.has("legacy_identity_keys")) {
            session_key_store.put_previous_keys(vault_older_identity_keys(vault_obj))
        }
        vault_obj.optJSONArray("legacy_identity_keys")?.let { array ->
            val keys = (0 until array.length()).mapNotNull { i ->
                array.optString(i, "").takeIf { it.isNotBlank() }
            }
            if (keys.isNotEmpty()) session_key_store.put_legacy_identity_keys(keys)
        }
        vault_obj.optJSONArray("legacy_keks")?.let { array ->
            val keks = (0 until array.length()).mapNotNull { i ->
                array.optJSONObject(i)?.optString("k", "")?.takeIf { it.isNotBlank() }
            }
            if (keks.isNotEmpty()) session_key_store.put_legacy_keks(keks)
        }
    }

    private fun ensure_master_key_vault(
        vault_obj: org.json.JSONObject,
        current_password_bytes: ByteArray,
    ): ByteArray =
        ensure_master_key_vault(
            vault_obj = vault_obj,
            derive_storage_key = { CryptoNative.derive_storage_key(current_password_bytes) },
            encode = ::base64_encode,
            decode = ::base64_decode,
            generate = { org.astermail.android.crypto.StorageWriteKey.random_data_kek() },
            extra_password_keys = {
                val salts = listOfNotNull(session_key_store.get_password_salt()) +
                    session_key_store.get_retired_password_salts()
                try {
                    org.astermail.android.crypto.storage_rotation.storage_password_keys(current_password_bytes, salts)
                } finally {
                    salts.forEach { it.fill(0) }
                }
            },
        )

    private fun schedule_storage_rekey() {
        runCatching { org.astermail.android.crypto.storage_rotation.StorageRekeyWorker.enqueue(context) }
    }

    private fun absorb_prekey_seal(vault_obj: org.json.JSONObject) {
        val encoded = vault_obj.optString("prekey_seal_key", "")
        val raw = if (encoded.isBlank()) null else runCatching { base64_decode(encoded) }.getOrNull()
        try {
            session_key_store.put_prekey_seal(raw, vault_obj.optBoolean("prekey_seal_migrated", false))
        } finally {
            raw?.fill(0)
        }
    }

    private fun absorb_data_kek(vault_obj: org.json.JSONObject) {
        val generation = org.astermail.android.crypto.storage_rotation.vault_generation(vault_obj)
        if (org.astermail.android.crypto.storage_rotation.is_rolled_back_vault(
                vault_obj,
                session_key_store.vault_generation_floor(),
            )
        ) {
            return
        }
        session_key_store.raise_vault_generation_floor(generation)
        absorb_prekey_seal(vault_obj)
        session_key_store.put_storage_kdf_version(read_storage_kdf_version(vault_obj))
        org.astermail.android.crypto.storage_rotation.absorb_vault_markers(session_key_store, vault_obj)
        migrate_scheduled_untagged_snapshot(vault_obj)
        val data_kek = vault_obj.optString("data_kek", "")
        if (data_kek.isBlank()) return
        runCatching {
            val decoded = base64_decode(data_kek)
            if (decoded.size == 32) session_key_store.put_data_kek(decoded)
        }
        val current = session_key_store.get_legacy_keks().orEmpty()
        if (!current.contains(data_kek)) {
            session_key_store.put_legacy_keks(listOf(data_kek) + current)
        }
    }

    private suspend fun absorb_stretched_storage_keys(vault_obj: org.json.JSONObject, passphrase: ByteArray) =
        merge_legacy_storage_keys(stretched_storage_keys(vault_obj, passphrase))

    private suspend fun stretched_storage_keys(vault_obj: org.json.JSONObject, passphrase: ByteArray): List<String> {
        if (!is_stretched_or_unrecognized(read_storage_kdf_version(vault_obj))) return emptyList()
        val passphrase_copy = passphrase.copyOf()
        return try {
            withContext(Dispatchers.Default) {
                stretched_storage_keks_to_absorb(vault_obj, passphrase_copy, ::base64_encode)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        } finally {
            passphrase_copy.fill(0)
        }
    }

    private fun merge_legacy_storage_keys(extra: List<String>) {
        if (extra.isEmpty()) return
        val current = session_key_store.get_legacy_keks().orEmpty()
        val merged = append_storage_keks(current, extra)
        if (merged != current) session_key_store.put_legacy_keks(merged)
    }

    suspend fun add_address_to_identity_key(owner_id: String?, new_address: String, display_name: String): Boolean =
        withContext(Dispatchers.Default) {
            try {
                bound_to_account(owner_id) {
                    add_address_to_identity_key_blocking(owner_id, new_address, display_name)
                }
            } catch (_: PublishOwnerChangedException) {
                false
            }
        }

    private suspend fun add_address_to_identity_key_blocking(
        owner_id: String?,
        new_address: String,
        display_name: String,
    ): Boolean {
        val identity_key = session_key_store.get_identity_key() ?: return true
        if (!identity_key.trimStart().startsWith("-----BEGIN PGP PRIVATE KEY")) return true

        val passphrase_bytes = session_key_store.get_passphrase() ?: return false
        try {
            require_publish_owner()
            val passphrase = passphrase_chars(passphrase_bytes)
            try {
                val updated = org.astermail.android.crypto.add_address_to_pgp_key(
                    identity_key,
                    passphrase,
                    display_name,
                    new_address,
                ) ?: run {
                    if (!org.astermail.android.crypto.pgp_key_covers_address(
                            identity_key,
                            new_address,
                        )
                    ) {
                        return false
                    }

                    republish_pgp_key_with_password(identity_key, passphrase)

                    return true
                }

                val stored = withContext(NonCancellable) {
                    val vault = store_identity_key_in_vault(updated, passphrase_bytes)
                        ?: return@withContext false
                    write_for_account(owner_id) {
                        session_key_store.put_identity_key(updated)
                        absorb_previous_keys_and_keks(vault)
                    }
                }

                if (!stored) return false

                republish_pgp_key_with_password(updated, passphrase)
                return true
            } finally {
                passphrase.fill(' ')
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return false
        } finally {
            passphrase_bytes.fill(0)
        }
    }

    private suspend fun store_identity_key_in_vault(
        identity_key: String,
        passphrase: ByteArray,
    ): org.json.JSONObject? {
        val outcome = vault_updates.update_identity(vault_updates.with_passphrase(passphrase)) { draft ->
            replace_vault_identity_key(draft.vault, identity_key)
            org.astermail.android.crypto.storage_rotation.VaultEdit.CHANGED
        }
        return (outcome as? org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written)?.vault
    }

    @Volatile
    private var vault_pgp_lock_cache: Pair<List<String?>, Boolean>? = null

    fun vault_pgp_keys_locked(): Boolean {
        val identity_key = session_key_store.get_identity_key()
        val sealed = session_key_store.get_encrypted_vault()
        if (!is_pgp_private_key(identity_key) && sealed == null) return false
        val cache_key = listOf(identity_key, sealed?.first, sealed?.second)
        vault_pgp_lock_cache?.let { if (it.first == cache_key) return it.second }
        val passphrase = session_key_store.get_passphrase() ?: return false
        val chars = passphrase_chars(passphrase)
        return try {
            val vault = sealed?.let {
                runCatching {
                    org.astermail.android.crypto.storage_rotation.SessionVaultCodec(session_key_store) { passphrase.copyOf() }
                        .decrypt_at(it.first, it.second, session_key_store.get_vault_kdf_iterations())
                }.getOrNull()
            }
            val locked = pgp_keys_locked(identity_key, vault) { pgp_key_unlocks(it, chars) }
            vault_pgp_lock_cache = cache_key to locked
            locked
        } finally {
            chars.fill(' ')
            passphrase.fill(0)
        }
    }

    suspend fun repair_vault_pgp_keys(old_password: String): Int = withContext(Dispatchers.Default) {
        if (old_password.isEmpty()) return@withContext 0
        val owner_id = session_key_store.get_user_id()
        val passphrase = session_key_store.get_passphrase() ?: return@withContext 0
        val old_bytes = old_password.toByteArray(Charsets.UTF_8)
        val old_chars = passphrase_chars(old_bytes)
        val current_chars = passphrase_chars(passphrase)
        try {
            if (old_bytes.contentEquals(passphrase)) return@withContext 0
            var changed = 0
            val outcome = bound_to_account(owner_id) {
                vault_updates.update_identity(vault_updates.with_passphrase(passphrase)) { draft ->
                    changed = reprotect_vault_pgp_keys(draft.vault, old_chars, current_chars)
                    if (changed > 0) {
                        org.astermail.android.crypto.storage_rotation.VaultEdit.CHANGED
                    } else {
                        org.astermail.android.crypto.storage_rotation.VaultEdit.UNCHANGED
                    }
                }
            }
            val saved = when (outcome) {
                is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written -> outcome.vault
                is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Unchanged -> outcome.vault
                else -> if (changed > 0) throw IllegalStateException("vault_save_failed") else return@withContext 0
            }
            withContext(NonCancellable) {
                write_for_account(owner_id) {
                    vault_identity_key(saved).takeIf { is_pgp_private_key(it) }?.let {
                        session_key_store.put_identity_key(it)
                    }
                    absorb_previous_keys_and_keks(saved)
                }
                org.astermail.android.crypto.PgpDecryptor.clear_caches()
            }
            if (outcome is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written) changed else 0
        } finally {
            old_chars.fill(' ')
            current_chars.fill(' ')
            old_bytes.fill(0)
            passphrase.fill(0)
        }
    }

    fun identity_keys_present(): Boolean =
        session_key_store.get_identity_key() != null && session_key_store.has_ratchet_keys()

    fun begin_key_recovery(): Long = session_key_store.begin_key_recovery()

    fun finish_key_recovery(epoch: Long) = session_key_store.finish_key_recovery(epoch)

    fun try_recover_identity_key(): Boolean {
        if (identity_keys_present()) return true
        val session_epoch = session_key_store.account_session_epoch()
        val identity_already_present = session_key_store.get_identity_key() != null
        val cached_vault = session_key_store.get_encrypted_vault() ?: return identity_already_present
        val (encrypted_vault_b64, vault_nonce_b64) = cached_vault
        val passphrase = session_key_store.get_passphrase() ?: return identity_already_present
        return try {
            val vault_plain = CryptoNative.unwrap_vault(
                base64_decode(encrypted_vault_b64),
                base64_decode(vault_nonce_b64),
                passphrase,
                session_key_store.get_vault_kdf_iterations(),
            ).plaintext
            val vault_json = String(vault_plain, Charsets.UTF_8)
            vault_plain.fill(0)
            val vault_obj = org.json.JSONObject(vault_json)
            val identity_key = vault_obj.optString("identity_key", "")
                .ifBlank { vault_obj.optString("identity_private_key", "") }
            val written = session_key_store.write_recovered_keys(session_epoch, cached_vault) {
                if (identity_key.isNotBlank() && session_key_store.get_identity_key() == null) {
                    session_key_store.put_identity_key(identity_key)
                    absorb_previous_keys_and_keks(vault_obj)
                }
                absorb_data_kek(vault_obj)
                extract_ratchet_keys(vault_obj)
            }
            if (!written) return session_key_store.get_identity_key() != null
            schedule_storage_rekey()
            identity_already_present || identity_key.isNotBlank()
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) android.util.Log.w("AuthRepository", "identity recovery failed: ${t.javaClass.simpleName}")
            false
        } finally {
            passphrase.fill(0)
        }
    }

    suspend fun try_refresh_vault_keys(): Boolean = withContext(Dispatchers.Default) {
        if (secrets_locked()) return@withContext false
        val epoch = session_key_store.account_session_epoch()
        val owner_id = session_key_store.get_user_id()
        try {
            val vault = auth_api.get_vault()
            val store_server_vault = {
                session_key_store.put_encrypted_vault(
                    vault.encrypted_vault,
                    vault.vault_nonce,
                    reported_vault_kdf(vault.vault_kdf_iterations),
                )
            }
            if (!write_for_account(owner_id, epoch) {}) return@withContext false
            val passphrase = session_key_store.get_passphrase() ?: return@withContext false
            try {
                val vault_plain = try {
                    CryptoNative.unwrap_vault(
                        base64_decode(vault.encrypted_vault),
                        base64_decode(vault.vault_nonce),
                        passphrase,
                        vault.vault_kdf_iterations,
                        recovered_write_count = vault.vault_recovered_write_count,
                    ).plaintext
                } catch (refused: org.astermail.android.crypto.VaultOpenRefusedException) {
                    throw refused
                } catch (refused: org.astermail.android.crypto.UnboundVaultBelowBindingFloorException) {
                    throw refused
                } catch (failed: Exception) {
                    if (is_definite_vault_open_failure(failed)) write_for_account(owner_id, epoch) {
                        val held = session_key_store.get_passphrase() ?: return@write_for_account
                        if (held.contentEquals(passphrase)) report_vault_open_failed(owner_id.orEmpty())
                        held.fill(0)
                    }
                    throw failed
                }
                val vault_json = String(vault_plain, Charsets.UTF_8)
                vault_plain.fill(0)
                val vault_obj = org.json.JSONObject(vault_json)
                val stretched = stretched_storage_keys(vault_obj, passphrase)
                var changed = false
                write_for_account(owner_id, epoch) {
                    val held = session_key_store.get_passphrase() ?: return@write_for_account
                    val same_passphrase = held.contentEquals(passphrase)
                    held.fill(0)
                    if (!same_passphrase) return@write_for_account
                    val floor = session_key_store.vault_generation_floor()
                    if (org.astermail.android.crypto.storage_rotation.is_rolled_back_vault(vault_obj, floor)) {
                        report_older_vault_copy_without_keys(owner_id.orEmpty())
                        return@write_for_account
                    }
                    clear_vault_notices(owner_id.orEmpty())
                    store_server_vault()
                    val before = vault_key_snapshot(session_key_store)
                    val new_identity_key = vault_obj.optString("identity_key", "")
                        .ifBlank { vault_obj.optString("identity_private_key", "") }
                    if (new_identity_key.isNotBlank()) {
                        session_key_store.put_identity_key(new_identity_key)
                    }
                    absorb_previous_keys_and_keks(vault_obj)
                    absorb_data_kek(vault_obj)
                    extract_ratchet_keys(vault_obj)
                    merge_legacy_storage_keys(stretched)
                    changed = vault_keys_changed(before, vault_key_snapshot(session_key_store))
                    if (changed) refresh_session_snapshot()
                }
                changed
            } finally {
                passphrase.fill(0)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    private fun owner_is_current(owner: String?): Boolean {
        val current = session_key_store.get_user_id()
        return if (owner == null) current == null else same_account(owner, current)
    }

    private fun check_same_account(owner: String?) {
        if (!owner_is_current(owner)) {
            throw ApiError.UnknownError(context.getString(R.string.session_expired_sign_in))
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun delete_account(
        password: String,
        totp_code: String? = null,
        key_assertion: suspend () -> StepUpKeyAssertion,
    ): Result<Unit> = runCatching {
        require(password.isNotBlank()) { "password required" }
        val owner = session_key_store.get_user_id()
        val owner_email = session_key_store.get_user_email()
        val password_hash = derive_password_hash_b64(password)
            ?: throw ApiError.UnknownError(context.getString(R.string.session_expired_sign_in))
        run_with_reauth(password_hash, totp_code, key_assertion) { proof ->
            val screen = currentCoroutineContext()
            screen.ensureActive()
            withContext(NonCancellable) {
                check_same_account(owner)
                try {
                    auth_api.delete_account(
                        DeleteAccountRequest(
                            password_hash = proof.password_hash,
                            totp_code = proof.totp_code,
                            hardware_key_assertion = proof.hardware_key_assertion,
                        ),
                    )
                } catch (t: ApiError) {
                    val rejected = t is ApiError.InvalidCredentials || is_rejected_second_factor_code(t)
                    throw if (proof.hardware_key_assertion != null && rejected) PasskeyFailedException(t) else t
                }
                withContext(Dispatchers.IO) {
                    val current_id = owner ?: session_key_store.get_user_id()
                    val current_email = owner_email
                    on_pin_thread {
                        runCatching {
                            login_pins.unpin(LoginProof.account_pin_keys(current_id, current_email))
                            login_pins.unpin_v3_for_account(current_id, LoginProof.account_pin_keys(null, current_email))
                        }
                        runCatching { login_salt_records.remove(login_record_keys(null, current_email)) }
                    }
                    val cleared = SessionRefreshGate.mutex.withLock {
                        if (!owner_is_current(owner)) return@withLock false
                        prepare_account_change()
                        token_store.clear()
                        api_client.clear_csrf()
                        api_client.invalidate_bearer_cache()
                        session_key_store.clear()
                        account_proof_prompts.clear()
                        true
                    }
                    if (!cleared) {
                        owner?.let { remove_stored_account(it) }
                        return@withContext
                    }
                    org.astermail.android.folders.folder_lock_store.lock_all()
                    mail_repository.clear_account_data()
                    runCatching { current_id?.let { mail_repository.forget_own_authored(it) } }
                    runCatching { current_id?.let { mail_repository.forget_seal_marks(it) } }
                    runCatching { current_id?.let { identity_pins.get().clear_account(it) } }
                    runCatching { org.astermail.android.util.purge_sensitive_export_files(context, 0L) }
                    runCatching { org.astermail.android.ui.mail.evict_email_image_cache() }
                    runCatching { org.astermail.android.ui.mail.clear_inbox_memory_caches() }
                    runCatching { org.astermail.android.ui.mail.remote_image_cache.clear_account(context, current_id) }
                    runCatching { wipe_decrypted_caches(context.cacheDir) }
                    runCatching { org.astermail.android.mail.extraction.clear_receipt_review(context) }
                    runCatching { theme_store.clear() }
                    runCatching { org.astermail.android.ui.theme.custom_theme_image.delete(context) }
                    runCatching { offer_preferences_store.reset() }
                    runCatching { org.astermail.android.ui.compose.compose_seed_store.clear(context) }
                    runCatching { org.astermail.android.ui.common.display_address_store.forget(context, current_email) }
                    runCatching { org.astermail.android.notifications.MutedFolderSync.reset(context) }
                    runCatching { org.astermail.android.notifications.QuietHoursSync.reset(context) }
                    runCatching { org.astermail.android.imports.ExternalAccountHealthStore.reset(context) }
                    runCatching { org.astermail.android.subscriptions.forget_deleted_subscriptions(context, current_email) }
                    cancel_all_notifications()
                    runCatching {
                        val loader = coil.Coil.imageLoader(context)
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }
                    runCatching {
                        org.astermail.android.mail.AsterProfileResolverHolder.shared?.clear()
                        org.astermail.android.mail.OwnAddressAvatars.clear()
                        org.astermail.android.security.SenderTrustStore.clear()
                        org.astermail.android.mail.ratchet.RecoveryLaneKeyStore.clear()
                        org.astermail.android.mail.ratchet.RecoveryLaneDrops.clear_account(current_id)
                        runCatching { current_id?.let { session_key_store.put_lane_replay_queue(it, null) } }
                        org.astermail.android.mail.ratchet.SenderKeyInvalidation.invalidate_all()
                        org.astermail.android.contacts.ContactPhotoDirectory.clear()
                        org.astermail.android.notifications.NotificationAvatars.clear()
                    }
                    database().decrypted_mail_dao().clear_all()
                    database().folder_row_dao().clear_all()
                    database().message_body_dao().clear_all()
                    database().message_body_index_dao().clear_all()
                    database().thread_snapshot_dao().clear_all()
                    current_email?.let { trusted_device_store.clear(it) }
                    if (current_id != null) {
                        clear_account_caches(current_id)
                        reset_folder_visibility()
                        runCatching { forget_deleted_account_device_recovery(context, current_id) }
                        runCatching { org.astermail.android.mail.clear_folder_cache_stats(context, current_id) }
                        runCatching { mail_repository.clear_pending_actions(current_id) }
                        runCatching { database().contact_cache_dao().clear_for_account(current_id) }
                        runCatching { database().contact_group_cache_dao().clear_for_account(current_id) }
                        val outbox_ids = runCatching {
                            database().pending_send_dao().get_owned_by(current_id).map { it.id }
                        }.getOrDefault(emptyList())
                        runCatching { database().pending_send_dao().clear_for_account(current_id) }
                        runCatching { wipe_outbox_attachments(context.filesDir, outbox_ids) }
                        runCatching { forget_guard_device(current_id) }
                        account_store.remove(current_id)
                        runCatching { clear_vault_notices(current_id) }
                        runCatching { session_snapshot_store.remove(current_id) }
                        runCatching { UnifiedPushState.remove_account(context, current_id) }
                        runCatching { org.astermail.android.crypto.VaultOpenFloor.forget(current_id) }
                    }
                    runCatching {
                        wipe_orphaned_outbox_attachments(context.filesDir, database().pending_send_dao().get_all().map { it.id })
                    }
                    val switched = restore_first_candidate(current_id)
                    if (!switched) {
                        _active_account_id.value = null
                        _is_signed_in.value = false
                        runCatching { app_lock_store.get().forget_after_last_sign_out() }
                    }
                    if (!screen.isActive) {
                        if (switched) {
                            _active_account_id.value?.let { _forced_account_switch.tryEmit(it) }
                        } else {
                            _session_expired.value = true
                        }
                    }
                }
            }
        }
    }

    fun cached_password_hash_b64(): String? {
        val cached = session_key_store.get() ?: return null
        val encoded = base64_encode(cached)
        cached.fill(0)
        return encoded
    }

    suspend fun stored_password_hash_b64(): String? {
        cached_password_hash_b64()?.let { return it }
        val stored = session_key_store.get_passphrase() ?: return null
        val password = String(stored, Charsets.UTF_8)
        stored.fill(0)
        return runCatching { derive_password_hash_b64(password) }.getOrNull()
    }

    suspend fun derive_password_hash_b64(password: String): String? = withContext(Dispatchers.Default) {
        derive_password_hash_for(password, session_step_up_account())
    }

    suspend fun derive_account_password_hash_b64(
        password: String,
        snapshot: org.astermail.android.storage.SessionSnapshot,
        account_api: AuthApi,
    ): String? = withContext(Dispatchers.Default) {
        derive_password_hash_for(
            password,
            StepUpAccount(
                user_id = snapshot.user_id,
                email = snapshot.user_email,
                auth_api = account_api,
                password_salt = { snapshot.password_salt?.copyOf() },
                vault_bytes = { snapshot.encrypted_vault?.let { runCatching { base64_decode(it) }.getOrNull() } },
            ),
        )
    }

    private suspend fun derive_password_hash_for(password: String, account: StepUpAccount): String? {
        val step_up = step_up_salt(account) ?: return null
        val salt = step_up.salt
        require_usable_auth_salt(salt, account.vault_bytes())
        val password_bytes = password.toByteArray(Charsets.UTF_8)
        val hash = try {
            derive_step_up_proof(password_bytes, step_up, account)
        } finally {
            password_bytes.fill(0)
            salt.fill(0)
        }
        val encoded = base64_encode(hash)
        hash.fill(0)
        return encoded
    }

    private fun extract_ratchet_keys(vault_obj: org.json.JSONObject) {
        org.astermail.android.mail.ratchet.apply_vault_ratchet_keys(
            org.astermail.android.mail.ratchet.parse_vault_ratchet_keys(vault_obj),
            session_key_store,
        )
    }

    private fun generate_signup_pgp_keys(
        username: String,
        canonical_email: String,
        password: String,
    ): PgpKeyPairResult? {
        repeat(SIGNUP_PGP_KEYGEN_ATTEMPTS) {
            val passphrase_chars = password.toCharArray()
            try {
                return PgpKeyGenerator.generate(username, canonical_email, passphrase_chars)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            } finally {
                passphrase_chars.fill(' ')
            }
        }
        return null
    }

    private fun build_vault_json(
        identity_private_b64: String,
        prekey_private_b64: String,
        recovery_codes: List<String>? = null,
        pgp_private_key: String? = null,
        data_kek_b64: String? = null,
    ): String = build_signup_vault(
        identity_private_b64,
        prekey_private_b64,
        recovery_codes,
        pgp_private_key,
        data_kek_b64,
        System.currentTimeMillis() / 1000L,
    ).toString()

    private fun retry_waiting_pgp_publish(user_id: String, moment: KeyPublishMoment) {
        if (moment == KeyPublishMoment.BACKGROUND) return
        if (moment == KeyPublishMoment.SIGNED_IN) pgp_proof_refused_user_ids.remove(user_id)
        if (user_id in pgp_proof_refused_user_ids) return
        if (pgp_publish_waiting_user_ids.remove(user_id)) pgp_publish_attempted_user_ids.remove(user_id)
    }

    private suspend fun ensure_pgp_key_published(moment: KeyPublishMoment) {
        val user_id = session_key_store.get_user_id() ?: return
        if (secrets_locked()) return
        compact_key_uploads.schedule()
        retry_waiting_pgp_publish(user_id, moment)
        val epoch = session_key_store.account_session_epoch()
        if (!pgp_publish_attempted_user_ids.add(user_id)) return

        try {
            bound_to_account(user_id) { ensure_pgp_key_published_for(user_id, moment) }
        } catch (cancelled: CancellationException) {
            pgp_publish_attempted_user_ids.remove(user_id)
            throw cancelled
        } catch (_: PublishOwnerChangedException) {
            pgp_publish_attempted_user_ids.remove(user_id)
        } finally {
            if (account_session_changed(user_id, epoch)) pgp_publish_attempted_user_ids.remove(user_id)
        }
    }

    private fun account_session_changed(user_id: String, epoch: Long): Boolean =
        session_key_store.get_user_id() != user_id || session_key_store.account_session_epoch() != epoch

    private suspend fun ensure_pgp_key_published_for(user_id: String, moment: KeyPublishMoment) {
        if (!is_pgp_private_key(session_key_store.get_identity_key())) {
            install_identity_key_if_missing(user_id)
        }
        require_publish_owner()

        val identity_key = session_key_store.get_identity_key() ?: return
        if (!is_pgp_private_key(identity_key)) return

        val passphrase_bytes = session_key_store.get_passphrase() ?: return

        try {
            require_publish_owner()
            val lookup = published_pgp_key_lookup()
            require_publish_owner()
            when (lookup) {
                PublishedPgpKeyLookup.Absent -> {
                    val passphrase = passphrase_chars(passphrase_bytes)
                    try {
                        republish_pgp_key_with_password(identity_key, passphrase, PublishedPgpKey.Absent)
                    } finally {
                        passphrase.fill(' ')
                    }
                }
                is PublishedPgpKeyLookup.Found ->
                    if (pgp_key_role_is_internal(lookup.info.role)) {
                        val offer_proof = moment != KeyPublishMoment.BACKGROUND
                        runCatching {
                            heal_published_identity_key(user_id, identity_key, passphrase_bytes, lookup.info, offer_proof)
                        }.onFailure {
                            if (it is CancellationException || it is PublishOwnerChangedException) throw it
                            if (it is PgpPublishNeedsProof) pgp_publish_waiting_user_ids.add(user_id)
                        }
                    }
                PublishedPgpKeyLookup.Failed -> Unit
            }
            require_publish_owner()
        } finally {
            passphrase_bytes.fill(0)
        }

        val profile = withTimeoutOrNull(8_000L) { auth_api.me() } ?: return
        require_publish_owner()
        if (!profile_belongs_to(profile, user_id)) return
        val account_email = profile.email?.trim()?.takeIf { it.isNotBlank() } ?: return
        heal_identity_key_account_addresses(user_id, account_email, profile.display_name.orEmpty())
    }

    private suspend fun install_identity_key_if_missing(user_id: String) {
        if (published_pgp_key_state() != PublishedPgpKey.Absent) return
        val profile = withTimeoutOrNull(8_000L) { auth_api.me() } ?: return
        require_publish_owner()
        if (!profile_belongs_to(profile, user_id)) return
        val account_email = profile.email?.trim()?.takeIf { it.isNotBlank() } ?: return
        val display_name = profile.display_name?.trim()?.takeIf { it.isNotBlank() } ?: account_email
        val passphrase = session_key_store.get_passphrase() ?: return

        try {
            if (session_key_store.get_user_id() != user_id) return
            val edit = MissingIdentityKeyEdit(
                generate_identity_key = { generate_missing_identity_key(passphrase, display_name, account_email) },
                now = { java.time.Instant.now().toString() },
            )
            val outcome = vault_updates.update_identity(vault_updates.with_passphrase(passphrase)) { draft ->
                edit.apply(draft.vault)
            }
            val vault_obj = when (outcome) {
                is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written -> outcome.vault
                is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Unchanged -> outcome.vault
                else -> return
            }
            val identity_key = vault_identity_key(vault_obj)
            if (!is_pgp_private_key(identity_key)) return
            val saved = write_for_account(user_id) {
                session_key_store.put_identity_key(identity_key)
                absorb_previous_keys_and_keks(vault_obj)
                absorb_data_kek(vault_obj)
            }
            if (!saved) return

            val installed_key = edit.installed_key
            val written = outcome is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written
            if (written && installed_key != null) {
                val password = passphrase_chars(passphrase)
                try {
                    runCatching { republish_pgp_key_with_password(installed_key, password) }
                        .onFailure { if (it is CancellationException || it is PublishOwnerChangedException) throw it }
                } finally {
                    password.fill(' ')
                }
            }
        } finally {
            passphrase.fill(0)
        }

        system_folder_heal_attempted_user_ids.remove(user_id)
        trigger_system_folder_bootstrap()
        load_account_keks()
        schedule_ratchet_bootstrap(bypass_debounce = true)
    }

    private fun generate_missing_identity_key(
        passphrase: ByteArray,
        display_name: String,
        account_email: String,
    ): String? {
        val password = passphrase_chars(passphrase)
        return try {
            runCatching { PgpKeyGenerator.generate(display_name, account_email, password) }
                .getOrNull()
                ?.armored_private_key
        } finally {
            password.fill(' ')
        }
    }

    private suspend fun heal_identity_key_account_addresses(
        user_id: String,
        account_email: String,
        display_name: String,
    ) = withContext(Dispatchers.Default) {
        if (org.astermail.android.crypto.identity_addresses_for(account_email).size < 2) return@withContext
        if (session_key_store.get_user_id() != user_id) return@withContext
        val attempt_key = "$user_id|${account_email.lowercase(Locale.ROOT)}"
        if (secrets_locked()) return@withContext
        val epoch = session_key_store.account_session_epoch()
        if (!pgp_address_heal_attempted.add(attempt_key)) return@withContext

        val healed = try {
            bound_to_account(user_id) {
                heal_identity_key_account_addresses_once(user_id, account_email, display_name)
            }
        } catch (cancelled: CancellationException) {
            pgp_address_heal_attempted.remove(attempt_key)
            throw cancelled
        } catch (_: PublishOwnerChangedException) {
            pgp_address_heal_attempted.remove(attempt_key)
            false
        } catch (_: Throwable) {
            false
        } finally {
            if (account_session_changed(user_id, epoch)) pgp_address_heal_attempted.remove(attempt_key)
        }
        if (BuildConfig.DEBUG && !healed) {
            android.util.Log.w("AuthRepository", "pgp address heal skipped")
        }
    }

    private suspend fun heal_identity_key_account_addresses_once(
        owner_id: String,
        account_email: String,
        display_name: String,
    ): Boolean {
        val identity_key = session_key_store.get_identity_key() ?: return false
        if (!identity_key.trimStart().startsWith("-----BEGIN PGP PRIVATE KEY")) return false
        val local_fingerprint = pgp_key_fingerprint(identity_key) ?: return false

        val info = encryption_api.get_pgp_key_info()
        if (!pgp_key_role_is_internal(info.role)) return false
        if (!info.fingerprint.equals(local_fingerprint, ignoreCase = true)) return false
        val published = PublishedPgpKey.Present(info.fingerprint)

        val local_missing =
            org.astermail.android.crypto.account_addresses_missing_from_pgp_key(identity_key, account_email)
        val published_missing = info.public_key_armored.isNotBlank() &&
            org.astermail.android.crypto.account_addresses_missing_from_pgp_key(
                info.public_key_armored,
                account_email,
            ).isNotEmpty()
        if (local_missing.isEmpty() && !published_missing) return true

        val passphrase_bytes = session_key_store.get_passphrase() ?: return false
        try {
            require_publish_owner()
            val passphrase = passphrase_chars(passphrase_bytes)
            try {
                if (local_missing.isEmpty()) {
                    republish_pgp_key_with_password(identity_key, passphrase, published)
                    return true
                }

                val updated = org.astermail.android.crypto.add_account_addresses_to_pgp_key(
                    identity_key,
                    passphrase,
                    display_name,
                    account_email,
                ) ?: return false

                val stored = withContext(NonCancellable) {
                    val vault = store_identity_key_in_vault(updated, passphrase_bytes)
                        ?: return@withContext false
                    write_for_account(owner_id) {
                        session_key_store.put_identity_key(updated)
                        absorb_previous_keys_and_keks(vault)
                    }
                }
                if (!stored) return false

                republish_pgp_key_with_password(updated, passphrase, published)
                return true
            } finally {
                passphrase.fill(' ')
            }
        } finally {
            passphrase_bytes.fill(0)
        }
    }

    suspend fun select_signing_identity_key(): String? {
        val identity_key = session_key_store.get_identity_key() ?: return null
        if (!identity_key.trimStart().startsWith("-----BEGIN PGP PRIVATE KEY")) return null

        val published_fingerprint = try {
            encryption_api.get_pgp_key_info().let { internal_pgp_fingerprint_or_blank(it.fingerprint, it.role) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return identity_key
        }
        if (published_fingerprint.isBlank()) return identity_key

        matching_signing_key(published_fingerprint)?.let { return it }

        if (try_refresh_vault_keys()) {
            matching_signing_key(published_fingerprint)?.let { return it }
        }

        log_pgp_republish_skipped(PgpRepublishDecision.SKIP_PUBLISHED_KEY_DIFFERS)
        return null
    }

    private sealed interface PublishedPgpKeyLookup {
        data class Found(val info: org.astermail.android.api.encryption.PgpKeyInfo) : PublishedPgpKeyLookup
        data object Absent : PublishedPgpKeyLookup
        data object Failed : PublishedPgpKeyLookup
    }

    private suspend fun published_pgp_key_lookup(): PublishedPgpKeyLookup {
        repeat(PUBLISHED_PGP_KEY_LOOKUP_ATTEMPTS) { attempt ->
            try {
                return PublishedPgpKeyLookup.Found(encryption_api.get_pgp_key_info())
            } catch (_: org.astermail.android.api.ApiError.NotFoundError) {
                return PublishedPgpKeyLookup.Absent
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!published_pgp_key_lookup_is_transient(error)) return PublishedPgpKeyLookup.Failed
                if (attempt < PUBLISHED_PGP_KEY_LOOKUP_ATTEMPTS - 1) {
                    delay(PUBLISHED_PGP_KEY_LOOKUP_BACKOFF_MS * (attempt + 1))
                }
            }
        }
        return PublishedPgpKeyLookup.Failed
    }

    private suspend fun heal_published_identity_key(
        user_id: String,
        identity_key: String,
        passphrase_bytes: ByteArray,
        info: org.astermail.android.api.encryption.PgpKeyInfo,
        offer_proof: Boolean,
    ) {
        val identity_fingerprint = pgp_key_fingerprint(identity_key)
        val published_fingerprint = public_key_fingerprint(info.public_key_armored)
        val holder = published_key_holder(
            published_fingerprint = published_fingerprint.orEmpty(),
            published_has_armor = published_fingerprint != null,
            identity_fingerprint = identity_fingerprint,
            previous_fingerprints = session_key_store.get_previous_keys().orEmpty().map { pgp_key_fingerprint(it) },
        )
        val state = classify_identity_key(identity_key, System.currentTimeMillis())
        val server_identity_matches = holder == PublishedKeyHolder.PREVIOUS_KEY &&
            server_identity_matches_vault(identity_fingerprint)
        when (decide_identity_key_heal(holder, state, info.sealable_at_rest, server_identity_matches)) {
            IdentityKeyHeal.NONE -> Unit
            IdentityKeyHeal.REPUBLISH -> publish_identity_key_replacing(identity_key, passphrase_bytes, offer_proof)
            IdentityKeyHeal.RENEW ->
                if (!renew_and_publish_identity_key(user_id, passphrase_bytes, offer_proof)) {
                    publish_new_identity_key(user_id, passphrase_bytes, offer_proof)
                }
            IdentityKeyHeal.NEW_KEY -> publish_new_identity_key(user_id, passphrase_bytes, offer_proof)
        }
    }

    private suspend fun publish_identity_key_replacing(
        armored_private_key: String,
        passphrase_bytes: ByteArray,
        offer_proof: Boolean,
    ): Boolean {
        val fingerprint = pgp_key_fingerprint(armored_private_key) ?: return false
        val password = passphrase_chars(passphrase_bytes)
        return try {
            runCatching {
                republish_pgp_key_with_password(
                    armored_private_key,
                    password,
                    PublishedPgpKey.Present(fingerprint),
                    offer_proof = offer_proof,
                )
            }.onFailure {
                if (it is CancellationException ||
                    it is PgpPublishNeedsProof ||
                    it is PublishOwnerChangedException
                ) {
                    throw it
                }
            }.isSuccess
        } finally {
            password.fill(' ')
        }
    }

    private suspend fun renew_and_publish_identity_key(
        user_id: String,
        passphrase_bytes: ByteArray,
        offer_proof: Boolean,
    ): Boolean {
        var renewed: String? = null
        val outcome = try {
            vault_updates.update_identity(vault_updates.with_passphrase(passphrase_bytes)) { draft ->
                renewed = null
                val current = vault_identity_key(draft.vault)
                val now = System.currentTimeMillis()
                when (classify_identity_key(current, now)) {
                    IdentityKeyState.PUBLISHABLE -> {
                        renewed = current
                        VaultEdit.UNCHANGED
                    }
                    IdentityKeyState.EXPIRED -> {
                        val password = passphrase_chars(passphrase_bytes)
                        val result = try {
                            renew_identity_key_in_place(current, password, now)
                        } finally {
                            password.fill(' ')
                        }
                        if (result == null) {
                            VaultEdit.ABORT
                        } else {
                            prepend_renewed_identity_key(draft.vault, result)
                            renewed = result
                            VaultEdit.CHANGED
                        }
                    }
                    else -> VaultEdit.ABORT
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: PublishOwnerChangedException) {
            throw changed
        } catch (_: Throwable) {
            return false
        }
        val vault_obj = when (outcome) {
            is VaultUpdateOutcome.Written -> outcome.vault
            is VaultUpdateOutcome.Unchanged -> outcome.vault
            else -> return false
        }
        val current = vault_identity_key(vault_obj)
        val published_key = renewed?.takeIf { it == current } ?: return false
        val saved = write_for_account(user_id) {
            session_key_store.put_identity_key(published_key)
            absorb_previous_keys_and_keks(vault_obj)
        }
        if (!saved) return false
        return publish_identity_key_replacing(published_key, passphrase_bytes, offer_proof)
    }

    private val waiting_key_prefs
        get() = context.getSharedPreferences("pgp_publish_prefs", android.content.Context.MODE_PRIVATE)

    private fun waiting_identity_key(user_id: String, vault: org.json.JSONObject): String? {
        val fingerprint = waiting_key_prefs.getString(user_id, null) ?: return null
        return vault_older_identity_keys(vault).firstOrNull {
            pgp_key_fingerprint(it) == fingerprint &&
                classify_identity_key(it, System.currentTimeMillis()) == IdentityKeyState.PUBLISHABLE
        }
    }

    private suspend fun publish_new_identity_key(user_id: String, passphrase_bytes: ByteArray, offer_proof: Boolean) {
        val profile = withTimeoutOrNull(8_000L) { auth_api.me() } ?: return
        require_publish_owner()
        if (!profile_belongs_to(profile, user_id)) return
        val account_email = profile.email?.trim()?.takeIf { it.isNotBlank() } ?: return
        val display_name = profile.display_name?.trim()?.takeIf { it.isNotBlank() } ?: account_email
        var generated: String? = null
        var new_key: String? = null
        val outcome = try {
            vault_updates.update_identity(vault_updates.with_passphrase(passphrase_bytes)) { draft ->
                new_key = waiting_identity_key(user_id, draft.vault)
                if (new_key != null) {
                    VaultEdit.UNCHANGED
                } else {
                    val created = generated
                        ?: generate_missing_identity_key(passphrase_bytes, display_name, account_email)
                    generated = created
                    new_key = created
                    if (created == null) {
                        VaultEdit.ABORT
                    } else {
                        prepend_new_identity_key(draft.vault, created)
                        VaultEdit.CHANGED
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (changed: PublishOwnerChangedException) {
            throw changed
        } catch (_: Throwable) {
            return
        }
        val vault_obj = when (outcome) {
            is VaultUpdateOutcome.Written -> outcome.vault
            is VaultUpdateOutcome.Unchanged -> outcome.vault
            else -> return
        }
        val published_key = new_key ?: return
        if (!write_for_account(user_id) { absorb_previous_keys_and_keks(vault_obj) }) return
        val published = try {
            publish_identity_key_replacing(published_key, passphrase_bytes, offer_proof)
        } catch (refused: PgpPublishNeedsProof) {
            waiting_key_prefs.edit().putString(user_id, pgp_key_fingerprint(published_key)).apply()
            throw refused
        } catch (changed: PublishOwnerChangedException) {
            waiting_key_prefs.edit().putString(user_id, pgp_key_fingerprint(published_key)).apply()
            throw changed
        }
        if (published && waiting_key_prefs.contains(user_id)) waiting_key_prefs.edit().remove(user_id).apply()
    }

    private suspend fun server_identity_matches_vault(identity_fingerprint: String?): Boolean {
        if (identity_fingerprint == null) return false
        val encoded = try {
            encryption_api.get_identity_key_status()?.current_public_key
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }?.takeIf { it.isNotBlank() } ?: return false
        val armored = try {
            java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .decode(java.nio.ByteBuffer.wrap(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)))
                .toString()
        } catch (_: Throwable) {
            return false
        }
        return public_key_fingerprint(armored)?.equals(identity_fingerprint, ignoreCase = true) == true
    }

    private fun public_key_fingerprint(armored_public_key: String?): String? = try {
        if (armored_public_key.isNullOrBlank()) {
            null
        } else {
            val public_ring = org.bouncycastle.openpgp.PGPPublicKeyRing(
                org.bouncycastle.openpgp.PGPUtil.getDecoderStream(armored_public_key.byteInputStream()),
                org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator(),
            )
            String.format(Locale.US, "%040X", BigInteger(1, public_ring.publicKey.fingerprint))
        }
    } catch (_: Throwable) {
        null
    }

    private suspend fun published_pgp_key_state(): PublishedPgpKey {
        repeat(PUBLISHED_PGP_KEY_LOOKUP_ATTEMPTS) { attempt ->
            try {
                val info = encryption_api.get_pgp_key_info()
                return published_pgp_key_from_info(info.fingerprint, info.role)
            } catch (_: org.astermail.android.api.ApiError.NotFoundError) {
                return PublishedPgpKey.Absent
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!published_pgp_key_lookup_is_transient(error)) return PublishedPgpKey.Unknown
                if (attempt < PUBLISHED_PGP_KEY_LOOKUP_ATTEMPTS - 1) {
                    delay(PUBLISHED_PGP_KEY_LOOKUP_BACKOFF_MS * (attempt + 1))
                }
            }
        }
        return PublishedPgpKey.Unknown
    }

    private fun log_pgp_republish_skipped(decision: PgpRepublishDecision) {
        if (BuildConfig.DEBUG) {
            android.util.Log.w("AuthRepository", "pgp republish skipped: ${decision.name.lowercase()}")
        }
    }

    private fun matching_signing_key(published_fingerprint: String): String? {
        val candidates = buildList {
            session_key_store.get_identity_key()?.let { add(it) }
            session_key_store.get_previous_keys()?.let { addAll(it) }
        }.filter { it.trimStart().startsWith("-----BEGIN PGP PRIVATE KEY") }

        return candidates.firstOrNull { candidate ->
            pgp_key_fingerprint(candidate)?.equals(published_fingerprint, ignoreCase = true) == true
        }
    }

    private fun pgp_key_fingerprint(armored_private_key: String): String? = try {
        val secret_ring = org.bouncycastle.openpgp.PGPSecretKeyRing(
            org.bouncycastle.openpgp.PGPUtil.getDecoderStream(armored_private_key.byteInputStream()),
            org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator(),
        )
        String.format(Locale.US, "%040X", BigInteger(1, secret_ring.publicKey.fingerprint))
    } catch (_: Throwable) {
        null
    }

    fun exportable_private_key(
        fingerprint: String,
        password: String,
        encrypted_blob_b64: String?,
        nonce_b64: String?,
    ): String? {
        val password_chars = password.toCharArray()
        try {
            val candidates = buildList {
                session_key_store.get_identity_key()?.let { add(it) }
                session_key_store.get_previous_keys()?.let { addAll(it) }
            }
            return PrivateKeyExport.select(
                candidates = candidates,
                fingerprint = fingerprint,
                password = password_chars,
                encrypted_blob_b64 = encrypted_blob_b64,
                nonce_b64 = nonce_b64,
                pbkdf2_iterations = PGP_PRIVATE_KEY_PBKDF2_ITERATIONS,
            )
        } finally {
            password_chars.fill(' ')
        }
    }

    private suspend fun republish_pgp_key_with_password(
        identity_key: String,
        password: String,
        published: PublishedPgpKey? = null,
        password_hash: String? = null,
    ) {
        val password_chars = password.toCharArray()
        try {
            republish_pgp_key_with_password(identity_key, password_chars, published, password_hash)
        } finally {
            password_chars.fill(' ')
        }
    }

    private suspend fun republish_pgp_key_with_password(
        identity_key: String,
        password: CharArray,
        published: PublishedPgpKey? = null,
        password_hash: String? = null,
        offer_proof: Boolean = false,
        proof: org.astermail.android.api.security.ReauthProofRequest? = null,
    ) {
        val owner = session_key_store.get_user_id()
        require_publish_owner()
        val secret_ring = org.bouncycastle.openpgp.PGPSecretKeyRing(
            org.bouncycastle.openpgp.PGPUtil.getDecoderStream(identity_key.byteInputStream()),
            org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator(),
        )

        val public_out = ByteArrayOutputStream()
        ArmoredOutputStream(public_out).use { armored ->
            secret_ring.publicKeys.forEach { it.encode(armored) }
        }

        val master_public = secret_ring.publicKey
        val fingerprint = String.format(
            Locale.US,
            "%040X",
            BigInteger(1, master_public.fingerprint),
        )
        val key_id = String.format(Locale.US, "%016X", master_public.keyID)

        val published_state = published ?: published_pgp_key_state()
        require_publish_owner()
        val decision = decide_pgp_republish(
            local_fingerprint = fingerprint,
            local_key_non_standard = armored_pgp_key_is_non_standard(identity_key),
            published = published_state,
        )
        if (decision != PgpRepublishDecision.REPUBLISH) {
            log_pgp_republish_skipped(decision)
            throw PgpRepublishBlocked(decision)
        }

        val (encrypted_private_key, private_key_nonce) =
            encrypt_pgp_private_key_for_server(identity_key, password)

        val request = org.astermail.android.api.encryption.RepublishPgpKeyRequest(
            fingerprint = fingerprint,
            key_id = key_id,
            public_key_armored = public_out.toString(Charsets.UTF_8.name()),
            encrypted_private_key = encrypted_private_key,
            private_key_nonce = private_key_nonce,
            password_hash = proof?.password_hash ?: password_hash,
            totp_code = proof?.totp_code,
            hardware_key_assertion = proof?.hardware_key_assertion,
        )
        require_publish_owner()
        if (proof != null) {
            encryption_api.republish_pgp_key(request)
            compact_key_uploads.schedule()
            return
        }
        try {
            encryption_api.republish_pgp_key(request)
            account_proof_prompts.drop(owner, "publish_pgp_key")
        } catch (refused: org.astermail.android.api.ApiError.ForbiddenError) {
            if (!publish_needs_proof(refused)) throw refused
            if (!offer_proof || password_hash != null || owner == null) throw PgpPublishNeedsProof(refused)
            republish_pgp_key_with_proof(identity_key, request, owner, refused)
        }
        compact_key_uploads.schedule()
    }

    private suspend fun upload_missing_compact_keys(): Boolean {
        val owner = session_key_store.get_user_id() ?: return true
        if (secrets_locked()) return false
        val passphrase_bytes = session_key_store.get_passphrase() ?: return false
        val passphrase = passphrase_chars(passphrase_bytes)
        passphrase_bytes.fill(0)
        return try {
            bound_to_account(owner) {
                val epoch = session_key_store.account_session_epoch()
                val private_keys = listOfNotNull(session_key_store.get_identity_key()) +
                    session_key_store.get_previous_keys().orEmpty() +
                    session_key_store.get_legacy_identity_keys().orEmpty()
                upload_compact_public_keys(encryption_api, private_keys, passphrase) {
                    !account_session_changed(owner, epoch)
                }
            }
        } catch (_: PublishOwnerChangedException) {
            false
        } finally {
            passphrase.fill(' ')
        }
    }

    private suspend fun republish_pgp_key_with_proof(
        identity_key: String,
        request: org.astermail.android.api.encryption.RepublishPgpKeyRequest,
        owner: String,
        refused: Throwable,
    ) {
        require_publish_owner()
        if (owner in pgp_proof_refused_user_ids) throw PgpPublishNeedsProof(refused)
        val password_hash = stored_password_hash_b64()
        require_publish_owner()
        if (session_key_store.get_user_id() != owner) throw PgpPublishNeedsProof(refused)
        if (password_hash == null) {
            pgp_proof_refused_user_ids.add(owner)
            ask_to_publish_pgp_key(identity_key, request.fingerprint, owner)
            throw PgpPublishNeedsProof(refused)
        }
        try {
            encryption_api.republish_pgp_key(request.copy(password_hash = password_hash))
            account_proof_prompts.drop(owner, "publish_pgp_key")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (!published_pgp_key_lookup_is_transient(error)) pgp_proof_refused_user_ids.add(owner)
            if (reauth_demand_of(error) != null || guard_step_up_rejection(error) != null) {
                ask_to_publish_pgp_key(identity_key, request.fingerprint, owner)
            }
            throw PgpPublishNeedsProof(error)
        }
    }

    private suspend fun ask_to_publish_pgp_key(identity_key: String, fingerprint: String, owner: String) {
        val epoch = session_key_store.account_session_epoch()
        val vault_identity = session_key_store.get_identity_key()
        val replaced = (published_pgp_key_state() as? PublishedPgpKey.Present)?.fingerprint
        require_publish_owner()
        account_proof_prompts.ask(owner, "publish_pgp_key") { proof ->
            val same_session = {
                session_key_store.account_session_epoch() == epoch && publish_owner_source.current() == owner
            }
            if (!same_session() || session_key_store.get_identity_key() != vault_identity) return@ask
            try {
                bound_to_account(owner) {
                    publish_asked_pgp_key(identity_key, fingerprint, replaced, proof)
                }
            } catch (_: PublishOwnerChangedException) {
                return@ask
            } catch (blocked: PgpRepublishBlocked) {
                if (blocked.decision == PgpRepublishDecision.SKIP_PUBLISHED_STATE_UNKNOWN) throw blocked
                return@ask
            }
            pgp_proof_refused_user_ids.remove(owner)
            pgp_publish_waiting_user_ids.remove(owner)
        }
    }

    private suspend fun publish_asked_pgp_key(
        identity_key: String,
        fingerprint: String,
        replaced: String?,
        proof: org.astermail.android.api.security.ReauthProofRequest,
    ) {
        val stored = session_key_store.get_passphrase() ?: throw org.astermail.android.settings.AccountProofSignInNeeded()
        val password = passphrase_chars(stored)
        stored.fill(0)
        try {
            val expected = derive_password_hash_b64(String(password))
                ?: cached_password_hash_b64()
                ?: throw org.astermail.android.settings.AccountProofSignInNeeded()
            if (expected != proof.password_hash) throw org.astermail.android.api.ApiError.InvalidCredentials
            val current = published_pgp_key_state()
            val unchanged = current is PublishedPgpKey.Present && current.fingerprint.equals(replaced, ignoreCase = true)
            republish_pgp_key_with_password(
                identity_key,
                password,
                published = if (unchanged) PublishedPgpKey.Present(fingerprint) else current,
                proof = proof,
            )
        } finally {
            password.fill(' ')
        }
    }

    private suspend fun rewrap_server_pgp_key(owner_id: String?, new_password: String) =
        bound_to_account(owner_id, same_session = false) { rewrap_server_pgp_key_bound(new_password) }

    private suspend fun rewrap_server_pgp_key_bound(new_password: String) {
        val current_identity = session_key_store.get_identity_key() ?: return
        if (!current_identity.trimStart().startsWith("-----BEGIN PGP PRIVATE KEY")) return
        val published = published_pgp_key_state()
        val identity_key = (published as? PublishedPgpKey.Present)
            ?.fingerprint
            ?.takeIf { it.isNotBlank() }
            ?.let { matching_signing_key(it) }
            ?: current_identity
        require_publish_owner()
        republish_pgp_key_with_password(identity_key, new_password, published, stored_password_hash_b64())
    }

    private fun encrypt_pgp_private_key_for_server(
        armored_private_key: String,
        password: String,
    ): Pair<String, String> {
        val password_chars = password.toCharArray()
        try {
            return encrypt_pgp_private_key_for_server(armored_private_key, password_chars)
        } finally {
            password_chars.fill(' ')
        }
    }

    private fun encrypt_pgp_private_key_for_server(
        armored_private_key: String,
        password: CharArray,
    ): Pair<String, String> = seal_pgp_private_key_for_server(armored_private_key, password)

    private fun reported_vault_kdf(value: Int?): Int =
        SessionKeyStore.sanitize_vault_kdf_iterations(value ?: SessionKeyStore.default_vault_kdf_iterations)

    private fun decrypt_vault_aes_gcm(
        encrypted_vault_b64: String,
        vault_nonce_b64: String,
        password_bytes: ByteArray,
    ): ByteArray {
        val combined = base64_decode(encrypted_vault_b64)
        val nonce = base64_decode(vault_nonce_b64)
        val salt = combined.copyOfRange(0, 16)
        val ciphertext = combined.copyOfRange(16, combined.size)

        val derived = PasswordKdf.derive_aes_key(password_bytes, salt, vault_pbkdf2_iterations)
        try {
            return AesGcm.decrypt(derived, nonce, ciphertext)
        } finally {
            derived.fill(0)
        }
    }

    fun signed_in_email(): String? =
        if (_is_signed_in.value) session_key_store.get_user_email() else null

    fun signed_in_user_id(): String? =
        if (_is_signed_in.value) session_key_store.get_user_id() else null

    suspend fun sync_recovery_codes(): List<String>? =
        withContext(Dispatchers.Default) { sync_recovery_codes_off_main() }

    private suspend fun sync_recovery_codes_off_main(): List<String>? {
        val user_id = session_key_store.get_user_id() ?: return session_key_store.get_recovery_codes()
        val passphrase = session_key_store.get_passphrase() ?: return session_key_store.get_recovery_codes()
        try {
            val draft = vault_updates.with_passphrase(passphrase).latest()
                ?: return session_key_store.get_recovery_codes()
            val codes = org.astermail.android.crypto.storage_rotation.vault_recovery_codes(draft.vault)
            if (codes.isEmpty() || session_key_store.get_user_id() != user_id) {
                return session_key_store.get_recovery_codes()
            }
            if (codes != session_key_store.get_recovery_codes()) {
                withContext(NonCancellable) {
                    session_key_store.put_recovery_codes(codes)
                    runCatching { save_session_snapshot(user_id) }
                }
            }
            return codes
        } finally {
            passphrase.fill(0)
        }
    }

    suspend fun recovery_backup_needs_renewal(): Boolean = withContext(Dispatchers.Default) {
        val user_id = session_key_store.get_user_id() ?: return@withContext false
        val passphrase = session_key_store.get_passphrase() ?: return@withContext false
        try {
            val vault = vault_updates.with_passphrase(passphrase).latest()?.vault ?: return@withContext false
            is_older_recovery_backup(vault) &&
                org.astermail.android.crypto.sync_format_readiness.current(user_id)
                    .recovery_backup_v2_or_unknown == true &&
                session_key_store.get_user_id() == user_id
        } finally {
            passphrase.fill(0)
        }
    }

    suspend fun rotate_recovery_codes(step_up_token: String): List<String> =
        withContext(Dispatchers.Default) { rotate_recovery_codes_off_main(step_up_token) }

    private suspend fun rotate_recovery_codes_off_main(step_up_token: String): List<String> {
        val passphrase = session_key_store.get_passphrase()
            ?: throw ApiError.UnknownError(context.getString(R.string.session_unavailable_sign_in_again))
        val user_id = session_key_store.get_user_id()
        val recovery_key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        var backup_binding = recovery_backup_floors.next_binding(user_id, session_key_store.get_user_email())
        val backup_readiness =
            org.astermail.android.crypto.sync_format_readiness.current(user_id).recovery_backup_v2_or_unknown
        var backup_format_v2 = backup_readiness == true

        try {
            val codes = generate_recovery_codes()
            val status = try {
                recovery_api.codes_status()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                null
            }
            val include_code_hash = status?.code_hash_optional != true
            var server_generation = status?.backup_generation ?: 0L
            var refused_generation = 0L
            var vault_generation = 0L
            val verifier_salt = generate_verifier_salt()
            var previous_codes = emptyList<String>()
            val shares = kotlinx.coroutines.coroutineScope {
                codes.map { code ->
                    async(recovery_share_dispatcher) {
                        generate_recovery_share(code, recovery_key, verifier_salt, include_code_hash)
                    }
                }.awaitAll()
            }
            val move_archived = move_archived_code_wraps()
            val archived_move_once = ArchivedKeySetMoveOnce {
                val used_hashes = status?.used.orEmpty().map { it.code_hash }.toSet()
                try {
                    build_archived_key_set_move(
                        old_codes = previous_codes,
                        list = { recovery_api.list_inactive_key_sets() },
                        unlock = { old_codes, listed -> unlock_archived_key_sets(old_codes, listed) },
                        open_key = ::open_archived_recovery_key,
                        rewrap = { archived_key ->
                            codes.map { code ->
                                generate_recovery_share(code, archived_key, verifier_salt, include_code_hash)
                            }
                        },
                        used_codes = { used_recovery_codes(previous_codes, used_hashes) },
                    )
                } catch (limited: ArchivedKeySetsRateLimitedException) {
                    throw ApiError.UnknownError(context.getString(R.string.recovery_codes_archived_rate_limited))
                } catch (unreachable: ArchivedKeySetsUnreachableException) {
                    throw ApiError.UnknownError(context.getString(R.string.recovery_codes_archived_unreachable))
                } catch (unavailable: ArchivedKeySetsListUnavailableException) {
                    throw ApiError.UnknownError(context.getString(R.string.error_generic))
                }
            }
            val write: suspend (Boolean) -> org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome =
                { fold_local_keys ->
                withContext(NonCancellable) {
                vault_updates.with_passphrase(passphrase).replace_through(
                    edit = { draft ->
                        if (fold_local_keys) {
                            org.astermail.android.mail.ratchet.fold_fitting_local_ratchet_keys_into_vault(
                                draft,
                                session_key_store,
                            )
                        }
                        vault_generation = RecoveryBackupVaultFields.generation(draft.vault)
                        previous_codes = org.astermail.android.crypto.storage_rotation.vault_recovery_codes(draft.vault)
                        val plan = apply_rotated_codes(
                            draft.vault,
                            codes,
                            recovery_backup_floors,
                            user_id,
                            session_key_store.get_user_email(),
                            backup_readiness,
                            server_generation,
                            refused_generation,
                        )
                        backup_format_v2 = plan.format_v2
                        backup_binding = plan.binding
                        org.astermail.android.crypto.storage_rotation.VaultEdit.CHANGED
                    },
                    send = { vault_obj, sealed, snapshot ->
                        val archived_move = if (move_archived) archived_move_once.get() else null
                        val backup_plain = backup_vault_bytes(vault_obj, passphrase.copyOf())
                        val vault_backup = encrypt_vault_backup(backup_plain, recovery_key, backup_binding, backup_format_v2)
                        backup_plain.fill(0)
                        val backup_request =
                            SaveRecoveryBackupRequest(
                                recovery_shares = shares,
                                encrypted_vault_backup = vault_backup.encrypted_data,
                                vault_backup_nonce = vault_backup.nonce,
                                recovery_key_salt = vault_backup.salt,
                                step_up_token = step_up_token,
                                encrypted_vault = sealed.encrypted_vault,
                                vault_nonce = sealed.vault_nonce,
                                vault_format = org.astermail.android.crypto.storage_rotation.vault_format_for_write(
                                    vault_obj,
                                    snapshot,
                                ),
                                expected_vault_sha256 = snapshot.vault_sha256,
                                vault_kdf_iterations = VaultKdf.to_server(sealed.kdf_iterations),
                                backup_key_fingerprints =
                                    org.astermail.android.crypto.storage_rotation.backup_key_fingerprints(vault_obj),
                                storage_key_ids =
                                    org.astermail.android.crypto.storage_rotation.collect_storage_key_ids(vault_obj),
                                storage_key_ids_version =
                                    org.astermail.android.crypto.storage_rotation.STORAGE_KEY_IDS_VERSION,
                                archived_key_set_rewraps = archived_move?.archived_key_set_rewraps,
                                archived_key_sets_kept = archived_move?.archived_key_sets_kept,
                            )
                        recovery_api.backup(backup_request)
                        org.astermail.android.crypto.storage_rotation.StorageRekeyService.note_backup_written(
                            user_id,
                            backup_request.backup_key_fingerprints,
                        )
                        true
                    },
                )
                }
            }
            val write_backup: suspend () -> org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome = {
                org.astermail.android.crypto.storage_rotation.retry_after_storage_key_conflict {
                    org.astermail.android.crypto.storage_rotation.write_with_local_keys(
                        on_uncovered = { ApiError.UnknownError(context.getString(R.string.error_generic)) },
                        write = write,
                    )
                }
            }
            val write_within_floor: suspend () -> org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome = {
                    org.astermail.android.crypto.storage_rotation.retry_once_after_backup_refusal(
                        write_backup,
                    ) { outdated ->
                        if (outdated.code == org.astermail.android.crypto.storage_rotation.RECOVERY_BACKUP_OUTDATED_CODE) {
                            refused_generation = backup_binding.generation
                        }
                        server_generation = refused_backup_floor_of(outdated.details, outdated.fields) ?: try {
                            recovery_api.codes_status().backup_generation ?: 0L
                        } catch (t: Throwable) {
                            if (t is kotlinx.coroutines.CancellationException) throw t
                            server_generation
                        }
                        if (!recovery_backup_floors.reaches_server_floor(
                                user_id,
                                session_key_store.get_user_email(),
                                vault_generation,
                                server_generation,
                                refused_generation,
                            )
                        ) {
                            throw ApiError.UnknownError(context.getString(R.string.recovery_codes_backup_ahead))
                        }
                    }
            }
            val outcome = if (move_archived) {
                retry_once_after_archived_pending(
                    write = write_within_floor,
                    exhausted = { ApiError.UnknownError(context.getString(R.string.recovery_codes_archived_pending)) },
                    on_pending = { archived_move_once.invalidate() },
                )
            } else {
                write_within_floor()
            }
            if (outcome !is org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome.Written) {
                throw ApiError.UnknownError(context.getString(R.string.error_generic))
            }
            withContext(NonCancellable) {
                if (backup_format_v2) {
                    recovery_backup_floors.raise(backup_binding.user_id, backup_binding.generation, session_key_store.get_user_email())
                    recovery_backup_floors.mark_v2(backup_binding.user_id, session_key_store.get_user_email())
                }
                if (user_id != null && session_key_store.get_user_id() == user_id) {
                    session_key_store.put_recovery_codes(codes)
                    runCatching { save_session_snapshot(user_id) }
                }
            }
            return codes
        } finally {
            recovery_key.fill(0)
            passphrase.fill(0)
        }
    }

    private suspend fun unlock_archived_key_sets(
        codes: List<String>,
        listed: org.astermail.android.api.recovery.ListInactiveKeySetsResponse,
    ): List<org.astermail.android.api.recovery.InactiveKeySetCodeUnlock> {
        val entries = codes.map { code ->
            val code_hash = hash_recovery_code(canonicalize_recovery_code(code))
            val candidates = withContext(Dispatchers.Default) {
                build_verifier_candidates(code, listed.verifier_salts)
            }
            val omit_code_hash = candidates.isNotEmpty() && listed.code_hash_optional == true
            org.astermail.android.api.recovery.UnlockInactiveCodeEntry(
                code_hash = if (omit_code_hash) "" else code_hash,
                candidates = candidates,
            )
        }
        return recovery_api.unlock_inactive_key_sets_with_code(
            UnlockInactiveWithCodeRequest(code_hash = "", codes = entries),
        ).key_sets
    }

    private fun backup_vault_bytes(vault: org.json.JSONObject, passphrase: ByteArray): ByteArray {
        val chars = passphrase_chars(passphrase)
        try {
            return build_backup_vault(vault, chars).toString().toByteArray(Charsets.UTF_8)
        } finally {
            chars.fill('\u0000')
            passphrase.fill(0)
        }
    }

    private fun generate_recovery_share(
        code: String,
        recovery_key: ByteArray,
        verifier_salt: ByteArray,
        include_code_hash: Boolean = true,
    ): RecoveryShareData {
        val code_hash = hash_recovery_code(code)
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val derived = PasswordKdf.derive_aes_key(canonicalize_recovery_code(code), salt, pbkdf2_iterations)
        val encrypted = AesGcm.encrypt(derived, nonce, recovery_key)
        derived.fill(0)
        return RecoveryShareData(
            code_hash = if (include_code_hash) code_hash else "",
            code_salt = base64_encode(salt),
            encrypted_recovery_key = base64_encode(encrypted),
            recovery_key_nonce = base64_encode(nonce),
            verifier_salt = encode_verifier_field(verifier_salt),
            code_verifier = encode_verifier_field(
                derive_code_verifier(raw_recovery_code_hash(code), verifier_salt),
            ),
        )
    }

    private data class VaultBackupResult(val encrypted_data: String, val nonce: String, val salt: String)

    private fun encrypt_vault_backup(
        vault: ByteArray,
        recovery_key: ByteArray,
        binding: RecoveryBackupBinding,
        format_v2: Boolean,
    ): VaultBackupResult {
        val sealed = seal_vault_backup(vault, recovery_key, binding, format_v2)
        return VaultBackupResult(base64_encode(sealed.encrypted_data), base64_encode(sealed.nonce), base64_encode(sealed.salt))
    }

    private suspend fun clear_decrypted_mail_cache_blocking(): Boolean {
        repeat(3) { attempt ->
            val cleared = runCatching {
                withTimeoutOrNull(5_000L) {
                    database().decrypted_mail_dao().clear_all()
                    database().folder_row_dao().clear_all()
                    database().message_body_dao().clear_all()
                    database().message_body_index_dao().clear_all()
                    database().thread_snapshot_dao().clear_all()
                } != null
            }.getOrDefault(false)
            if (cleared) return true
            if (attempt < 2) delay(250L)
        }
        return false
    }

    private fun cached_vault_bytes(): ByteArray? =
        runCatching { session_key_store.get_encrypted_vault()?.first?.let { base64_decode(it) } }.getOrNull()

    private fun require_usable_auth_salt(salt: ByteArray, vault_bytes: ByteArray? = cached_vault_bytes()) =
        AuthSaltGuard.require_usable_auth_salt(
            salt,
            vault_bytes,
            session_key_store.get_remembered_vault_salts(),
        )

    private fun derive_login_hash(
        password_bytes: ByteArray,
        salt: ByteArray,
        vault_bytes: ByteArray? = cached_vault_bytes(),
    ): ByteArray =
        AuthSaltGuard.derive_with_usable_auth_salt(
            salt,
            vault_bytes,
            session_key_store.get_remembered_vault_salts(),
        ) { usable_salt -> CryptoNative.derive_pbkdf2_hash(password_bytes, usable_salt, pbkdf2_iterations) }

    private fun base64_encode(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)

    private fun base64_decode(s: String): ByteArray =
        android.util.Base64.decode(s, android.util.Base64.DEFAULT)

    private fun normalize_email(input: String): String {
        val trimmed = input.trim().lowercase(java.util.Locale.ROOT)
        return if (trimmed.contains('@')) trimmed else "$trimmed@astermail.org"
    }

    companion object {
        private const val pbkdf2_iterations = 310000
        private const val vault_pbkdf2_iterations = 310000
        private val recovery_share_parallelism =
            (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        private val recovery_share_dispatcher =
            Dispatchers.Default.limitedParallelism(recovery_share_parallelism)
    }
}
