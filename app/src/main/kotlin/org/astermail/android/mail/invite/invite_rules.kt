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

import java.time.ZoneOffset
import org.astermail.android.crypto.normalize_address_ignoring_dots

class invite_own_addresses(
    addresses: Collection<String?> = emptyList(),
    catch_all_domains: Collection<String?> = emptyList(),
) {
    private val own: Set<String> = addresses.map { invite_normalize(it) }.filter { it.contains('@') }.toSet()
    private val domains: Set<String> = catch_all_domains.map { invite_normalize(it) }.filter { it.isNotEmpty() }.toSet()

    fun is_own(email: String?, self_email: String?): Boolean {
        val key = invite_normalize(email)
        val self_key = invite_normalize(self_email)
        if (key.isEmpty() || self_key.isEmpty()) return false
        if (key == self_key || key in own) return true
        val domain = invite_domain_of(key)
        return domain.isNotEmpty() && domain in domains
    }

    fun is_catch_all(email: String?): Boolean {
        val domain = invite_domain_of(invite_normalize(email))
        return domain.isNotEmpty() && domain in domains
    }

    fun first_among(addresses: List<String?>, self_email: String?): String? {
        for (address in addresses) {
            if (address != null && address.isNotEmpty() && is_own(address, self_email)) return itip_js_trim(address)
        }
        return null
    }
}

internal fun invite_normalize(value: String?): String = itip_js_trim(value ?: "").lowercase()

internal fun invite_domain_of(address: String): String {
    val at = address.lastIndexOf('@')
    return if (at == -1) "" else address.substring(at + 1)
}

data class invite_provenance(
    val trusted: Boolean,
    val received_at: String?,
)

val untrusted_provenance = invite_provenance(trusted = false, received_at = null)

data class invite_mail_facts(
    val item_type: String?,
    val is_external: Boolean,
    val system_origin: String?,
    val dmarc_result: String?,
    val created_at: String?,
)

fun mail_item_provenance(item: invite_mail_facts?, sender_identity_mismatch: Boolean): invite_provenance {
    if (item == null || item.item_type != "received" || !item.system_origin.isNullOrEmpty()) return untrusted_provenance
    val received = itip_parse_date(item.created_at, ZoneOffset.UTC)
    val authenticated = !sender_identity_mismatch &&
        (!item.is_external || (item.dmarc_result != null && itip_js_trim(item.dmarc_result).lowercase() == "pass"))
    return invite_provenance(trusted = authenticated, received_at = received?.let { itip_iso(it) })
}

private data class calendar_relay(val sender_domain: String, val organizer_domain: String)

private val calendar_relays = listOf(calendar_relay("email.apple.com", "imip.me.com"))

private fun address_domain(address: String): String {
    val trimmed = itip_js_trim(address).lowercase()
    val at = trimmed.lastIndexOf('@')
    return if (at == -1) "" else trimmed.substring(at + 1)
}

fun sends_for_organizer(organizer_email: String, sender_email: String): Boolean {
    if (same_address(organizer_email, sender_email)) return true
    val sender_domain = address_domain(sender_email)
    val organizer_domain = address_domain(organizer_email)
    if (sender_domain.isEmpty() || organizer_domain.isEmpty()) return false
    return calendar_relays.any { it.sender_domain == sender_domain && it.organizer_domain == organizer_domain }
}

fun organizer_differs_from_sender(
    message: itip_message,
    sender_email: String?,
    self_email: String,
    own: invite_own_addresses,
): Boolean {
    val organizer = message.organizer?.email
    if (organizer.isNullOrEmpty() || sender_email.isNullOrEmpty() || sends_for_organizer(organizer, sender_email)) return false
    return !(own.is_own(organizer, self_email) && own.is_own(sender_email, self_email))
}

fun stored_organizer_email(event: event_blob): String? = event_organizer_email(event.attendees, event.organizer_email)

fun update_from_organizer(message: itip_message, existing: event_blob, sender_email: String?): Boolean {
    val organizer = message.organizer?.email
    val known = stored_organizer_email(existing)
    if (sender_email.isNullOrEmpty() || organizer.isNullOrEmpty() || known.isNullOrEmpty()) return false
    return sends_for_organizer(organizer, sender_email) && same_address(known, organizer)
}

fun is_event_organizer(event: event_blob, self_email: String, own: invite_own_addresses): Boolean {
    val self_key = normalize_email(self_email)
    if (self_key.isEmpty()) return false
    val organizer = stored_organizer_email(event) ?: return false
    return own.is_own(organizer, self_key)
}

fun reply_from_sender(message: itip_message, existing: event_blob, sender_email: String?): calendar_attendee? {
    if (sender_email.isNullOrEmpty() || message.attendees.size != 1) return null
    val reply = message.attendees[0]
    if (!same_address(reply.email, sender_email)) return null
    val is_guest = existing.attendees.any { !it.is_organizer && same_address(it.email, reply.email) }
    return if (is_guest) reply else null
}

fun reply_is_current(message: itip_message, existing: event_blob, reply_email: String, received_at: String?): Boolean {
    val received = received_at?.let { itip_parse_date(it, ZoneOffset.UTC) } ?: return false
    if (message.sequence < (existing.sequence ?: 0)) return false
    val attendee = existing.attendees.firstOrNull { !it.is_organizer && same_address(it.email, reply_email) }
    val last = attendee?.responded_at?.takeIf { it.isNotEmpty() }?.let { itip_parse_date(it, ZoneOffset.UTC) } ?: return true
    return received > last
}

