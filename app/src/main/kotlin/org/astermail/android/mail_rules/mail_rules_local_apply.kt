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

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.api.mail_rules.APPLY_TO_ITEMS_MAX_IDS
import org.astermail.android.api.mail_rules.ApplyToItemsResponse
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.SEALED_ITEMS_MAX_LIMIT
import org.astermail.android.api.mail_rules.SealedItemsResponse
import org.astermail.android.api.mail_rules.SealedRuleItem
import org.astermail.android.mail.ratchet.MinimumHandshakeSwitch
import org.json.JSONObject

private const val LOCAL_APPLY_ATTEMPTS = 4

enum class LocalApplyStatus { RUNNING, COMPLETED, CANCELED, FAILED, UNSUPPORTED }

data class LocalApplyPass(
    val rule_id: String,
    val status: LocalApplyStatus,
    val checked: Long = 0,
    val total: Long? = null,
    val matched: Long = 0,
    val applied: Long = 0,
    val unreadable: Long = 0,
    val cursor: String? = null,
    val started_at: Long = 0,
    val updated_at: Long = 0,
)

interface LocalApplyStore {
    fun load(account_id: String): String?
    fun save(account_id: String, value: String?)
}

interface LocalApplyBackend {
    suspend fun fetch_page(cursor: String?, limit: Int): SealedItemsResponse
    suspend fun apply_to_items(rule_id: String, ids: List<String>): ApplyToItemsResponse
    suspend fun decrypt(item: SealedRuleItem): LocalRuleInput?
    suspend fun load_rule(rule_id: String): MailRule?
}

internal fun rule_received_at(
    item: SealedRuleItem,
    minimum_active: Boolean = MinimumHandshakeSwitch.active,
): String? = if (minimum_active) item.created_at else item.message_ts

internal suspend fun fill_received_times(
    page: SealedItemsResponse,
    minimum_active: Boolean = MinimumHandshakeSwitch.active,
    received_times_for: suspend (List<String>) -> Map<String, String>,
): SealedItemsResponse {
    if (!minimum_active) return page
    val missing = page.items.filter { it.created_at.isNullOrBlank() }.map { it.id }
    if (missing.isEmpty()) return page
    val received_times = missing.chunked(SEALED_ITEMS_MAX_LIMIT)
        .fold(emptyMap<String, String>()) { known, ids -> known + received_times_for(ids) }
    return page.copy(
        items = page.items.map { item ->
            if (item.created_at.isNullOrBlank()) item.copy(created_at = received_times[item.id]) else item
        },
    )
}

internal fun encode_local_passes(passes: Collection<LocalApplyPass>): String {
    val root = JSONObject()
    for (pass in passes) {
        root.put(
            pass.rule_id,
            JSONObject()
                .put("rule_id", pass.rule_id)
                .put("status", pass.status.name.lowercase(Locale.ROOT))
                .put("checked", pass.checked)
                .put("total", pass.total ?: JSONObject.NULL)
                .put("matched", pass.matched)
                .put("applied", pass.applied)
                .put("unreadable", pass.unreadable)
                .put("cursor", pass.cursor ?: JSONObject.NULL)
                .put("started_at", pass.started_at)
                .put("updated_at", pass.updated_at),
        )
    }
    return root.toString()
}

internal fun decode_local_passes(raw: String?): Map<String, LocalApplyPass> {
    if (raw.isNullOrBlank()) return emptyMap()
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
    val result = LinkedHashMap<String, LocalApplyPass>()
    for (key in root.keys()) {
        val record = root.optJSONObject(key) ?: continue
        val status = LocalApplyStatus.entries.firstOrNull {
            it.name.equals(record.optString("status"), ignoreCase = true)
        } ?: continue
        result[key] = LocalApplyPass(
            rule_id = record.optString("rule_id").ifEmpty { key },
            status = status,
            checked = record.optLong("checked", 0),
            total = if (record.isNull("total")) null else record.optLong("total"),
            matched = record.optLong("matched", 0),
            applied = record.optLong("applied", 0),
            unreadable = record.optLong("unreadable", 0),
            cursor = if (record.isNull("cursor")) null else record.optString("cursor"),
            started_at = record.optLong("started_at", 0),
            updated_at = record.optLong("updated_at", 0),
        )
    }
    return result
}

