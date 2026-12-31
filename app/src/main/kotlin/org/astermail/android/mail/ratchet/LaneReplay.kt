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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

data class LaneReplayEntry(val k: String, val m: String, val t: Long, val u: Boolean = false)

data class LaneReplayRecord(val f: Long, val e: List<LaneReplayEntry>) {
    fun to_json(): JSONObject = JSONObject()
        .put("f", f)
        .put(
            "e",
            JSONArray().apply {
                e.forEach {
                    val entry = JSONObject().put("k", it.k).put("m", it.m).put("t", it.t)
                    if (it.u) entry.put("u", 1)
                    put(entry)
                }
            },
        )
}

data class LaneReplayClaim(val freshness: LaneFreshness, val record: LaneReplayRecord, val changed: Boolean)

enum class BootstrapClaim { FIRST, SAME_MESSAGE, REPLAYED, UNKNOWN }

data class BootstrapRecordClaim(val claim: BootstrapClaim, val record: LaneReplayRecord, val changed: Boolean)

enum class LaneSeed { RECORDED, SAME, CONFLICT, BELOW_FLOOR, FAILED }

data class LaneSeedOutcome(val seed: LaneSeed, val record: LaneReplayRecord, val changed: Boolean)

object LaneReplay {
    const val MAX_ENTRIES = 1024
    const val MAX_TOTAL_ENTRIES = 4096
    const val MAX_SENDERS = 256
    const val UNVOUCHED_SLACK = 256
    const val GLOBAL_FLOOR_KEY = "*"
    const val PENDING_PREFIX = "?"
    const val FUTURE_MS = 24L * 60 * 60 * 1000
    private const val DIGEST_BYTES = 16
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private val OPENING_RECORD_LABEL = "aster-bridge-opening-v2".toByteArray(Charsets.UTF_8)

    val EMPTY = LaneReplayRecord(0, emptyList())

    private val entry_order = compareBy<LaneReplayEntry>({ it.t }, { it.k }, { it.m })

    private fun short_digest(value: String): String =
        RatchetCrypto.b64_encode(
            RatchetCrypto.sha256(value.toByteArray(Charsets.UTF_8)).copyOfRange(0, DIGEST_BYTES),
        )

    fun key(conversation_id: String, snonce: String): String =
        short_digest("$conversation_id\n${canonical_text(snonce)}")

    fun message(message_id: String): String = short_digest(message_id)

    fun legacy_bootstrap_key(
        sender_identity_key: String,
        ephemeral_key: String,
        pq_ciphertext: String?,
        dh_public: String,
        message_number: String,
    ): String = short_digest(
        listOf(
            "bootstrap",
            sender_identity_key,
            ephemeral_key,
            pq_ciphertext.orEmpty(),
            dh_public,
            message_number,
        ).joinToString("\n"),
    )

    private fun decoded_part(value: String?): ByteArray? {
        if (value.isNullOrEmpty()) return null
        return runCatching { RatchetCrypto.b64_decode(value) }.getOrNull()
    }

    fun same_key_text(left: String, right: String): Boolean {
        if (left == right) return true
        val first = decoded_part(left)?.takeIf { it.isNotEmpty() } ?: return false
        val second = decoded_part(right)?.takeIf { it.isNotEmpty() } ?: return false
        return first.contentEquals(second)
    }

    private fun other_form_text(value: String?): String? =
        decoded_part(value)?.let { RatchetCrypto.other_point_form(it) }?.let { RatchetCrypto.b64_encode(it) }

    fun holds_point(held: Collection<String>, key: String): Boolean {
        if (held.any { same_key_text(it, key) }) return true
        if (held.isEmpty()) return false
        val other = other_form_text(key) ?: return false
        return held.any { same_key_text(it, other) }
    }

    private fun canonical_text(value: String): String =
        decoded_part(value)?.let { RatchetCrypto.b64_encode(it) } ?: value

    private fun wire_message_number(value: Int): Long? = if (value < 0) null else value.toLong()

