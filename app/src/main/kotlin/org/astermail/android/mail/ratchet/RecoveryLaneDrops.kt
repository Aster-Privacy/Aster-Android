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
package org.astermail.android.mail.ratchet

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import org.astermail.android.auth.same_account
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

class QueuedSendOwner(val account: String) : AbstractCoroutineContextElement(QueuedSendOwner) {
    companion object Key : CoroutineContext.Key<QueuedSendOwner>
}

suspend fun <T> with_queued_send_owner(account: String?, block: suspend () -> T): T {
    val owner = account?.takeIf { it.isNotBlank() } ?: return block()
    return withContext(QueuedSendOwner(owner)) { block() }
}

suspend fun lane_drop_owner(live: () -> String?): String? =
    currentCoroutineContext()[QueuedSendOwner]?.account ?: live()

class QueuedSendOwnerChangedException(recipient: String?) :
    RatchetEncryptionException(recipient, "account changed before seal")

suspend fun require_queued_send_owner(recipient: String?, live: () -> String?) {
    val queued = currentCoroutineContext()[QueuedSendOwner]?.account ?: return
    val current = live()?.trim()?.takeIf { it.isNotEmpty() } ?: throw QueuedSendOwnerChangedException(recipient)
    if (!same_account(queued.trim(), current)) throw QueuedSendOwnerChangedException(recipient)
}

suspend fun queued_send_owner_is(account: String?): Boolean {
    val queued = currentCoroutineContext()[QueuedSendOwner]?.account ?: return true
    val current = account?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    return same_account(queued.trim(), current)
}

object RecoveryLaneDrops {
    const val SHOWN_AFTER_MS = 2_000L
    const val ARM_HOLD_MS = 120_000L
    const val MAX_VIEWERS = 16

    data class Drop(
        val seen_by: Set<String> = emptySet(),
        val armed_until: Map<String, Long> = emptyMap(),
    )

    @Volatile
    internal var clock: () -> Long = { System.nanoTime() / 1_000_000L }

    private val state = MutableStateFlow<Map<String, Map<String, Drop>>>(emptyMap())

    val drops: StateFlow<Map<String, Map<String, Drop>>> = state.asStateFlow()

    fun note_drop(account: String?, recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        update_account(account) { current -> current + (key to Drop()) }
    }

    fun note_key_present(account: String?, recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        val now = clock()
        update_account(account) { current ->
            val drop = current[key] ?: return@update_account current
            if (drop.armed_until.values.any { it > now }) current - key else current
        }
    }

    fun mark_shown(account: String?, viewer: String, recipient_emails: Collection<String>) {
        val keys = recipient_emails.mapNotNull { normalize(it) }.toSet()
        update_account(account) { current ->
            current.mapValues { (email, drop) ->
                if (email !in keys || viewer in drop.seen_by) {
                    drop
                } else {
                    drop.copy(seen_by = (drop.seen_by + viewer).toList().takeLast(MAX_VIEWERS).toSet())
                }
            }
        }
    }

    fun forget_viewer(viewer: String) {
        update_every_account { _, drop ->
            if (viewer in drop.seen_by) drop.copy(seen_by = drop.seen_by - viewer) else drop
        }
    }

    fun arm(account: String?, viewer: String, recipient_emails: Collection<String>) {
        val keys = recipient_emails.mapNotNull { normalize(it) }.toSet()
        val until = clock() + ARM_HOLD_MS
        update_account(account) { current ->
            current.mapValues { (email, drop) ->
                if (email in keys && viewer in drop.seen_by) {
                    drop.copy(armed_until = drop.armed_until + (viewer to until))
                } else {
                    drop
                }
            }
        }
    }

    fun hand_off(viewer: String, send_id: String) {
        update_every_account { _, drop ->
            val until = drop.armed_until[viewer] ?: return@update_every_account drop
            drop.copy(armed_until = drop.armed_until - viewer + (send_id to until))
        }
    }

    fun disarm(owner: String) {
        update_every_account { _, drop ->
            if (owner in drop.armed_until) drop.copy(armed_until = drop.armed_until - owner) else drop
        }
    }

    inline fun <T> holding(
        account: String?,
        viewer: String,
        recipient_emails: Collection<String>,
        block: () -> T,
    ): T {
        arm(account, viewer, recipient_emails)
        try {
            return block()
        } finally {
            disarm(viewer)
        }
    }

    fun dismiss(account: String?, recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        update_account(account) { current -> current - key }
    }

    fun is_dropped(account: String?, recipient_email: String): Boolean {
        val key = normalize(recipient_email) ?: return false
        val owner = account_key(account) ?: return false
        return state.value[owner]?.containsKey(key) == true
    }

    fun clear_account(account: String?) {
        val owner = account_key(account) ?: return
        state.update { current -> current - owner }
    }

    internal fun clear_all() {
        state.value = emptyMap()
    }

    fun dropped_among(
        account: String?,
        recipients: Collection<String>,
        drops: Map<String, Map<String, Drop>>,
    ): List<String> {
        val owner = account_key(account) ?: return emptyList()
        val own = drops[owner].orEmpty().keys
        if (own.isEmpty()) return emptyList()
        return recipients.mapNotNull { normalize(it) }.distinct().filter { it in own }
    }

    private inline fun update_account(account: String?, transform: (Map<String, Drop>) -> Map<String, Drop>) {
        val owner = account_key(account) ?: return
        state.update { current ->
            val next = transform(current[owner].orEmpty())
            if (next.isEmpty()) current - owner else current + (owner to next)
        }
    }

    private inline fun update_every_account(transform: (String, Drop) -> Drop) {
        state.update { current ->
            current.mapValues { (_, drops) -> drops.mapValues { (email, drop) -> transform(email, drop) } }
        }
    }

    private fun account_key(account: String?): String? =
        account?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }

    private fun normalize(recipient: String): String? {
        val trimmed = recipient.trim()
        val start = trimmed.lastIndexOf('<')
        val end = trimmed.lastIndexOf('>')
        val address = if (start >= 0 && end > start) trimmed.substring(start + 1, end) else trimmed
        return address.trim().lowercase(java.util.Locale.ROOT).takeIf { it.isNotEmpty() }
    }
}
