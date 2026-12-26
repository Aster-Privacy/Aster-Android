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

package org.astermail.android.family

import java.io.IOException
import java.time.OffsetDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.api.ApiError
import org.astermail.android.api.api_error_code
import org.astermail.android.api.family.FAMILY_CONSENT_CANCELLED_CODE
import org.astermail.android.api.family.FAMILY_CONSENT_CHANGED_CODE
import org.astermail.android.api.family.FAMILY_POLICY_CHANGED_CODE
import org.astermail.android.api.family.FAMILY_RULE_CHANGED_CODE
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.FamilyConsentRequest
import org.astermail.android.api.family.FamilyMemberPlanPolicy
import org.astermail.android.api.family.FamilyMemberRetention
import org.astermail.android.api.family.FamilyRetentionRule

object family_rule_states {
    const val legacy = "legacy"
    const val accepted = "accepted"
    const val declined = "declined"
}

object family_consent_states {
    const val pending = "pending"
    const val cancelled = "cancelled"
}

enum class family_answer_notice {
    offline,
    server,
    rate_limited,
    rule_changed,
    rule_settled,
    not_member,
    consent_changed,
    consent_cancelled,
    consent_settled,
    consent_accepted,
    consent_declined,
    plan_changed,
}

interface family_dismissals {
    fun read(account_id: String): Set<String>
    fun write(account_id: String, keys: Set<String>)
}

class family_memory_dismissals : family_dismissals {
    private val stored = mutableMapOf<String, Set<String>>()

    override fun read(account_id: String): Set<String> = stored[account_id].orEmpty()

    override fun write(account_id: String, keys: Set<String>) {
        stored[account_id] = keys
    }
}

data class family_answer_message(val notice: family_answer_notice, val target: String)

internal fun FamilyConsentRequest.is_open(): Boolean = status == family_consent_states.pending && !responded

internal fun FamilyConsentRequest.is_withdrawn(): Boolean = status == family_consent_states.cancelled

data class family_answers_state(
    val account_id: String? = null,
    val policy: FamilyMemberRetention? = null,
    val requests: List<FamilyConsentRequest> = emptyList(),
    val is_owner: Boolean = false,
    val is_loading: Boolean = false,
    val load_failed: Boolean = false,
    val busy_target: String? = null,
    val message: family_answer_message? = null,
    val declining_rule: FamilyRetentionRule? = null,
    val plan_policy: FamilyMemberPlanPolicy? = null,
    val dismissed_keys: Set<String> = emptySet(),
) {
    val is_child_account: Boolean
        get() = policy?.let {
            it.plan_rule != null && !it.needs_answer && it.state == family_rule_states.legacy
        } ?: false

    val shown_plan: FamilyMemberPlanPolicy?
        get() = plan_policy?.takeIf {
            !is_child_account &&
                (is_pending_change(it) || (!it.current.is_empty && it.state in answered_states))
        }

    val pending_keys: Set<String>
        get() = buildSet {
            open_rule?.let { add("rule:${it.version}") }
            shown_plan?.takeIf { is_pending_change(it) }?.let { add("plan:${it.payload_hash}") }
            shown_requests.filter { it.is_open() }.forEach { add("request:${it.id}:${it.payload_hash}") }
        }

    val has_notice: Boolean
        get() = !dismissed_keys.containsAll(pending_keys)

    val open_rule: FamilyRetentionRule?
        get() = policy?.takeIf { it.needs_answer }?.plan_rule

    val waiting_rule: FamilyRetentionRule?
        get() = policy?.takeIf {
            it.state == family_rule_states.accepted && !it.needs_answer && starts_later(it.limit_starts_at)
        }?.plan_rule

    val is_earlier_rule_waiting: Boolean
        get() = policy?.let {
            it.state == family_rule_states.accepted && it.needs_answer && starts_later(it.limit_starts_at)
        } ?: false

    val shown_rule: FamilyRetentionRule?
        get() = policy?.takeIf { it.needs_answer || it.state in answered_states }?.plan_rule

    val shown_requests: List<FamilyConsentRequest>
        get() = if (is_owner) {
            emptyList()
        } else {
            requests.filter { it.status == family_consent_states.pending || it.is_withdrawn() }
        }

    private companion object {
        val answered_states = setOf(family_rule_states.accepted, family_rule_states.declined)
    }
}

