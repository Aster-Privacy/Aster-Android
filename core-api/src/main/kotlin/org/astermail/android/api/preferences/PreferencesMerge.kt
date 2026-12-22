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

package org.astermail.android.api.preferences

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

private fun json_kind_matches(incoming: JsonElement, base: JsonElement): Boolean {
    if (incoming !is JsonPrimitive || base !is JsonPrimitive) {
        return incoming::class == base::class
    }
    return when {
        base.isString -> incoming.isString
        base.booleanOrNull != null -> !incoming.isString && incoming.booleanOrNull != null
        base.longOrNull != null || base.doubleOrNull != null ->
            !incoming.isString && (incoming.longOrNull != null || incoming.doubleOrNull != null)
        else -> true
    }
}

const val FONT_SIZE_SCALE_KEY = "font_size_scale"

fun font_size_bucket(px: Int): String = when {
    px <= 14 -> "small"
    px <= 16 -> "default"
    px <= 18 -> "large"
    else -> "extra_large"
}

private fun coerce_font_size_scale(key: String, incoming: JsonElement, base: JsonElement): JsonElement {
    if (key != FONT_SIZE_SCALE_KEY) return incoming
    if (base !is JsonPrimitive || !base.isString) return incoming
    if (incoming !is JsonPrimitive || incoming.isString) return incoming
    val px = incoming.doubleOrNull ?: return incoming
    return JsonPrimitive(font_size_bucket(Math.round(px).toInt()))
}

val web_preference_key_aliases = mapOf(
    "underline_links" to "link_underlines",
    "confirm_delete" to "confirm_before_delete",
    "confirm_archive" to "confirm_before_archive",
    "confirm_spam" to "confirm_before_spam",
    "block_external_images" to "block_remote_images",
    "force_dark_emails" to "force_dark_mode_emails",
    "mark_as_read" to "mark_as_read_delay",
    "folder_lock_mode" to "protected_folder_lock_mode",
)

val read_only_preference_keys = setOf(
    "calendar_week_starts_on",
)

private val string_list_keys = setOf(SIDEBAR_SECTION_ORDER_KEY, SIDEBAR_HIDDEN_ITEMS_KEY, TRUSTED_IMAGE_DOMAINS_KEY)

val fallback_preference_key_aliases = mapOf(
    "send_read_receipts" to "show_read_receipts",
)

fun merge_decrypted_preferences(
    json: Json,
    json_str: String,
    previous: UserPreferences?,
): UserPreferences {
    val incoming = json.parseToJsonElement(json_str).jsonObject
    val base = json.encodeToJsonElement(
        UserPreferences.serializer(),
        previous ?: UserPreferences(),
    ).jsonObject
    val merged = buildJsonObject {
        for ((k, base_value) in base) {
            val alias_value = web_preference_key_aliases[k]?.let { incoming[it] }
            val fallback_value = fallback_preference_key_aliases[k]?.let { incoming[it] }
            val own_value = incoming[k]
            val raw_value = when {
                alias_value != null && alias_value != own_value -> alias_value
                own_value != null -> own_value
                else -> fallback_value
            }
            val in_value = raw_value
                ?.let { coerce_font_size_scale(k, it, base_value) }
                ?.let { if (k in string_list_keys) string_entries_only(it) else it }
            put(k, if (in_value != null && json_kind_matches(in_value, base_value)) in_value else base_value)
        }
    }
    return normalize_sidebar_layout_preferences(
        normalize_order_preferences(
            json.decodeFromJsonElement(UserPreferences.serializer(), merged),
        ),
    ).let { prefs ->
        val tone = normalize_emoji_skin_tone(prefs.emoji_skin_tone)
        if (tone == prefs.emoji_skin_tone) prefs else prefs.copy(emoji_skin_tone = tone)
    }
}

fun rebase_preferences_changes(
    json: Json,
    base: UserPreferences,
    baseline: UserPreferences?,
    updated: UserPreferences,
): UserPreferences {
    val base_obj = json.encodeToJsonElement(UserPreferences.serializer(), base).jsonObject
    val baseline_obj = json.encodeToJsonElement(
        UserPreferences.serializer(),
        baseline ?: UserPreferences(),
    ).jsonObject
    val updated_obj = json.encodeToJsonElement(UserPreferences.serializer(), updated).jsonObject
    val merged = buildJsonObject {
        for ((k, base_value) in base_obj) {
            val new_value = updated_obj[k]
            if (k == LEARNED_CATEGORY_SENDERS_KEY || k == TRUSTED_IMAGE_DOMAINS_KEY) continue
            put(k, if (new_value != null && new_value != baseline_obj[k]) new_value else base_value)
        }
    }
    return json.decodeFromJsonElement(UserPreferences.serializer(), merged).copy(
        learned_category_senders = rebase_learned_category_senders(
            server = base.learned_category_senders,
            baseline = baseline?.learned_category_senders,
            local = updated.learned_category_senders,
        ),
        trusted_image_domains = rebase_trusted_image_domains(
            server = base.trusted_image_domains,
            baseline = baseline?.trusted_image_domains,
            local = updated.trusted_image_domains,
        ),
    )
}

fun encode_preferences_preserving_unknown(
    json: Json,
    prefs: UserPreferences,
    original_json_str: String?,
): String {
    val known = json.encodeToJsonElement(UserPreferences.serializer(), prefs).jsonObject
    val original = original_json_str
        ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        ?: return json.encodeToString(
            JsonObject.serializer(),
            JsonObject(known.filterKeys { it !in read_only_preference_keys }),
        )
    val known_keys = known.keys
    val merged = buildJsonObject {
        for ((k, v) in original) if (k !in known_keys) put(k, v)
        for ((k, v) in known) if (k !in read_only_preference_keys) put(k, v)
        for (k in read_only_preference_keys) original[k]?.let { put(k, it) }
        preserved_font_size_scale(known, original)?.let { put(FONT_SIZE_SCALE_KEY, it) }
        for ((own_key, web_key) in web_preference_key_aliases) {
            val v = known[own_key] ?: continue
            put(web_key, v)
        }
        for ((own_key, web_key) in fallback_preference_key_aliases) {
            val v = known[own_key] ?: continue
            put(web_key, v)
        }
    }
    return json.encodeToString(JsonObject.serializer(), merged)
}

private fun preserved_font_size_scale(known: JsonObject, original: JsonObject): JsonElement? {
    val original_value = original[FONT_SIZE_SCALE_KEY] as? JsonPrimitive ?: return null
    if (original_value.isString) return null
    val px = original_value.doubleOrNull ?: return null
    val known_value = known[FONT_SIZE_SCALE_KEY] as? JsonPrimitive ?: return null
    if (!known_value.isString) return null
    return if (font_size_bucket(Math.round(px).toInt()) == known_value.content) original_value else null
}
