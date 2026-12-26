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

package org.astermail.android.crypto.storage_rotation

import java.security.MessageDigest
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.mail.ratchet.RatchetStateContainer
import org.astermail.android.mail.ratchet.RatchetStateContainerResult
import org.astermail.android.mail.ratchet.RatchetStatePayload
import org.astermail.android.mail.ratchet.RatchetStateStore
import org.astermail.android.storage.SessionKeyStore

const val RATCHET_STATES_STEP = "ratchet_states"
const val SETTLED_SWEEP_ID = "legacy_key_sweep_v2"

class RatchetSyncReseal(val sealed: SealedValue?)

private fun sync_state_accepted(plaintext: ByteArray, conversation_id: String, payload: RatchetStatePayload): Boolean {
    val decoded = RatchetStateContainer.decode(plaintext.toString(Charsets.UTF_8), conversation_id, 0L, opened_bound = true)
    return decoded is RatchetStateContainerResult.Accepted &&
        RatchetStateContainer.header_matches(payload.header, decoded.state, decoded.sync_version)
}

fun reseal_ratchet_sync_state(
    keys: ResealKeys,
    owner_id: String?,
    conversation_id: String,
    stored: ByteArray,
    nonce: ByteArray,
): RatchetSyncReseal? {
    if (owner_id.isNullOrEmpty()) return null
    val payload = RatchetStateContainer.split_payload(stored) ?: return null
    val aad = RatchetStateContainer.sync_aad(owner_id, conversation_id, payload.header_bytes)
    val readable = listOf(keys.new_ratchet_sync) + keys.readable_ratchet_sync
    if (opens_under_any(readable, payload.ciphertext, nonce, listOf(aad))) return RatchetSyncReseal(null)
    val plaintext = open_with_any(keys.old_ratchet_sync, payload.ciphertext, nonce, aad) ?: return null
    try {
        if (!sync_state_accepted(plaintext, conversation_id, payload)) return null
        val sealed = seal_under_new(keys, plaintext, aad, keys.new_ratchet_sync)
        val body = decode_b64(sealed.ciphertext) ?: return null
        return RatchetSyncReseal(SealedValue(encode_b64(payload.header_bytes + body), sealed.nonce))
    } finally {
        plaintext.fill(0)
    }
}

fun ratchet_state_under_probe(
    keys: ResealKeys,
    owner_id: String?,
    conversation_id: String,
    stored: ByteArray,
    nonce: ByteArray,
    bound_aad: ByteArray,
): Boolean {
    if (opens_under_any(keys.probe_ratchet, stored, nonce, listOf(bound_aad, null))) return true
    if (opens_under_any(keys.probe_ratchet_raw, stored, nonce)) return true
    if (owner_id.isNullOrEmpty()) return false
    val payload = RatchetStateContainer.split_payload(stored) ?: return false
    val aad = RatchetStateContainer.sync_aad(owner_id, conversation_id, payload.header_bytes)
    return opens_under_any(keys.probe_ratchet_sync, payload.ciphertext, nonce, listOf(aad))
}

fun ratchet_state_under_listed(
    keys: ResealKeys,
    owner_id: String?,
    conversation_id: String,
    stored: ByteArray,
    nonce: ByteArray,
    bound_aad: ByteArray,
): Boolean = keys.listed_raws.any { raw ->
    val state_key = RatchetStateStore.state_key_from_master(raw)
    val sync_key = RatchetStateStore.sync_state_key_from_master(raw)
    try {
        val payload = if (owner_id.isNullOrEmpty()) null else RatchetStateContainer.split_payload(stored)
        opens_under_any(listOf(state_key), stored, nonce, listOf(bound_aad, null)) ||
            opens_under_any(listOf(raw), stored, nonce) ||
            payload != null && opens_under_any(
                listOf(sync_key),
                payload.ciphertext,
                nonce,
                listOf(RatchetStateContainer.sync_aad(owner_id.orEmpty(), conversation_id, payload.header_bytes)),
            )
    } finally {
        state_key.fill(0)
        sync_key.fill(0)
    }
}

fun legacy_sweep_id(view: VaultKeyView, old_keys: List<ByteArray>): String {
    val key_hashes = old_keys.map(StorageWriteKey::retired_key_hash).distinct().sorted()
    val source = (listOf(SETTLED_SWEEP_ID, view.data_kek.orEmpty()) + key_hashes).joinToString("\n")
    return encode_b64(MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8)))
}

fun repeat_sweep_keys(store: SessionKeyStore, settled_sweep: ProgressStore): List<ByteArray> {
    StorageWriteKey.backfill_retired_hashes(store)
    if (runCatching { settled_sweep.load() }.getOrNull()?.blocked == 0) return emptyList()
    return StorageWriteKey.retired_sweep_keys(store)
}