class FamilyAnswersController(
    private val api: () -> FamilyApi,
    private val current_account: () -> String?,
    private val scope: CoroutineScope,
    private val dismissals: family_dismissals = family_memory_dismissals(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class fetched<T>(val value: T?, val is_ok: Boolean)

    private val _state = MutableStateFlow(family_answers_state())
    val state: StateFlow<family_answers_state> = _state.asStateFlow()

    private val withdrawn_ids = mutableSetOf<String>()
    private var load_job: Job? = null
    private var load_again = false
    private var answer_job: Job? = null
    private var retry_job: Job? = null
    private var checked_at: Long? = null
    private var is_sending = false

    fun set_account(account_id: String?) {
        if (_state.value.account_id == account_id) return
        load_job?.cancel()
        load_job = null
        load_again = false
        answer_job?.cancel()
        answer_job = null
        retry_job?.cancel()
        retry_job = null
        checked_at = null
        is_sending = false
        withdrawn_ids.clear()
        _state.value = family_answers_state(
            account_id = account_id,
            dismissed_keys = account_id?.let { dismissals.read(it) }.orEmpty(),
        )
    }

    fun refresh_if_stale() {
        val account_id = _state.value.account_id ?: return
        if (current_account() != account_id) return
        val time = now()
        if (checked_at?.let { time - it < stale_after_ms } == true) return
        checked_at = time
        refresh()
    }

    fun dismiss_notice() {
        val account_id = _state.value.account_id ?: return
        val keys = _state.value.dismissed_keys + _state.value.pending_keys
        dismissals.write(account_id, keys)
        _state.update { it.copy(dismissed_keys = keys) }
    }

    fun refresh() {
        retry_job?.cancel()
        load_after(attempt = 0)
    }

    private fun load_after(attempt: Int) {
        val account_id = _state.value.account_id ?: return
        if (current_account() != account_id) return
        if (is_sending || load_job?.isActive == true) {
            load_again = true
            return
        }
        load_job = scope.launch {
            do {
                load_again = false
                load(account_id)
            } while (load_again && is_current(account_id))
            if (is_current(account_id) && _state.value.load_failed) retry_later(attempt)
        }
    }

    private fun retry_later(attempt: Int) {
        val wait = retry_delays_ms.getOrNull(attempt) ?: return
        retry_job?.cancel()
        retry_job = scope.launch {
            delay(wait)
            load_after(attempt + 1)
        }
    }

    fun accept_rule(rule: FamilyRetentionRule) {
        if (is_sending || !is_open_rule(rule)) return
        send_rule_answer(rule, accepted = true)
    }

    fun decline_rule(rule: FamilyRetentionRule) {
        if (is_sending || !is_open_rule(rule)) return
        _state.update { it.copy(declining_rule = rule, message = null) }
    }

    fun confirm_decline_rule() {
        val rule = _state.value.declining_rule ?: return
        if (is_sending) return
        _state.update { it.copy(declining_rule = null) }
        if (is_open_rule(rule)) send_rule_answer(rule, accepted = false)
    }

    fun cancel_decline_rule() {
        _state.update { it.copy(declining_rule = null) }
    }

    fun cancel_rule(rule: FamilyRetentionRule) {
        if (is_sending || _state.value.waiting_rule != rule) return
        send_rule_answer(rule, accepted = false)
    }

    fun answer_request(request: FamilyConsentRequest, accepted: Boolean) {
        if (is_sending || !request.is_open() || request !in _state.value.shown_requests) return
        if (accepted && read_consent_change(request) !is consent_change.lines) return
        val account_id = _state.value.account_id ?: return
        send(request.id, account_id) {
            try {
                api().answer_consent_request(request.id, accepted, request.payload_hash) {
                    current_account() == account_id
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (is_current(account_id)) settle_request_failure(request, t, account_id)
                return@send
            }
            if (!is_current(account_id)) return@send
            _state.update { current ->
                current.copy(
                    requests = current.requests.map {
                        if (it.id == request.id) it.copy(responded = true, accepted = accepted) else it
                    },
                )
            }
            load(account_id)
            if (is_current(account_id) && _state.value.shown_requests.none { it.id == request.id }) {
                tell(
                    if (accepted) family_answer_notice.consent_accepted else family_answer_notice.consent_declined,
                    request.id,
                )
            }
        }
    }

    fun dismiss_request(request: FamilyConsentRequest) {
        if (is_sending || !request.is_withdrawn() || request !in _state.value.shown_requests) return
        withdrawn_ids += request.id
        remove_request(request.id)
        _state.update { it.copy(message = it.message?.takeIf { message -> message.target != request.id }) }
    }

    fun answer_plan(shown: FamilyMemberPlanPolicy, accepted: Boolean) {
        if (is_sending || !is_pending_change(shown) || _state.value.shown_plan != shown) return
        val account_id = _state.value.account_id ?: return
        send(plan_target, account_id) {
            val answered = try {
                api().answer_plan_policy(shown.payload_hash, accepted) { current_account() == account_id }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (is_current(account_id)) settle_plan_failure(t, account_id)
                return@send
            }
            if (is_current(account_id)) _state.update { it.copy(plan_policy = answered) }
        }
    }

    private suspend fun settle_plan_failure(t: Throwable, account_id: String) {
        when {
            api_error_code(t) == FAMILY_POLICY_CHANGED_CODE -> {
                val latest = fetch { api().member_plan_policy() }
                if (!is_current(account_id)) return
                _state.update { it.copy(plan_policy = latest.value, load_failed = it.load_failed || !latest.is_ok) }
                if (latest.is_ok) tell(family_answer_notice.plan_changed, plan_target)
            }
            t is ApiError.NotFoundError -> {
                _state.update { it.copy(plan_policy = null) }
                tell(family_answer_notice.not_member, plan_target)
            }
            else -> tell(notice_of(t), plan_target)
        }
    }

    private fun send_rule_answer(rule: FamilyRetentionRule, accepted: Boolean) {
        val account_id = _state.value.account_id ?: return
        send(rule_target, account_id) {
            val answered = try {
                api().answer_retention(rule.version, accepted) { current_account() == account_id }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (is_current(account_id)) settle_rule_failure(t, account_id)
                return@send
            }
            if (is_current(account_id)) _state.update { it.copy(policy = answered) }
        }
    }

    private suspend fun settle_rule_failure(t: Throwable, account_id: String) {
        when {
            api_error_code(t) == FAMILY_RULE_CHANGED_CODE -> {
                val latest = fetch { api().member_retention() }
                if (!is_current(account_id)) return
                _state.update { it.copy(policy = latest.value, load_failed = it.load_failed || !latest.is_ok) }
                if (!latest.is_ok) return
                val notice = if (_state.value.open_rule != null) {
                    family_answer_notice.rule_changed
                } else {
                    family_answer_notice.rule_settled
                }
                tell(notice, rule_target)
            }
            t is ApiError.NotFoundError -> {
                _state.update { it.copy(policy = null) }
                tell(family_answer_notice.not_member, rule_target)
            }
            else -> tell(notice_of(t), rule_target)
        }
    }

    private suspend fun settle_request_failure(request: FamilyConsentRequest, t: Throwable, account_id: String) {
        val code = api_error_code(t)
        when {
            code == FAMILY_CONSENT_CANCELLED_CODE -> {
                withdrawn_ids += request.id
                remove_request(request.id)
                tell(family_answer_notice.consent_cancelled, request.id)
            }
            code == FAMILY_CONSENT_CHANGED_CODE || t is ApiError.NotFoundError -> {
                remove_request(request.id)
                val is_loaded = load(account_id)
                if (!is_loaded || !is_current(account_id)) return
                val is_still_open = _state.value.shown_requests.any { it.id == request.id && it.is_open() }
                val notice = if (code == FAMILY_CONSENT_CHANGED_CODE && is_still_open) {
                    family_answer_notice.consent_changed
                } else {
                    family_answer_notice.consent_settled
                }
                tell(notice, request.id)
            }
            else -> tell(notice_of(t), request.id)
        }
    }

    private fun send(target: String, account_id: String, block: suspend () -> Unit) {
        if (is_sending || current_account() != account_id) return
        is_sending = true
        if (load_job?.isActive == true) {
            load_job?.cancel()
            load_again = true
        }
        _state.update { it.copy(busy_target = target, message = null, declining_rule = null) }
        answer_job = scope.launch {
            try {
                block()
            } finally {
                if (_state.value.account_id == account_id) {
                    is_sending = false
                    _state.update { it.copy(busy_target = null) }
                }
            }
            if (load_again && is_current(account_id)) refresh()
        }
    }

    private suspend fun load(account_id: String): Boolean {
        _state.update { it.copy(is_loading = true) }
        try {
            val policy = fetch { api().member_retention() }
            val requests = fetch { api().list_consent_requests() }
            val plan = fetch { api().member_plan_policy() }
            val owner = if (requests.value.isNullOrEmpty()) {
                fetched(false, true)
            } else {
                fetch { api().list_shared_mailboxes().viewer_is_owner }
            }
            val has_requests = requests.is_ok && owner.is_ok
            if (!is_current(account_id)) return false
            _state.update { current ->
                val next = current.copy(
                    policy = if (policy.is_ok) policy.value else current.policy,
                    requests = if (has_requests) {
                        requests.value.orEmpty().filterNot { it.id in withdrawn_ids }
                    } else {
                        current.requests
                    },
                    is_owner = if (has_requests) owner.value == true else current.is_owner,
                    plan_policy = if (plan.is_ok) plan.value else current.plan_policy,
                    load_failed = !policy.is_ok || !has_requests || !plan.is_ok,
                )
                next.copy(declining_rule = next.declining_rule?.takeIf { it == next.open_rule })
            }
            return has_requests
        } finally {
            if (_state.value.account_id == account_id) _state.update { it.copy(is_loading = false) }
        }
    }

    private suspend fun <T> fetch(block: suspend () -> T): fetched<T> = try {
        fetched(block(), true)
    } catch (t: CancellationException) {
        throw t
    } catch (_: ApiError.NotFoundError) {
        fetched(null, true)
    } catch (_: Throwable) {
        fetched(null, false)
    }

    private fun remove_request(id: String) {
        _state.update { current -> current.copy(requests = current.requests.filterNot { it.id == id }) }
    }

    private fun tell(notice: family_answer_notice, target: String) {
        _state.update { it.copy(message = family_answer_message(notice, target)) }
    }

    private fun is_open_rule(rule: FamilyRetentionRule): Boolean = _state.value.open_rule == rule

    private fun is_current(account_id: String): Boolean =
        _state.value.account_id == account_id && current_account() == account_id

    private fun notice_of(t: Throwable): family_answer_notice = when (t) {
        is ApiError.NetworkError, is IOException -> family_answer_notice.offline
        is ApiError.RateLimited -> family_answer_notice.rate_limited
        else -> family_answer_notice.server
    }

    companion object {
        const val rule_target = "rule"
        const val plan_target = "plan"
        private const val stale_after_ms = 15 * 60 * 1000L
        private val retry_delays_ms = listOf(5_000L, 30_000L, 120_000L)
    }
}

private fun starts_later(value: String?): Boolean =
    value != null && runCatching { OffsetDateTime.parse(value).isAfter(OffsetDateTime.now()) }.getOrDefault(false)
