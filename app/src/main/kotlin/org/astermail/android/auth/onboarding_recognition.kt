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

package org.astermail.android.auth

enum class mail_provider { gmail, outlook, yahoo, icloud, proton, other }

private val exact_domains = mapOf(
    "gmail.com" to mail_provider.gmail,
    "googlemail.com" to mail_provider.gmail,
    "outlook.com" to mail_provider.outlook,
    "hotmail.com" to mail_provider.outlook,
    "live.com" to mail_provider.outlook,
    "msn.com" to mail_provider.outlook,
    "ymail.com" to mail_provider.yahoo,
    "rocketmail.com" to mail_provider.yahoo,
    "icloud.com" to mail_provider.icloud,
    "me.com" to mail_provider.icloud,
    "mac.com" to mail_provider.icloud,
    "proton.me" to mail_provider.proton,
    "protonmail.com" to mail_provider.proton,
    "protonmail.ch" to mail_provider.proton,
    "pm.me" to mail_provider.proton,
)

private val outlook_family = Regex("^(outlook|hotmail|live)\\.[a-z]{2,3}(\\.[a-z]{2})?$")
private val yahoo_family = Regex("^yahoo\\.[a-z]{2,3}(\\.[a-z]{2})?$")

private val domain_typos = mapOf(
    "gmial.com" to "gmail.com",
    "gmai.com" to "gmail.com",
    "gamil.com" to "gmail.com",
    "gmail.con" to "gmail.com",
    "hotmial.com" to "hotmail.com",
    "outlok.com" to "outlook.com",
    "yaho.com" to "yahoo.com",
    "iclod.com" to "icloud.com",
)

fun recognize_provider(input: String): mail_provider? {
    val address = input.filterNot { it.isWhitespace() }.lowercase(java.util.Locale.ROOT)
    val typed = address.substringAfterLast('@')
    if (!typed.contains('.') || typed.endsWith('.')) return null
    val domain = domain_typos[typed] ?: typed
    return exact_domains[domain] ?: when {
        outlook_family.matches(domain) -> mail_provider.outlook
        yahoo_family.matches(domain) -> mail_provider.yahoo
        else -> mail_provider.other
    }
}

private val alias_length = 3..40
private val alias_purposes = listOf("shop", "news", "signup")

fun alias_candidates(name: String): List<List<String>> {
    val words = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(java.util.Locale.ROOT)
        .split(Regex("[^a-z0-9]+"))
        .filter { it.isNotEmpty() }
    val first = words.firstOrNull() ?: return emptyList()
    val stems = if (words.size > 1) {
        val last = words.last()
        listOf(first, "$first${last.first()}", "$first.$last")
    } else {
        listOf(first, "my.$first")
    }
    return alias_purposes.map { purpose ->
        stems.map { "$it.$purpose" }.filter { it.replace(".", "").length in alias_length }
    }
}
