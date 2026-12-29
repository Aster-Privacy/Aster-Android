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

private const val EXPIRES_KEY = "message_expires_at"
private const val PASSWORD_KEY = "message_password"
private const val OPTIONS_KEY = "draft_options"
private const val UNRESOLVED_KEY = "unresolved"
private const val ATTACHMENTS_MISSING = "attachments_missing"
private const val FORCE_PGP_KEY = "force_pgp"
private const val PUBLIC_KEY_KEY = "attach_public_key"

@kotlinx.serialization.Serializable
data class DraftSendOptions(
    val message_expires_at: String? = null,
    val message_password: String? = null,
    val draft_options: String? = null,
    val damaged: Boolean = false,
) {
    fun expires_epoch_ms(): Long? = message_expires_at?.let {
        runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
    }

    fun forces_pgp(): Boolean = options_object()?.optBoolean(FORCE_PGP_KEY) == true

    fun public_key_choice(): Boolean? = options_object()?.opt(PUBLIC_KEY_KEY) as? Boolean

    fun with_public_key_choice(attach: Boolean?): DraftSendOptions {
        if (attach == null) return this
        val options = options_object() ?: org.json.JSONObject()
        options.put(PUBLIC_KEY_KEY, attach)
        return copy(draft_options = options.toString())
    }

    fun needs_review(now_ms: Long = System.currentTimeMillis()): Boolean {
        if (damaged) return true
        if (message_expires_at != null && (expires_epoch_ms() ?: 0L) <= now_ms) return true
        return unresolved().any { it != ATTACHMENTS_MISSING }
    }

    fun write_to(target: org.json.JSONObject) {
        message_expires_at?.let { target.put(EXPIRES_KEY, it) }
        message_password?.let { target.put(PASSWORD_KEY, it) }
        options_object()?.let { target.put(OPTIONS_KEY, it) }
    }

    fun resolved_with(expires_at: String?, password: String?, force_pgp: Boolean = forces_pgp()): DraftSendOptions {
        val options = options_object() ?: org.json.JSONObject().takeIf { force_pgp }
        if (options != null) {
            if (force_pgp) options.put(FORCE_PGP_KEY, true) else options.remove(FORCE_PGP_KEY)
            val kept = unresolved().filter { it == ATTACHMENTS_MISSING }
            if (kept.isEmpty()) options.remove(UNRESOLVED_KEY) else options.put(UNRESOLVED_KEY, org.json.JSONArray(kept))
        }
        return DraftSendOptions(
            message_expires_at = expires_at,
            message_password = password?.takeIf { it.isNotEmpty() },
            draft_options = options?.takeIf { it.length() > 0 }?.toString(),
        )
    }

    private fun options_object(): org.json.JSONObject? =
        draft_options?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }

    private fun unresolved(): List<String> {
        val list = options_object()?.optJSONArray(UNRESOLVED_KEY) ?: return emptyList()
        return (0 until list.length()).map { list.optString(it) }
    }
}

fun read_draft_send_options(source: org.json.JSONObject): DraftSendOptions {
    val expires = source.opt(EXPIRES_KEY)?.takeIf { it != org.json.JSONObject.NULL }
    val password = source.opt(PASSWORD_KEY)?.takeIf { it != org.json.JSONObject.NULL }
    val options = source.opt(OPTIONS_KEY)?.takeIf { it != org.json.JSONObject.NULL }
    return DraftSendOptions(
        message_expires_at = expires?.toString(),
        message_password = (password as? String)?.takeIf { it.isNotEmpty() },
        draft_options = (options as? org.json.JSONObject)?.toString(),
        damaged = (password != null && (password as? String).isNullOrEmpty()) ||
            (options != null && options !is org.json.JSONObject),
    )
}
