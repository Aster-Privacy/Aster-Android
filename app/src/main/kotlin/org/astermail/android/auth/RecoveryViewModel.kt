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

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.PasswordKdf
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.crypto.storage_rotation.is_level2_not_admitted
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.recovery.InitiateEmailRecoveryRequest
import org.astermail.android.api.recovery.InitiateRecoveryRequest
import org.astermail.android.api.recovery.RecoveryApi
import org.astermail.android.api.recovery.RecoveryShareData
import org.astermail.android.api.recovery.VerifierSaltsRequest
import org.astermail.android.crypto.CryptoNative

internal fun recovery_held_state(s: RecoveryUiState, t: Throwable): RecoveryUiState? {
    val notice = org.astermail.android.guard.guard_held_of(t) ?: return null
    return s.copy(step = RecoveryStep.password, is_loading = false, held = notice, error = null, processing_status = "")
}

internal const val RECOVERY_BACKUP_OLDER_CODE = "RECOVERY_VAULT_DOWNGRADE"

internal fun is_recovery_backup_older(t: Throwable): Boolean =
    t is ApiError.Conflict && t.code == RECOVERY_BACKUP_OLDER_CODE

internal fun is_recovery_backup_newer(t: Throwable): Boolean =
    t is ApiError.Conflict &&
        t.code == org.astermail.android.crypto.storage_rotation.RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE

internal fun recovery_newer_backup_state(s: RecoveryUiState, t: Throwable, message: String): RecoveryUiState? {
    if (!is_recovery_backup_newer(t)) return null
    return s.copy(step = RecoveryStep.password, is_loading = false, error = message, processing_status = "")
}

internal fun recovery_backup_refusal_message(
    t: Throwable,
    other_account: String,
    unusable_backup: String,
    fallback: String,
): String = when (t) {
    is RecoveryBackupOtherAccountException -> other_account
    is RecoveryBackupStaleException -> unusable_backup
    else -> fallback
}

internal fun recovery_older_backup_state(s: RecoveryUiState, t: Throwable, message: String): RecoveryUiState? {
    if (!is_recovery_backup_older(t)) return null
    return s.copy(step = RecoveryStep.password, is_loading = false, error = message, processing_status = "")
}

enum class RecoveryStep {
    email,
    other_ways,
    code,
    reset_email_confirm,
    support,
    email_sent,
    password,
    processing,
    new_codes,
    review_security,
}

data class RecoveryReview(
    val codes_remaining: Int = 0,
    val second_factors_removed: Boolean = true,
    val recovery_email_set: Boolean = false,
)

data class RecoveryUiState(
    val step: RecoveryStep = RecoveryStep.email,
    val email: String = "",
    val is_loading: Boolean = false,
    val error: String? = null,
    val resend_seconds: Int = 0,
    val processing_status: String = "",
    val new_codes: List<String> = emptyList(),
    val review: RecoveryReview? = null,
    val needs_previous_password: Boolean = false,
    val previous_password_skipped: Boolean = false,
    val keys_left_locked: Boolean = false,
    val held: org.astermail.android.guard.guard_held_notice? = null,
    val account_address: String = "",
)

internal fun parse_recovered_account_address(value: String?): String? {
    val trimmed = value?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
    val at_index = trimmed.lastIndexOf('@')
    if (at_index <= 0 || at_index == trimmed.length - 1) return null
    val username = trimmed.substring(0, at_index)
    val domain = trimmed.substring(at_index + 1)
    if (domain != "astermail.org" && domain != "aster.cx" && domain != "aster.me") return null
    if (username.any { it.isWhitespace() || it == '@' }) return null
    return "$username@$domain"
}

