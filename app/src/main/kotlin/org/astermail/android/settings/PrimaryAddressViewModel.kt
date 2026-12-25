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

package org.astermail.android.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.account.NewDomainMove
import org.astermail.android.api.account.PrimaryAddressApi
import org.astermail.android.api.account.PrimaryAddressAvailabilityRequest
import org.astermail.android.api.account.PrimaryAddressConfirmRequest
import org.astermail.android.api.account.PrimaryAddressEligibilityResponse
import org.astermail.android.api.account.PrimaryAddressStartRequest
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.localized_api_error
import org.astermail.android.storage.SessionKeyStore

val primary_address_domains = listOf("astermail.org", "aster.cx")

private const val new_primary_domain = "aster.me"

const val primary_address_code_length = 6

private const val availability_debounce_ms = 400L

private const val resend_cooldown_seconds = 60
private const val republish_timeout_ms = 30000L

private fun address_ignoring_dots(address: String): String {
    val at = address.lastIndexOf('@')
    if (at <= 0) return address.lowercase(Locale.ROOT)
    val local = address.substring(0, at).replace(".", "").lowercase(Locale.ROOT)
    val domain = address.substring(at + 1).lowercase(Locale.ROOT)
    return "$local@$domain"
}

private fun comparable_name(local_part: String): String =
    local_part.trim().lowercase(Locale.ROOT).replace(".", "")

private fun is_on_new_domain(address: String): Boolean =
    address.trim().endsWith("@$new_primary_domain", ignoreCase = true)

fun is_covered_by_free_move(
    move: NewDomainMove?,
    current_address: String,
    local_part: String,
    domain: String,
): Boolean {
    if (move == null || !domain.equals(move.domain, ignoreCase = true)) return false
    if (!move.own_name_available) return true
    return comparable_name(local_part) == comparable_name(current_address.substringBeforeLast('@'))
}

fun primary_local_part_valid(local_part: String): Boolean {
    val stripped = local_part.replace(".", "")
    return local_part.length <= 64 &&
        local_part.matches(Regex("^[a-z0-9.]+$")) &&
        !local_part.startsWith(".") &&
        !local_part.endsWith(".") &&
        !local_part.contains("..") &&
        stripped.length in 3..40
}

enum class PrimaryAddressStep { INTRO, PICK, REVIEW, PASSWORD, CODE, DONE }

const val primary_address_reason_account_kind = "account_kind"

const val primary_address_reason_plan = "plan"

const val primary_address_reason_cooldown = "cooldown"

const val primary_address_reason_custom_domain = "custom_domain"

