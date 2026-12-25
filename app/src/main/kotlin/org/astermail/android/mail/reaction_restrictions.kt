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

import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.mail.ratchet.HandshakeFloorRefusedException
import org.astermail.android.mail.ratchet.PinIdentity
import org.astermail.android.mail.ratchet.PostQuantumCoverage
import org.astermail.android.mail.ratchet.trim_lookup_address

const val MAX_REACTION_RECIPIENTS = 20
const val MAX_REACTION_EMOJIS = 20
const val MAX_OWN_REACTIONS = 2
const val REACTION_LIMIT_REACHED_CODE = "REACTION_LIMIT_REACHED"
private const val MAX_REFUSAL_CAUSE_DEPTH = 8

enum class ReactionRestriction {
    disabled,
    own_message,
    draft,
    spam_or_trash,
    reply_to,
    too_many_recipients,
    bcc,
    too_many_emojis,
    reaction_limit,
    no_recipient,
    require_encryption,
}

fun reaction_restriction_string(restriction: ReactionRestriction): Int = when (restriction) {
    ReactionRestriction.disabled -> R.string.reactions_disabled
    ReactionRestriction.own_message -> R.string.cannot_react_own_message
    ReactionRestriction.draft -> R.string.cannot_react_draft
    ReactionRestriction.spam_or_trash -> R.string.cannot_react_spam_or_trash
    ReactionRestriction.reply_to -> R.string.cannot_react_reply_to
    ReactionRestriction.too_many_recipients -> R.string.cannot_react_too_many_recipients
    ReactionRestriction.bcc -> R.string.cannot_react_bcc
    ReactionRestriction.too_many_emojis -> R.string.cannot_react_too_many_emojis
    ReactionRestriction.reaction_limit -> R.string.cannot_react_limit
    ReactionRestriction.no_recipient -> R.string.cannot_react_no_recipient
    ReactionRestriction.require_encryption -> R.string.cannot_react_require_encryption
}

fun is_reaction_limit_error(t: Throwable?): Boolean =
    t is ApiError.Conflict && t.code == REACTION_LIMIT_REACHED_CODE

private fun normalize(value: String?): String = value?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()

fun own_routing_address(address: String): String {
    val lowered = trim_lookup_address(address).lowercase(java.util.Locale.ROOT)
    val at = lowered.lastIndexOf('@')
    if (at == -1) return lowered
    val domain = lowered.substring(at + 1)
    val local = lowered.substring(0, at).substringBefore('+').replace(".", "")
    if (local.isEmpty() || domain.isEmpty()) return lowered
    return "$local@$domain"
}

fun same_own_address(left: String?, right: String?): Boolean {
    if (left.isNullOrBlank() || right.isNullOrBlank()) return false
    val first = own_routing_address(left)
    val second = own_routing_address(right)
    if (first.isEmpty() || second.isEmpty()) return false
    return first == second
}

fun reaction_own_address_check(own_addresses: Set<String>, from_email: String?): (String) -> Boolean {
    val from = from_email?.takeIf { it.isNotBlank() }
    return { address -> address in own_addresses || (from != null && same_own_address(address, from)) }
}

private val ANGLED_ADDRESS = Regex("<([^>]+)>")

fun extract_reaction_addresses(value: String): List<String> = value
    .split(",")
    .map { part ->
        val angled = ANGLED_ADDRESS.find(part)?.groupValues?.getOrNull(1)
        normalize(angled ?: part)
    }
    .filter { it.contains("@") }

private fun header_value(raw_headers: List<Pair<String, String>>, name: String): String? =
    raw_headers.firstOrNull { normalize(it.first) == name }?.second

private fun has_distinct_reply_to(
    raw_headers: List<Pair<String, String>>,
    sender_email: String,
): Boolean {
    val reply_to = header_value(raw_headers, "reply-to") ?: return false
    val addresses = extract_reaction_addresses(reply_to)
    if (addresses.isEmpty()) return false
    val sender = normalize(sender_email)
    return addresses.any { it != sender }
}