@HiltViewModel
class RecoveryViewModel @Inject constructor(
    application: Application,
    private val recovery_api: RecoveryApi,
    private val login_salt_records: LoginProofPinStore,
) : AndroidViewModel(application) {

    private val ctx get() = getApplication<Application>()

    private val _state = MutableStateFlow(RecoveryUiState())
    val state: StateFlow<RecoveryUiState> = _state.asStateFlow()

    internal var compute_dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default
    internal var recovery_backup_floors: RecoveryBackupFloors = RecoveryBackupFloors.of(application)
    private var is_code_hash_optional = false
    private var opened_backup_generation = 0L

    private var recovery_token: String? = null
    private var decrypted_vault: ByteArray? = null
    private var backup_user_id: String = ""
    private var backup_format_v2: Boolean = false
    private var vault_write_count: Long? = null
    private var user_email: String = ""
    private var had_recovery_email: Boolean = false
    private var cooldown_job: Job? = null

    fun submit_email(email: String) {
        if (_state.value.is_loading) return
        if (!accept_email(email)) return

        _state.value = _state.value.copy(step = RecoveryStep.other_ways, error = null)
    }

    private fun accept_email(email: String): Boolean {
        val normalized = email.trim().lowercase(java.util.Locale.ROOT)
        if (normalized != user_email) clear_resend_cooldown()
        user_email = normalized
        val at_index = user_email.indexOf('@')

        if (at_index <= 0) {
            _state.value = _state.value.copy(
                error = ctx.getString(R.string.error_enter_full_email_address),
            )
            return false
        }

        if (!is_supported_recovery_domain(user_email.substring(at_index + 1).trimEnd('.'))) {
            _state.value = _state.value.copy(
                error = ctx.getString(R.string.error_sign_in_domain_unsupported),
            )
            return false
        }

        _state.value = _state.value.copy(email = user_email)

        return true
    }

    fun send_recovery_email(email: String) {
        if (_state.value.is_loading) return
        if (!accept_email(email)) return

        request_reset_link(resend = false)
    }

    fun resend_reset_link() {
        if (_state.value.is_loading || _state.value.resend_seconds > 0) return
        if (!accept_email(user_email)) return

        request_reset_link(resend = true)
    }

    private fun request_reset_link(resend: Boolean) {
        if (_state.value.resend_seconds > 0) {
            if (!resend) _state.value = _state.value.copy(step = RecoveryStep.email_sent, error = null)
            return
        }
        val at_index = user_email.indexOf('@')
        val username = user_email.substring(0, at_index)
        val email_domain = user_email.substring(at_index + 1).trimEnd('.')

        _state.value = _state.value.copy(is_loading = true, error = null)
        viewModelScope.launch {
            try {
                recovery_api.initiate_email(
                    InitiateEmailRecoveryRequest(
                        username = username,
                        email_domain = email_domain,
                    ),
                )
                _state.value = _state.value.copy(
                    step = if (resend) _state.value.step else RecoveryStep.email_sent,
                    is_loading = false,
                )
                start_resend_cooldown()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    error = map_error(t, R.string.error_send_reset_link),
                )
                if (resend) start_resend_cooldown()
            }
        }
    }

    private fun clear_resend_cooldown() {
        cooldown_job?.cancel()
        cooldown_job = null
        if (_state.value.resend_seconds != 0) _state.value = _state.value.copy(resend_seconds = 0)
    }

    private fun start_resend_cooldown() {
        cooldown_job?.cancel()
        _state.value = _state.value.copy(resend_seconds = RESEND_COOLDOWN_SECONDS)
        cooldown_job = viewModelScope.launch {
            while (_state.value.resend_seconds > 0) {
                delay(1_000L)
                _state.value = _state.value.copy(
                    resend_seconds = (_state.value.resend_seconds - 1).coerceAtLeast(0),
                )
            }
        }
    }

    private fun is_supported_recovery_domain(domain: String): Boolean {
        return domain == "astermail.org" || domain.endsWith(".astermail.org") ||
            domain == "aster.cx" || domain.endsWith(".aster.cx") ||
            domain == "aster.me" || domain.endsWith(".aster.me")
    }

    fun go_to_code_step() {
        _state.value = _state.value.copy(step = RecoveryStep.code, error = null)
    }

    fun go_to_email_step() {
        clear_resend_cooldown()
        user_email = ""
        _state.value = _state.value.copy(step = RecoveryStep.email, email = "", error = null)
    }

    fun go_to_other_ways() {
        _state.value = _state.value.copy(step = RecoveryStep.other_ways, error = null)
    }

    fun go_to_reset_email_confirm() {
        _state.value = _state.value.copy(step = RecoveryStep.reset_email_confirm, error = null)
    }

    fun go_to_support() {
        _state.value = _state.value.copy(step = RecoveryStep.support, error = null)
    }

    fun send_reset_link() {
        send_recovery_email(user_email)
    }

    fun verify_code(code: String) {
        if (_state.value.is_loading) return
        val normalized = canonicalize_recovery_code(code)
        when (recovery_code_entry(normalized)) {
            RecoveryCodeEntry.malformed -> {
                _state.value = _state.value.copy(error = ctx.getString(R.string.error_invalid_recovery_code))
                return
            }
            RecoveryCodeEntry.retired -> {
                _state.value = _state.value.copy(error = ctx.getString(R.string.recovery_code_retired))
                return
            }
            RecoveryCodeEntry.accepted -> Unit
        }
        _state.value = _state.value.copy(is_loading = true, error = null)
        viewModelScope.launch {
            try {
                val code_hash = withContext(compute_dispatcher) {
                    hash_recovery_code(normalized)
                }
                val salts = try {
                    recovery_api.verifier_salts(VerifierSaltsRequest(email = user_email))
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    null
                }
                val candidates = withContext(compute_dispatcher) {
                    build_verifier_candidates(normalized, salts?.verifier_salts.orEmpty())
                }
                val omit_code_hash = candidates.isNotEmpty() && salts?.code_hash_optional == true
                is_code_hash_optional = omit_code_hash
                val response = recovery_api.initiate(
                    InitiateRecoveryRequest(
                        code_hash = if (omit_code_hash) "" else code_hash,
                        email = user_email,
                        candidates = candidates,
                    ),
                )
                recovery_token = response.recovery_token
                vault_write_count = response.vault_write_count
                had_recovery_email = !response.encrypted_recovery_email.isNullOrBlank()
                _state.value = _state.value.copy(account_address = "")
                adopt_recovered_address(response.account_address)

                withContext(compute_dispatcher) {
                    val recovery_key = decrypt_recovery_key_with_code(
                        normalized,
                        base64_decode(response.encrypted_recovery_key),
                        base64_decode(response.recovery_key_nonce),
                        base64_decode(response.code_salt),
                    )
                    val opened = try {
                        recovery_backup_floors.open_for_recovery(
                            base64_decode(response.encrypted_vault_backup),
                            base64_decode(response.vault_backup_nonce),
                            base64_decode(response.recovery_key_salt),
                            recovery_key,
                            user_email,
                        )
                    } finally {
                        recovery_key.fill(0)
                    }
                    val plan = plan_recovery_backup(
                        opened,
                        runCatching { org.json.JSONObject(String(opened.plain, Charsets.UTF_8)) }.getOrNull(),
                        recovery_backup_floors,
                        user_email,
                    )
                    if (plan == null) {
                        opened.plain.fill(0)
                        throw RecoveryBackupStaleException()
                    }
                    decrypted_vault = opened.plain
                    backup_user_id = plan.user_id
                    backup_format_v2 = plan.format_v2
                    opened_backup_generation = opened.generation
                }
                val needs_previous = withContext(compute_dispatcher) {
                    decrypted_vault?.let { bytes ->
                        runCatching {
                            recovery_needs_previous_password(org.json.JSONObject(String(bytes, Charsets.UTF_8)))
                        }.getOrDefault(false)
                    } ?: false
                }

                _state.value = _state.value.copy(
                    step = RecoveryStep.password,
                    is_loading = false,
                    needs_previous_password = needs_previous,
                    previous_password_skipped = false,
                    keys_left_locked = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    error = map_error(t, R.string.error_invalid_code),
                )
            }
        }
    }

    fun skip_previous_password() {
        _state.value = _state.value.copy(previous_password_skipped = true, error = null)
    }

    fun use_previous_password() {
        _state.value = _state.value.copy(previous_password_skipped = false, error = null)
    }

    fun submit_new_password(password: String, confirm: String, previous_password: String = "") {
        if (_state.value.is_loading) return
        if (password.length < 12) {
            _state.value = _state.value.copy(error = ctx.getString(R.string.error_password_min_length))
            return
        }
        if (!meets_password_rules(password)) {
            _state.value = _state.value.copy(error = ctx.getString(R.string.onboarding_password_subtitle))
            return
        }
        if (password != confirm) {
            _state.value = _state.value.copy(error = ctx.getString(R.string.error_passwords_no_match))
            return
        }
        val asks_previous = _state.value.needs_previous_password && !_state.value.previous_password_skipped
        if (asks_previous && previous_password.isEmpty()) {
            _state.value = _state.value.copy(error = ctx.getString(R.string.recovery_previous_password_required))
            return
        }
        val token = recovery_token
        val vault_bytes = decrypted_vault
        if (token == null || vault_bytes == null) {
            _state.value = _state.value.copy(
                step = RecoveryStep.code,
                is_loading = false,
                error = ctx.getString(R.string.error_recovery_failed),
                processing_status = "",
            )
            return
        }

        _state.value = _state.value.copy(
            step = RecoveryStep.processing,
            is_loading = true,
            error = null,
            processing_status = ctx.getString(R.string.status_deriving_key),
        )

        viewModelScope.launch {
            val password_bytes = password.toByteArray(Charsets.UTF_8)
            try {
                val new_salt = ByteArray(32).also { SecureRandom().nextBytes(it) }

                _state.value = _state.value.copy(processing_status = ctx.getString(R.string.status_encrypting_vault))
                val new_password_hash = withContext(compute_dispatcher) {
                    CryptoNative.derive_pbkdf2_hash(password_bytes, new_salt, PBKDF2_ITERATIONS)
                }
                val new_password_hash_v2 = LoginProof.derive_v2(new_password_hash)

                _state.value = _state.value.copy(processing_status = ctx.getString(R.string.status_generating_codes))
                val new_codes = generate_recovery_codes()
                val new_recovery_key = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val recovered_vault = runCatching { org.json.JSONObject(String(vault_bytes, Charsets.UTF_8)) }.getOrNull()
                val backup_binding = recovery_backup_floors.next_binding(
                    backup_user_id,
                    user_email,
                    RecoveryBackupVaultFields.generation(recovered_vault),
                    opened_backup_generation,
                )
                val format_v2 = choose_backup_format(backup_format_v2, false, backup_binding)
                val password_chars = password.toCharArray()
                val previous_chars = if (asks_previous) previous_password.toCharArray() else null
                val updated_vault = try {
                    withContext(compute_dispatcher) {
                        recovery_upload_vault(
                            vault_bytes,
                            new_codes,
                            password_chars,
                            previous_chars,
                            vault_write_count,
                            backup_binding,
                            format_v2,
                            user_email,
                        )
                    }
                } finally {
                    password_chars.fill('\u0000')
                    previous_chars?.fill('\u0000')
                }

                val retry_plain = updated_vault.plain.copyOf()
                val bound_write = org.astermail.android.api.keys.BoundWriteSwitches.refresh_for_vault_write()
                val (new_envelope, backup) = try {
                    val envelope = withContext(compute_dispatcher) {
                        CryptoNative.encrypt_vault_with_password(
                            updated_vault.plain,
                            password_bytes,
                            VaultKdf.LEVEL2_ITERATIONS,
                            bound_write,
                        )
                    }
                    _state.value = _state.value.copy(processing_status = ctx.getString(R.string.status_creating_backup))
                    val sealed_backup = withContext(compute_dispatcher) {
                        encrypt_vault_backup(updated_vault.backup_plain, new_recovery_key, backup_binding, format_v2)
                    }
                    envelope to sealed_backup
                } finally {
                    updated_vault.plain.fill(0)
                    updated_vault.backup_plain.fill(0)
                }

                val shares = withContext(compute_dispatcher) {
                    val verifier_salt = generate_verifier_salt()

                    new_codes.map { code ->
                        generate_recovery_share(code, new_recovery_key, verifier_salt)
                    }
                }

                _state.value = _state.value.copy(processing_status = ctx.getString(R.string.status_saving_credentials))
                val complete_request = recovery_complete_request(
                    recovery_token = token,
                    password_hash = base64_encode(new_password_hash),
                    password_hash_v2 = base64_encode(new_password_hash_v2),
                    password_salt = base64_encode(new_salt),
                    encrypted_vault = base64_encode(new_envelope.encrypted_vault),
                    vault_nonce = base64_encode(new_envelope.vault_nonce),
                    shares = shares,
                    backup = backup,
                    vault = updated_vault,
                    vault_kdf_iterations = VaultKdf.to_server(VaultKdf.LEVEL2_ITERATIONS),
                )
                try {
                    adopt_recovered_address(recovery_api.complete(complete_request).account_address)
                    org.astermail.android.crypto.VaultBindingFloor.note_written(new_envelope.bound, encrypted_vault = new_envelope.encrypted_vault)
                    org.astermail.android.crypto.VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS, backup_binding.user_id)
                } catch (error: ApiError.Conflict) {
                    if (!is_level2_not_admitted(error)) throw error
                    val fallback = withContext(compute_dispatcher) {
                        CryptoNative.encrypt_vault_with_password(
                            retry_plain,
                            password_bytes,
                            VaultKdf.DEFAULT_ITERATIONS,
                            bound_write,
                        )
                    }
                    adopt_recovered_address(
                        recovery_api.complete(
                            complete_request.copy(
                                new_encrypted_vault = base64_encode(fallback.encrypted_vault),
                                new_vault_nonce = base64_encode(fallback.vault_nonce),
                                vault_kdf_iterations = null,
                            ),
                        ).account_address,
                    )
                    org.astermail.android.crypto.VaultBindingFloor.note_written(fallback.bound, encrypted_vault = fallback.encrypted_vault)
                    org.astermail.android.crypto.VaultOpenFloor.note_written(VaultKdf.DEFAULT_ITERATIONS, backup_binding.user_id)
                } finally {
                    retry_plain.fill(0)
                }

                org.astermail.android.crypto.storage_rotation.StorageRekeyService.note_backup_written(
                    backup_binding.user_id,
                    updated_vault.backup_key_fingerprints,
                )
                if (format_v2) {
                    recovery_backup_floors.raise(backup_binding.user_id, backup_binding.generation, user_email)
                    recovery_backup_floors.mark_v2(backup_binding.user_id, user_email)
                }
                remember_login_salt(new_salt)
                new_password_hash.fill(0)
                new_password_hash_v2.fill(0)
                new_recovery_key.fill(0)
                vault_bytes.fill(0)
                decrypted_vault = null

                _state.value = _state.value.copy(
                    step = RecoveryStep.new_codes,
                    is_loading = false,
                    new_codes = new_codes,
                    processing_status = "",
                    keys_left_locked = updated_vault.identity_locked,
                    review = RecoveryReview(
                        codes_remaining = new_codes.size,
                        second_factors_removed = true,
                        recovery_email_set = had_recovery_email,
                    ),
                )
            } catch (t: RecoveryPreviousPasswordIncorrect) {
                _state.value = _state.value.copy(
                    step = RecoveryStep.password,
                    is_loading = false,
                    error = ctx.getString(R.string.recovery_previous_password_incorrect),
                    processing_status = "",
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held_state = recovery_held_state(_state.value, t)
                if (held_state != null) {
                    _state.value = held_state
                    return@launch
                }
                val older_backup_state = recovery_older_backup_state(
                    _state.value,
                    t,
                    ctx.getString(R.string.error_recovery_backup_older),
                )
                if (older_backup_state != null) {
                    _state.value = older_backup_state
                    return@launch
                }
                val newer_backup_state = recovery_newer_backup_state(
                    _state.value,
                    t,
                    ctx.getString(R.string.error_recovery_backup_newer),
                )
                if (newer_backup_state != null) {
                    _state.value = newer_backup_state
                    return@launch
                }
                val restart_message = recovery_restart_message(t)
                if (restart_message != null) {
                    reset_recovery_session()
                    _state.value = _state.value.copy(
                        step = RecoveryStep.code,
                        is_loading = false,
                        error = restart_message,
                        processing_status = "",
                    )
                } else {
                    _state.value = _state.value.copy(
                        step = RecoveryStep.password,
                        is_loading = false,
                        error = map_error(t, R.string.error_recovery_failed),
                        processing_status = "",
                    )
                }
            } finally {
                password_bytes.fill(0)
            }
        }
    }

    private fun recovery_restart_message(t: Throwable): String? = when {
        is_client_upgrade_error(t) -> null
        t is ApiError.Conflict && t.code == "VAULT_CHANGED" -> null
        is_recovery_backup_older(t) -> null
        is_recovery_backup_newer(t) -> null
        else -> recovery_restart_reason(t)
    }

    private fun is_client_upgrade_error(t: Throwable): Boolean =
        t is ApiError.UpgradeRequired || (t is ApiError.Conflict && t.code == "CLIENT_UPGRADE_REQUIRED")

    private fun recovery_restart_reason(t: Throwable): String? = when (t) {
        is ApiError.Conflict -> ctx.getString(R.string.error_recovery_code_used)
        is ApiError.UnauthorizedError, is ApiError.InvalidCredentials ->
            ctx.getString(R.string.error_recovery_session_expired)
        else -> null
    }

    private fun reset_recovery_session() {
        recovery_token = null
        decrypted_vault?.fill(0)
        decrypted_vault = null
        backup_user_id = ""
        opened_backup_generation = 0L
        vault_write_count = null
    }

    private fun adopt_recovered_address(value: String?) {
        val address = parse_recovered_account_address(value) ?: return
        user_email = address
        _state.value = _state.value.copy(account_address = address, email = address)
    }

    fun sign_in_email(): String = _state.value.account_address.ifBlank { _state.value.email }

    fun go_to_review_security() {
        _state.value = _state.value.copy(
            step = RecoveryStep.review_security,
            new_codes = emptyList(),
        )
    }

    fun clear_error() {
        _state.value = _state.value.copy(error = null)
    }

    fun go_back() {
        if (_state.value.is_loading) return
        val current = _state.value.step
        val prev = when (current) {
            RecoveryStep.email_sent -> RecoveryStep.reset_email_confirm
            RecoveryStep.code ->
                if (_state.value.email.isEmpty()) RecoveryStep.email else RecoveryStep.other_ways
            RecoveryStep.other_ways -> RecoveryStep.email
            RecoveryStep.reset_email_confirm -> RecoveryStep.other_ways
            RecoveryStep.support -> RecoveryStep.other_ways
            RecoveryStep.password -> RecoveryStep.code
            else -> return
        }
        _state.value = _state.value.copy(step = prev, error = null)
    }

    private fun map_error(t: Throwable, fallback: Int): String = when (t) {
        is ApiError.UpgradeRequired -> ctx.getString(R.string.error_client_upgrade_required)
        is ApiError.Conflict ->
            if (t.code == "CLIENT_UPGRADE_REQUIRED") ctx.getString(R.string.error_client_upgrade_required)
            else ctx.getString(fallback)
        is ApiError.ValidationError ->
            org.astermail.android.localized_api_error(ctx, t, ctx.getString(R.string.error_invalid_request))
        is ApiError.RateLimited -> lockout_message(t)
        is ApiError.NotFoundError -> ctx.getString(R.string.error_account_not_found)
        is ApiError.NetworkError -> ctx.getString(R.string.error_no_connection)
        is ApiError.ServerError -> ctx.getString(R.string.error_server)
        is ApiError.UnknownError -> ctx.getString(fallback)
        is java.net.UnknownHostException -> ctx.getString(R.string.error_no_connection)
        is java.net.ConnectException -> ctx.getString(R.string.error_no_connection)
        is java.net.SocketTimeoutException -> ctx.getString(R.string.error_timeout)
        is javax.net.ssl.SSLException -> ctx.getString(R.string.error_ssl)
        else -> recovery_backup_refusal_message(
            t,
            ctx.getString(R.string.error_recovery_backup_other_account),
            ctx.getString(R.string.error_recovery_backup_unusable),
            ctx.getString(fallback),
        )
    }

    private fun lockout_message(t: ApiError.RateLimited): String {
        val minutes = minutes_until(t.resets_at)
            ?: return ctx.getString(R.string.error_recovery_too_many_attempts)
        val time = ctx.resources.getQuantityString(R.plurals.lockout_minutes, minutes, minutes)

        return ctx.getString(R.string.error_recovery_locked_until, time)
    }

    private fun minutes_until(timestamp: String?): Int? {
        if (timestamp.isNullOrBlank()) return null
        val millis = runCatching {
            java.time.OffsetDateTime.parse(timestamp).toInstant().toEpochMilli()
        }.getOrNull()
            ?: runCatching { java.time.Instant.parse(timestamp).toEpochMilli() }.getOrNull()
            ?: return null
        val remaining = millis - System.currentTimeMillis()
        if (remaining <= 0) return null

        return ((remaining + 59_999) / 60_000).toInt()
    }

    private fun decrypt_recovery_key_with_code(
        code: String,
        encrypted_key: ByteArray,
        nonce: ByteArray,
        salt: ByteArray,
    ): ByteArray {
        val derived = PasswordKdf.derive_aes_key(canonicalize_recovery_code(code), salt, PBKDF2_ITERATIONS)
        val decrypted = AesGcm.decrypt(derived, nonce, encrypted_key)
        derived.fill(0)
        return decrypted
    }

    private fun encrypt_vault_backup(
        vault: ByteArray,
        recovery_key: ByteArray,
        binding: RecoveryBackupBinding,
        format_v2: Boolean,
    ): RecoveryBackupFields {
        val sealed = seal_vault_backup(vault, recovery_key, binding, format_v2)
        return RecoveryBackupFields(base64_encode(sealed.encrypted_data), base64_encode(sealed.nonce), base64_encode(sealed.salt))
    }

    private fun generate_recovery_share(
        code: String,
        recovery_key: ByteArray,
        verifier_salt: ByteArray,
    ): RecoveryShareData {
        val code_hash = hash_recovery_code(code)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }

        val derived = PasswordKdf.derive_aes_key(canonicalize_recovery_code(code), salt, PBKDF2_ITERATIONS)
        val encrypted = AesGcm.encrypt(derived, nonce, recovery_key)
        derived.fill(0)

        return RecoveryShareData(
            code_hash = if (is_code_hash_optional) "" else code_hash,
            code_salt = base64_encode(salt),
            encrypted_recovery_key = base64_encode(encrypted),
            recovery_key_nonce = base64_encode(nonce),
            verifier_salt = encode_verifier_field(verifier_salt),
            code_verifier = encode_verifier_field(
                derive_code_verifier(raw_recovery_code_hash(code), verifier_salt),
            ),
        )
    }

    private suspend fun remember_login_salt(salt: ByteArray) = withContext(Dispatchers.IO) {
        runCatching {
            val email = user_email.takeIf { it.isNotBlank() } ?: return@runCatching
            val keys = LoginSaltRule.record_keys(
                runCatching { CryptoNative.hash_email(email) }.getOrNull(),
                runCatching { CryptoNative.hash_email_keeping_dots(email) }.getOrNull(),
            )
            login_salt_records.put(keys, salt)
        }
    }

    private fun base64_encode(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)

    private fun base64_decode(s: String): ByteArray =
        android.util.Base64.decode(s, android.util.Base64.DEFAULT)

    companion object {
        private const val RESEND_COOLDOWN_SECONDS = 60
        private const val PBKDF2_ITERATIONS = 310000
    }
}
