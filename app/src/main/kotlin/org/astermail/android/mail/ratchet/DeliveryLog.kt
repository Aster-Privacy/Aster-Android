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
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

data class DeliveryEntry(val k: String, val m: String, val s: String, val t: Long)

enum class DeliveryVerdict { FIRST, SAME_ITEM, REPEAT, FAILED }

data class DeliveryJudgment(val verdict: DeliveryVerdict, val entries: Map<String, DeliveryEntry>, val changed: Boolean)

object DeliveryLog {
    const val LOCAL_LIMIT = 4096
    const val UNATTRIBUTED = "AAAAAAAA"
    private const val KEY_LENGTH = 22
    private const val TAG_LENGTH = 8
    private const val TIME_LENGTH = 6
    private const val NONCE_LENGTH = 12
    private const val POINT_LENGTH = 65
    private const val ENTRY_LENGTH = KEY_LENGTH * 2 + TAG_LENGTH + TIME_LENGTH
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz+/"
    private val entry_shape = Regex("^[A-Za-z0-9+/]+$")
    private const val MAX_TIME = 68719476735L

    private fun digest(parts: List<ByteArray>, length: Int): String {
        val framed = ByteBuffer.allocate(parts.sumOf { 4 + it.size })
        parts.forEach { framed.putInt(it.size).put(it) }
        val hashed = MessageDigest.getInstance("SHA-256").digest(framed.array())
        return Base64.getEncoder().withoutPadding().encodeToString(hashed.copyOf(length))
    }

    fun key(nonce_b64: String?, ciphertext_b64: String?): String? {
        if (nonce_b64 == null || ciphertext_b64 == null) return null
        return try {
            val nonce = RatchetCrypto.b64_decode(nonce_b64)
            val ciphertext = RatchetCrypto.b64_decode(ciphertext_b64)
            if (nonce.isEmpty() || ciphertext.isEmpty()) return null
            digest(listOf("delivery".toByteArray(Charsets.UTF_8), nonce, ciphertext), 16)
        } catch (_: Throwable) {
            null
        }
    }

    fun position(
        sender_identity_key: String?,
        dh_public: String?,
        message_number: Int,
        nonce_b64: String?,
    ): String? {
        if (sender_identity_key == null || dh_public == null || nonce_b64 == null || message_number < 0) return null
        return try {
            val identity = point_x(sender_identity_key) ?: return null
            val header_point = point_x(dh_public) ?: return null
            val nonce = RatchetCrypto.b64_decode(nonce_b64)
            if (nonce.size != NONCE_LENGTH) return null
            val number = ByteBuffer.allocate(4).putInt(message_number).array()
            digest(listOf("position".toByteArray(Charsets.UTF_8), identity, header_point, number, nonce), 16)
        } catch (_: Throwable) {
            null
        }
    }

    private fun point_x(point_b64: String): ByteArray? =
        RatchetCrypto.b64_decode(point_b64)
            .takeIf { it.size == POINT_LENGTH && it[0] == 0x04.toByte() }
            ?.copyOfRange(1, 33)

    fun item(message_id: String): String =
        digest(listOf("item".toByteArray(Charsets.UTF_8), message_id.toByteArray(Charsets.UTF_8)), 16)

    fun sender_tag(identity_key: String?): String {
        if (identity_key.isNullOrEmpty()) return UNATTRIBUTED
        return digest(listOf("sender".toByteArray(Charsets.UTF_8), identity_key.toByteArray(Charsets.UTF_8)), 6)
    }

    fun group_tag(pinned_fingerprint: String?, sender_email: String?): String {
        val pinned = pinned_fingerprint?.trim().orEmpty()
        if (pinned.isNotEmpty()) {
            return digest(listOf("pinned".toByteArray(Charsets.UTF_8), pinned.toByteArray(Charsets.UTF_8)), 6)
        }
        val address = sender_email?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        if (address.isEmpty()) return UNATTRIBUTED
        return digest(listOf("address".toByteArray(Charsets.UTF_8), address.toByteArray(Charsets.UTF_8)), 6)
    }