data class PrimaryAddressUiState(
    val step: PrimaryAddressStep = PrimaryAddressStep.INTRO,
    val current_address: String = "",
    val eligible: Boolean = false,
    val lock_reason: String? = null,
    val next_change_available_at: String? = null,
    val renames_allowed: Int = 0,
    val retained_addresses: List<String> = emptyList(),
    val new_domain_move: NewDomainMove? = null,
    val server_domains: List<String> = emptyList(),
    val completed_free_move: Boolean = false,
    val eligibility_failed: Boolean = false,
    val eligibility_checked: Boolean = false,
    val local_part: String = "",
    val domain: String = primary_address_domains.first(),
    val picked_alias: Boolean = false,
    val checking: Boolean = false,
    val is_available: Boolean? = null,
    val availability_check_failed: Boolean = false,
    val consumes_alias: Boolean = false,
    val confirm_text: String = "",
    val password: String = "",
    val show_password: Boolean = false,
    val code: String = "",
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val final_address: String = "",
    val republish_address: String = "",
    val retained_address: String = "",
    val resend_seconds: Int = 0,
    val code_locked: Boolean = false,
    val key_retry_available: Boolean = false,
    val pending_address: String = "",
) {
    val has_pending_change: Boolean
        get() = pending_address.isNotEmpty()

    val new_address: String
        get() = "$local_part@$domain"

    val local_part_valid: Boolean
        get() = primary_local_part_valid(local_part)

    val same_as_current: Boolean
        get() = current_address.isNotEmpty() &&
            address_ignoring_dots(new_address) == address_ignoring_dots(current_address)

    val eligibility_loaded: Boolean
        get() = eligibility_checked

    val can_continue_from_pick: Boolean
        get() = local_part_valid && !same_as_current && (!is_free_move_only || is_free_move) &&
            (picked_alias || ((is_available == true || availability_check_failed) && !checking))

    val has_free_move: Boolean
        get() = new_domain_move != null

    val can_open: Boolean
        get() = eligible || has_free_move

    val is_free_move_only: Boolean
        get() = has_free_move && !eligible

    val is_name_fixed: Boolean
        get() = is_free_move_only && new_domain_move?.own_name_available == true

    val is_free_move: Boolean
        get() = covers(local_part, domain)

    val free_move_name: String
        get() = new_domain_move?.suggested_address.orEmpty()
            .substringBeforeLast('@')
            .trim()
            .lowercase(Locale.ROOT)

    val offered_domains: List<String>
        get() {
            val move = new_domain_move
            return when {
                move != null && !eligible -> listOf(move.domain)
                server_domains.isNotEmpty() -> server_domains
                move != null -> (listOf(move.domain) + primary_address_domains).distinct()
                is_on_new_domain(current_address) || retained_addresses.any(::is_on_new_domain) ->
                    primary_address_domains + new_primary_domain
                else -> primary_address_domains
            }
        }

    fun covers(name: String, name_domain: String): Boolean =
        is_covered_by_free_move(new_domain_move, current_address, name, name_domain)

    fun offers_alias(address: String): Boolean {
        val at = address.lastIndexOf('@')
        if (at <= 0 || at == address.length - 1) return false
        val name = address.substring(0, at).lowercase(Locale.ROOT)
        val name_domain = address.substring(at + 1).lowercase(Locale.ROOT)
        return name_domain in offered_domains &&
            primary_local_part_valid(name) &&
            (!is_free_move_only || covers(name, name_domain))
    }

    val can_continue_from_review: Boolean
        get() = confirm_text.trim().equals(new_address, ignoreCase = true)

    val can_submit_code: Boolean
        get() = code.length == primary_address_code_length && !busy && !code_locked

    val can_resend_code: Boolean
        get() = !busy && resend_seconds <= 0 && !code_locked

    override fun toString(): String =
        "PrimaryAddressUiState(step=$step, eligible=$eligible, busy=$busy)"
}

