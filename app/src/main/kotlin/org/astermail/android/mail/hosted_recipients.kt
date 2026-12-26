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

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.astermail.android.mail.ratchet.trim_lookup_address

object HostedRecipientDirectory {
    private const val MAX_ADDRESS_LENGTH = 254
    private val address_shape = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")
    private val lookup_username_shape = Regex("^[A-Za-z0-9_.-]{1,64}$")
    private val entries = ConcurrentHashMap<String, Boolean>()
    private val held = ConcurrentHashMap.newKeySet<String>()

    fun normalize(email: String): String =
        trim_lookup_address(email).lowercase(Locale.ROOT).trimEnd('.')

    fun lookup_username(address: String): String? {
        val trimmed = trim_lookup_address(address)
        val at = trimmed.lastIndexOf('@')
        if (at < 0) return null
        val domain = trimmed.substring(at + 1)
        if (domain.isEmpty() || !domain.contains('.')) return null
        val local = trimmed.substring(0, at).substringBefore('+')
        return local.takeIf { lookup_username_shape.matches(it) }?.lowercase(Locale.ROOT)
    }

    fun is_routable(email: String): Boolean {
        val address = normalize(email)
        if (address.isEmpty() || address.length > MAX_ADDRESS_LENGTH) return false
        if (!address_shape.matches(address) || lookup_username(address) == null) return false
        return !is_aster_domain_recipient(address)
    }

    fun needs_lookup(email: String): Boolean =
        is_routable(email) && !entries.containsKey(normalize(email))

    fun is_recorded_external(email: String): Boolean = entries[normalize(email)] == false

    fun classify(server_internal: Boolean, pinned_external_key: String?): Boolean =
        server_internal && pinned_external_key.isNullOrBlank()

    fun record(email: String, internal: Boolean) {
        val address = normalize(email)
        if (address.isEmpty() || is_aster_domain_recipient(address)) return
        entries[address] = internal
        held.remove(address)
    }

    fun hold(email: String) {
        val address = normalize(email)
        if (address.isEmpty() || is_aster_domain_recipient(address)) return
        held.add(address)
        entries.remove(address)
    }

    fun is_held(email: String): Boolean = normalize(email) in held

    fun is_hosted(email: String): Boolean {
        val address = normalize(email)
        if (address.isEmpty() || is_aster_domain_recipient(address)) return false
        return entries[address] == true || address in held
    }

    fun clear() {
        entries.clear()
        held.clear()
    }
}

fun is_aster_domain_recipient(email: String): Boolean {
    val normalized = trim_lookup_address(email).lowercase(Locale.ROOT)
    return ASTER_INTERNAL_DOMAINS.any { normalized.endsWith("@$it") }
}

fun hosted_recipients_of(recipients: List<String>): List<String> =
    recipients
        .filter { it.isNotBlank() && HostedRecipientDirectory.is_hosted(it) }
        .map { it.trim() }
        .distinctBy { HostedRecipientDirectory.normalize(it) }