    fun opening_record_key(sender_identity_key: String, recipient: RatchetRecipientData): String? {
        val framed = ByteArrayOutputStream()
        framed.write(OPENING_RECORD_LABEL)
        for (value in listOf(
            sender_identity_key,
            recipient.ephemeral_key,
            recipient.header.dh_public,
            recipient.nonce,
            recipient.ciphertext,
        )) {
            val part = decoded_part(value) ?: return null
            framed.write(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(part.size.toLong()).array())
            framed.write(part)
        }
        val message_number = wire_message_number(recipient.header.message_number) ?: return null
        framed.write(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(message_number.toInt()).array())
        return RatchetCrypto.b64_encode(
            RatchetCrypto.sha256(framed.toByteArray()).copyOfRange(0, DIGEST_BYTES),
        )
    }

    fun bootstrap_record_keys(sender_identity_key: String, recipient: RatchetRecipientData): List<String>? {
        val key = opening_record_key(sender_identity_key, recipient) ?: return null
        val ephemeral_key = recipient.ephemeral_key ?: return null
        val message_number = wire_message_number(recipient.header.message_number) ?: return null
        val as_sent = legacy_bootstrap_key(
            sender_identity_key,
            ephemeral_key,
            recipient.pq_ciphertext,
            recipient.header.dh_public,
            recipient.header.message_number.toString(),
        )
        val as_encoded = encoded_bootstrap_key(sender_identity_key, ephemeral_key, recipient, message_number)
        return listOf(key, as_sent, as_encoded).distinct()
    }

    private fun encoded_bootstrap_key(
        sender_identity_key: String,
        ephemeral_key: String,
        recipient: RatchetRecipientData,
        message_number: Long,
    ): String {
        val pq_ciphertext = recipient.pq_ciphertext
        val handshake_pq = if (recipient.pq_key_id != null && !pq_ciphertext.isNullOrEmpty()) {
            canonical_text(pq_ciphertext)
        } else {
            null
        }
        return legacy_bootstrap_key(
            canonical_text(sender_identity_key),
            canonical_text(ephemeral_key),
            handshake_pq,
            canonical_text(recipient.header.dh_public),
            message_number.toString(),
        )
    }

    fun other_form_record_keys(sender_identity_key: String, recipient: RatchetRecipientData): List<String> {
        val ephemeral_key = recipient.ephemeral_key ?: return emptyList()
        val message_number = wire_message_number(recipient.header.message_number) ?: return emptyList()
        val parts = listOf(sender_identity_key, ephemeral_key, recipient.header.dh_public)
        val others = parts.map { other_form_text(it) }
        return (1 until (1 shl parts.size)).flatMap { mask ->
            val form = parts.indices.map { index -> if (mask and (1 shl index) != 0) others[index] else parts[index] }
            val (identity, ephemeral, dh_public) = form.filterNotNull().takeIf { it.size == parts.size }
                ?: return@flatMap emptyList()
            val copy = recipient.copy(ephemeral_key = ephemeral, header = recipient.header.copy(dh_public = dh_public))
            listOfNotNull(
                opening_record_key(identity, copy),
                encoded_bootstrap_key(identity, ephemeral, copy, message_number),
            )
        }.distinct()
    }

    fun claim_bootstrap(
        stored: Any?,
        key: String,
        message: String,
        now: Long,
        may_evict: Boolean = true,
    ): BootstrapRecordClaim = claim_bootstrap(stored, listOf(key), message, now, may_evict)

