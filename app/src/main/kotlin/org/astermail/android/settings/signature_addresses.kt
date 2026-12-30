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

package org.astermail.android.settings

import org.astermail.android.api.ghost.GhostAlias
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.astermail.android.settings.domains.is_domain_active

const val SIGNATURE_PRIMARY_ID = "primary"

fun bare_signature_address(id: String): String = id.removePrefix("domain-").removePrefix("ghost-")

fun DecryptedSignature.has_address(id: String): Boolean {
    val wanted = bare_signature_address(id)
    return address_ids.any { bare_signature_address(it) == wanted }
}

fun signature_sender_key(
    from: String,
    primary_email: String?,
    external_addresses: Collection<String>,
    ghost_id: String?,
    alias_id: String?,
    domain_address_id: String?,
    cached_id: String?,
): String? {
    if (external_addresses.any { it.equals(from, ignoreCase = true) }) return null
    if (from.equals(primary_email, ignoreCase = true)) return SIGNATURE_PRIMARY_ID
    return (ghost_id ?: alias_id ?: domain_address_id ?: cached_id)?.let(::bare_signature_address)
}

fun pick_signature(all: List<DecryptedSignature>, key: String?, ghost: Boolean): DecryptedSignature? {
    val bound = key?.let { id -> all.firstOrNull { it.has_address(id) } }
    if (bound != null || ghost) return bound
    return all.firstOrNull { it.is_default }
}

data class SignatureAddress(
    val id: String,
    val email: String,
    val enabled: Boolean,
) {
    val domain: String get() = email.substringAfterLast('@').lowercase()
    val is_primary: Boolean get() = id == SIGNATURE_PRIMARY_ID
}

private fun is_listed_email(email: String): Boolean = email.indexOf('@') > 0

fun build_signature_addresses(
    primary_email: String?,
    aliases: List<AliasInfo>,
    domain_addresses: List<CustomDomainAddressInfo>,
    domains: List<CustomDomain>,
    ghosts: List<GhostAlias>,
): List<SignatureAddress> {
    val inactive_domains = domains.filterNot(::is_domain_active).map { it.domain_name.lowercase() }.toSet()
    val primary = primary_email
        ?.takeIf(::is_listed_email)
        ?.let { SignatureAddress(SIGNATURE_PRIMARY_ID, it, true) }
    val others = ghosts
        .filter { !it.decryption_failed && it.decrypted_address.isNotBlank() }
        .map { SignatureAddress("ghost-" + bare_signature_address(it.id), it.address, it.can_send) } +
        aliases
            .filter { !it.decryption_failed }
            .map { SignatureAddress(it.id, it.address, it.can_send) } +
        domain_addresses
            .filter { !it.decryption_failed }
            .map {
                SignatureAddress(
                    "domain-" + bare_signature_address(it.id),
                    it.address,
                    it.can_send && it.domain_name.lowercase() !in inactive_domains,
                )
            }
    return listOfNotNull(primary) + others
        .filter { is_listed_email(it.email) && !it.email.equals(primary?.email, ignoreCase = true) }
        .distinctBy { bare_signature_address(it.id) }
}

data class SignatureAddressGroup(
    val domain: String,
    val addresses: List<SignatureAddress>,
)

fun signature_address_groups(
    addresses: List<SignatureAddress>,
    assigned: Collection<String>,
    include_primary: Boolean,
): List<SignatureAddressGroup> {
    val kept = assigned.map(::bare_signature_address).toSet()
    val primary_domain = addresses.firstOrNull { it.is_primary }?.domain
    return addresses
        .filter { include_primary || !it.is_primary }
        .filter { it.enabled || bare_signature_address(it.id) in kept }
        .distinctBy { bare_signature_address(it.id) }
        .groupBy { it.domain }
        .toList()
        .sortedWith(compareBy<Pair<String, List<SignatureAddress>>> { it.first != primary_domain }.thenBy { it.first })
        .map { (domain, rows) ->
            SignatureAddressGroup(
                domain,
                rows.sortedWith(compareBy<SignatureAddress> { !it.is_primary }.thenBy { it.email.lowercase() }),
            )
        }
}

fun signature_address_selected(selected: Collection<String>, id: String): Boolean {
    val wanted = bare_signature_address(id)
    return selected.any { bare_signature_address(it) == wanted }
}

fun toggle_signature_address(selected: List<String>, id: String, multi: Boolean): List<String> {
    if (signature_address_selected(selected, id)) {
        val wanted = bare_signature_address(id)
        return selected.filterNot { bare_signature_address(it) == wanted }
    }
    return if (multi) selected + id else listOf(id)
}

fun toggle_signature_domain(selected: List<String>, group: SignatureAddressGroup): List<String> {
    val missing = group.addresses.filterNot { signature_address_selected(selected, it.id) }
    if (missing.isNotEmpty()) return selected + missing.map { it.id }
    val listed = group.addresses.map { bare_signature_address(it.id) }.toSet()
    return selected.filterNot { bare_signature_address(it) in listed }
}

fun signature_address_owner(
    all: List<DecryptedSignature>,
    editing_id: String?,
    id: String,
): DecryptedSignature? = all.firstOrNull { it.id != editing_id && it.has_address(id) }

fun signature_used_by(signature: DecryptedSignature, addresses: List<SignatureAddress>): List<String> {
    val by_id = addresses.associateBy { bare_signature_address(it.id) }
    return signature.address_ids.mapNotNull { by_id[bare_signature_address(it)]?.email }.distinct()
}

fun signature_can_set_default(signature: DecryptedSignature, multi: Boolean): Boolean =
    !signature.is_default && (multi || signature.address_ids.isEmpty())

data class SignatureDraft(
    val name: String,
    val content: String,
    val is_html: Boolean,
    val placement: Int?,
    val address_ids: List<String>,
)

data class SignatureAssignment(
    val address_ids: List<String>?,
    val alias_id: String?,
    val send_alias: Boolean,
    val make_default: Boolean,
)

fun signature_default_checked(
    original: DecryptedSignature?,
    all: List<DecryptedSignature>,
    selected: List<String>,
    chosen: Boolean?,
    multi: Boolean,
): Boolean {
    if (!multi) return selected.isEmpty()
    if (original?.is_default == true) return true
    return chosen ?: (original == null && selected.isEmpty() && all.none { it.is_default })
}

fun signature_assignment(
    original: DecryptedSignature?,
    all: List<DecryptedSignature>,
    selected: List<String>,
    chosen: Boolean?,
    multi: Boolean,
    duplicate: Boolean,
): SignatureAssignment {
    val changed = original == null ||
        selected.map(::bare_signature_address).toSet() !=
        original.address_ids.map(::bare_signature_address).toSet()
    val checked = signature_default_checked(original, all, selected, chosen, multi)
    val newly_checked = original?.is_default != true && checked && when {
        multi -> true
        chosen == true -> true
        original != null -> original.address_ids.isNotEmpty()
        else -> !duplicate || all.none { it.is_default }
    }
    return SignatureAssignment(
        address_ids = selected.takeIf { multi && changed },
        alias_id = selected.firstOrNull { it != SIGNATURE_PRIMARY_ID },
        send_alias = changed,
        make_default = newly_checked,
    )
}