class LocalRuleApplyRunner(
    private val backend: LocalApplyBackend,
    private val store: LocalApplyStore,
    private val scope: CoroutineScope,
    private val now_ms: () -> Long = System::currentTimeMillis,
    private val retry_delay_ms: (Int) -> Long = { attempt -> 2_000L * (attempt + 1) },
) {
    private val _passes = MutableStateFlow<Map<String, LocalApplyPass>>(emptyMap())
    val passes: StateFlow<Map<String, LocalApplyPass>> = _passes.asStateFlow()

    private val _applied_counts = MutableStateFlow<Map<String, Long>>(emptyMap())
    val applied_counts: StateFlow<Map<String, Long>> = _applied_counts.asStateFlow()

    private val guard = Any()
    private val jobs = HashMap<String, Job>()
    private val resume_jobs = HashSet<Job>()
    private var generation = 0L
    private var account: String? = null

    private fun current_generation(account_id: String): Long = synchronized(guard) {
        if (account != account_id) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
            resume_jobs.toList().forEach { it.cancel() }
            resume_jobs.clear()
            generation += 1
            account = account_id
            _passes.value = decode_local_passes(store.load(account_id))
            _applied_counts.value = emptyMap()
        }
        generation
    }

    private fun publish(account_id: String, owner: Long, pass: LocalApplyPass): Boolean = synchronized(guard) {
        if (owner != generation || account != account_id) return false
        val saved = decode_local_passes(store.load(account_id)).toMutableMap()
        saved[pass.rule_id] = pass
        store.save(account_id, encode_local_passes(saved.values))
        _passes.update { it + (pass.rule_id to pass) }
        true
    }

    fun start(account_id: String, rule: MailRule): LocalApplyPass {
        val owner = current_generation(account_id)
        synchronized(guard) {
            val existing = _passes.value[rule.id]
            if (existing?.status == LocalApplyStatus.RUNNING && jobs[rule.id]?.isActive == true) return existing
        }
        val now = now_ms()
        if (!rule_supports_local_evaluation(rule)) {
            val pass = LocalApplyPass(rule.id, LocalApplyStatus.UNSUPPORTED, started_at = now, updated_at = now)
            publish(account_id, owner, pass)
            return pass
        }
        val pass = LocalApplyPass(rule.id, LocalApplyStatus.RUNNING, started_at = now, updated_at = now)
        publish(account_id, owner, pass)
        launch_pass(account_id, owner, rule, pass)
        return pass
    }

    fun cancel(account_id: String, rule_id: String) {
        val owner = current_generation(account_id)
        val pass = synchronized(guard) {
            jobs.remove(rule_id)?.cancel()
            _passes.value[rule_id]
        } ?: return
        if (pass.status != LocalApplyStatus.RUNNING) return
        publish(account_id, owner, pass.copy(status = LocalApplyStatus.CANCELED, updated_at = now_ms()))
    }

    fun resume(account_id: String) {
        val owner = current_generation(account_id)
        val pending = synchronized(guard) {
            _passes.value.values.filter { it.status == LocalApplyStatus.RUNNING && jobs[it.rule_id]?.isActive != true }
        }
        if (pending.isEmpty()) return
        val job = scope.launch {
            for (pass in pending) {
                val rule = runCatching { backend.load_rule(pass.rule_id) }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    null
                }
                if (rule == null || !rule.enabled || !rule_supports_local_evaluation(rule)) {
                    publish(account_id, owner, pass.copy(status = LocalApplyStatus.CANCELED, updated_at = now_ms()))
                    continue
                }
                launch_pass(account_id, owner, rule, pass)
            }
        }
        synchronized(guard) {
            if (owner != generation) job.cancel() else resume_jobs.add(job)
        }
        job.invokeOnCompletion { synchronized(guard) { resume_jobs.remove(job) } }
    }

    fun stop() {
        synchronized(guard) {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
            resume_jobs.toList().forEach { it.cancel() }
            resume_jobs.clear()
            generation += 1
            account = null
            _passes.value = emptyMap()
            _applied_counts.value = emptyMap()
        }
    }

    private fun launch_pass(account_id: String, owner: Long, rule: MailRule, initial: LocalApplyPass) {
        synchronized(guard) {
            if (owner != generation) return
            jobs[rule.id]?.cancel()
            val job = scope.launch { run_pass(account_id, owner, rule, initial) }
            jobs[rule.id] = job
            job.invokeOnCompletion {
                synchronized(guard) { if (jobs[rule.id] === job) jobs.remove(rule.id) }
            }
        }
    }

    private suspend fun <T> with_retries(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                attempt += 1
                if (attempt >= LOCAL_APPLY_ATTEMPTS) throw error
                delay(retry_delay_ms(attempt))
            }
        }
    }

    private suspend fun decrypt_safely(item: SealedRuleItem): LocalRuleInput? = try {
        backend.decrypt(item)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    private suspend fun run_pass(account_id: String, owner: Long, rule: MailRule, initial: LocalApplyPass) {
        var pass = initial
        var cursor = initial.cursor
        while (true) {
            val page = try {
                with_retries { backend.fetch_page(cursor, SEALED_ITEMS_MAX_LIMIT) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                publish(account_id, owner, pass.copy(status = LocalApplyStatus.FAILED, updated_at = now_ms()))
                return
            }
            var unreadable = 0L
            val matches = ArrayList<String>()
            val now = now_ms()
            for (item in page.items) {
                val input = decrypt_safely(item)
                if (input == null || !local_input_is_complete(rule, input)) {
                    unreadable += 1
                    continue
                }
                if (evaluate_rule_locally(rule, input, now)) matches.add(item.id)
            }
            var applied = 0L
            try {
                for (chunk in matches.chunked(APPLY_TO_ITEMS_MAX_IDS)) {
                    val response = with_retries { backend.apply_to_items(rule.id, chunk) }
                    applied += response.applied
                    response.applied_count?.let { count ->
                        synchronized(guard) {
                            if (owner == generation) _applied_counts.update { it + (rule.id to count) }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                publish(account_id, owner, pass.copy(status = LocalApplyStatus.FAILED, updated_at = now_ms()))
                return
            }
            val next = page.next_cursor
            pass = pass.copy(
                status = if (next == null) LocalApplyStatus.COMPLETED else LocalApplyStatus.RUNNING,
                checked = pass.checked + page.items.size,
                total = page.total ?: pass.total,
                matched = pass.matched + matches.size,
                applied = pass.applied + applied,
                unreadable = pass.unreadable + unreadable,
                cursor = next,
                updated_at = now_ms(),
            )
            if (!publish(account_id, owner, pass)) return
            if (next == null) return
            cursor = next
        }
    }
}