    fun claim_bootstrap(
        stored: Any?,
        keys: List<String>,
        message: String,
        now: Long,
        may_evict: Boolean = true,
        other_keys: () -> List<String> = { emptyList() },
    ): BootstrapRecordClaim {
        val record = normalize(stored)
        val key = keys.firstOrNull() ?: return BootstrapRecordClaim(BootstrapClaim.UNKNOWN, record, changed = false)
        val prior = record.e.firstOrNull { it.k == key }
        if (prior != null) {
            val claim = when (prior.m) {
                message -> BootstrapClaim.SAME_MESSAGE
                pending(message) -> BootstrapClaim.UNKNOWN
                else -> BootstrapClaim.REPLAYED
            }
            return BootstrapRecordClaim(claim, record, changed = false)
        }
        val legacy = keys.drop(1).filter { it != key }
        val old_entries = record.e.filter { it.k in legacy }
        if (old_entries.map { it.m }.toSet().size > 1) {
            return BootstrapRecordClaim(BootstrapClaim.REPLAYED, record, changed = false)
        }
        val old = old_entries.firstOrNull()
        if (old != null) {
            val claim = when (old.m) {
                message -> BootstrapClaim.SAME_MESSAGE
                pending(message) -> BootstrapClaim.UNKNOWN
                else -> BootstrapClaim.REPLAYED
            }
            if (!may_evict && record.e.size >= MAX_ENTRIES) {
                return BootstrapRecordClaim(claim, record, changed = false)
            }
            return BootstrapRecordClaim(
                claim,
                cap(LaneReplayRecord(record.f, record.e.filterNot { it.k in legacy } + old.copy(k = key))),
                changed = true,
            )
        }
        val others = if (record.e.isEmpty()) emptySet() else other_keys().toSet()
        val other_messages = record.e.filter { it.k in others }.map { it.m }.toSet()
        if (other_messages.isNotEmpty()) {
            val claim = when {
                other_messages == setOf(message) -> BootstrapClaim.SAME_MESSAGE
                (other_messages - message) == setOf(pending(message)) -> BootstrapClaim.UNKNOWN
                else -> BootstrapClaim.REPLAYED
            }
            return BootstrapRecordClaim(claim, record, changed = false)
        }
        val claim = if (record.f > 0 || (!may_evict && record.e.size >= MAX_ENTRIES)) {
            BootstrapClaim.UNKNOWN
        } else {
            BootstrapClaim.FIRST
        }
        val stored_message = if (claim == BootstrapClaim.UNKNOWN) pending(message) else message
        return BootstrapRecordClaim(
            claim,
            cap(
                LaneReplayRecord(record.f, record.e + LaneReplayEntry(key, stored_message, maxOf(now, 1), u = !may_evict)),
            ),
            changed = true,
        )
    }

    fun pending(message: String): String = PENDING_PREFIX + message

    fun is_pending(stored_message: String): Boolean = stored_message.startsWith(PENDING_PREFIX)

    fun holds_pending(stored: Any?, message: String): Boolean {
        val marker = pending(message)
        return normalize(stored).e.any { it.m == marker }
    }

    fun is_count(value: Long): Boolean = value in 0..MAX_SAFE_INTEGER

    private fun count_of(value: Any?): Long? {
        val number = value as? Number ?: return null
        val whole = when (number) {
            is Int, is Long, is Short, is Byte -> number.toLong()
            else -> {
                val real = number.toDouble()
                if (real.isNaN() || real.isInfinite() || real != Math.floor(real)) return null
                real.toLong()
            }
        }
        return whole.takeIf { is_count(it) }
    }

    fun normalize(stored: Any?): LaneReplayRecord {
        val record = when (stored) {
            is LaneReplayRecord -> return stored
            is JSONObject -> stored
            is String -> runCatching { JSONObject(stored) }.getOrNull()
            else -> null
        } ?: return EMPTY
        val seen = HashSet<String>()
        val entries = ArrayList<LaneReplayEntry>()
        val list = record.opt("e") as? JSONArray
        if (list != null) {
            for (index in 0 until list.length()) {
                val entry = list.opt(index) as? JSONObject ?: continue
                val k = entry.opt("k") as? String
                val m = entry.opt("m") as? String
                val t = count_of(entry.opt("t"))
                if (k.isNullOrEmpty() || m.isNullOrEmpty() || t == null || !seen.add(k)) continue
                val u = entry.opt("u").let { it == true || (it as? Number)?.toInt() == 1 }
                entries.add(LaneReplayEntry(k, m, t, u))
            }
        }
        return LaneReplayRecord(count_of(record.opt("f")) ?: 0, entries)
    }