private fun is_addressed_to(
    to_addresses: List<String>,
    cc_addresses: List<String>,
    user_email: String,
    is_own_address: (String) -> Boolean,
): Boolean {
    val me = normalize(user_email)
    if (me.isEmpty()) return true
    val visible = to_addresses + cc_addresses
    if (visible.isEmpty()) return true
    return visible.any { recipient ->
        val email = normalize(recipient)
        email == me || is_own_address(email)
    }
}

fun reaction_recipient(
    sender_email: String,
    to_addresses: List<String>,
    user_email: String,
    is_own_address: (String) -> Boolean = { false },
): String? {
    val sender = normalize(sender_email)
    val sender_is_self = sender.isNotEmpty() &&
        (same_own_address(sender, user_email) || is_own_address(sender))
    val recipient = if (sender_is_self) to_addresses.firstOrNull { it.isNotBlank() } else sender_email
    return recipient?.takeIf { it.isNotBlank() }
}

fun reaction_restriction(
    item_type: String,
    sender_email: String,
    to_addresses: List<String>,
    cc_addresses: List<String>,
    raw_headers: List<Pair<String, String>>,
    reactions: List<DecryptedReaction>,
    user_email: String,
    is_spam: Boolean,
    is_trashed: Boolean,
    reactions_enabled: Boolean,
    is_own_address: (String) -> Boolean = { false },
    sender_resolved: Boolean = false,
    require_encryption: Boolean = false,
): ReactionRestriction? {
    if (!reactions_enabled) return ReactionRestriction.disabled
    if (item_type == "sent") return ReactionRestriction.own_message
    if (item_type == "draft" || item_type == "scheduled") return ReactionRestriction.draft
    if (is_spam || is_trashed) return ReactionRestriction.spam_or_trash
    if (has_distinct_reply_to(raw_headers, sender_email)) return ReactionRestriction.reply_to
    if (to_addresses.size + cc_addresses.size > MAX_REACTION_RECIPIENTS) {
        return ReactionRestriction.too_many_recipients
    }
    if (!sender_resolved || !is_addressed_to(to_addresses, cc_addresses, user_email, is_own_address)) {
        return ReactionRestriction.bcc
    }
    if (reactions.map { it.emoji }.filter { it.isNotBlank() }.toSet().size >= MAX_REACTION_EMOJIS) {
        return ReactionRestriction.too_many_emojis
    }
    if (reactions.filter { it.is_own }.map { it.emoji }.toSet().size >= MAX_OWN_REACTIONS) {
        return ReactionRestriction.reaction_limit
    }
    if (normalize(sender_email).isEmpty()) return ReactionRestriction.no_recipient
    val recipient = reaction_recipient(sender_email, to_addresses, user_email, is_own_address)
    if (recipient != null && !PinIdentity.trims_alike(recipient)) return ReactionRestriction.no_recipient
    if (require_encryption && recipient != null && !is_internal_recipient(recipient) &&
        !HostedRecipientDirectory.needs_lookup(recipient)
    ) {
        return ReactionRestriction.require_encryption
    }
    return null
}

fun arrived_encrypted(message: ThreadMessageDecrypted): Boolean =
    message.e2e_verified || message.pgp_encrypted || message.is_pgp_placeholder || message.own_sealed ||
        message.is_sealed_to_missing_keys || message.sealed_sent_at != null ||
        message.sent_encryption_scope != null || message.raw_item.is_external != true

fun is_handshake_floor_refusal(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(MAX_REFUSAL_CAUSE_DEPTH).any { it is HandshakeFloorRefusedException }

fun reaction_refusal_message(error: Throwable, coverage: PostQuantumCoverage? = null): Int? =
    if (is_handshake_floor_refusal(error) || coverage?.refused?.isNotEmpty() == true) {
        R.string.e2e_handshake_floor_refused
    } else {
        null
    }