@HiltViewModel
class PrimaryAddressViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val primary_address_api: PrimaryAddressApi,
    private val auth_repository: AuthRepository,
    private val session_key_store: SessionKeyStore,
    private val pending_store: pending_primary_address_store,
) : ViewModel() {

    private var state_account: String? = session_key_store.get_user_id()

    private val _state = MutableStateFlow(initial_state(state_account))
    val state = _state.asStateFlow()

    private fun initial_state(account: String?): PrimaryAddressUiState =
        PrimaryAddressUiState()
            .with_eligibility(primary_address_eligibility_cache.memo.read(account))
            .with_pending(pending_store.read(account))

    private fun PrimaryAddressUiState.with_pending(
        pending: pending_primary_address_change?,
    ): PrimaryAddressUiState {
        if (pending == null) return copy(pending_address = "")
        return copy(
            step = PrimaryAddressStep.CODE,
            current_address = pending.current_address,
            local_part = pending.local_part,
            domain = pending.domain,
            pending_address = pending.new_address,
            code = "",
            busy = false,
            error = null,
            status = null,
        )
    }

    private fun clear_pending(account: String?) {
        pending_store.clear(account)
        _state.value = _state.value.copy(pending_address = "")
    }

    fun cancel_pending() {
        clear_pending(state_account)
        reset()
    }

    private var availability_job: Job? = null
    private var resend_job: Job? = null
    private var eligibility_job: Job? = null

    suspend fun domain_notice(owner: String): org.astermail.android.api.account.PrimaryAddressEligibilityResponse? {
        if (owner.isBlank() || session_key_store.get_user_id() != owner) return null
        return try {
            val response = primary_address_api.get_eligibility()
            response.takeIf { it.predates_new_domain && session_key_store.get_user_id() == owner }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    fun load_eligibility() {
        val account = session_key_store.get_user_id()
        if (account != state_account) {
            eligibility_job?.cancel()
            availability_job?.cancel()
            resend_job?.cancel()
            state_account = account
            _state.value = initial_state(account)
        } else if (eligibility_job?.isActive == true) {
            return
        }
        eligibility_job = viewModelScope.launch {
            val result = runCatching { primary_address_api.get_eligibility() }
            if (session_key_store.get_user_id() != account) return@launch
            result
                .onSuccess { response ->
                    val snapshot = primary_address_eligibility_snapshot(
                        eligible = response.eligible,
                        lock_reason = response.reason,
                        current_address = response.current_address,
                        next_change_available_at = response.next_change_available_at,
                        renames_allowed = response.renames_allowed,
                        retained_addresses = response.retained_addresses,
                        new_domain_move = response.new_domain_move?.takeIf { it.domain.isNotBlank() },
                        server_domains = response.offered_domains.orEmpty()
                            .map { it.trim().lowercase(Locale.ROOT) }
                            .filter { it.isNotEmpty() }
                            .distinct(),
                    )
                    primary_address_eligibility_cache.memo.write(account, snapshot)
                    _state.value = _state.value.with_eligibility(snapshot)
                    drop_stale_pending(account, response.current_address)
                }
                .onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _state.value = _state.value.copy(
                        eligible = false,
                        new_domain_move = null,
                        eligibility_failed = true,
                        eligibility_checked = true,
                    )
                }
        }
    }

    private fun drop_stale_pending(account: String?, server_current_address: String) {
        val pending = pending_store.read(account)
        val matches = pending != null && server_current_address.isNotBlank() &&
            routing_form(pending.current_address) == routing_form(server_current_address)
        if (matches) {
            val latest = _state.value
            if (!latest.has_pending_change && latest.step == PrimaryAddressStep.INTRO && !latest.busy) {
                _state.value = latest.with_pending(pending)
            }
            return
        }
        pending_store.clear(account)
        val latest = _state.value
        if (!latest.has_pending_change) return
        _state.value = if (latest.step == PrimaryAddressStep.CODE && !latest.busy) {
            latest.copy(
                step = PrimaryAddressStep.INTRO,
                pending_address = "",
                code = "",
                status = null,
                error = null,
            )
        } else {
            latest.copy(pending_address = "")
        }
    }

    fun reset() {
        availability_job?.cancel()
        availability_job = null
        resend_job?.cancel()
        resend_job = null
        val kept = _state.value
        val base = PrimaryAddressUiState(
            current_address = kept.current_address,
            eligible = kept.eligible,
            lock_reason = kept.lock_reason,
            next_change_available_at = kept.next_change_available_at,
            renames_allowed = kept.renames_allowed,
            retained_addresses = kept.retained_addresses,
            new_domain_move = kept.new_domain_move,
            server_domains = kept.server_domains,
            eligibility_failed = kept.eligibility_failed,
            eligibility_checked = kept.eligibility_checked,
        )
        _state.value = base.with_pending(pending_store.read(state_account))
    }

    fun go_to_pick() {
        val current = _state.value
        if (!current.can_open) return
        val move = current.new_domain_move?.takeIf { it.domain in current.offered_domains }
        val domain_allowed = current.domain in current.offered_domains
        if (move == null) {
            _state.value = current.copy(
                step = PrimaryAddressStep.PICK,
                domain = if (domain_allowed) current.domain else current.offered_domains.first(),
                error = null,
            )
            return
        }
        val prefill = current.is_name_fixed || current.local_part.isBlank()
        _state.value = current.copy(
            step = PrimaryAddressStep.PICK,
            local_part = if (prefill) current.free_move_name else current.local_part,
            domain = if (prefill || !domain_allowed) move.domain else current.domain,
            is_available = null,
            availability_check_failed = false,
            consumes_alias = false,
            checking = false,
            error = null,
        )
        schedule_availability_check()
    }

    fun go_to_review() {
        if (!_state.value.can_continue_from_pick) return
        _state.value = _state.value.copy(
            step = PrimaryAddressStep.REVIEW,
            confirm_text = "",
            error = null,
        )
    }

    fun go_to_password() {
        if (!_state.value.can_continue_from_review) return
        _state.value = _state.value.copy(step = PrimaryAddressStep.PASSWORD, error = null)
    }

    fun back_to_intro() {
        _state.value = _state.value.copy(
            step = PrimaryAddressStep.INTRO,
            password = "",
            show_password = false,
            error = null,
        )
    }

    fun back_to_pick() {
        _state.value = _state.value.copy(
            step = PrimaryAddressStep.PICK,
            password = "",
            show_password = false,
            error = null,
        )
    }

    fun back_to_review() {
        _state.value = _state.value.copy(
            step = PrimaryAddressStep.REVIEW,
            password = "",
            show_password = false,
            error = null,
        )
    }

    fun set_local_part(value: String) {
        if (_state.value.is_name_fixed) return
        _state.value = _state.value.copy(
            local_part = value.trim().lowercase(Locale.ROOT),
            picked_alias = false,
            is_available = null,
            availability_check_failed = false,
            consumes_alias = false,
            checking = false,
            error = null,
        )
        schedule_availability_check()
    }

    fun set_domain(value: String) {
        if (value !in _state.value.offered_domains) return
        _state.value = _state.value.copy(
            domain = value,
            picked_alias = false,
            is_available = null,
            availability_check_failed = false,
            consumes_alias = false,
            checking = false,
            error = null,
        )
        schedule_availability_check()
    }

    fun use_alias(address: String) {
        val at = address.lastIndexOf('@')
        if (at <= 0 || at == address.length - 1) return
        if (!_state.value.offers_alias(address)) return
        _state.value = _state.value.copy(
            local_part = address.substring(0, at).lowercase(Locale.ROOT),
            domain = address.substring(at + 1).lowercase(Locale.ROOT),
            picked_alias = true,
            is_available = null,
            availability_check_failed = false,
            consumes_alias = false,
            checking = false,
            error = null,
        )
        schedule_availability_check()
    }

    fun set_confirm_text(value: String) {
        _state.value = _state.value.copy(confirm_text = value, error = null)
    }

    fun set_password(value: String) {
        _state.value = _state.value.copy(password = value, error = null)
    }

    fun toggle_show_password() {
        _state.value = _state.value.copy(show_password = !_state.value.show_password)
    }

    fun set_code(value: String) {
        _state.value = _state.value.copy(
            code = value.filter { it.isDigit() }.take(primary_address_code_length),
            error = null,
        )
    }

    private fun schedule_availability_check() {
        availability_job?.cancel()
        val snapshot = _state.value
        if (!snapshot.local_part_valid || snapshot.same_as_current) return

        val local_part = snapshot.local_part
        val domain = snapshot.domain

        availability_job = viewModelScope.launch {
            delay(availability_debounce_ms)
            _state.value = _state.value.copy(
                checking = true,
                availability_check_failed = false,
                consumes_alias = false,
                is_available = null,
            )

            val probe = try {
                val response = primary_address_api.check_availability(
                    PrimaryAddressAvailabilityRequest(
                        local_part = local_part,
                        domain = domain,
                    ),
                )
                Result.success(response.available to response.consumes_alias)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Result.failure(failure)
            }

            val latest = _state.value
            if (latest.local_part != local_part || latest.domain != domain) return@launch
            _state.value = latest.copy(
                checking = false,
                is_available = probe.getOrNull()?.first,
                availability_check_failed = probe.isFailure,
                consumes_alias = probe.getOrNull()?.second == true,
            )
            if (latest.is_name_fixed && probe.getOrNull()?.first == false) load_eligibility()
        }
    }

    fun start_change() {
        val snapshot = _state.value
        if (snapshot.busy || snapshot.password.isBlank()) return

        _state.value = snapshot.copy(busy = true, error = null)
        val owner_id = session_key_store.get_user_id()
        viewModelScope.launch {
            val result = runCatching {
                val password_hash = withContext(Dispatchers.Default) {
                    auth_repository.derive_password_hash_b64(snapshot.password)
                }
                    ?: throw IllegalStateException("password_hash_unavailable")
                primary_address_api.start(
                    PrimaryAddressStartRequest(
                        new_local_part = snapshot.local_part,
                        new_domain = snapshot.domain,
                        password_hash = password_hash,
                    ),
                )
            }

            result.onSuccess { response ->
                val pending = pending_primary_address_change(
                    current_address = snapshot.current_address,
                    local_part = snapshot.local_part,
                    domain = snapshot.domain,
                    expires_at_ms = parse_pending_expiry(response.expires_at, pending_store.now()),
                )
                val saved = session_key_store.get_user_id() == owner_id &&
                    snapshot.current_address.isNotBlank()
                if (saved) pending_store.write(owner_id, pending)
                _state.value = _state.value.copy(
                    busy = false,
                    password = "",
                    code = "",
                    code_locked = false,
                    step = PrimaryAddressStep.CODE,
                    pending_address = if (saved) pending.new_address else "",
                )
                start_resend_countdown()
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                _state.value = _state.value.copy(
                    busy = false,
                    password = "",
                    error = request_error_message(throwable, resend = false),
                )
                if (throwable is ApiError.ForbiddenError ||
                    throwable is ApiError.PlanLimitExceeded ||
                    (throwable is ApiError.Conflict && snapshot.has_free_move)
                ) {
                    load_eligibility()
                }
            }
        }
    }

    private fun request_error_message(throwable: Throwable, resend: Boolean): String = when (throwable) {
        is ApiError.InvalidCredentials ->
            context.getString(R.string.address_change_password_wrong)
        is ApiError.PlanLimitExceeded ->
            context.getString(R.string.address_change_locked_plan)
        is ApiError.ForbiddenError ->
            context.getString(R.string.address_change_not_available)
        is ApiError.Conflict ->
            context.getString(R.string.address_change_taken_now)
        is ApiError.RateLimited -> if (resend) {
            context.getString(R.string.address_change_resend_too_soon)
        } else {
            context.getString(R.string.address_change_too_many_requests)
        }
        is ApiError.NotFoundError ->
            context.getString(R.string.address_change_code_expired)
        is ApiError.ValidationError ->
            context.getString(R.string.address_change_invalid_address)
        is ApiError.ServerError -> if (throwable.code == 503) {
            context.getString(R.string.address_change_send_failed)
        } else {
            context.getString(R.string.address_change_failed)
        }
        else -> localized_api_error(
            context,
            throwable,
            context.getString(R.string.address_change_failed),
        )
    }

    private fun start_resend_countdown() {
        resend_job?.cancel()
        _state.value = _state.value.copy(resend_seconds = resend_cooldown_seconds)
        resend_job = viewModelScope.launch {
            while (_state.value.resend_seconds > 0) {
                delay(1000L)
                _state.value = _state.value.copy(
                    resend_seconds = (_state.value.resend_seconds - 1).coerceAtLeast(0),
                )
            }
        }
    }

    fun resend_code() {
        val snapshot = _state.value
        if (!snapshot.can_resend_code) return

        _state.value = snapshot.copy(busy = true, error = null, status = null)
        viewModelScope.launch {
            runCatching { primary_address_api.resend() }
                .onSuccess { response ->
                    val account = session_key_store.get_user_id()
                    pending_store.read(account)?.let { pending ->
                        pending_store.write(
                            account,
                            pending.copy(
                                expires_at_ms = parse_pending_expiry(response.expires_at, pending_store.now()),
                            ),
                        )
                    }
                    _state.value = _state.value.copy(
                        busy = false,
                        code = "",
                        status = context.getString(R.string.address_change_code_resent),
                    )
                    start_resend_countdown()
                }
                .onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    if (throwable is ApiError.NotFoundError) clear_pending(session_key_store.get_user_id())
                    _state.value = _state.value.copy(
                        busy = false,
                        error = request_error_message(throwable, resend = true),
                    )
                }
        }
    }

    fun confirm_change(display_name: String, on_changed: (String) -> Unit) {
        val snapshot = _state.value
        if (!snapshot.can_submit_code) return

        val normalized_current = snapshot.current_address.trim().lowercase(Locale.ROOT)
        val at = normalized_current.lastIndexOf('@')
        if (at <= 0 || at == normalized_current.length - 1) {
            _state.value = snapshot.copy(
                error = context.getString(R.string.address_change_failed),
            )
            return
        }
        val retained_local_part = normalized_current.substring(0, at)
        val retained_domain = normalized_current.substring(at + 1)

        _state.value = snapshot.copy(busy = true, error = null)
        val owner_id = session_key_store.get_user_id()
        change_owner_id = owner_id
        viewModelScope.launch {
            val result = runCatching {
                val (encrypted_local_part, local_part_nonce) =
                    encrypt_alias_field_with(session_key_store, retained_local_part)

                primary_address_api.confirm(
                    PrimaryAddressConfirmRequest(
                        code = snapshot.code,
                        new_user_hash = CryptoNative.hash_email(snapshot.new_address),
                        retained_encrypted_local_part = encrypted_local_part,
                        retained_local_part_nonce = local_part_nonce,
                        retained_routing_address_hash = compute_routing_address_hash_for(
                            retained_local_part,
                            retained_domain,
                        ),
                    ),
                )
            }

            result.onSuccess { response ->
                val confirmed_address = response.new_address.takeIf {
                    routing_form(it) == routing_form(snapshot.new_address)
                } ?: settled_new_address(snapshot.new_address)?.current_address

                if (confirmed_address == null) {
                    _state.value = _state.value.copy(
                        busy = false,
                        status = null,
                        error = context.getString(R.string.address_change_failed),
                    )

                    return@onSuccess
                }

                apply_confirmed_change(
                    owner_id = owner_id,
                    new_address = confirmed_address,
                    retained_address = snapshot.current_address,
                    next_change_available_at = response.next_change_available_at,
                    display_name = display_name,
                    on_changed = on_changed,
                )
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable

                val settled = if (is_indeterminate_failure(throwable)) {
                    settled_new_address(snapshot.new_address)
                } else {
                    null
                }

                if (settled != null) {
                    apply_confirmed_change(
                        owner_id = owner_id,
                        new_address = settled.current_address,
                        retained_address = snapshot.current_address,
                        next_change_available_at = settled.next_change_available_at,
                        display_name = display_name,
                        on_changed = on_changed,
                    )

                    return@onFailure
                }

                if (throwable is ApiError.NotFoundError) clear_pending(owner_id)
                _state.value = _state.value.copy(
                    busy = false,
                    status = null,
                    code_locked = throwable is ApiError.RateLimited,
                    error = confirm_error_message(throwable),
                )
            }
        }
    }

    private var change_owner_id: String? = null

    fun retry_republish(display_name: String) {
        val snapshot = _state.value

        if (!snapshot.key_retry_available || snapshot.busy) return
        if (snapshot.republish_address.isBlank()) return

        viewModelScope.launch {
            _state.value = _state.value.copy(
                busy = true,
                status = context.getString(R.string.address_change_updating_key),
            )

            val republished = runCatching {
                withTimeout(republish_timeout_ms) {
                    auth_repository.add_address_to_identity_key(
                        change_owner_id,
                        snapshot.republish_address,
                        display_name,
                    )
                }
            }

            republished.exceptionOrNull()?.let { throwable ->
                if (throwable is CancellationException &&
                    throwable !is TimeoutCancellationException
                ) {
                    throw throwable
                }
            }

            val done = republished.getOrDefault(false)
            _state.value = _state.value.copy(
                busy = false,
                key_retry_available = !done,
                status = if (done) {
                    null
                } else {
                    context.getString(R.string.address_change_done_partial)
                },
            )
        }
    }

    private fun is_indeterminate_failure(throwable: Throwable): Boolean = when (throwable) {
        is ApiError.InvalidCredentials,
        is ApiError.RateLimited,
        is ApiError.Conflict,
        is ApiError.PlanLimitExceeded,
        is ApiError.ForbiddenError,
        is ApiError.ValidationError,
        -> false
        else -> true
    }

    private suspend fun settled_new_address(
        new_address: String,
    ): PrimaryAddressEligibilityResponse? {
        val settled = runCatching { primary_address_api.get_eligibility() }.getOrNull()
            ?: return null

        return settled.takeIf {
            routing_form(it.current_address) == routing_form(new_address)
        }
    }

    private suspend fun apply_confirmed_change(
        owner_id: String?,
        new_address: String,
        retained_address: String,
        next_change_available_at: String?,
        display_name: String,
        on_changed: (String) -> Unit,
    ) {
        pending_store.clear(owner_id)
        _state.value = _state.value.copy(pending_address = "")
        if (session_key_store.get_user_id() != owner_id) {
            _state.value = _state.value.copy(busy = false, code = "", status = null, error = null)
            return
        }
        session_key_store.put_user_email(new_address)
        _state.value = _state.value.copy(
            code = "",
            status = context.getString(R.string.address_change_updating_key),
        )

        var republished = false
        val follow_up = runCatching {
            withTimeout(republish_timeout_ms) {
                republished = auth_repository.add_address_to_identity_key(
                    owner_id,
                    new_address,
                    display_name,
                )
                auth_repository.refresh_profile()
            }
        }

        follow_up.exceptionOrNull()?.let { throwable ->
            if (throwable is CancellationException &&
                throwable !is TimeoutCancellationException
            ) {
                throw throwable
            }
        }

        auth_repository.refresh_session_snapshot()
        primary_address_eligibility_cache.memo.clear()
        val was_free_move = _state.value.is_free_move
        _state.value = _state.value.copy(
            busy = false,
            error = null,
            status = if (republished) {
                null
            } else {
                context.getString(R.string.address_change_done_partial)
            },
            key_retry_available = !republished,
            eligible = false,
            new_domain_move = null,
            completed_free_move = was_free_move,
            next_change_available_at = next_change_available_at
                ?: _state.value.next_change_available_at.takeUnless { was_free_move },
            final_address = _state.value.new_address.takeIf {
                routing_form(it) == routing_form(new_address)
            } ?: new_address,
            republish_address = new_address,
            retained_address = retained_address,
            step = PrimaryAddressStep.DONE,
        )
        on_changed(new_address)
    }

    private fun routing_form(address: String): String {
        val normalized = address.trim().lowercase(Locale.ROOT)
        val at = normalized.lastIndexOf('@')

        if (at <= 0) return normalized

        return normalized.substring(0, at).replace(".", "") +
            normalized.substring(at)
    }

    private fun confirm_error_message(throwable: Throwable): String = when (throwable) {
        is ApiError.InvalidCredentials ->
            context.getString(R.string.address_change_code_invalid)
        is ApiError.RateLimited ->
            context.getString(R.string.address_change_code_too_many)
        is ApiError.NotFoundError ->
            context.getString(R.string.address_change_code_expired)
        is ApiError.Conflict ->
            context.getString(R.string.address_change_taken_now)
        is ApiError.PlanLimitExceeded ->
            context.getString(R.string.address_change_locked_plan)
        is ApiError.ForbiddenError ->
            context.getString(R.string.address_change_not_available)
        is ApiError.ValidationError ->
            context.getString(R.string.address_change_invalid_address)
        else -> localized_api_error(
            context,
            throwable,
            context.getString(R.string.address_change_failed),
        )
    }
}
