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

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.RuleRun

class RuleRunTracker(
    val scope: CoroutineScope,
    private val fetch: suspend (String) -> RuleRun?,
    private val interval_ms: Long = RULE_RUN_POLL_INTERVAL_MS,
    private val max_failures: Int = RULE_RUN_POLL_MAX_FAILURES,
) {
    private val _runs = MutableStateFlow<Map<String, RuleRun>>(emptyMap())
    val runs: StateFlow<Map<String, RuleRun>> = _runs.asStateFlow()

    private val _starting = MutableStateFlow<String?>(null)
    val starting: StateFlow<String?> = _starting.asStateFlow()

    private val polls = mutableMapOf<String, Job>()

    fun try_begin(rule_id: String): Boolean = _starting.compareAndSet(null, rule_id)

    fun end(rule_id: String) {
        _starting.compareAndSet(rule_id, null)
    }

    fun store(run: RuleRun) {
        _runs.update { it + (run.rule_id to run) }
    }

    fun is_polling(rule_id: String): Boolean = synchronized(polls) { polls[rule_id]?.isActive == true }

    fun poll(rule_id: String) {
        synchronized(polls) {
            if (polls[rule_id]?.isActive == true) return
            polls[rule_id] = scope.launch {
                var failures = 0
                while (failures < max_failures) {
                    delay(interval_ms)
                    val run = try {
                        fetch(rule_id)
                    } catch (t: kotlinx.coroutines.CancellationException) {
                        throw t
                    } catch (t: Throwable) {
                        failures++
                        continue
                    }
                    failures = 0
                    if (run == null) break
                    store(run)
                    if (!run.is_active) break
                }
                synchronized(polls) { polls.remove(rule_id) }
            }
        }
    }
}

fun finished_rule_runs(before: Map<String, RuleRun>, after: Map<String, RuleRun>): Set<String> =
    after.filter { (id, run) -> !run.is_active && before[id]?.is_active == true }.keys

@Singleton
class MailRuleRuns(val tracker: RuleRunTracker) {
    @Inject constructor(api: MailRulesApi) : this(
        RuleRunTracker(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            fetch = { rule_id -> api.get_run(rule_id) },
        ),
    )
}

const val RULE_RUN_POLL_INTERVAL_MS = 2000L
const val RULE_RUN_POLL_MAX_FAILURES = 5
