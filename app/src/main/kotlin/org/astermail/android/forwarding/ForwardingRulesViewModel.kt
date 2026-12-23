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

package org.astermail.android.forwarding

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.autoforward.AutoForwardApi
import org.astermail.android.api.autoforward.CreateForwardingRuleRequest
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.api.autoforward.ResendForwardingConfirmationRequest
import org.astermail.android.api.autoforward.ToggleForwardingRuleRequest
import org.astermail.android.api.autoforward.clean_forwarding_addresses
import org.astermail.android.auth.AuthRepository
import org.astermail.android.guard.guard_held_notice
import org.astermail.android.guard.guard_held_of
import org.astermail.android.localized_api_error
import org.astermail.android.mail_rules.RuleSwitchHistory
import org.astermail.android.settings.await_settings_network
import org.astermail.android.settings.await_settings_session
import org.astermail.android.settings.load_settings_resource
import org.astermail.android.settings.settings_load_backoff_ms

data class ForwardingRulesUiState(
    val rules: List<ForwardingRule> = emptyList(),
    val is_loading: Boolean = true,
    val load_error: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val held: guard_held_notice? = null,
    val is_saving: Boolean = false,
    val is_deleting: Boolean = false,
    val resending_address: String? = null,
)

data class ForwardingRuleChange(
    val name: String,
    val addresses: List<String>,
    val keep_copy: Boolean,
    val filter: JsonObject? = null,
    val forward_all: Boolean? = null,
)