    private fun encode_time(seconds: Long): String {
        var rest = seconds.coerceIn(0L, MAX_TIME)
        val encoded = StringBuilder()
        repeat(TIME_LENGTH) {
            encoded.insert(0, DIGITS[(rest % 64).toInt()])
            rest /= 64
        }
        return encoded.toString()
    }

    private fun decode_time(encoded: String): Long =
        encoded.fold(0L) { seconds, digit -> seconds * 64 + DIGITS.indexOf(digit) }

    fun pack(entry: DeliveryEntry): String = entry.k + entry.m + entry.s + encode_time(entry.t)

    fun unpack(packed: String?): DeliveryEntry? {
        if (packed == null || packed.length != ENTRY_LENGTH || !entry_shape.matches(packed)) return null
        val tag_start = KEY_LENGTH * 2
        val time_start = tag_start + TAG_LENGTH
        return DeliveryEntry(
            packed.substring(0, KEY_LENGTH),
            packed.substring(KEY_LENGTH, tag_start),
            packed.substring(tag_start, time_start),
            decode_time(packed.substring(time_start)),
        )
    }

    fun settle(entries: MutableMap<String, DeliveryEntry>, entry: DeliveryEntry): Boolean {
        val held = entries[entry.k]
        if (held != null && (held.t < entry.t || (held.t == entry.t && held.m <= entry.m))) return false
        entries[entry.k] = entry
        return true
    }

    fun read(stored: String?): MutableMap<String, DeliveryEntry> {
        val entries = LinkedHashMap<String, DeliveryEntry>()
        if (stored.isNullOrBlank()) return entries
        val array = JSONArray(stored)
        for (index in 0 until array.length()) {
            unpack(array.optString(index, ""))?.let { settle(entries, it) }
        }
        return entries
    }

    private val oldest_first = compareBy<DeliveryEntry> { it.t }.thenBy { it.k }

    fun cap(entries: Map<String, DeliveryEntry>, limit: Int): List<DeliveryEntry> {
        val bounded = maxOf(limit, 0)
        if (entries.size <= bounded) return entries.values.toList()
        val groups = entries.values.groupBy { it.s }.values.map { ArrayDeque(it.sortedWith(oldest_first)) }
        val order = java.util.PriorityQueue<ArrayDeque<DeliveryEntry>>(
            maxOf(groups.size, 1),
            Comparator { a, b -> if (a.size != b.size) b.size.compareTo(a.size) else oldest_first.compare(a.first(), b.first()) },
        )
        order.addAll(groups)
        repeat(entries.size - bounded) {
            val largest = order.poll() ?: return@repeat
            largest.removeFirst()
            if (largest.isNotEmpty()) order.add(largest)
        }
        return groups.flatten()
    }

    fun write(entries: Map<String, DeliveryEntry>, limit: Int = LOCAL_LIMIT): String =
        JSONArray().apply {
            cap(entries, limit)
                .sortedWith(compareBy<DeliveryEntry> { it.t }.thenBy { it.k })
                .forEach { put(pack(it)) }
        }.toString()

    fun judge(
        entries: MutableMap<String, DeliveryEntry>,
        key: String,
        item: String,
        sender: String,
        now: Long,
        record: Boolean,
        position: String? = null,
        claims_key: Boolean = true,
    ): DeliveryJudgment {
        val keys = listOfNotNull(key, position)
        val oldest = keys.mapNotNull { entries[it] }.minWithOrNull(compareBy({ it.t }, { it.m != item }))
        val verdict = when {
            oldest == null -> DeliveryVerdict.FIRST
            oldest.m == item -> DeliveryVerdict.SAME_ITEM
            else -> DeliveryVerdict.REPEAT
        }
        val proven = if (claims_key) keys else listOfNotNull(position)
        val missing = if (record) proven.filterNot { it in entries } else emptyList()
        missing.forEach { entries[it] = DeliveryEntry(it, oldest?.m ?: item, oldest?.s ?: sender, oldest?.t ?: now) }
        return DeliveryJudgment(verdict, entries, changed = missing.isNotEmpty())
    }
}
