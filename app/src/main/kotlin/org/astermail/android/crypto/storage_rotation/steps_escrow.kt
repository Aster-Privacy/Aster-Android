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

import org.astermail.android.mail.ratchet.IDENTITY_ESCROW_PREFIX

const val ESCROW_LIST_PATH = "/crypto/v1/ratchet/plaintexts"
const val ESCROW_UPSERT_PATH = "/crypto/v1/ratchet/plaintext"
private const val ESCROW_PAGE_SIZE = 500
private const val ESCROW_WRITES_PER_PAUSE = 25
private const val MAX_ESCROW_PAGES = 10_000
private const val ESCROW_BOUND_PREFIX = "v3:"

fun escrow_aad_v2(message_id: String): ByteArray = "aster.escrow.v2\u0000$message_id".toByteArray(Charsets.UTF_8)

fun escrow_aad_v3(message_key: String): ByteArray = "aster.escrow.v3\u0000$message_key".toByteArray(Charsets.UTF_8)

fun escrow_aad_modes(message_id: String): List<ByteArray?> {
    if (message_id.startsWith(ESCROW_BOUND_PREFIX)) {
        return listOf(escrow_aad_v3(message_id.substring(ESCROW_BOUND_PREFIX.length)))
    }
    return listOf(escrow_aad_v2(message_id), null)
}

sealed class EscrowOpen {
    object Current : EscrowOpen()
    object Unreadable : EscrowOpen()
    object Held : EscrowOpen()
    object Readable : EscrowOpen()
    class Stale(val plaintext: ByteArray, val aad: ByteArray?) : EscrowOpen()
}

fun open_escrow_row(keys: ResealKeys, message_id: String, ciphertext_b64: String?, nonce_b64: String?): EscrowOpen {
    if (message_id.startsWith(IDENTITY_ESCROW_PREFIX)) return EscrowOpen.Current
    val ciphertext = decode_b64(ciphertext_b64) ?: return EscrowOpen.Unreadable
    val nonce = decode_b64(nonce_b64) ?: return EscrowOpen.Unreadable
    val modes = escrow_aad_modes(message_id)
    val bound = message_id.startsWith(ESCROW_BOUND_PREFIX)
    for (aad in modes) {
        val current = gcm_open(keys.new_escrow, ciphertext, nonce, aad)
        if (current != null) {
            current.fill(0)
            return EscrowOpen.Current
        }
    }
    for (aad in modes) {
        val stale = open_with_any(if (bound) keys.old_bound_escrow else keys.old_escrow, ciphertext, nonce, aad)
        if (stale != null) return EscrowOpen.Stale(stale, aad)
    }
    if (opens_under_any(keys.readable_escrow, ciphertext, nonce, modes)) return EscrowOpen.Readable
    if (bound && opens_under_any(keys.old_escrow, ciphertext, nonce, modes)) return EscrowOpen.Readable
    for (aad in modes) {
        for (key in keys.held_escrow) {
            val held = gcm_open(key, ciphertext, nonce, aad) ?: continue
            held.fill(0)
            return EscrowOpen.Held
        }
    }
    return EscrowOpen.Unreadable
}

private fun escrow_row_under_listed(keys: ResealKeys, message_id: String, ciphertext_b64: String?, nonce_b64: String?): Boolean {
    if (keys.listed_raws.isEmpty()) return false
    val ciphertext = decode_b64(ciphertext_b64) ?: return false
    val nonce = decode_b64(nonce_b64) ?: return false
    val listed = keys.listed_raws.map(::derive_escrow_key)
    return try {
        opens_under_any(listed, ciphertext, nonce, escrow_aad_modes(message_id))
    } finally {
        listed.forEach { it.fill(0) }
    }
}

val escrow_step: ResealStep = object : ResealStep {
    override val name = "escrow"

    override suspend fun run(ctx: ResealContext): StepResult {
        val progress = step_progress(ctx, "escrow")
        if (progress.done) return StepResult.DONE
        var cursor = progress.cursor
        repeat(MAX_ESCROW_PAGES) {
            val query = buildString {
                append("paged=true&limit=").append(ESCROW_PAGE_SIZE)
                if (!cursor.isNullOrEmpty()) append("&cursor=").append(url_component(cursor!!))
            }
            val data = get_required(ctx, "$ESCROW_LIST_PATH?$query", "escrow_list").as_object()
            var writes = 0
            for (row in data.objects("entries")) {
                val message_id = row.str("message_id") ?: continue
                when (val opened = open_escrow_row(ctx.keys, message_id, row.str("encrypted_plaintext"), row.str("plaintext_nonce"))) {
                    EscrowOpen.Current -> {
                        ctx.counts.current += 1
                        ctx.escrow_holds?.observe_readable(message_id)
                        continue
                    }
                    EscrowOpen.Unreadable -> {
                        if (!ctx.keys.hold_unreadable) {
                            ctx.counts.unreadable += 1
                        } else if (ctx.escrow_holds?.observe_unreadable(message_id, row.str("encrypted_plaintext"), row.str("plaintext_nonce")) != true) {
                            ctx.counts.unreadable += 1
                        }
                        continue
                    }
                    EscrowOpen.Held -> {
                        ctx.counts.unreadable += 1
                        continue
                    }
                    EscrowOpen.Readable -> {
                        ctx.counts.current += 1
                        if (escrow_row_under_listed(ctx.keys, message_id, row.str("encrypted_plaintext"), row.str("plaintext_nonce"))) {
                            ctx.counts.under_listed += 1
                        }
                        ctx.escrow_holds?.observe_readable(message_id)
                        continue
                    }
                    is EscrowOpen.Stale -> try {
                        ctx.escrow_holds?.observe_readable(message_id)
                        val sealed = seal_under_new(ctx.keys, opened.plaintext, opened.aad, ctx.keys.new_escrow)
                        val body = json_object(
                            "message_id" to message_id,
                            "encrypted_plaintext" to sealed.ciphertext,
                            "plaintext_nonce" to sealed.nonce,
                        )
                        val outcome = send_batch(ctx, "escrow_upsert") { ctx.api.post(ESCROW_UPSERT_PATH, body) }
                        if (outcome == BatchOutcome.OK) ctx.counts.resealed += 1 else ctx.counts.rejected += 1
                    } finally {
                        opened.plaintext.fill(0)
                    }
                }
                writes += 1
                if (writes % ESCROW_WRITES_PER_PAUSE == 0) pause_between_batches(ctx)
            }
            ctx.escrow_holds?.save()
            cursor = data.str("next_cursor")
            if (cursor.isNullOrEmpty()) {
                return mark_step_done(ctx, progress)
            }
            progress.cursor = cursor
            ctx.persist()
            pause_between_batches(ctx)
        }
        return StepResult.INTERRUPTED
    }
}