    fun cap(record: LaneReplayRecord): LaneReplayRecord {
        val sorted = record.e.sortedWith(entry_order)
        val loose_pending = sorted.filter { it.u && is_pending(it.m) }
        if (sorted.size <= MAX_ENTRIES + minOf(loose_pending.size, UNVOUCHED_SLACK)) {
            return LaneReplayRecord(record.f, sorted)
        }
        val quiet = ArrayList<LaneReplayEntry>()
        var excess = sorted.size - MAX_ENTRIES - minOf(loose_pending.size, UNVOUCHED_SLACK)
        val loose = sorted.filter { it.u && !is_pending(it.m) }.take(excess)
        quiet.addAll(loose)
        excess -= loose.size
        val spare = loose_pending.size - UNVOUCHED_SLACK
        if (spare > 0) quiet.addAll(loose_pending.take(spare))
        val held = sorted.size - quiet.size
        val room = MAX_ENTRIES + minOf(loose_pending.size - maxOf(spare, 0), UNVOUCHED_SLACK)
        val raising = if (held > room) {
            val vouched_resolved = sorted.filter { !it.u && !is_pending(it.m) }
            val vouched_pending = sorted.filter { !it.u && is_pending(it.m) }
            (vouched_resolved + vouched_pending).take(held - room)
        } else {
            emptyList()
        }
        val dropped = (quiet + raising).mapTo(HashSet()) { it.k }
        val floor = raising.maxOfOrNull { it.t }?.let { maxOf(record.f, it, 1) } ?: record.f
        return LaneReplayRecord(floor, sorted.filterNot { it.k in dropped })
    }

    private fun horizon(): Long = System.currentTimeMillis() + FUTURE_MS

    fun settle_times(stored: Any?): LaneReplayRecord {
        val record = normalize(stored)
        val limit = horizon()
        return LaneReplayRecord(
            minOf(record.f, limit),
            record.e.map { if (it.t > limit) it.copy(t = limit) else it },
        )
    }

    fun merge(primary: Any?, secondary: Any?): LaneReplayRecord {
        val first = normalize(primary)
        val second = normalize(secondary)
        val keys = first.e.mapTo(HashSet()) { it.k }
        val vouched = second.e.filter { !it.u }.associate { it.k to it.m }
        return cap(
            LaneReplayRecord(
                maxOf(first.f, second.f),
                first.e.map { if (it.u && vouched[it.k] == it.m) it.copy(u = false) else it } +
                    second.e.filterNot { it.k in keys },
            ),
        )
    }

    fun has_future_times(map: Any?): Boolean {
        val json = map as? JSONObject ?: return false
        val limit = horizon()
        return json.keys().asSequence().any { name ->
            val record = normalize(json.opt(name))
            record.f > limit || record.e.any { it.t > limit }
        }
    }

    fun global_floor(map: Any?): Long = normalize((map as? JSONObject)?.opt(GLOBAL_FLOOR_KEY)).f

    fun sender_record(map: Any?, sender_email: String): LaneReplayRecord {
        val json = map as? JSONObject ?: return EMPTY
        if (sender_email.isEmpty() || sender_email == GLOBAL_FLOOR_KEY) return EMPTY
        val record = normalize(json.opt(sender_email))
        val floor = global_floor(json)
        return if (floor > record.f) LaneReplayRecord(floor, record.e) else record
    }

    private fun recency(record: LaneReplayRecord): Long = maxOf(record.f, record.e.maxOfOrNull { it.t } ?: 0)

    private fun vouched_recency(record: LaneReplayRecord): Long =
        maxOf(record.f, record.e.filterNot { it.u }.maxOfOrNull { it.t } ?: 0)

    private fun holds_vouched(record: LaneReplayRecord): Boolean = record.f > 0 || record.e.any { !it.u }

