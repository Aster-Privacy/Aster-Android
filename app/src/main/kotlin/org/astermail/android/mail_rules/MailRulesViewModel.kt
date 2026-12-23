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

package org.astermail.android.mail_rules

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.CreateRuleRequest
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.api.mail_rules.RuleRun
import org.astermail.android.api.mail_rules.UpdateRuleRequest
import org.astermail.android.ui.settings.mail_rules.rule_is_advanced
import org.astermail.android.R

data class MailRulesUiState(
    val rules: List<MailRule> = emptyList(),
    val is_loading: Boolean = true,
    val is_refreshing: Boolean = false,
    @StringRes val error: Int? = null,
    val last_saved_id: String? = null,
    val running_rule_id: String? = null,
    val runs: Map<String, RuleRun> = emptyMap(),
    val held: org.astermail.android.guard.guard_held_notice? = null,
    val local_passes: Map<String, LocalApplyPass> = emptyMap(),
    val applied_counts: Map<String, Long> = emptyMap(),
)

private const val RULE_FROM_SCRIPT_CODE = "RULE_FROM_SCRIPT"

private class PendingSwitch(var desired: Boolean, var confirmed: Boolean)

@HiltViewModel
class MailRulesViewModel @Inject constructor(
    private val api: MailRulesApi,
    private val local_apply: MailRulesLocalApply? = null,
    shared_runs: MailRuleRuns? = null,
) : ViewModel() {

    private val run_tracker: RuleRunTracker = shared_runs?.tracker
        ?: RuleRunTracker(scope = viewModelScope, fetch = { rule_id -> api.get_run(rule_id) })

    private val _state = MutableStateFlow(MailRulesUiState())
    val state: StateFlow<MailRulesUiState> = _state.asStateFlow()

    private val pending_switches = mutableMapOf<String, PendingSwitch>()
    private val switch_history = RuleSwitchHistory()

    init {
        _state.update {
            it.copy(runs = run_tracker.runs.value, running_rule_id = run_tracker.starting.value)
        }
        viewModelScope.launch {
            var previous = run_tracker.runs.value
            run_tracker.runs.collect { runs ->
                val finished = finished_rule_runs(previous, runs)
                previous = runs
                _state.update { it.copy(runs = runs) }
                if (finished.isNotEmpty()) load(force_refresh = true, quiet = true)
            }
        }
        viewModelScope.launch {
            run_tracker.starting.collect { id -> _state.update { it.copy(running_rule_id = id) } }
        }
        local_apply?.let { local ->
            viewModelScope.launch {
                local.passes.collect { passes -> _state.update { it.copy(local_passes = passes) } }
            }
            viewModelScope.launch {
                local.applied_counts.collect { counts -> _state.update { it.copy(applied_counts = counts) } }
            }
        }
    }

    fun load(force_refresh: Boolean = false, quiet: Boolean = false) {
        viewModelScope.launch {
            if (force_refresh && !quiet && _state.value.rules.isEmpty()) {
                _state.value = _state.value.copy(is_loading = true, is_refreshing = true, error = null)
            } else if (force_refresh) {
                _state.value = _state.value.copy(is_refreshing = true, error = null)
            } else if (_state.value.rules.isEmpty()) {
                _state.value = _state.value.copy(is_loading = true, error = null)
            }
            try {
                val rules = fetch_rules()
                _state.value = _state.value.copy(
                    rules = rules,
                    is_loading = false,
                    is_refreshing = false,
                    error = null,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    is_refreshing = false,
                    error = R.string.rules_error_load,
                )
            }
        }
    }

    fun create_rule(
        name: String,
        color: String,
        enabled: Boolean,
        match_mode: MatchMode,
        conditions: List<Condition>,
        actions: List<Action>,
        run_on_existing: Boolean = false,
        on_done: (String?) -> Unit = {},
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(held = null)
            try {
                val response = api.create(
                    CreateRuleRequest(
                        name = name,
                        color = color,
                        enabled = enabled,
                        match_mode = match_mode,
                        conditions = conditions,
                        actions = actions,
                        run_on_existing = run_on_existing,
                    ),
                )
                load()
                _state.value = _state.value.copy(last_saved_id = response.id)
                on_done(response.id)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                _state.value = if (held != null) {
                    _state.value.copy(held = held, error = null)
                } else {
                    _state.value.copy(error = rule_save_error(t))
                }
                on_done(null)
            }
        }
    }

    fun update_rule(
        rule_id: String,
        name: String? = null,
        color: String? = null,
        enabled: Boolean? = null,
        match_mode: MatchMode? = null,
        conditions: List<Condition>? = null,
        actions: List<Action>? = null,
        on_done: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(held = null)
            try {
                val started = switch_history.request_started()
                val updated = api.update(
                    rule_id,
                    UpdateRuleRequest(
                        name = name,
                        color = color,
                        enabled = enabled,
                        match_mode = match_mode,
                        conditions = conditions,
                        actions = actions,
                    ),
                )
                val current = with_current_switch(updated, started)
                if (rule_id !in pending_switches) switch_history.switch_saved(rule_id, current.enabled)
                _state.value = _state.value.copy(
                    rules = _state.value.rules.map { if (it.id == rule_id) current else it },
                )
                on_done(true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                _state.value = if (held != null) {
                    _state.value.copy(held = held, error = null)
                } else {
                    _state.value.copy(error = rule_save_error(t))
                }
                on_done(false)
            }
        }
    }

    fun delete_rule(rule_id: String, on_done: (Boolean) -> Unit = {}) {
        val original = _state.value.rules
        _state.value = _state.value.copy(rules = original.filter { it.id != rule_id })
        viewModelScope.launch {
            try {
                api.delete(rule_id)
                on_done(true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                val restored = with_restored_rule(original, rule_id)
                _state.value = if (held != null) {
                    _state.value.copy(rules = restored, held = held, error = null)
                } else {
                    _state.value.copy(rules = restored, error = R.string.rules_error_delete)
                }
                on_done(false)
            }
        }
    }

    fun clear_held() {
        _state.value = _state.value.copy(held = null)
    }

    fun set_enabled(rule_id: String, enabled: Boolean) {
        pending_switches[rule_id]?.let { active ->
            active.desired = enabled
            show_enabled(rule_id, enabled)
            return
        }
        val rule = _state.value.rules.firstOrNull { it.id == rule_id } ?: return
        if (rule.enabled == enabled) return
        val pending = PendingSwitch(desired = enabled, confirmed = rule.enabled)
        pending_switches[rule_id] = pending
        _state.value = _state.value.copy(held = null, error = null)
        show_enabled(rule_id, enabled)
        viewModelScope.launch {
            val failure = send_switch(rule_id, pending)
            pending_switches.remove(rule_id)
            show_enabled(rule_id, pending.confirmed)
            if (failure != null) {
                _state.value = _state.value.copy(error = failure)
                reload_quietly()
            }
        }
    }

    @StringRes
    private suspend fun send_switch(rule_id: String, pending: PendingSwitch): Int? {
        while (pending.desired != pending.confirmed) {
            val target = pending.desired
            try {
                val saved = api.update(rule_id, UpdateRuleRequest(enabled = target))
                pending.confirmed = saved.enabled
                switch_history.switch_saved(rule_id, saved.enabled)
                _state.value = _state.value.copy(
                    rules = with_pending_switches(
                        _state.value.rules.map { if (it.id == rule_id) saved else it },
                    ),
                )
                if (saved.enabled != target) return R.string.rules_save_failed
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t) ?: return switch_error(t)
                _state.value = _state.value.copy(held = held, error = null)
                if (pending.desired == target) return null
            }
        }
        return null
    }

    @StringRes
    private fun switch_error(t: Throwable): Int = when {
        t is ApiError.Conflict && t.code == RULE_FROM_SCRIPT_CODE -> R.string.rules_toggle_from_script
        t is ApiError.NetworkError || t is java.io.IOException -> R.string.error_no_connection
        else -> rule_save_error(t)
    }

    private suspend fun reload_quietly() {
        try {
            val rules = fetch_rules()
            _state.value = _state.value.copy(rules = rules)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
        }
    }

    private suspend fun fetch_rules(): List<MailRule> {
        val started = switch_history.request_started()
        val reply = api.list().rules
        if (!switch_history.accept_list(started)) return _state.value.rules
        return reply.map { with_current_switch(it, started) }
    }

    private fun with_current_switch(rule: MailRule, started: Long): MailRule {
        val enabled = pending_switches[rule.id]?.desired
            ?: switch_history.position(rule.id, rule.enabled, started)
        return rule.copy(enabled = enabled)
    }

    private fun show_enabled(rule_id: String, enabled: Boolean) {
        _state.value = _state.value.copy(
            rules = _state.value.rules.map { if (it.id == rule_id) it.copy(enabled = enabled) else it },
        )
    }

    private fun with_pending_switches(rules: List<MailRule>): List<MailRule> =
        rules.map { rule -> pending_switches[rule.id]?.let { rule.copy(enabled = it.desired) } ?: rule }

    private fun with_restored_rule(original: List<MailRule>, rule_id: String): List<MailRule> {
        val index = original.indexOfFirst { it.id == rule_id }
        if (index < 0) return _state.value.rules
        val rules = _state.value.rules.filter { it.id != rule_id }.toMutableList()
        val after = original.drop(index + 1).map { it.id }.toSet()
        val position = rules.indexOfFirst { it.id in after }
        rules.add(if (position < 0) rules.size else position, original[index])
        return with_pending_switches(rules)
    }

    private fun with_original_order(original: List<MailRule>): List<MailRule> {
        val positions = original.withIndex().associate { (index, rule) -> rule.id to index }
        return _state.value.rules.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
    }

    fun duplicate_rule(rule_id: String, copy_suffix: String) {
        val rule = _state.value.rules.firstOrNull { it.id == rule_id } ?: return
        if (rule_is_advanced(rule)) return
        create_rule(
            name = "${rule.name} $copy_suffix",
            color = rule.color,
            enabled = rule.enabled,
            match_mode = rule.match_mode,
            conditions = rule.conditions,
            actions = rule.actions,
        )
    }

    fun run_on_existing(rule_id: String) {
        if (_state.value.running_rule_id != null) return
        if (!run_tracker.try_begin(rule_id)) return
        _state.value = _state.value.copy(running_rule_id = rule_id)
        val rule = _state.value.rules.firstOrNull { it.id == rule_id }
        run_tracker.scope.launch {
            try {
                val run = api.run_on_existing(rule_id)
                finish_start(rule_id)
                if (run != null) {
                    store_run(run)
                    if (run.is_active) run_tracker.poll(rule_id)
                }
                start_local_pass(rule)
            } catch (t: kotlinx.coroutines.CancellationException) {
                finish_start(rule_id)
                throw t
            } catch (t: Throwable) {
                val active = if (t is ApiError.Conflict) fetch_active_run(rule_id) else null
                finish_start(rule_id)
                if (active != null) {
                    store_run(active)
                    run_tracker.poll(rule_id)
                    start_local_pass(rule)
                } else {
                    _state.update { it.copy(error = R.string.rules_error_run) }
                }
            }
        }
    }

    private fun finish_start(rule_id: String) {
        run_tracker.end(rule_id)
        _state.update { if (it.running_rule_id == rule_id) it.copy(running_rule_id = null) else it }
    }

    private suspend fun fetch_active_run(rule_id: String): RuleRun? = try {
        api.get_run(rule_id)?.takeIf { it.is_active }
    } catch (t: kotlinx.coroutines.CancellationException) {
        throw t
    } catch (t: Throwable) {
        null
    }

    private fun start_local_pass(rule: MailRule?) {
        val local = local_apply ?: return
        local.start(rule ?: return)
    }

    private fun store_run(run: RuleRun) {
        run_tracker.store(run)
        _state.update { it.copy(runs = it.runs + (run.rule_id to run)) }
    }

    fun reorder(from_index: Int, to_index: Int) {
        val current = _state.value.rules.toMutableList()
        if (from_index !in current.indices || to_index !in current.indices) return
        val item = current.removeAt(from_index)
        current.add(to_index, item)
        val original = _state.value.rules
        _state.value = _state.value.copy(rules = current)
        viewModelScope.launch {
            try {
                api.reorder(current.map { it.id })
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    rules = with_original_order(original),
                    error = R.string.rules_error_reorder,
                )
            }
        }
    }

    @StringRes
    private fun rule_save_error(t: Throwable): Int =
        if (t is ApiError.PlanLimitExceeded) R.string.error_plan_limit_reached else R.string.rules_save_failed

    fun clear_error() {
        _state.value = _state.value.copy(error = null)
    }
}

