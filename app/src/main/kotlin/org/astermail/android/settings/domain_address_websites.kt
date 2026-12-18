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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.astermail.android.api.settings.DomainAddressWebsitesRow

internal const val ALIAS_WEBSITES_MAX_COUNT = 10

private val WEBSITES_INPUT_SEPARATORS = Regex("[,;\n]")

internal fun split_alias_websites_input(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return raw.split(WEBSITES_INPUT_SEPARATORS)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { normalize_alias_website_url(it) }
        .distinct()
        .take(ALIAS_WEBSITES_MAX_COUNT)
}

internal fun serialize_alias_websites_payload(websites: List<String>): String =
    JsonArray(websites.map { JsonPrimitive(it) }).toString()

internal fun parse_alias_websites_payload(raw: String): List<String> {
    val parsed = try {
        Json.parseToJsonElement(raw)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        null
    }
    val entries = if (parsed is JsonArray) {
        parsed.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    } else {
        raw.split(WEBSITES_INPUT_SEPARATORS)
    }
    return entries
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { normalize_alias_website_url(it) }
        .distinct()
        .take(ALIAS_WEBSITES_MAX_COUNT)
}

internal fun decrypt_domain_address_websites(
    encrypted_websites: String?,
    websites_nonce: String?,
    decrypt: (String, String) -> String,
): List<String> {
    if (encrypted_websites.isNullOrBlank() || websites_nonce.isNullOrBlank()) return emptyList()
    return try {
        parse_alias_websites_payload(decrypt(encrypted_websites, websites_nonce))
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        emptyList()
    }
}

internal fun apply_domain_address_websites(
    addresses: List<CustomDomainAddressInfo>,
    rows_by_domain: Map<String, List<DomainAddressWebsitesRow>>,
    previous: List<CustomDomainAddressInfo>,
    domain_id_of: (CustomDomainAddressInfo) -> String?,
    decrypt: (String, String) -> String,
): List<CustomDomainAddressInfo> {
    val previous_by_id = previous.associateBy { it.id }
    return addresses.map { addr ->
        if (addr.decryption_failed) return@map addr
        val rows = domain_id_of(addr)?.let { rows_by_domain[it] }
        val prior = previous_by_id[addr.id]
        if (rows == null) {
            if (prior == null) return@map addr
            return@map addr.copy(
                encrypted_websites = prior.encrypted_websites,
                websites_nonce = prior.websites_nonce,
                websites = prior.websites,
                websites_loaded = prior.websites_loaded,
                encrypted_display_name = addr.encrypted_display_name ?: prior.encrypted_display_name,
            )
        }
        val row = rows.firstOrNull { it.id == addr.id }
        with_domain_address_display_name(addr, row, prior, decrypt).copy(
            encrypted_websites = row?.encrypted_websites,
            websites_nonce = row?.websites_nonce,
            websites = decrypt_domain_address_websites(row?.encrypted_websites, row?.websites_nonce, decrypt),
            websites_loaded = true,
        )
    }
}

internal fun with_domain_address_display_name(
    addr: CustomDomainAddressInfo,
    row: DomainAddressWebsitesRow?,
    prior: CustomDomainAddressInfo?,
    decrypt: (String, String) -> String,
): CustomDomainAddressInfo {
    if (!addr.encrypted_display_name.isNullOrBlank() || addr.display_name_failed) return addr
    val sealed = row?.encrypted_display_name?.takeIf { it.isNotBlank() }
    val nonce = row?.display_name_nonce?.takeIf { it.isNotBlank() }
    if (sealed == null || nonce == null) return addr.copy(encrypted_display_name = null)
    return try {
        val name = decrypt(sealed, nonce).trim()
        addr.copy(encrypted_display_name = name.ifBlank { null }, display_name_nonce = nonce)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        addr.copy(encrypted_display_name = prior?.encrypted_display_name, display_name_failed = true)
    }
}