@HiltViewModel
class ForwardingRulesViewModel @Inject constructor(
    private val api: AutoForwardApi,
    private val auth_repository: AuthRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(ForwardingRulesUiState())
    val state: StateFlow<ForwardingRulesUiState> = _state.asStateFlow()

    internal var await_session_ready: suspend () -> Unit = {
        await_settings_session(
            signed_in = runCatching { auth_repository.is_signed_in }.getOrNull(),
            session_expired = runCatching { auth_repository.session_expired }.getOrNull(),
        )
        await_settings_network(context)
    }
    internal var load_backoff: List<Long> = settings_load_backoff_ms

    private class PendingSwitch(var desired: Boolean, var confirmed: Boolean)

    private class RulesReply(val rules: List<ForwardingRule>, val started: Long)

    private sealed interface SaveResult {
        class Saved(val rule: ForwardingRule) : SaveResult
        class Held(val held: guard_held_notice) : SaveResult
        class Failed(val message: String) : SaveResult
    }

    private val pending_switches = mutableMapOf<String, PendingSwitch>()
    private val switch_history = RuleSwitchHistory()
    private val deleted_ids = mutableSetOf<String>()
    private var load_job: Job? = null

    fun load(quiet: Boolean = false) {
        if (load_job?.isActive == true) return
        load_job = viewModelScope.launch {
            if (!quiet) _state.update { it.copy(is_loading = it.rules.isEmpty(), load_error = null) }
            try {
                show_rules(load_settings_resource(await_session_ready, load_backoff) { fetch_rules() }.getOrThrow())
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _state.update {
                    if (it.rules.isEmpty()) {
                        it.copy(is_loading = false, load_error = message_of(t))
                    } else {
                        it.copy(is_loading = false, error = message_of(t))
                    }
                }
            }
        }
    }

    fun set_enabled(rule_id: String, enabled: Boolean) {
        pending_switches[rule_id]?.let { active ->
            active.desired = enabled
            show_enabled(rule_id, enabled)
            return
        }
        val rule = _state.value.rules.firstOrNull { it.id == rule_id } ?: return
        if (rule.is_enabled == enabled) return
        val pending = PendingSwitch(desired = enabled, confirmed = rule.is_enabled)
        pending_switches[rule_id] = pending
        _state.update { it.copy(held = null, error = null) }
        show_enabled(rule_id, enabled)
        viewModelScope.launch {
            val failure = send_switch(rule_id, pending)
            pending_switches.remove(rule_id)
            show_enabled(rule_id, pending.confirmed)
            if (failure != null) {
                _state.update { it.copy(error = failure) }
                reload_quietly()
            } else if (pending.confirmed && rule.filter != null) {
                withContext(NonCancellable) { check_filter_kept(rule_id) }
            }
        }
    }

    fun save(rule_id: String?, change: ForwardingRuleChange, on_done: (String?) -> Unit) {
        if (_state.value.is_saving || _state.value.is_deleting) return
        val existing = rule_id?.let { id -> _state.value.rules.firstOrNull { it.id == id } }
        if (rule_id != null && existing == null) {
            load()
            return
        }
        _state.update { it.copy(is_saving = true, held = null, error = null) }
        viewModelScope.launch {
            val result = withContext(NonCancellable) { send_change(existing, change) }
            _state.update {
                it.copy(
                    is_saving = false,
                    held = (result as? SaveResult.Held)?.held,
                    error = (result as? SaveResult.Failed)?.message,
                )
            }
            ensureActive()
            if (result is SaveResult.Saved) on_done(notice_for(result.rule))
        }
    }

    fun delete(rule_id: String, on_done: () -> Unit = {}) {
        if (_state.value.is_deleting || _state.value.is_saving) return
        _state.update { it.copy(is_deleting = true, held = null, error = null) }
        viewModelScope.launch {
            try {
                api.delete_rule(rule_id)
                deleted_ids += rule_id
                _state.update { it.copy(is_deleting = false, rules = it.rules.filter { rule -> rule.id != rule_id }) }
                on_done()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val held = guard_held_of(t)
                _state.update {
                    it.copy(is_deleting = false, held = held, error = if (held == null) message_of(t) else null)
                }
            }
        }
    }

    fun resend_confirmation(rule_id: String, address: String) {
        if (_state.value.resending_address != null) return
        _state.update { it.copy(resending_address = address, error = null) }
        viewModelScope.launch {
            try {
                api.resend_confirmation(ResendForwardingConfirmationRequest(id = rule_id, address = address))
                _state.update {
                    it.copy(
                        resending_address = null,
                        notice = context.getString(R.string.forwarding_verification_resent, address),
                    )
                }
                reload_quietly()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _state.update { it.copy(resending_address = null, error = message_of(t)) }
            }
        }
    }

    fun clear_error() = _state.update { it.copy(error = null) }

    fun clear_notice() = _state.update { it.copy(notice = null) }

    private suspend fun send_switch(rule_id: String, pending: PendingSwitch): String? {
        while (pending.desired != pending.confirmed) {
            val target = pending.desired
            try {
                api.toggle_rule(ToggleForwardingRuleRequest(id = rule_id, is_enabled = target))
                pending.confirmed = target
                switch_history.switch_saved(rule_id, target)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val held = guard_held_of(t) ?: return message_of(t)
                _state.update { it.copy(held = held, error = null) }
                if (pending.desired == target) return null
            }
        }
        return null
    }

    private suspend fun send_change(existing: ForwardingRule?, change: ForwardingRuleChange): SaveResult {
        val known_ids = _state.value.takeIf { !it.is_loading && it.load_error == null }
            ?.rules?.map { it.id }?.toSet()
        val saved = try {
            if (existing == null) {
                api.create_rule(
                    CreateForwardingRuleRequest(
                        name = change.name,
                        forward_to = change.addresses,
                        keep_copy = change.keep_copy,
                        filter = change.filter,
                        forward_all = change.forward_all,
                    ),
                )
            } else {
                api.update_rule(
                    existing.update_request(
                        change.name,
                        change.addresses,
                        change.keep_copy,
                        change.filter,
                        change.forward_all,
                    ),
                )
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            guard_held_of(t)?.let { return SaveResult.Held(it) }
            val stray = if (change.filter != null && may_have_saved(t)) {
                find_unconfirmed(existing, change, known_ids)
            } else {
                null
            }
            return SaveResult.Failed(if (stray == null) message_of(t) else turn_off_message(stray))
        }
        if (is_confirmed(saved, change)) return SaveResult.Saved(saved)
        if (existing != null) {
            if (change.filter != null) return SaveResult.Failed(turn_off_message(saved.copy(id = existing.id)))
            reload_quietly()
            return SaveResult.Failed(context.getString(R.string.rules_save_failed))
        }
        if (saved.id.isNotBlank()) {
            if (remove_rule(saved.id)) return SaveResult.Failed(context.getString(R.string.rules_save_failed))
            return SaveResult.Failed(turn_off_message(saved.copy(is_enabled = true)))
        }
        val stray = find_unconfirmed(null, change, known_ids)
        return SaveResult.Failed(
            if (stray == null) context.getString(R.string.forwarding_rule_may_forward_all) else turn_off_message(stray),
        )
    }

    private fun is_confirmed(rule: ForwardingRule, change: ForwardingRuleChange): Boolean = when {
        change.filter != null -> rule.forward_all != true &&
            rule.filter?.let { is_same_forwarding_filter(change.filter, it) } == true
        change.forward_all != null -> forwarding_scope_of(rule) == ForwardingScope.All
        else -> true
    }

    private fun may_have_saved(t: Throwable): Boolean =
        t !is ApiError || t is ApiError.NetworkError || t is ApiError.ServerError || t is ApiError.UnknownError

    private suspend fun find_unconfirmed(
        existing: ForwardingRule?,
        change: ForwardingRuleChange,
        known_ids: Set<String>?,
    ): ForwardingRule? {
        val rules = reload_quietly() ?: return null
        if (existing != null) {
            return rules.firstOrNull { it.id == existing.id }
                ?.takeIf { !is_confirmed(it, change) && !is_same_setup(it, existing) }
        }
        if (known_ids == null) return null
        val addresses = address_set(change.addresses)
        return rules.firstOrNull {
            it.id !in known_ids && it.name == change.name && address_set(it.forward_to) == addresses &&
                !is_confirmed(it, change)
        }
    }

    private fun is_same_setup(rule: ForwardingRule, earlier: ForwardingRule): Boolean =
        rule.name == earlier.name &&
            address_set(rule.forward_to) == address_set(earlier.forward_to) &&
            rule.keep_copy == earlier.keep_copy &&
            rule.filter == earlier.filter &&
            rule.forward_all == earlier.forward_all &&
            rule.conditions == earlier.conditions

    private fun address_set(addresses: List<String>): Set<String> =
        clean_forwarding_addresses(addresses).map { it.lowercase() }.toSet()

    private suspend fun check_filter_kept(rule_id: String) {
        val rule = reload_quietly()?.firstOrNull { it.id == rule_id } ?: return
        if (rule.filter != null) return
        val message = turn_off_message(rule)
        _state.update { it.copy(error = message) }
    }

    private suspend fun remove_rule(rule_id: String): Boolean {
        attempt { api.delete_rule(rule_id) }
        val rules = reload_quietly() ?: return false
        if (rules.any { it.id == rule_id }) return false
        deleted_ids += rule_id
        return true
    }

    private suspend fun turn_off_message(rule: ForwardingRule): String {
        val is_off = turn_off(rule)
        return context.getString(
            if (is_off) R.string.forwarding_rule_turned_off else R.string.forwarding_rule_may_forward_all,
        )
    }

    private suspend fun turn_off(rule: ForwardingRule): Boolean {
        pending_switches[rule.id]?.desired = false
        if (rule.is_enabled) {
            attempt {
                api.toggle_rule(ToggleForwardingRuleRequest(id = rule.id, is_enabled = false))
                switch_history.switch_saved(rule.id, false)
            }
        }
        val rules = reload_quietly() ?: return !rule.is_enabled
        return rules.none { it.id == rule.id && it.is_enabled }
    }

    private suspend fun attempt(action: suspend () -> Unit) {
        try {
            action()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
        }
    }

    private suspend fun reload_quietly(): List<ForwardingRule>? = try {
        val reply = fetch_rules()
        show_rules(reply)
        reply.rules
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        null
    }

    private suspend fun fetch_rules(): RulesReply {
        val started = switch_history.request_started()
        return RulesReply(rules = api.list_rules().rules, started = started)
    }

    private fun show_rules(reply: RulesReply) {
        val rules = if (switch_history.accept_list(reply.started)) current_rules(reply) else _state.value.rules
        _state.update { it.copy(rules = rules, is_loading = false, load_error = null) }
    }

    private fun show_enabled(rule_id: String, enabled: Boolean) = _state.update { current ->
        current.copy(rules = current.rules.map { if (it.id == rule_id) it.copy(is_enabled = enabled) else it })
    }

    private fun current_rules(reply: RulesReply): List<ForwardingRule> =
        reply.rules.filter { it.id !in deleted_ids }.map { rule ->
            val enabled = pending_switches[rule.id]?.desired
                ?: switch_history.position(rule.id, rule.is_enabled, reply.started)
            rule.copy(is_enabled = enabled)
        }

    private fun notice_for(rule: ForwardingRule): String? =
        rule.pending_destinations.takeIf { it.isNotEmpty() }?.let { pending ->
            context.getString(R.string.forwarding_verification_sent, pending.joinToString(", ") { it.address })
        }

    private fun message_of(t: Throwable): String {
        val code = when (t) {
            is ApiError.Conflict -> t.code
            is ApiError.ValidationError -> t.code
            else -> null
        }
        return when {
            code == "FORWARDING_FILTER_NEWER" -> context.getString(R.string.forwarding_conditions_newer)
            code == "FORWARDING_CONDITIONS_UNREADABLE" -> context.getString(R.string.forwarding_conditions_unreadable)
            t is ApiError.ValidationError && t.messages.any { it.startsWith("regex condition") } ->
                context.getString(R.string.mail_rules_regex_invalid)
            else -> localized_api_error(context, t, context.getString(R.string.something_went_wrong))
        }
    }
}