    fun bound(records: Map<String, LaneReplayRecord>, floor: Long): Pair<Map<String, LaneReplayRecord>, Long> {
        var global = floor
        val ranked = records.entries.sortedWith(compareBy({ recency(it.value) }, { it.key }))
        val excess = ranked.size - MAX_SENDERS
        val kept = LinkedHashMap<String, LaneReplayRecord>()
        ranked.forEachIndexed { index, (sender, record) ->
            if (index < excess) {
                if (holds_vouched(record)) global = maxOf(global, vouched_recency(record), 1)
            } else {
                kept[sender] = record
            }
        }
        val all = kept.flatMap { (sender, record) -> record.e.map { sender to it } }
        if (all.size > MAX_TOTAL_ENTRIES) {
            val dropped = all.sortedWith(
                compareBy<Pair<String, LaneReplayEntry>>(
                    { !it.second.u },
                    { is_pending(it.second.m) },
                    { it.second.t },
                    { it.first },
                    { it.second.k },
                    { it.second.m },
                ),
            ).subList(0, all.size - MAX_TOTAL_ENTRIES)
            val raised = HashMap<String, Long>()
            val cut = HashMap<String, HashSet<String>>()
            for ((sender, entry) in dropped) {
                if (!entry.u) raised[sender] = maxOf(raised[sender] ?: 0, entry.t)
                cut.getOrPut(sender) { HashSet() }.add(entry.k)
            }
            for ((sender, keys) in cut) {
                val record = kept.getValue(sender)
                val floor = raised[sender]?.let { maxOf(record.f, it, 1) } ?: record.f
                kept[sender] = LaneReplayRecord(floor, record.e.filterNot { it.k in keys })
            }
        }
        return kept to global
    }

    fun merge_maps(primary: Any?, secondary: Any?): JSONObject {
        val left = primary as? JSONObject ?: JSONObject()
        val right = secondary as? JSONObject ?: JSONObject()
        val senders = LinkedHashSet<String>()
        left.keys().forEach { senders.add(it) }
        right.keys().forEach { senders.add(it) }
        val records = LinkedHashMap<String, LaneReplayRecord>()
        for (sender in senders) {
            if (sender.isEmpty() || sender == GLOBAL_FLOOR_KEY) continue
            records[sender] = settle_times(merge(left.opt(sender), right.opt(sender)))
        }
        val synced = minOf(maxOf(global_floor(left), global_floor(right)), horizon())
        val (kept, global) = bound(records, synced)
        val merged = JSONObject()
        if (global > 0) merged.put(GLOBAL_FLOOR_KEY, LaneReplayRecord(global, emptyList()).to_json())
        kept.forEach { (sender, record) -> merged.put(sender, record.to_json()) }
        return merged
    }

    fun claim(stored: Any?, key: String, message: String, sent_at: Long, vouched: Boolean = true): LaneReplayClaim {
        val record = settle_times(stored)
        val prior = record.e.firstOrNull { it.k == key }
        if (prior != null) {
            return LaneReplayClaim(
                if (prior.m == message) LaneFreshness.FRESH else LaneFreshness.REPLAYED,
                record,
                changed = false,
            )
        }
        if (!is_count(sent_at) || sent_at > horizon()) {
            return LaneReplayClaim(LaneFreshness.UNKNOWN, record, changed = false)
        }
        if (record.f > 0 && sent_at <= record.f) {
            return LaneReplayClaim(LaneFreshness.REPLAYED, record, changed = false)
        }
        return LaneReplayClaim(
            LaneFreshness.FRESH,
            cap(LaneReplayRecord(record.f, record.e + LaneReplayEntry(key, message, sent_at, u = !vouched))),
            changed = true,
        )
    }

    fun seed(stored: Any?, key: String, message: String, sent_at: Long, vouched: Boolean = true): LaneSeedOutcome {
        val record = settle_times(stored)
        val prior = record.e.firstOrNull { it.k == key }
        if (prior != null) {
            return LaneSeedOutcome(if (prior.m == message) LaneSeed.SAME else LaneSeed.CONFLICT, record, changed = false)
        }
        val at = minOf(maxOf(sent_at, 1), horizon())
        if (record.f > 0 && at <= record.f) return LaneSeedOutcome(LaneSeed.BELOW_FLOOR, record, changed = false)
        return LaneSeedOutcome(
            LaneSeed.RECORDED,
            cap(LaneReplayRecord(record.f, record.e + LaneReplayEntry(key, message, at, u = !vouched))),
            changed = true,
        )
    }
}
