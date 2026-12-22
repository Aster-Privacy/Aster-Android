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

package org.astermail.android.mail_rules.sieve

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail_rules.CreateRuleRequest
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MailRuleScriptApi
import org.astermail.android.api.mail_rules.SaveRuleScriptRequest
import org.astermail.android.api.mail_rules.StoredRuleScript
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.guard.guard_held_notice
import org.astermail.android.guard.guard_held_of
import org.astermail.android.storage.SessionKeyStore

enum class RuleScriptStatus { LOADING, UNAVAILABLE, FAILED, READY }

enum class RuleScriptOutcome { SAVED, HELD, CHANGED, PLAN_LIMIT, TOO_LARGE, TOO_MANY_SAVES, FAILED }

data class LoadedRuleScript(val stored: StoredRuleScript, val text: RuleScriptText?)

data class RuleScriptUiState(
    val status: RuleScriptStatus = RuleScriptStatus.LOADING,
    val script: LoadedRuleScript? = null,
    val is_saving: Boolean = false,
    val held: guard_held_notice? = null,
)

@HiltViewModel
class RuleScriptViewModel @Inject constructor(
    private val api: MailRuleScriptApi,
    private val session_keys: SessionKeyStore,
) : ViewModel() {
    private val _state = MutableStateFlow(RuleScriptUiState())
    val state: StateFlow<RuleScriptUiState> = _state.asStateFlow()

    private var generation = 0
    private var pending_export: String? = null

    fun prepare_export(text: String) {
        pending_export = text
    }

    fun take_export(): String? = pending_export.also { pending_export = null }

    fun load() {
        viewModelScope.launch { reload() }
    }

    fun clear_held() {
        _state.update { it.copy(held = null) }
    }

    private suspend fun reload() {
        generation += 1
        val current = generation
        var status = RuleScriptStatus.READY
        var script: LoadedRuleScript? = null
        try {
            script = withContext(Dispatchers.IO) {
                api.get_script()?.let { LoadedRuleScript(it, open_text(it)) }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            status = if (t is ApiError.NotFoundError) RuleScriptStatus.UNAVAILABLE else RuleScriptStatus.FAILED
        }
        if (generation != current) return
        _state.update {
            if (status == RuleScriptStatus.FAILED && it.status == RuleScriptStatus.READY) {
                it
            } else {
                it.copy(status = status, script = script)
            }
        }
    }

    private fun open_text(stored: StoredRuleScript): RuleScriptText? {
        val keys = StorageWriteKey.read_keys(session_keys)
        return try {
            open_rule_script(SealedRuleScript(stored.encrypted_source, stored.source_nonce), keys)
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private suspend fun seal(text: RuleScriptText): SealedRuleScript {
        val key = StorageKeyGate.await_write_key(session_keys)
        return try {
            seal_rule_script(text, key)
        } finally {
            key.fill(0)
        }
    }

    fun save(
        text: RuleScriptText,
        enabled: Boolean,
        rules: List<CreateRuleRequest>,
        on_done: (RuleScriptOutcome) -> Unit = {},
    ) = send(on_done) { put(seal(text), enabled, rules) }

    fun turn_off(live_rules: List<MailRule>, on_done: (RuleScriptOutcome) -> Unit = {}) {
        val stored = _state.value.script?.stored
        if (stored == null) {
            on_done(RuleScriptOutcome.FAILED)
            return
        }
        send(on_done) {
            put(
                SealedRuleScript(stored.encrypted_source, stored.source_nonce),
                false,
                live_rules.filter { it.actions.isNotEmpty() }.map {
                    CreateRuleRequest(
                        name = it.name,
                        color = it.color,
                        enabled = false,
                        match_mode = it.match_mode,
                        conditions = it.conditions,
                        actions = it.actions,
                    )
                },
            )
        }
    }

    fun remove(on_done: (RuleScriptOutcome) -> Unit = {}) {
        val revision = _state.value.script?.stored?.revision
        if (revision == null) {
            on_done(RuleScriptOutcome.FAILED)
            return
        }
        send(on_done) {
            try {
                api.delete_script(revision)
            } catch (_: ApiError.NotFoundError) {
                Unit
            }
        }
    }

    private suspend fun put(sealed: SealedRuleScript, enabled: Boolean, rules: List<CreateRuleRequest>) {
        val request = SaveRuleScriptRequest(
            base_revision = _state.value.script?.stored?.revision,
            encrypted_source = sealed.encrypted_source,
            source_nonce = sealed.source_nonce,
            enabled = enabled,
            rules = rules,
        )
        if (utf8_length(Json.encodeToString(request)) > SieveLimits.BODY_BYTES) throw RuleScriptTooLarge()
        api.save_script(request)
    }

    private fun send(on_done: (RuleScriptOutcome) -> Unit, request: suspend () -> Unit) {
        if (_state.value.is_saving) return
        _state.update { it.copy(is_saving = true, held = null) }
        viewModelScope.launch {
            var outcome = RuleScriptOutcome.SAVED
            var held: guard_held_notice? = null
            try {
                withContext(Dispatchers.IO) { request() }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                held = guard_held_of(t)
                outcome = if (held != null) RuleScriptOutcome.HELD else outcome_of(t)
            }
            if (outcome in setOf(RuleScriptOutcome.SAVED, RuleScriptOutcome.HELD, RuleScriptOutcome.CHANGED)) {
                reload()
            }
            _state.update { it.copy(is_saving = false, held = held) }
            on_done(outcome)
        }
    }

    private fun outcome_of(t: Throwable): RuleScriptOutcome = when {
        t is RuleScriptTooLarge -> RuleScriptOutcome.TOO_LARGE
        t is ApiError.Conflict && t.code == "SCRIPT_CHANGED" -> RuleScriptOutcome.CHANGED
        t is ApiError.PlanLimitExceeded -> RuleScriptOutcome.PLAN_LIMIT
        t is ApiError.RateLimited -> RuleScriptOutcome.TOO_MANY_SAVES
        else -> RuleScriptOutcome.FAILED
    }
}
