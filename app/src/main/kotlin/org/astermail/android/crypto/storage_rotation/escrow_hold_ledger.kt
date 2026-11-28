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

import android.content.SharedPreferences
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val ESCROW_HOLD_MIN_PASSES = 3
const val ESCROW_HOLD_MIN_AGE_MS = 30L * 24 * 60 * 60 * 1000
const val MAX_ESCROW_HOLDS = 1000
const val PUBLIC_CONSTANT_ESCROW_HOLDS = "public_constant_escrow_holds"
private const val HOLD_HASH_BYTES = 8

@Serializable
data class EscrowHold(
    @SerialName("f") val first_held_ms: Long,
    @SerialName("p") var passes: Int,
    @SerialName("l") var last_pass: Long,
    @SerialName("r") var fresh: Boolean,
    @SerialName("d") val digest: String,
)

@Serializable
data class EscrowHoldLedger(
    @SerialName("k") val key_id: String,
    @SerialName("n") var pass: Long = 0,
    @SerialName("h") val holds: MutableMap<String, EscrowHold> = mutableMapOf(),
)

interface HoldLedgerStore {
    fun load(): String?
    fun save(raw: String)
    fun clear()
}

class MemoryHoldLedgerStore(var raw: String? = null) : HoldLedgerStore {
    override fun load(): String? = raw
    override fun save(raw: String) {
        this.raw = raw
    }
    override fun clear() {
        raw = null
    }
}

class PrefsHoldLedgerStore(private val prefs: SharedPreferences?, private val key: String) : HoldLedgerStore {
    override fun load(): String? = prefs?.getString(key, null)
    override fun save(raw: String) {
        prefs?.edit()?.putString(key, raw)?.apply()
    }
    override fun clear() {
        prefs?.edit()?.remove(key)?.apply()
    }
}

private val hold_json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun encode_hold_ledger(ledger: EscrowHoldLedger): String = hold_json.encodeToString(EscrowHoldLedger.serializer(), ledger)

fun decode_hold_ledger(raw: String?): EscrowHoldLedger? {
    if (raw.isNullOrBlank()) return null
    return runCatching { hold_json.decodeFromString(EscrowHoldLedger.serializer(), raw) }.getOrNull()
}

private fun short_hex(text: String): String =
    sha256(text.toByteArray(Charsets.UTF_8)).copyOf(HOLD_HASH_BYTES).joinToString("") { "%02x".format(it) }

fun escrow_hold_id(message_id: String): String = short_hex("id\u0000$message_id")

fun escrow_hold_digest(ciphertext_b64: String?, nonce_b64: String?): String =
    short_hex("row\u0000${ciphertext_b64.orEmpty()}\u0000${nonce_b64.orEmpty()}")

class EscrowHoldTracker(
    private val store: HoldLedgerStore,
    private val vault_fresh: Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var ledger: EscrowHoldLedger? = null
    private var dirty = false

    fun open(key_id: String) {
        val loaded = decode_hold_ledger(runCatching { store.load() }.getOrNull())
        val usable = loaded != null && loaded.key_id == key_id && loaded.pass >= 0 && loaded.holds.size <= MAX_ESCROW_HOLDS
        ledger = if (usable) loaded else EscrowHoldLedger(key_id)
        dirty = !usable
    }

    private fun sound(hold: EscrowHold, at: Long, pass: Long): Boolean =
        hold.first_held_ms in 1..at && hold.passes >= 1 && hold.last_pass in (pass - 1).coerceAtLeast(0)..pass && hold.passes <= hold.last_pass + 1 && hold.digest.isNotEmpty()

    fun observe_unreadable(message_id: String, ciphertext_b64: String?, nonce_b64: String?): Boolean {
        val book = ledger ?: return false
        val id = escrow_hold_id(message_id)
        val digest = escrow_hold_digest(ciphertext_b64, nonce_b64)
        val at = now()
        val prior = book.holds[id]
        val hold = if (prior != null && sound(prior, at, book.pass) && prior.digest == digest) {
            prior
        } else {
            if (prior == null && book.holds.size >= MAX_ESCROW_HOLDS) return false
            if (at <= 0) return false
            EscrowHold(first_held_ms = at, passes = 0, last_pass = -1, fresh = false, digest = digest)
        }
        var changed = hold !== prior
        if (hold.last_pass != book.pass) {
            hold.passes = saturating_add(hold.passes, 1)
            hold.last_pass = book.pass
            changed = true
        }
        if (vault_fresh && !hold.fresh) {
            hold.fresh = true
            changed = true
        }
        if (changed) {
            book.holds[id] = hold
            dirty = true
        }
        val done = hold.passes >= ESCROW_HOLD_MIN_PASSES && at - hold.first_held_ms >= ESCROW_HOLD_MIN_AGE_MS && hold.fresh
        return done
    }

    fun observe_readable(message_id: String) {
        val book = ledger ?: return
        if (book.holds.remove(escrow_hold_id(message_id)) != null) dirty = true
    }

    fun save() {
        val book = ledger ?: return
        if (!dirty) return
        if (runCatching { store.save(encode_hold_ledger(book)) }.isSuccess) dirty = false
    }

    fun finish_pass() {
        val book = ledger ?: return
        book.holds.entries.removeAll { it.value.last_pass != book.pass }
        book.pass += 1
        dirty = true
        save()
    }

    fun clear() {
        ledger = null
        dirty = false
        runCatching { store.clear() }
    }
}
