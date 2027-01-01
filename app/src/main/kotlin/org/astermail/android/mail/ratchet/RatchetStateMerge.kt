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

import org.astermail.android.crypto.ratchet.RatchetCrypto

object RatchetStateMerge {

    private const val MAX_MERGED_SKIPPED_KEYS = 1000
    private const val MAX_RETIRED_SEND_CATCH_UP = 1000
    private const val MAX_CREATED_AT_LEAD_MS = 24L * 60L * 60L * 1000L

    private fun skipped_key_id(key: SkippedMessageKey): String =
        "${key.dh_public}:${key.message_number}"

    private fun merge_skipped_keys(
        a: List<SkippedMessageKey>,
        b: List<SkippedMessageKey>,
    ): MutableList<SkippedMessageKey> {
        val by_id = linkedMapOf<String, SkippedMessageKey>()

        for (key in a + b) {
            val id = skipped_key_id(key)
            val existing = by_id[id]
            if (existing == null || key.timestamp > existing.timestamp) {
                by_id[id] = key
            }
        }

        val merged = by_id.values.sortedBy { it.timestamp }
        return merged
            .takeLast(MAX_MERGED_SKIPPED_KEYS)
            .toMutableList()
    }

    private fun consumed_key_id(key: ConsumedMessageKey): String =
        "${key.dh_public}:${key.message_number}"

    private fun merge_consumed_keys(
        local: RatchetState,
        remote: RatchetState,
        remote_versioned: Boolean,
    ): MutableList<ConsumedMessageKey> {
        val by_id = linkedMapOf<String, ConsumedMessageKey>()
        val sources = if (remote_versioned) {
            remote.consumed_message_keys + local.consumed_message_keys
        } else {
            local.consumed_message_keys
        }
        for (key in sources) {
            val id = consumed_key_id(key)
            by_id.remove(id)
            by_id[id] = key
        }
        return by_id.values.toList()
            .takeLast(DoubleRatchet.max_consumed_message_keys)
            .toMutableList()
    }

    private fun consumed_on_current_chain(local: RatchetState, key: SkippedMessageKey, local_ids: Set<String>): Boolean =
        local.chain_key_recv != null &&
            key.dh_public == local.dh_remote_public &&
            key.message_number < local.recv_message_number &&
            skipped_key_id(key) !in local_ids

    private fun remote_keys_still_pending(
        local: RatchetState,
        remote: RatchetState,
        consumed: List<ConsumedMessageKey>,
    ): List<SkippedMessageKey> {
        val local_ids = local.skipped_message_keys.mapTo(HashSet()) { skipped_key_id(it) }
        val consumed_ids = consumed.mapTo(HashSet()) { consumed_key_id(it) }
        return remote.skipped_message_keys.filterNot {
            skipped_key_id(it) in consumed_ids || consumed_on_current_chain(local, it, local_ids)
        }
    }

    fun shares_epoch(a: RatchetState, b: RatchetState): Boolean =
        a.conversation_id == b.conversation_id && same_epoch(a, b)

    private fun same_epoch(a: RatchetState, b: RatchetState): Boolean =
        a.dh_keypair.public_key == b.dh_keypair.public_key &&
            a.dh_remote_public == b.dh_remote_public &&
            constant_time_equals(a.root_key, b.root_key)

    fun shares_session_sender(a: RatchetState, b: RatchetState): Boolean {
        val first = session_peer_key(a)
        val second = session_peer_key(b)
        if (first != null && second != null) return LaneReplay.same_key_text(first, second)
        return a.created_at > 0L && a.created_at == b.created_at
    }

    fun same_session(a: RatchetState, b: RatchetState): Boolean {
        if (a.conversation_id != b.conversation_id) return false
        if (same_epoch(a, b)) return true
        val first = session_peer_key(a)
        val second = session_peer_key(b)
        return a.created_at == b.created_at &&
            (first == null || second == null || LaneReplay.same_key_text(first, second))
    }

    fun archived_session_supersedes(archived: RatchetState, active: RatchetState?): Boolean =
        active == null || archived.created_at > active.created_at

    private fun chain_already_used(copy: RatchetState, known: RatchetState): Boolean {
        val chain = copy.dh_remote_public ?: return false
        if (known.chain_key_recv != null &&
            known.dh_remote_public == chain &&
            known.recv_message_number > copy.recv_message_number
        ) {
            return true
        }
        return known.consumed_message_keys.any {
            it.dh_public == chain && it.message_number >= copy.recv_message_number
        }
    }

    fun pending_copy(copy: RatchetState, known: List<RatchetState>): RatchetState {
        var pending = copy
        for (state in known) {
            if (state.conversation_id != copy.conversation_id) continue
            pending = pending.copy(
                chain_key_recv = pending.chain_key_recv.takeUnless { chain_already_used(pending, state) },
                skipped_message_keys = remote_keys_still_pending(state, pending, state.consumed_message_keys)
                    .toMutableList(),
            )
        }
        return pending
    }

    fun resume_archived(archived: RatchetState, copy: RatchetState): RatchetState {
        val merged = merge(archived, copy)
        if (merged.chain_key_recv != null || merged.dh_remote_public != archived.dh_remote_public) return merged
        return merged.copy(
            chain_key_recv = archived.chain_key_recv,
            recv_message_number = archived.recv_message_number,
        )
    }

