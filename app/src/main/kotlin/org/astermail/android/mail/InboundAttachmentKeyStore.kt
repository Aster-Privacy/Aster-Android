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

package org.astermail.android.mail

data class InboundAttachmentEntry(
    val key: String,
    val filename: String? = null,
    val content_type: String? = null,
    val content_id: String? = null,
    val size: Long? = null,
    val sha256: String? = null,
    val is_inline: Boolean = false,
    val sealed: Boolean = false,
    val manifest_verified: Boolean = false,
)

object InboundAttachmentKeyStore {

    private const val MAX_ENTRIES = 4096
    private const val MAX_SEALED_ITEMS = 1024
    private const val UNREADABLE_TTL_MS = 60_000L

    private val keys = BoundedKeyCache(MAX_ENTRIES)

    private val sealed_items = object : LinkedHashMap<String, Map<Int, InboundAttachmentEntry>>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Map<Int, InboundAttachmentEntry>>?,
        ): Boolean = size > MAX_SEALED_ITEMS
    }

    private val manifest_sources = HashMap<String, String>()

    private val conflicted_items = HashSet<String>()

    private val unreadable_lists = HashSet<String>()

    private val metas = object : LinkedHashMap<String, InboundAttachmentEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, InboundAttachmentEntry>?,
        ): Boolean = size > MAX_ENTRIES
    }

    private val unreadable = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Long>?,
        ): Boolean = size > MAX_ENTRIES
    }

    private val unencrypted_ids = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Unit>?,
        ): Boolean = size > MAX_ENTRIES
    }

    private val own_authored_ids = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Unit>?,
        ): Boolean = size > MAX_ENTRIES
    }

    private val sealed_marks = HashSet<String>()

    private val body_checked = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Unit>?,
        ): Boolean = size > MAX_ENTRIES
    }

    private val opened_bodies = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Unit>?,
        ): Boolean = size > MAX_ENTRIES
    }

    private val keyed_items = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Unit>?,
        ): Boolean {
            if (size <= MAX_ENTRIES) return false
            eldest?.let { opened_bodies.remove(it.key) }
            return true
        }
    }

    @Volatile
    private var marks_incomplete: (() -> Boolean)? = null

    @Volatile
    private var mark_lookup: ((String) -> Boolean)? = null

    @Volatile
    private var mark_recorder: ((String) -> Unit)? = null

    private val lock = Any()

    fun attach_seal_marks(
        lookup: ((String) -> Boolean)?,
        record: ((String) -> Unit)?,
        incomplete: (() -> Boolean)? = null,
    ) {
        mark_lookup = lookup
        mark_recorder = record
        marks_incomplete = incomplete
    }

    fun note_body_checked(mail_item_id: String?, readable: Boolean = true) {
        if (mail_item_id.isNullOrBlank()) return
        synchronized(lock) {
            body_checked[mail_item_id] = Unit
            if (readable) opened_bodies[mail_item_id] = Unit
        }
    }

    fun is_opened(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        return synchronized(lock) { opened_bodies.containsKey(mail_item_id) }
    }

    fun note_unreadable_list(mail_item_id: String?) {
        if (mail_item_id.isNullOrBlank()) return
        synchronized(lock) { unreadable_lists.add(mail_item_id) }
    }

    private fun is_unconfirmed(mail_item_id: String): Boolean {
        val incomplete = runCatching { marks_incomplete?.invoke() == true }.getOrDefault(true)
        if (!incomplete) return false
        return !synchronized(lock) { body_checked.containsKey(mail_item_id) }
    }

    fun forget_seal_marks() {
        synchronized(lock) { sealed_marks.clear() }
    }

    private fun is_marked(mail_item_id: String): Boolean {
        if (synchronized(lock) { sealed_marks.contains(mail_item_id) }) return true
        val persisted = runCatching { mark_lookup?.invoke(mail_item_id) == true }.getOrDefault(false)
        if (persisted) synchronized(lock) { sealed_marks.add(mail_item_id) }
        return persisted
    }

    private fun sealed_entries(mail_item_id: String): Map<Int, InboundAttachmentEntry>? {
        synchronized(lock) { sealed_items[mail_item_id] }?.let { return it }
        return if (is_marked(mail_item_id) || is_unconfirmed(mail_item_id)) emptyMap() else null
    }

    fun has_sealed_list(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        return synchronized(lock) { sealed_items.containsKey(mail_item_id) }
    }

    fun needs_sealed_list(mail_item_id: String?): Boolean =
        !mail_item_id.isNullOrBlank() && !has_sealed_list(mail_item_id) &&
            (is_marked(mail_item_id) || is_unconfirmed(mail_item_id))

    fun note_own_authored(mail_item_id: String?) {
        if (mail_item_id.isNullOrBlank()) return
        synchronized(lock) { own_authored_ids[mail_item_id] = Unit }
    }

    fun is_own_authored(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        return synchronized(lock) { own_authored_ids.containsKey(mail_item_id) }
    }

    fun register(mail_item_id: String?, seq_num: Int?, key: String?) {
        register(mail_item_id, seq_num, key, null, null, null, null)
    }

    fun register(
        mail_item_id: String?,
        seq_num: Int?,
        key: String?,
        filename: String?,
        content_type: String?,
        content_id: String?,
        size: Long?,
        unencrypted: Boolean = false,
    ) {
        if (mail_item_id.isNullOrBlank() || seq_num == null || key.isNullOrBlank()) return
        val id = entry_key(mail_item_id, seq_num)
        if (has_sealed_list(mail_item_id) || is_marked(mail_item_id)) return
        synchronized(lock) {
            if (sealed_items.containsKey(mail_item_id) || sealed_marks.contains(mail_item_id)) return
            keyed_items[mail_item_id] = Unit
            if (unencrypted) {
                if (keys.get(id) != null && !unencrypted_ids.containsKey(id)) return
                unencrypted_ids[id] = Unit
            } else {
                unencrypted_ids.remove(id)
            }
            keys.put(id, key.toByteArray(Charsets.UTF_8))
            unreadable.remove(id)
            if (filename == null && content_type == null && content_id == null && size == null) {
                metas.remove(id)
            } else {
                metas[id] = InboundAttachmentEntry(
                    key = key,
                    filename = filename,
                    content_type = content_type,
                    content_id = content_id,
                    size = size,
                )
            }
        }
    }

    fun register_from_envelope_json(
        mail_item_id: String?,
        envelope_json: String?,
        unencrypted: Boolean = false,
    ) {
        if (mail_item_id.isNullOrBlank() || envelope_json.isNullOrBlank()) return
        runCatching {
            val root = org.json.JSONObject(envelope_json)
            val entries = root.optJSONArray("attachment_keys") ?: return
            if (entries.length() > 0) synchronized(lock) { keyed_items[mail_item_id] = Unit }
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                if (!entry.has("seq")) continue
                register(
                    mail_item_id = mail_item_id,
                    seq_num = entry.optInt("seq", -1).takeIf { it >= 0 },
                    key = entry.optString("key", "").ifBlank { null },
                    filename = optional_string(entry, "filename"),
                    content_type = optional_string(entry, "content_type"),
                    content_id = optional_string(entry, "content_id"),
                    size = if (entry.has("size") && !entry.isNull("size")) {
                        entry.optLong("size", -1L).takeIf { it >= 0L }
                    } else {
                        null
                    },
                    unencrypted = unencrypted,
                )
            }
        }
    }

    fun register_sealed_manifest(
        mail_item_id: String?,
        manifest: org.json.JSONArray?,
        source: String? = null,
        verified_sender: Boolean = false,
    ): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        val conflict_mark = synchronized(lock) {
            val seen = manifest_sources[mail_item_id]
            if (conflicted_items.contains(mail_item_id) || (source != null && seen != null && seen != source)) {
                conflicted_items.add(mail_item_id)
                sealed_items[mail_item_id] = emptyMap()
                body_checked[mail_item_id] = Unit
                sealed_marks.add(mail_item_id)
            } else {
                if (source != null) manifest_sources[mail_item_id] = source
                null
            }
        }
        if (conflict_mark != null) {
            if (conflict_mark) runCatching { mark_recorder?.invoke(mail_item_id) }
            return true
        }
        if (manifest == null) return false
        val entries = read_sealed_entries(manifest, verified_sender)
        if (entries == null) {
            synchronized(lock) { unreadable_lists.add(mail_item_id) }
            return false
        }
        val first_mark = synchronized(lock) {
            unreadable_lists.remove(mail_item_id)
            sealed_items[mail_item_id] = entries
            body_checked[mail_item_id] = Unit
            sealed_marks.add(mail_item_id)
        }
        if (first_mark) runCatching { mark_recorder?.invoke(mail_item_id) }
        return true
    }

    fun is_sealed(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        if (synchronized(lock) { sealed_items.containsKey(mail_item_id) }) return true
        return is_marked(mail_item_id) || is_unconfirmed(mail_item_id)
    }

    fun is_row_listed(mail_item_id: String?, seq_num: Int?): Boolean {
        if (mail_item_id.isNullOrBlank()) return true
        val sealed = sealed_entries(mail_item_id) ?: return true
        return seq_num != null && sealed.containsKey(seq_num)
    }

    fun key(mail_item_id: String?, seq_num: Int?): String? {
        if (mail_item_id.isNullOrBlank() || seq_num == null) return null
        sealed_entries(mail_item_id)?.let { return it[seq_num]?.key }
        return synchronized(lock) {
            keys.get(entry_key(mail_item_id, seq_num))?.let { String(it, Charsets.UTF_8) }
        }
    }

    fun entry(mail_item_id: String?, seq_num: Int?): InboundAttachmentEntry? {
        if (mail_item_id.isNullOrBlank() || seq_num == null) return null
        val id = entry_key(mail_item_id, seq_num)
        sealed_entries(mail_item_id)?.let { return it[seq_num] }
        return synchronized(lock) {
            val key = keys.get(id)?.let { String(it, Charsets.UTF_8) } ?: return@synchronized null
            metas[id]?.copy(key = key) ?: InboundAttachmentEntry(key = key)
        }
    }

    fun is_opened_without_list(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank() || is_sealed(mail_item_id)) return false
        return synchronized(lock) {
            opened_bodies.containsKey(mail_item_id) && !unreadable_lists.contains(mail_item_id)
        }
    }

    fun is_opened_without_entries(mail_item_id: String?): Boolean {
        if (!is_opened_without_list(mail_item_id)) return false
        return synchronized(lock) { !keyed_items.containsKey(mail_item_id) }
    }

    fun filenames(mail_item_id: String?): List<String> {
        if (mail_item_id.isNullOrBlank()) return emptyList()
        val prefix = "$mail_item_id:"
        val sealed_list = sealed_entries(mail_item_id)
        return synchronized(lock) {
            val sealed = sealed_list?.values?.mapNotNull { it.filename }
            sealed ?: metas.entries.filter { it.key.startsWith(prefix) }.mapNotNull { it.value.filename }
        }.filter { it.isNotBlank() }.distinct()
    }

    fun listed_entries(mail_item_id: String?): List<InboundAttachmentEntry> {
        if (mail_item_id.isNullOrBlank()) return emptyList()
        val prefix = "$mail_item_id:"
        val sealed_list = sealed_entries(mail_item_id)
        return synchronized(lock) {
            sealed_list?.entries?.sortedBy { it.key }?.map { it.value }
                ?: metas.entries
                    .filter { it.key.startsWith(prefix) }
                    .sortedBy { it.key.removePrefix(prefix).toIntOrNull() ?: Int.MAX_VALUE }
                    .map { it.value }
        }.filterNot { it.is_inline }
    }

    fun mark_unreadable(mail_item_id: String?, seq_num: Int?) {
        if (mail_item_id.isNullOrBlank() || seq_num == null) return
        synchronized(lock) {
            unreadable[entry_key(mail_item_id, seq_num)] = android.os.SystemClock.elapsedRealtime()
        }
    }

    fun is_unreadable(mail_item_id: String?, seq_num: Int?): Boolean {
        if (mail_item_id.isNullOrBlank() || seq_num == null) return false
        val id = entry_key(mail_item_id, seq_num)
        return synchronized(lock) {
            val marked_at = unreadable[id] ?: return@synchronized false
            if (android.os.SystemClock.elapsedRealtime() - marked_at < UNREADABLE_TTL_MS) {
                true
            } else {
                unreadable.remove(id)
                false
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            keys.clear()
            unencrypted_ids.clear()
            sealed_items.clear()
            manifest_sources.clear()
            conflicted_items.clear()
            unreadable_lists.clear()
            sealed_marks.clear()
            body_checked.clear()
            opened_bodies.clear()
            keyed_items.clear()
            metas.clear()
            unreadable.clear()
            own_authored_ids.clear()
        }
    }

    fun size(): Int = synchronized(lock) { keys.size() }

    private fun optional_string(entry: org.json.JSONObject, name: String): String? {
        if (!entry.has(name) || entry.isNull(name)) return null
        return entry.optString(name, "").ifBlank { null }
    }

    private fun read_sealed_entries(
        manifest: org.json.JSONArray,
        verified_sender: Boolean,
    ): Map<Int, InboundAttachmentEntry>? {
        val entries = LinkedHashMap<Int, InboundAttachmentEntry>()
        for (index in 0 until manifest.length()) {
            val raw = manifest.opt(index) as? org.json.JSONObject ?: return null
            val (seq, entry) = read_sealed_entry(raw) ?: return null
            if (entries.containsKey(seq)) return null
            entries[seq] = entry.copy(manifest_verified = verified_sender)
        }
        return entries
    }

    private fun read_sealed_entry(raw: org.json.JSONObject): Pair<Int, InboundAttachmentEntry>? {
        val seq_value = raw.opt("seq") as? Number ?: return null
        val seq_double = seq_value.toDouble()
        if (seq_double < 0 || seq_double > Int.MAX_VALUE || seq_double != Math.floor(seq_double)) return null
        val key = raw.opt("key") as? String
        if (key.isNullOrEmpty()) return null
        val size = (raw.opt("size") as? Number)?.toDouble()
            ?.takeIf { it >= 0 && it == Math.floor(it) }
            ?.toLong()
        return seq_double.toInt() to InboundAttachmentEntry(
            key = key,
            filename = sealed_text(raw, "filename"),
            content_type = sealed_text(raw, "content_type"),
            content_id = sealed_text(raw, "content_id"),
            size = size,
            sha256 = sealed_text(raw, "sha256")?.trim()?.lowercase(java.util.Locale.ROOT),
            is_inline = raw.opt("is_inline") == true,
            sealed = true,
        )
    }

    private fun sealed_text(raw: org.json.JSONObject, name: String): String? =
        (raw.opt(name) as? String)?.takeIf { it.isNotEmpty() }

    private fun entry_key(mail_item_id: String, seq_num: Int): String = "$mail_item_id:$seq_num"
}
