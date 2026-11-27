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

package org.astermail.android.crypto.storage_rotation

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.astermail.android.crypto.StorageWriteKey

const val PROBE_PREFERENCES_PATH = "/settings/v1/preferences"
const val PROBE_RECOVERY_EMAIL_PATH = "/core/v1/recovery/email"
const val PROBE_LABELS_PATH = "/mail/v1/labels"
const val PROBE_TAGS_PATH = "/mail/v1/tags"
const val PROBE_SUBSCRIPTIONS_PATH = "/settings/v1/preferences/subscriptions"
const val PROBE_SCHEDULED_PATH = "/mail/v1/scheduled"

private const val PROBE_PAGE_SIZE = 500
private const val PROBE_MAX_PAGES = 200

private const val PROBE_SCHEDULED_PAGE_SIZE = 100

private val probe_scheduled_statuses = setOf("pending", "sending", "failed")

private val probe_item_fields = listOf(
    "encrypted_name" to "name_nonce",
    "encrypted_color" to "color_nonce",
    "encrypted_icon" to "icon_nonce",
)

fun opens_under_public_constant(keys: List<ByteArray>, ciphertext_b64: String?, nonce_b64: String?): Boolean {
    val ciphertext = decode_b64(ciphertext_b64) ?: return false
    val nonce = decode_b64(nonce_b64) ?: return false
    return keys.any { key -> gcm_open(key, ciphertext, nonce)?.also { it.fill(0) } != null }
}

class PublicConstantProbeStep(
    private val identity_materials: () -> List<String?> = { emptyList() },
) : ResealStep {
    override val name: String = "public_constant_probe"

    override suspend fun run(ctx: ResealContext): StepResult {
        val progress = step_progress(ctx, name)
        if (progress.done) return StepResult.DONE
        val keys = StorageWriteKey.placeholder_probe_keys(identity_materials())
        try {
            val preferences = probe_blob(ctx, PROBE_PREFERENCES_PATH, "probe_preferences")
            count_blob(ctx, keys, preferences, "encrypted_preferences", "preferences_nonce")
            val recovery = probe_blob(ctx, PROBE_RECOVERY_EMAIL_PATH, "probe_recovery_email")
            count_blob(ctx, keys, recovery, "encrypted_email", "email_nonce")
            val subscriptions = probe_blob(ctx, PROBE_SUBSCRIPTIONS_PATH, "probe_subscriptions")
            count_blob(ctx, keys, subscriptions, "encrypted_subscriptions", "subscriptions_nonce")
            val labels_complete = probe_items(ctx, keys, PROBE_LABELS_PATH, "labels")
            val tags_complete = probe_items(ctx, keys, PROBE_TAGS_PATH, "tags")
            val scheduled_complete = probe_scheduled(ctx, keys)
            if (!labels_complete || !tags_complete || !scheduled_complete) return StepResult.INCOMPLETE
        } finally {
            keys.forEach { it.fill(0) }
        }
        return mark_step_done(ctx, progress)
    }

    private suspend fun probe_blob(ctx: ResealContext, path: String, what: String): JsonObject? {
        val reply = get_unless_not_found(ctx, path, what) ?: return null
        return reply.as_object() ?: throw ResealInterrupted("$what:shape")
    }

    private fun object_list(data: JsonObject, key: String, what: String): List<JsonObject> {
        val list = data[key] as? JsonArray ?: throw ResealInterrupted("$what:shape")
        return list.map { it as? JsonObject ?: throw ResealInterrupted("$what:shape") }
    }

    private fun has_more_flag(data: JsonObject, what: String): Boolean {
        val raw = data["has_more"] ?: throw ResealInterrupted("$what:shape")
        return (raw as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw ResealInterrupted("$what:shape")
    }

    private fun count_blob(ctx: ResealContext, keys: List<ByteArray>, row: JsonObject?, field: String, nonce_field: String) {
        if (row == null) return
        if (opens_under_public_constant(keys, row.str(field), row.str(nonce_field))) ctx.counts.unreadable += 1
    }

    private suspend fun probe_scheduled(ctx: ResealContext, keys: List<ByteArray>): Boolean {
        var offset = 0L
        var first_total: Long? = null
        repeat(PROBE_MAX_PAGES) {
            val page = get_optional(ctx, scheduled_page_path(offset), "probe_scheduled")
                ?: throw ResealInterrupted("probe_scheduled:missing")
            val data = page.as_object() ?: return false
            val total = data.long("total") ?: return false
            if (total < 0) throw ResealInterrupted("probe_scheduled:shape")
            if (first_total == null) first_total = total
            val items = object_list(data, "items", "probe_scheduled")
            for (item in items) {
                if ((item.str("status") ?: "pending") !in probe_scheduled_statuses) continue
                val id = item.str("id")?.takeIf { it.isNotEmpty() } ?: return false
                val detail = get_optional(ctx, "$PROBE_SCHEDULED_PATH/${url_component(id)}", "probe_scheduled_item")
                    .as_object() ?: return false
                if (!detail.str("ephemeral_key").isNullOrBlank()) continue
                if (detail.str("encrypted_envelope").isNullOrBlank()) return false
                count_blob(ctx, keys, detail, "encrypted_envelope", "envelope_nonce")
            }
            offset += items.size
            if (offset >= total) return scheduled_total_unchanged(ctx, first_total)
            if (items.isEmpty()) return false
        }
        return false
    }

    private suspend fun scheduled_total_unchanged(ctx: ResealContext, expected: Long?): Boolean {
        val page = get_optional(ctx, scheduled_page_path(0L), "probe_scheduled").as_object() ?: return false
        return page.long("total") == expected
    }

    private fun scheduled_page_path(offset: Long): String =
        "$PROBE_SCHEDULED_PATH?limit=$PROBE_SCHEDULED_PAGE_SIZE&offset=$offset"

    private suspend fun probe_items(ctx: ResealContext, keys: List<ByteArray>, path: String, list_key: String): Boolean {
        var offset = 0
        repeat(PROBE_MAX_PAGES) {
            val page = get_optional(ctx, "$path?limit=$PROBE_PAGE_SIZE&offset=$offset", "probe_$list_key")
                ?: throw ResealInterrupted("probe_$list_key:missing")
            val data = page.as_object() ?: throw ResealInterrupted("probe_$list_key:shape")
            val items = object_list(data, list_key, "probe_$list_key")
            for (item in items) {
                for ((field, nonce_field) in probe_item_fields) count_blob(ctx, keys, item, field, nonce_field)
            }
            if (!has_more_flag(data, "probe_$list_key")) return true
            if (items.isEmpty()) return false
            offset += items.size
        }
        return false
    }
}
