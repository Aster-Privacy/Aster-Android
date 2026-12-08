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


package org.astermail.android.mail.invite

import android.content.SharedPreferences
import java.security.MessageDigest
import org.json.JSONObject

const val invite_answer_prefix = "aster_invite_answer:"
const val max_invite_answers = 200

data class invite_answer(
    val response: String,
    val sequence: Int,
    val at: Long,
)

data class invite_answer_target(
    val account_id: String,
    val uid: String?,
    val recurrence_id: String?,
    val organizer: String? = null,
)

interface invite_answer_storage {
    fun get(key: String): String?
    fun set(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>
}

class shared_prefs_answer_storage(private val prefs: SharedPreferences) : invite_answer_storage {
    override fun get(key: String): String? = runCatching { prefs.getString(key, null) }.getOrNull()
    override fun set(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
    override fun keys(): Set<String> = runCatching { prefs.all.keys.toSet() }.getOrDefault(emptySet())
}

fun invite_answer_key(target: invite_answer_target): String {
    val material = listOf(
        target.account_id,
        target.uid ?: "",
        target.recurrence_id ?: "",
        normalize_email(target.organizer ?: ""),
    ).joinToString("") { "${it.length}:$it;" }
    val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
    return invite_answer_prefix + digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

fun parse_invite_answer(raw: String?): invite_answer? {
    if (raw.isNullOrEmpty()) return null
    return try {
        val value = JSONObject(raw)
        val response = value.opt("response") as? String ?: return null
        if (response !in attendee_response.all) return null
        val sequence = value.opt("sequence") as? Number ?: return null
        val sequence_value = sequence.toDouble()
        if (sequence_value.isNaN() || sequence_value.isInfinite()) return null
        val at = value.opt("at") as? Number ?: return null
        invite_answer(response, sequence_value.toInt(), at.toLong())
    } catch (_: Exception) {
        null
    }
}

class invite_answers(
    private val storage: invite_answer_storage,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun read(target: invite_answer_target): invite_answer? {
        if (target.account_id.isEmpty() || target.uid.isNullOrEmpty()) return null
        return parse_invite_answer(storage.get(invite_answer_key(target)))
    }

    fun write(target: invite_answer_target, response: String, sequence: Int) {
        if (target.account_id.isEmpty() || target.uid.isNullOrEmpty()) return
        val key = invite_answer_key(target)
        prune(key)
        val value = JSONObject()
            .put("response", response)
            .put("sequence", sequence)
            .put("at", clock())
        storage.set(key, value.toString())
    }

    fun forget(target: invite_answer_target) {
        if (target.account_id.isEmpty() || target.uid.isNullOrEmpty()) return
        storage.remove(invite_answer_key(target))
    }

    private fun prune(keep: String) {
        val entries = storage.keys()
            .filter { it.startsWith(invite_answer_prefix) && it != keep }
            .map { it to (parse_invite_answer(storage.get(it))?.at ?: 0L) }
            .sortedBy { it.second }
        val overflow = entries.size - (max_invite_answers - 1)
        if (overflow <= 0) return
        entries.take(overflow).forEach { storage.remove(it.first) }
    }
}

fun answer_is_current(answer: invite_answer?, response: String, sequence: Int): Boolean =
    answer != null && answer.response == response && answer.sequence >= sequence
