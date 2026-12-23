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

package org.astermail.android.mail.ratchet

class SelfAwareSeal(
    val shared_body: String,
    val recipient_bodies: Map<String, String>,
)

suspend fun seal_with_self_policy(
    from_addr: String,
    shared_internal: List<String>,
    hidden_bcc: List<String>,
    is_own_address: (String) -> Boolean,
    seal_ratchet: suspend (List<String>) -> String,
    seal_own_copy: suspend (String) -> String,
): SelfAwareSeal {
    val own_shared = shared_internal.filter(is_own_address)
    val ratchet_shared = shared_internal.filterNot(is_own_address)
    val shared_body = if (ratchet_shared.isEmpty() && own_shared.isNotEmpty()) {
        seal_own_copy(own_shared.first())
    } else {
        seal_ratchet(ratchet_shared.ifEmpty { listOf(from_addr) })
    }
    val bodies = LinkedHashMap<String, String>()
    for (recipient in hidden_bcc) {
        bodies[recipient] = if (is_own_address(recipient)) {
            seal_own_copy(recipient)
        } else {
            seal_ratchet(listOf(recipient))
        }
    }
    for (recipient in own_shared) {
        if (recipient !in bodies) bodies[recipient] = seal_own_copy(recipient)
    }
    return SelfAwareSeal(shared_body, bodies)
}

private val dot_insensitive_domains = setOf(
    "astermail.org",
    "aster.cx",
    "aster.me",
    "astermail.me",
    "astermail.net",
    "realiased.me",
)

fun canonical_own_address_form(address: String): String {
    val normalized = trim_lookup_address(address).lowercase(java.util.Locale.ROOT)
    val at = normalized.lastIndexOf('@')
    if (at <= 0 || at == normalized.length - 1) return ""
    val domain = normalized.substring(at + 1)
    val base = normalized.substring(0, at).substringBefore('+')
    val local = if (domain in dot_insensitive_domains) base.replace(".", "") else base
    if (local.isEmpty()) return ""
    return "$local@$domain"
}

fun matches_own_address(address: String, own_addresses: Collection<String?>): Boolean {
    val target = canonical_own_address_form(address)
    if (target.isEmpty()) return false
    return own_addresses.any { own -> own != null && canonical_own_address_form(own) == target }
}

fun seal_to_own_key_only(
    own_public_key: String?,
    can_encrypt_to: (String) -> Boolean,
    encrypt_and_sign: (List<String>) -> String?,
): String {
    val own = own_public_key?.takeIf { it.isNotBlank() && can_encrypt_to(it) }
        ?: throw PgpFallbackSealException("sender public key unavailable")
    return encrypt_and_sign(listOf(own)) ?: throw PgpFallbackSealException("pgp encryption failed")
}

const val SELF_COPY_REQUIRED_CODE = "SELF_COPY_REQUIRED"

fun parse_self_copy_addresses(message: String): List<String> =
    message.split(Regex("[\\s,;]+"))
        .map { token -> token.trim().trim { char -> char in "\"'()[]" } }
        .filter { candidate ->
            val at = candidate.indexOf('@')
            at > 0 && at < candidate.length - 1 && candidate.indexOf('@', at + 1) < 0
        }
        .distinct()

fun read_self_addresses(details: Map<String, String>, message: String): List<String> {
    val structured = details["self_addresses"]
        ?.split('\n')
        ?.map { it.trim() }
        ?.filter { it.contains('@') }
        .orEmpty()
    return if (structured.isNotEmpty()) structured.distinct() else parse_self_copy_addresses(message)
}

fun accept_learned_own_addresses(
    candidates: Collection<String>,
    known_own: Collection<String?>,
): List<String> {
    val known_forms = known_own.filterNotNull().map(::canonical_own_address_form).filter { it.isNotEmpty() }
    val own_domains = known_forms.map { it.substringAfter('@') }.toSet()
    return candidates.filter { candidate ->
        val form = canonical_own_address_form(candidate)
        if (form.isEmpty()) return@filter false
        val domain = form.substringAfter('@')
        when {
            form in known_forms -> true
            domain in dot_insensitive_domains -> false
            else -> domain in own_domains
        }
    }.distinct()
}
