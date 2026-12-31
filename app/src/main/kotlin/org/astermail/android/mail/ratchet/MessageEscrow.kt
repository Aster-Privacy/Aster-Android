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

import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import org.astermail.android.api.ratchet.EscrowUpload
import org.astermail.android.api.ratchet.PlaintextEscrowEntry
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.crypto.ratchet.RatchetCrypto

data class EscrowedPlaintext(
    val plaintext: String,
    val verified: Boolean,
    val unconfirmed_sender: Boolean,
    val flagged: Boolean = false,
    val account_bound: Boolean = false,
)

data class BoundEscrowPayload(
    val sender: String,
    val conversation_id: String,
    val plaintext: String,
    val unconfirmed_sender: Boolean,
    val flagged: Boolean = false,
    val account_bound: Boolean = false,
)

@Singleton
class MessageEscrow @Inject constructor(
    private val state_store: RatchetStateStore,
    private val ratchet_api: RatchetApi,
) {

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var lane_stripper: RecoveryLaneStripper? = null

    class Stored(val stored: Boolean, val durable: Boolean)

    fun upload_bound_in_background(
        dedupe_key: String,
        plaintext: String,
        sender: String,
        conversation_id: String,
        unconfirmed_sender: Boolean,
        item_id: String? = null,
        flagged: Boolean = false,
        account_bound: Boolean = false,
        owner: SavedCopyOwner? = null,
    ) {
        if (dedupe_key.isBlank() || plaintext.isEmpty()) return
        background.launch(owner ?: EmptyCoroutineContext) {
            runCatching {
                store_bound(
                    dedupe_key,
                    plaintext,
                    sender,
                    conversation_id,
                    unconfirmed_sender,
                    flagged,
                    account_bound,
                )
            }
        }
    }

    suspend fun upload_bound(
        dedupe_key: String,
        plaintext: String,
        sender: String,
        conversation_id: String,
        unconfirmed_sender: Boolean,
        flagged: Boolean = false,
        account_bound: Boolean = false,
    ): Boolean = store_bound(
        dedupe_key,
        plaintext,
        sender,
        conversation_id,
        unconfirmed_sender,
        flagged,
        account_bound,
    ).stored

    suspend fun store_bound(
        dedupe_key: String,
        plaintext: String,
        sender: String,
        conversation_id: String,
        unconfirmed_sender: Boolean,
        flagged: Boolean = false,
        account_bound: Boolean = false,
    ): Stored {
        if (dedupe_key.isBlank() || plaintext.isEmpty()) return Stored(false, false)
        if (plaintext.toByteArray(Charsets.UTF_8).size > max_plaintext_bytes) return Stored(false, false)
        val payload = encode_bound_payload(sender, conversation_id, plaintext, unconfirmed_sender, flagged, account_bound)
        val bound = post_sealed(bound_key(dedupe_key), payload, bound_aad_for(dedupe_key))
        val bound_durable = bound is EscrowUpload.Stored && bound.durable
        if (bound !is EscrowUpload.Stored) return Stored(false, false)
        if (org.astermail.android.api.keys.BoundWriteSwitches.escrow()) return Stored(true, bound_durable)
        val unbound = post_sealed(dedupe_key, plaintext.toByteArray(Charsets.UTF_8), aad_for(dedupe_key))
        val unbound_durable = unbound is EscrowUpload.Stored && unbound.durable
        return Stored(true, bound_durable && unbound_durable)
    }

    private suspend fun post_sealed(row_key: String, payload: ByteArray, aad: ByteArray): EscrowUpload {
        val base = state_store.write_master_key()
        val escrow_key = try {
            base?.let { derive_escrow_key(it) }
        } finally {
            base?.fill(0)
        }
        if (escrow_key == null) {
            payload.fill(0)
            return EscrowUpload.Failed
        }
        if (!saved_copy_owner_holds()) {
            escrow_key.fill(0)
            payload.fill(0)
            return EscrowUpload.Failed
        }
        val nonce = RatchetCrypto.random_bytes(nonce_length)
        val sealed = try {
            RatchetCrypto.aes_gcm_encrypt(payload, escrow_key, nonce, aad)
        } finally {
            escrow_key.fill(0)
            payload.fill(0)
        }
        return ratchet_api.upload_plaintext_escrow_durable(
            PlaintextEscrowEntry(
                message_id = row_key,
                encrypted_plaintext = RatchetCrypto.b64_encode(sealed),
                plaintext_nonce = RatchetCrypto.b64_encode(nonce),
                durable = true,
            ),
        )
    }

    suspend fun forget(message_ids: Collection<String>, still_current: () -> Boolean = { true }): Boolean {
        val gone = message_ids.filter { it.isNotBlank() }.toSet()
        if (gone.isEmpty()) return true
        val row_keys = ArrayList<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < max_forget_pages) {
            pages++
            if (!still_current()) return false
            val page = ratchet_api.list_plaintext_escrows(cursor) ?: return false
            page.entries
                .map { it.message_id }
                .filterTo(row_keys) {
                    it.removePrefix(bound_key_prefix).removePrefix(IDENTITY_ESCROW_PREFIX).substringBefore(':') in gone
                }
            cursor = page.next_cursor ?: break
        }
        var done = true
        row_keys.chunked(forget_batch).forEach {
            if (!still_current() || !ratchet_api.delete_plaintext_escrows(it)) done = false
        }
        return done
    }

    suspend fun fetch(dedupe_key: String): String? {
        if (dedupe_key.isBlank()) return null
        return fetch_older(dedupe_key, state_store.copy_history(dedupe_key) ?: return null)
    }

    private suspend fun fetch_older(dedupe_key: String, history: RatchetStateStore.CopyHistory): String? {
        if (!history.allows_older()) return null
        val opened = open_row(dedupe_key, aad_for(dedupe_key))?.payload ?: return null
        return try {
            if (!history.allows_older()) return null
            String(opened, Charsets.UTF_8)
        } finally {
            opened.fill(0)
        }
    }

    suspend fun fetch_bound(dedupe_key: String, sender: String, conversation_id: String): EscrowedPlaintext? {
        if (dedupe_key.isBlank()) return null
        val history = state_store.copy_history(dedupe_key) ?: return null
        val entry = fetch_row(bound_key(dedupe_key))
        val attempt = entry?.let { open_entry(it, bound_aad_for(dedupe_key)) }
        if (attempt == null || !attempt.had_storage_key) {
            val identity = lookup_identity_copy(dedupe_key)
            if (identity != null) {
                val payload = identity.payload ?: return null
                if (!payload_matches_binding(payload, sender, conversation_id)) return null
                if (!history.remember()) return null
                return verified_copy(payload)
            }
        }
        val opened = attempt?.opened
        val bound = opened?.let { row ->
            try {
                decode_bound_payload(row.payload)
            } finally {
                row.payload.fill(0)
            }
        }
        if (bound != null) {
            if (!payload_matches_binding(bound, sender, conversation_id)) return null
            if (!opened.under_write_key) {
                if (!history.is_current()) return null
                return EscrowedPlaintext(bound.plaintext, verified = false, unconfirmed_sender = true, flagged = bound.flagged)
            }
            if (!history.remember()) return null
            return verified_copy(bound)
        }
        val legacy = fetch_older(dedupe_key, history) ?: return null
        return EscrowedPlaintext(plaintext = legacy, verified = false, unconfirmed_sender = true)
    }

    private fun verified_copy(payload: BoundEscrowPayload) = EscrowedPlaintext(
        plaintext = payload.plaintext,
        verified = true,
        unconfirmed_sender = payload.unconfirmed_sender || payload.flagged,
        flagged = payload.flagged,
        account_bound = payload.account_bound && !payload.unconfirmed_sender && !payload.flagged,
    )

    private class IdentityCopy(val payload: BoundEscrowPayload?)

    private suspend fun lookup_identity_copy(dedupe_key: String): IdentityCopy? {
        val keys = state_store.identity_jwk_candidates().mapNotNull { derive_identity_escrow_key(it) }
        try {
            if (keys.isEmpty()) return null
            val entry = fetch_row(identity_escrow_row_id(dedupe_key)) ?: return null
            val sealed = decode_entry(entry) ?: return IdentityCopy(null)
            val aad = identity_escrow_aad(dedupe_key)
            val opened = keys.firstNotNullOfOrNull { open_bytes(sealed.first, it, sealed.second, aad) }
                ?: return IdentityCopy(null)
            return try {
                IdentityCopy(decode_bound_payload(opened))
            } finally {
                opened.fill(0)
            }
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private class OpenedRow(val payload: ByteArray, val under_write_key: Boolean)

    private class RowAttempt(val opened: OpenedRow?, val had_storage_key: Boolean)

    private suspend fun open_row(row_key: String, aad: ByteArray): OpenedRow? =
        fetch_row(row_key)?.let { open_entry(it, aad).opened }

    private suspend fun fetch_row(row_key: String): PlaintextEscrowEntry? =
        try {
            ratchet_api.fetch_plaintext_escrow(row_key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

    private fun decode_entry(entry: PlaintextEscrowEntry): Pair<ByteArray, ByteArray>? {
        val ciphertext: ByteArray
        val nonce: ByteArray
        try {
            ciphertext = RatchetCrypto.b64_decode(entry.encrypted_plaintext)
            nonce = RatchetCrypto.b64_decode(entry.plaintext_nonce)
        } catch (_: Throwable) {
            return null
        }
        if (nonce.size != nonce_length) return null
        return ciphertext to nonce
    }

    private fun open_entry(entry: PlaintextEscrowEntry, aad: ByteArray): RowAttempt {
        val (ciphertext, nonce) = decode_entry(entry) ?: return RowAttempt(null, had_storage_key = true)
        val bases = state_store.master_key_candidates()
        var had_storage_key = false
        try {
            for (base in bases) {
                if (StorageWriteKey.is_public_mail_kek(base)) continue
                had_storage_key = true
                val escrow_key = derive_escrow_key(base)
                val opened = try {
                    open_bytes(ciphertext, escrow_key, nonce, aad)
                } finally {
                    escrow_key.fill(0)
                }
                if (opened != null) {
                    state_store.note_master_key_use(base)
                    return RowAttempt(OpenedRow(opened, is_write_key(base)), had_storage_key = true)
                }
            }
            return RowAttempt(null, had_storage_key)
        } finally {
            bases.forEach { it.fill(0) }
        }
    }

    private fun is_write_key(base: ByteArray): Boolean {
        val write_key = state_store.write_master_key() ?: return false
        return try {
            MessageDigest.isEqual(write_key, base)
        } finally {
            write_key.fill(0)
        }
    }

    companion object {
        internal const val max_plaintext_bytes = 100 * 1024
        private const val nonce_length = 12
        private const val escrow_salt = "Aster_Mail_Plaintext_Escrow"
        private const val escrow_info = "plaintext_escrow_key"
        private const val max_forget_pages = 40
        private const val forget_batch = 500
        private const val aad_prefix = "aster.escrow.v2\u0000"
        private const val bound_aad_prefix = "aster.escrow.v3\u0000"
        private const val bound_key_prefix = "v3:"
        private val header_json = Json { ignoreUnknownKeys = true }

        fun dedupe_key(message_id: String, header: MessageHeader): String =
            "$message_id:${header.dh_public}:${header.message_number}"

        fun bound_key(dedupe_key: String): String = bound_key_prefix + dedupe_key

        fun derive_escrow_key(base: ByteArray): ByteArray =
            RatchetCrypto.hkdf_sha256(
                ikm = base,
                salt = escrow_salt.toByteArray(Charsets.UTF_8),
                info = escrow_info.toByteArray(Charsets.UTF_8),
                length = 32,
            )

        fun aad_for(dedupe_key: String): ByteArray = (aad_prefix + dedupe_key).toByteArray(Charsets.UTF_8)

        fun bound_aad_for(dedupe_key: String): ByteArray =
            (bound_aad_prefix + dedupe_key).toByteArray(Charsets.UTF_8)

        fun normalize_sender(sender: String): String = sender.trim().lowercase(java.util.Locale.ROOT)

        fun encode_bound_payload(
            sender: String,
            conversation_id: String,
            plaintext: String,
            unconfirmed_sender: Boolean,
            flagged: Boolean = false,
            account_bound: Boolean = false,
        ): ByteArray {
            val header = buildJsonObject {
                put("s", normalize_sender(sender))
                put("c", conversation_id)
                if (unconfirmed_sender || flagged) put("u", 1)
                if (flagged) put("m", 1)
                if (account_bound && !unconfirmed_sender && !flagged) put("b", 1)
            }
            return "$header\n$plaintext".toByteArray(Charsets.UTF_8)
        }

        fun decode_bound_payload(bytes: ByteArray): BoundEscrowPayload? {
            val text = String(bytes, Charsets.UTF_8)
            val split = text.indexOf('\n')
            if (split < 0) return null
            val header = try {
                header_json.parseToJsonElement(text.substring(0, split)) as? JsonObject
            } catch (_: Throwable) {
                null
            } ?: return null
            val sender = (header["s"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val conversation_id = (header["c"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val flag = (header["u"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            val mark = (header["m"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            val bound_bit = (header["b"] as? JsonPrimitive)?.takeIf { !it.isString }?.content
            return BoundEscrowPayload(
                sender = sender,
                conversation_id = conversation_id,
                plaintext = text.substring(split + 1),
                unconfirmed_sender = flag == 1.0,
                flagged = mark == 1.0,
                account_bound = bound_bit == "1",
            )
        }

        fun writes_bound_bit(
            session_bound: Boolean,
            unconfirmed_sender: Boolean,
            downgraded: Boolean,
            standing: SenderKeyStanding?,
            continuity: SenderIdentityContinuity,
        ): Boolean =
            session_bound &&
                !unconfirmed_sender &&
                !downgraded &&
                !SenderKeyRetirement.is_retired(standing) &&
                (standing == null || SenderKeyRetirement.confirms(standing)) &&
                continuity == SenderIdentityContinuity.KNOWN

        fun payload_matches_binding(payload: BoundEscrowPayload, sender: String, conversation_id: String): Boolean =
            payload.sender == normalize_sender(sender) && payload.conversation_id == conversation_id

        fun seal(plaintext: ByteArray, escrow_key: ByteArray, nonce: ByteArray, dedupe_key: String): ByteArray =
            RatchetCrypto.aes_gcm_encrypt(plaintext, escrow_key, nonce, aad_for(dedupe_key))

        fun open(ciphertext: ByteArray, escrow_key: ByteArray, nonce: ByteArray, dedupe_key: String): String? {
            val plaintext = open_bytes(ciphertext, escrow_key, nonce, aad_for(dedupe_key)) ?: return null
            return try {
                String(plaintext, Charsets.UTF_8)
            } finally {
                plaintext.fill(0)
            }
        }

        private fun open_bytes(ciphertext: ByteArray, escrow_key: ByteArray, nonce: ByteArray, aad: ByteArray): ByteArray? =
            try {
                RatchetCrypto.aes_gcm_decrypt(ciphertext, escrow_key, nonce, aad)
            } catch (_: Throwable) {
                null
            }
    }
}