    fun session_left_by_merge(
        local: RatchetState,
        remote: RatchetState,
        remote_versioned: Boolean = true,
    ): RatchetState? {
        if (local.conversation_id != remote.conversation_id) return null
        if (same_epoch(local, remote)) return null
        if (shares_session_sender(local, remote) && newer_session(local, remote) == null) return null
        if (pick_winner(local, remote, remote_versioned) === remote) return local
        return if (remote_versioned) pending_copy(remote, listOf(local)) else null
    }

    private fun constant_time_equals(a: String, b: String): Boolean {
        val left = a.toByteArray(Charsets.UTF_8)
        val right = b.toByteArray(Charsets.UTF_8)
        if (left.size != right.size) return false
        var diff = 0
        for (i in left.indices) diff = diff or (left[i].toInt() xor right[i].toInt())
        return diff == 0
    }

    private fun root_key_tie_break(state: RatchetState): String =
        java.util.Base64.getEncoder()
            .encodeToString(RatchetCrypto.sha256(state.root_key.toByteArray(Charsets.UTF_8)))

    private fun pick_newer_epoch(local: RatchetState, remote: RatchetState): RatchetState = when {
        local.epoch != remote.epoch -> if (local.epoch > remote.epoch) local else remote
        local.updated_at != remote.updated_at -> if (local.updated_at > remote.updated_at) local else remote
        else -> if (root_key_tie_break(local) > root_key_tie_break(remote)) local else remote
    }

    private fun newer_session(a: RatchetState, b: RatchetState): RatchetState? {
        if (a.created_at <= 0L || b.created_at <= 0L || a.created_at == b.created_at) return null
        if (!a.session_binding.isNullOrEmpty() && a.session_binding == b.session_binding) return null
        if (maxOf(a.created_at, b.created_at) > System.currentTimeMillis() + MAX_CREATED_AT_LEAD_MS) return null
        val newer = if (a.created_at > b.created_at) a else b
        val older = if (newer === a) b else a
        return if (older.updated_at < newer.created_at) newer else null
    }

    private fun pick_winner(local: RatchetState, remote: RatchetState, remote_versioned: Boolean): RatchetState {
        newer_session(local, remote)?.let { return it }
        if (remote_versioned) return pick_newer_epoch(local, remote)
        if (remote.created_at <= 0L || local.created_at <= 0L || remote.created_at < local.created_at) return local
        if (remote.epoch != local.epoch) return if (remote.epoch > local.epoch) remote else local
        return if (remote.updated_at > local.updated_at) remote else local
    }

    fun merge(local: RatchetState, remote: RatchetState, remote_versioned: Boolean = true): RatchetState {
        if (local.conversation_id != remote.conversation_id) return local

        val consumed = merge_consumed_keys(local, remote, remote_versioned)
        val skipped = merge_skipped_keys(local.skipped_message_keys, remote_keys_still_pending(local, remote, consumed))
        val local_skipped = merge_skipped_keys(local.skipped_message_keys, emptyList())
        val updated_at = maxOf(local.updated_at, remote.updated_at)

        if (!same_epoch(local, remote)) {
            val winner = pick_winner(local, remote, remote_versioned)
            val same_sender = shares_session_sender(local, remote)
            val kept_skipped = when {
                winner === local && (!remote_versioned || !same_sender) -> local_skipped
                same_sender -> skipped
                else -> merge_skipped_keys(remote_keys_still_pending(local, remote, consumed), emptyList())
            }
            return winner.copy(
                skipped_message_keys = kept_skipped,
                updated_at = updated_at,
                remote_identity_key = if (same_sender) {
                    local.remote_identity_key ?: remote.remote_identity_key
                } else {
                    winner.remote_identity_key
                },
                header_bound = local.header_bound || remote.header_bound,
                key_committed = local.key_committed || remote.key_committed,
                consumed_message_keys = consumed,
            )
        }

        val send_ahead =
            if (local.send_message_number >= remote.send_message_number) local else remote

        val recv_source = when {
            local.chain_key_recv == null -> remote
            else -> local
        }
        val merged_skipped = if (remote_versioned || local.chain_key_recv == null) skipped else local_skipped

        return local.copy(
            chain_key_send = send_ahead.chain_key_send,
            send_message_number = send_ahead.send_message_number,
            chain_key_recv = recv_source.chain_key_recv,
            recv_message_number = recv_source.recv_message_number,
            previous_chain_length = maxOf(local.previous_chain_length, remote.previous_chain_length),
            epoch = maxOf(local.epoch, remote.epoch),
            bootstrap = local.bootstrap ?: remote.bootstrap,
            remote_identity_key = local.remote_identity_key ?: remote.remote_identity_key,
            skipped_message_keys = merged_skipped,
            updated_at = updated_at,
            header_bound = local.header_bound || remote.header_bound,
            key_committed = local.key_committed || remote.key_committed,
            consumed_message_keys = consumed,
            session_binding = local.session_binding ?: remote.session_binding,
            account_unbound = (local.session_binding ?: remote.session_binding) == null &&
                (local.account_unbound || remote.account_unbound),
        )
    }

    fun merge_retired(local: RatchetState, remote: RatchetState): RatchetState {
        if (local.conversation_id != remote.conversation_id) return local
        return local.copy(
            skipped_message_keys = merge_skipped_keys(local.skipped_message_keys, emptyList()),
            consumed_message_keys = local.consumed_message_keys.toMutableList(),
        )
    }

    fun retired_send_target(local: RatchetState, remote: RatchetState): Int {
        val current = local.send_message_number
        if (local.chain_key_send == null || !shares_epoch(local, remote)) return current
        val target = remote.send_message_number
        return if (target > current && target - current <= MAX_RETIRED_SEND_CATCH_UP) target else current
    }
}
