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

data class invite_identity_address(
    val email: String,
    val type: String,
    val is_enabled: Boolean,
    val address_hash: String?,
    val display_name: String?,
)

fun build_invite_identity(
    my_email: String,
    my_display_name: String?,
    addresses: List<invite_identity_address>,
    catch_all_domains: List<String>,
    catch_all_enabled: Boolean,
    routing_tokens: Map<String, String> = emptyMap(),
    identities_incomplete: Boolean = false,
): invite_identity_context {
    val self_email = invite_self_email(my_email)
    val usable = addresses.filter { it.email.contains('@') && !it.email.startsWith('@') }
    val options = buildList {
        if (self_email.isNotEmpty()) {
            add(invite_sender_option(email = self_email, type = invite_sender_type.primary, display_name = my_display_name))
        }
        usable.forEach {
            add(
                invite_sender_option(
                    email = it.email,
                    type = it.type,
                    is_enabled = it.is_enabled,
                    address_hash = it.address_hash?.takeIf { hash -> hash.isNotBlank() },
                    display_name = it.display_name?.takeIf { name -> name.isNotBlank() },
                ),
            )
        }
    }
    return invite_identity_context(
        self_email = self_email,
        self_name = my_display_name,
        identities_incomplete = identities_incomplete,
        options = options,
        own = invite_own_addresses(usable.map { it.email }, catch_all_domains),
        catch_all_enabled = catch_all_enabled,
        routing_tokens = routing_tokens,
    )
}
