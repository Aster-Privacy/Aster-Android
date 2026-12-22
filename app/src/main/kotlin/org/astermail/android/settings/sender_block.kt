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

package org.astermail.android.settings

import java.net.IDN
import java.security.MessageDigest
import java.util.Locale

enum class BlockMode(val wire: String) {
    block("block"),
    spam("spam"),
    ;

    companion object {
        val default_mode: BlockMode = block

        fun from_wire(value: String?): BlockMode? = when (value?.trim()?.lowercase(Locale.ROOT)) {
            "block", "delete" -> block
            "spam" -> spam
            else -> null
        }

        fun from_item(mode: String?, action: String?): BlockMode =
            from_wire(mode) ?: from_wire(action) ?: spam
    }
}

data class NormalizedSender(val value: String, val is_domain: Boolean) {
    val domain: String get() = if (is_domain) value else value.substringAfterLast('@')
}

private const val MAX_BLOCK_DOMAIN_LENGTH = 253
private const val MAX_BLOCK_VALUE_LENGTH = 320

fun normalize_block_sender(raw: String?): NormalizedSender? {
    if (raw == null) return null
    var value = raw.trim()
    if (value.length >= 2 && value.startsWith("<") && value.endsWith(">")) {
        value = value.substring(1, value.length - 1).trim()
    }
    value = value.lowercase(Locale.ROOT)
    if (value.isEmpty() || value.any { it.isWhitespace() }) return null
    val is_domain: Boolean
    val local: String?
    val raw_domain: String
    when {
        value.startsWith("@") -> {
            is_domain = true
            local = null
            raw_domain = value.substring(1)
        }
        !value.contains('@') -> {
            is_domain = true
            local = null
            raw_domain = value
        }
        else -> {
            is_domain = false
            val at = value.lastIndexOf('@')
            local = value.substring(0, at)
            raw_domain = value.substring(at + 1)
        }
    }
    val trimmed_domain = raw_domain.trimEnd('.')
    if (trimmed_domain.isEmpty() || trimmed_domain.contains('@')) return null
    val ascii_domain = try {
        IDN.toASCII(trimmed_domain).lowercase(Locale.ROOT)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (ascii_domain.isEmpty() || !ascii_domain.contains('.')) return null
    if (ascii_domain.length > MAX_BLOCK_DOMAIN_LENGTH) return null
    if (ascii_domain.split('.').any { it.isEmpty() }) return null
    if (local != null && local.isEmpty()) return null
    val normalized = if (local == null) ascii_domain else "$local@$ascii_domain"
    if (normalized.length > MAX_BLOCK_VALUE_LENGTH) return null
    return NormalizedSender(normalized, is_domain)
}

fun block_sender_hash(sender: NormalizedSender): String =
    MessageDigest.getInstance("SHA-256")
        .digest(sender.value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

fun block_sender_token_input(sender: NormalizedSender): String =
    (if (sender.is_domain) "domain:" else "") + sender.value

private val aster_system_domains = setOf("astermail.org", "aster.cx", "aster.me")

private val aster_system_local_parts = setOf(
    "noreply",
    "no-reply",
    "updates",
    "mailer-daemon",
    "postmaster",
    "hello",
    "support",
    "security",
    "privacy",
    "billing",
    "abuse",
    "legal",
    "press",
    "team",
)

fun is_aster_system_sender(raw: String?): Boolean {
    val sender = normalize_block_sender(raw) ?: return false
    if (sender.is_domain) return false
    if (sender.domain !in aster_system_domains) return false
    val local = sender.value.substringBeforeLast('@').substringBefore('+')
    return local in aster_system_local_parts
}

fun sender_matches_block(sender_email: String?, target: NormalizedSender): Boolean {
    val sender = normalize_block_sender(sender_email) ?: return false
    if (sender.is_domain) return false
    if (!target.is_domain) return sender.value == target.value
    val domain = sender.domain
    return domain == target.value || domain.endsWith("." + target.value)
}

data class BlockTrashCandidate(
    val id: String,
    val sender_email: String?,
    val is_trashed: Boolean,
)

fun select_block_trash_ids(rows: List<BlockTrashCandidate>, target: NormalizedSender): List<String> =
    rows.asSequence()
        .filter { it.id.isNotBlank() && !it.is_trashed && sender_matches_block(it.sender_email, target) }
        .map { it.id }
        .distinct()
        .toList()

data class BlockedSenderHeal(
    val sender_token: String,
    val sender_hash: String,
    val is_domain: Boolean,
)

fun blocked_sender_heal(
    sender_token: String,
    stored_hash: String?,
    stored_is_domain: Boolean,
    decrypted_address: String,
): BlockedSenderHeal? {
    if (sender_token.isBlank()) return null
    val normalized = normalize_block_sender(decrypted_address) ?: return null
    val expected_hash = block_sender_hash(normalized)
    val hash_matches = stored_hash?.lowercase(Locale.ROOT) == expected_hash
    if (hash_matches && stored_is_domain == normalized.is_domain) return null
    return BlockedSenderHeal(sender_token, expected_hash, normalized.is_domain)
}
