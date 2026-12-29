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

package org.astermail.android.ui.mail

import org.astermail.android.mail.InboxItem
import org.astermail.android.security.SenderTrustContext
import org.astermail.android.security.SenderTrustStore
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.security.saved_name_if_all_checked
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val SENT_CONVERSATION_LIMIT = 50
private const val SENT_CONVERSATION_CONCURRENCY = 3
private const val SENT_CONVERSATION_SHOWN_NAMES = 3

data class conversation_sender(
    val name: String,
    val address: String,
    val is_own: Boolean,
    val message: SenderTrustMessage? = null,
)

data class conversation_snapshot(val message_total: Int, val senders: List<conversation_sender>)

data class sent_conversation_target(val thread_token: String, val message_count: Int)

fun sent_conversation_targets(
    items: List<InboxItem>,
    limit: Int = SENT_CONVERSATION_LIMIT,
): List<sent_conversation_target> = items.asSequence()
    .filter { !it.thread_token.isNullOrBlank() }
    .groupBy { it.thread_token.orEmpty() }
    .map { (token, listed) ->
        sent_conversation_target(token, maxOf(listed.size, listed.maxOf { it.thread_message_count }))
    }
    .filter { it.message_count > 1 }
    .take(limit)

fun sent_conversation_title(
    senders: List<conversation_sender>,
    me_label: String,
    context: SenderTrustContext = SenderTrustStore.context.value,
): String? {
    if (senders.none { !it.is_own }) return null
    val grouped = senders.groupBy {
        if (it.is_own) "" else it.address.trim().lowercase().ifBlank { it.name.trim().lowercase() }
    }
    val distinct = grouped.values.map { it.first() }
    val names = grouped.values.map { sent_by ->
        val sender = sent_by.first()
        if (sender.is_own) {
            me_label
        } else {
            val full = saved_name_if_all_checked(sent_by.map { it.message }, context)
                .ifEmpty { sender.name.trim() }
                .ifEmpty { sender.address }
            if (distinct.size > 1) full.substringBefore(' ') else full
        }
    }
    if (names.size <= SENT_CONVERSATION_SHOWN_NAMES) return names.joinToString(", ")
    return "${names.first()} .. ${names[names.size - 2]}, ${names.last()}"
}

class sent_conversation_store {
    private val _entries = MutableStateFlow<Map<String, List<conversation_sender>>>(emptyMap())
    val entries: StateFlow<Map<String, List<conversation_sender>>> = _entries.asStateFlow()

    private val settled = java.util.concurrent.ConcurrentHashMap<String, Int>()

    suspend fun resolve(
        targets: List<sent_conversation_target>,
        cached: suspend (String) -> conversation_snapshot?,
        fetched: suspend (String) -> conversation_snapshot?,
    ) {
        val pending = targets.filter { settled[it.thread_token] != it.message_count }
        val gate = Semaphore(SENT_CONVERSATION_CONCURRENCY)
        coroutineScope {
            pending.forEach { target ->
                launch {
                    gate.withPermit {
                        val local = cached(target.thread_token)
                        if (local != null) publish(target.thread_token, local.senders)
                        if (local != null && local.message_total >= target.message_count) {
                            settled[target.thread_token] = target.message_count
                            return@withPermit
                        }
                        val remote = fetched(target.thread_token) ?: return@withPermit
                        publish(target.thread_token, remote.senders)
                        settled[target.thread_token] = target.message_count
                    }
                }
            }
        }
    }

    fun clear() {
        settled.clear()
        _entries.value = emptyMap()
    }

    private fun publish(thread_token: String, senders: List<conversation_sender>) {
        _entries.update {
            if (it[thread_token] == senders) it else it + (thread_token to senders)
        }
    }
}

val sent_conversations = sent_conversation_store()
