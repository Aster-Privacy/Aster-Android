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

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.astermail.android.api.mail_rules.ApplyToItemsResponse
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.SealedItemsResponse
import org.astermail.android.api.mail_rules.SealedRuleItem
import org.astermail.android.auth.AuthRepository
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.ratchet.MinimumHandshakeSwitch
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONObject

private const val LOCAL_APPLY_PREFS = "mail_rules_local_apply"
private const val KEY_WAIT_STEP_MS = 1_000L
private const val KEY_WAIT_MAX_STEPS = 300

@Singleton
class MailRulesLocalApply @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: MailRulesApi,
    private val mail_repository: dagger.Lazy<MailRepository>,
    private val auth_repository: dagger.Lazy<AuthRepository>,
    private val session_key_store: SessionKeyStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val watching = AtomicBoolean(false)

    private val prefs by lazy { context.getSharedPreferences(LOCAL_APPLY_PREFS, Context.MODE_PRIVATE) }

    private val store = object : LocalApplyStore {
        override fun load(account_id: String): String? = prefs.getString(account_id, null)

        override fun save(account_id: String, value: String?) {
            prefs.edit().apply { if (value == null) remove(account_id) else putString(account_id, value) }.apply()
        }
    }

    private fun keys_ready(): Boolean = session_key_store.keys_settled() && !session_key_store.is_locked()

    private val backend = object : LocalApplyBackend {
        override suspend fun fetch_page(cursor: String?, limit: Int): SealedItemsResponse =
            fill_received_times(api.get_sealed_items(cursor, limit)) { ids ->
                mail_repository.get().received_times_for(ids)
            }

        override suspend fun apply_to_items(rule_id: String, ids: List<String>): ApplyToItemsResponse =
            api.apply_to_items(rule_id, ids)

        override suspend fun decrypt(item: SealedRuleItem): LocalRuleInput? {
            var steps = 0
            while (!keys_ready() && steps < KEY_WAIT_MAX_STEPS) {
                delay(KEY_WAIT_STEP_MS)
                steps += 1
            }
            if (!keys_ready()) return null
            val minimum_active = MinimumHandshakeSwitch.active
            val received_at = rule_received_at(item, minimum_active)
            if (minimum_active && received_at.isNullOrBlank()) return null
            val opened = mail_repository.get().decrypt_envelope_for_rules(
                encrypted_envelope = item.encrypted_envelope,
                envelope_nonce = item.envelope_nonce,
                message_id = item.id,
                received_at = received_at,
            ) ?: return null
            val envelope = runCatching { JSONObject(opened.envelope_json) }.getOrNull() ?: return null
            return local_input_from_envelope(envelope, item, opened.body_text)
        }

        override suspend fun load_rule(rule_id: String): MailRule? =
            api.list().rules.firstOrNull { it.id == rule_id }
    }

    private val runner = LocalRuleApplyRunner(backend = backend, store = store, scope = scope)

    val passes: StateFlow<Map<String, LocalApplyPass>> = runner.passes

    val applied_counts: StateFlow<Map<String, Long>> = runner.applied_counts

    private fun active_account(): String? = auth_repository.get().active_account_id.value

    fun start(rule: MailRule): LocalApplyPass? {
        val account_id = active_account() ?: return null
        return runner.start(account_id, rule)
    }

    fun cancel(rule_id: String) {
        val account_id = active_account() ?: return
        runner.cancel(account_id, rule_id)
    }

    fun watch() {
        if (!watching.compareAndSet(false, true)) return
        scope.launch {
            val auth = auth_repository.get()
            combine(
                auth.active_account_id,
                auth.is_signed_in,
                session_key_store.account_keys_ready_events(),
                session_key_store.key_material_events(),
            ) { account_id, signed_in, _, _ -> if (signed_in) account_id else null }
                .collectLatest { account_id ->
                    if (account_id == null) {
                        runner.stop()
                        return@collectLatest
                    }
                    var steps = 0
                    while (!keys_ready() && steps < KEY_WAIT_MAX_STEPS) {
                        delay(KEY_WAIT_STEP_MS)
                        steps += 1
                    }
                    if (keys_ready()) runner.resume(account_id)
                }
        }
    }
}