data class invite_sender_option(
    val email: String,
    val type: String,
    val is_enabled: Boolean = true,
    val address_hash: String? = null,
    val display_name: String? = null,
    val is_catch_all: Boolean = false,
)

object invite_sender_type {
    const val primary = "primary"
    const val alias = "alias"
    const val domain = "domain"
    const val ghost = "ghost"
}

data class invite_reply_sender(
    val email: String,
    val address_hash: String? = null,
)

data class invite_reply_identity(
    val attendee_email: String,
    val reply_email: String,
    val display_name: String?,
    val sender: invite_reply_sender?,
    val blocked: Boolean,
)

private fun same_sender_address(left: String, right: String): Boolean =
    normalize_address_ignoring_dots(left) == normalize_address_ignoring_dots(right)

private val invite_sender_types = setOf(invite_sender_type.primary, invite_sender_type.alias, invite_sender_type.domain)

fun invite_sender_options(options: List<invite_sender_option>): List<invite_sender_option> =
    options.filter {
        it.is_enabled && it.type in invite_sender_types &&
            (it.type != invite_sender_type.domain || it.is_catch_all || !it.address_hash.isNullOrEmpty())
    }

fun invite_reply_choices(options: List<invite_sender_option>): List<String> =
    (invite_sender_options(options) + options.filter {
        it.type == invite_sender_type.ghost && it.is_enabled && !it.address_hash.isNullOrEmpty()
    }).map { it.email }.distinctBy { normalize_address_ignoring_dots(it) }

private fun find_invite_sender(options: List<invite_sender_option>, address: String): invite_sender_option? {
    val wanted = itip_js_trim(address)
    if (wanted.isEmpty()) return null
    return invite_sender_options(options).firstOrNull { same_sender_address(it.email, wanted) }
}

private fun find_ghost_sender(options: List<invite_sender_option>, address: String): invite_sender_option? =
    options.firstOrNull {
        it.type == invite_sender_type.ghost && it.is_enabled && !it.address_hash.isNullOrEmpty() &&
            same_sender_address(it.email, address)
    }

fun reply_identity(
    options: List<invite_sender_option>,
    attendee_addresses: List<String?>,
    self_email: String,
    primary_display_name: String?,
    own_addresses: invite_own_addresses,
    catch_all_sending_enabled: Boolean,
    routed_address: String? = null,
    recipients: List<String?> = emptyList(),
    chosen: String? = null,
    identities_incomplete: Boolean = false,
): invite_reply_identity {
    val primary_name = primary_display_name?.let { itip_js_trim(it) }?.takeIf { it.isNotEmpty() }
    val attendees = attendee_addresses.mapNotNull { it?.let(::itip_js_trim) }.filter { it.isNotEmpty() }
    fun is_own(address: String): Boolean =
        own_addresses.is_own(address, self_email) || same_sender_address(address, self_email) ||
            options.any { same_sender_address(it.email, address) }
    val own_attendee = attendees.firstOrNull(::is_own)

    fun sending(address: String?): invite_reply_identity? {
        val wanted = address?.let(::itip_js_trim).orEmpty()
        if (wanted.isEmpty()) return null
        val match = find_invite_sender(options, wanted) ?: find_ghost_sender(options, wanted)
        val identity = when {
            same_sender_address(wanted, self_email) || match?.type == invite_sender_type.primary ->
                invite_reply_identity(self_email, self_email, primary_name, null, false)
            match != null -> invite_reply_identity(
                attendee_email = match.email,
                reply_email = match.email,
                display_name = match.display_name?.let { itip_js_trim(it) }?.takeIf { it.isNotEmpty() },
                sender = invite_reply_sender(match.email, match.address_hash),
                blocked = false,
            )
            catch_all_sending_enabled && own_addresses.is_catch_all(wanted) ->
                invite_reply_identity(wanted, wanted, null, invite_reply_sender(wanted), false)
            else -> return null
        }
        val listed = attendees.firstOrNull { same_sender_address(it, identity.reply_email) }
        return identity.copy(attendee_email = listed ?: own_attendee ?: identity.reply_email)
    }

    val unresolved = invite_reply_identity(
        attendee_email = own_attendee ?: self_email,
        reply_email = "",
        display_name = null,
        sender = null,
        blocked = true,
    )
    sending(chosen)?.let { return it }
    val routed = routed_address?.let(::itip_js_trim).orEmpty()
    if (routed.isNotEmpty()) {
        sending(routed)?.let { return it }
        if (is_own(routed)) return unresolved
    }
    val candidates = (attendees + recipients.filterNotNull())
        .mapNotNull(::sending)
        .distinctBy { normalize_address_ignoring_dots(it.reply_email) }
    if (candidates.size == 1) return candidates.first()
    val has_other_identities = identities_incomplete || options.any { it.type != invite_sender_type.primary } ||
        attendees.any(own_addresses::is_catch_all)
    if (candidates.isEmpty() && !has_other_identities) return sending(self_email) ?: unresolved
    return unresolved
}
