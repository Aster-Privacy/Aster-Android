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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

@HiltViewModel
class MailRulesViewModel @Inject constructor(
    private val api: MailRulesApi,
    private val local_apply: MailRulesLocalApply? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(MailRulesUiState())
    val state: StateFlow<MailRulesUiState> = _state.asStateFlow()

    init {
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
                val response = api.list()
                _state.value = _state.value.copy(
                    rules = response.rules,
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
                _state.value = _state.value.copy(
                    rules = _state.value.rules.map { if (it.id == rule_id) updated else it },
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
                _state.value = if (held != null) {
                    _state.value.copy(rules = original, held = held, error = null)
                } else {
                    _state.value.copy(rules = original, error = R.string.rules_error_delete)
                }
                on_done(false)
            }
        }
    }

    fun clear_held() {
        _state.value = _state.value.copy(held = null)
    }

    fun toggle_enabled(rule_id: String) {
        val rule = _state.value.rules.firstOrNull { it.id == rule_id } ?: return
        update_rule(rule_id = rule_id, enabled = !rule.enabled)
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

    private val poll_jobs = mutableMapOf<String, Job>()

    fun run_on_existing(rule_id: String) {
        if (_state.value.running_rule_id != null) return
        _state.value = _state.value.copy(running_rule_id = rule_id)
        viewModelScope.launch {
            try {
                val run = api.run_on_existing(rule_id)
                _state.value = _state.value.copy(running_rule_id = null)
                if (run != null) {
                    store_run(run)
                    if (run.is_active) start_poll(rule_id)
                }
                start_local_pass(rule_id)
            } catch (t: kotlinx.coroutines.CancellationException) {
                _state.value = _state.value.copy(running_rule_id = null)
                throw t
            } catch (t: Throwable) {
                val active = if (t is ApiError.Conflict) fetch_active_run(rule_id) else null
                if (active != null) {
                    _state.value = _state.value.copy(running_rule_id = null)
                    store_run(active)
                    start_poll(rule_id)
                    start_local_pass(rule_id)
                } else {
                    _state.value = _state.value.copy(
                        running_rule_id = null,
                        error = R.string.rules_error_run,
                    )
                }
            }
        }
    }

    private suspend fun fetch_active_run(rule_id: String): RuleRun? = try {
        api.get_run(rule_id)?.takeIf { it.is_active }
    } catch (t: kotlinx.coroutines.CancellationException) {
        throw t
    } catch (t: Throwable) {
        null
    }

    private fun start_local_pass(rule_id: String) {
        val local = local_apply ?: return
        val rule = _state.value.rules.firstOrNull { it.id == rule_id } ?: return
        local.start(rule)
    }

    private fun store_run(run: RuleRun) {
        _state.value = _state.value.copy(runs = _state.value.runs + (run.rule_id to run))
    }

    private fun start_poll(rule_id: String) {
        if (poll_jobs[rule_id]?.isActive == true) return
        poll_jobs[rule_id] = viewModelScope.launch {
            var failures = 0
            while (failures < RUN_POLL_MAX_FAILURES) {
                delay(RUN_POLL_INTERVAL_MS)
                val run = try {
                    api.get_run(rule_id)
                } catch (t: kotlinx.coroutines.CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    failures++
                    continue
                }
                failures = 0
                if (run == null) break
                store_run(run)
                if (!run.is_active) {
                    load(force_refresh = true, quiet = true)
                    break
                }
            }
            poll_jobs.remove(rule_id)
        }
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
                _state.value = _state.value.copy(rules = original, error = R.string.rules_error_reorder)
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

private const val RUN_POLL_INTERVAL_MS = 2000L
private const val RUN_POLL_MAX_FAILURES = 5
private const val RUN_POLL_MAX_POLLS = 900
