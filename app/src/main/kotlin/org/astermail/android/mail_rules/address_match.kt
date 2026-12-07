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
package org.astermail.android.mail_rules

import java.util.Locale
import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.TextOp

private val address_list_separator = Regex("[,;]")
private val domain_list_separator = Regex("""[,;\s]+""")
private val leading_at_signs = Regex("^@+")
private val leading_wildcards = Regex("""^(\*\.)+""")

private val negative_address_ops = setOf(
    AddressOp.IS_NOT,
    AddressOp.DOES_NOT_CONTAIN,
    AddressOp.DOES_NOT_MATCH_DOMAIN,
    AddressOp.IS_EMPTY,
)

fun fold_case(value: String, case_sensitive: Boolean): String {
    val normalized = nfc(value)
    return if (case_sensitive) normalized else normalized.lowercase(Locale.ROOT)
}

fun extract_addr_spec(input: String): String {
    val open = input.lastIndexOf('<')
    if (open >= 0) {
        val close = input.indexOf('>', open)
        if (close > open) return input.substring(open + 1, close).trim()
    }
    return input.trim()
}

fun domain_of(addr_spec: String): String {
    val at = addr_spec.lastIndexOf('@')
    if (at < 0) return ""
    return addr_spec.substring(at + 1)
}

fun address_list_entries(value: String): List<String> =
    value.split(address_list_separator).map(::extract_addr_spec).filter { it.isNotEmpty() }

fun domain_list_entries(value: String): List<String> =
    value.split(domain_list_separator)
        .map { entry ->
            entry.trim()
                .replace(leading_at_signs, "")
                .replace(leading_wildcards, "")
                .trimEnd('.')
        }
        .filter { it.isNotEmpty() }

fun domain_matches(domain: String, needle: String): Boolean {
    if (domain.isEmpty() || needle.isEmpty()) return false
    val d = fold_case(domain, false)
    val n = fold_case(needle, false)
    return d == n || d.endsWith(".$n")
}

private fun address_entry_matches(addr_spec: String, entry: String, case_sensitive: Boolean): Boolean {
    if (entry.startsWith("@")) {
        return fold_case(domain_of(addr_spec), case_sensitive) == fold_case(entry.substring(1), case_sensitive)
    }
    return fold_case(addr_spec, case_sensitive) == fold_case(entry, case_sensitive)
}

fun address_matches(address: String, op: AddressOp, value: String, case_sensitive: Boolean): Boolean {
    val addr_spec = extract_addr_spec(address)
    return when (op) {
        AddressOp.IS -> {
            val entries = address_list_entries(value)
            if (entries.isEmpty()) addr_spec.isEmpty()
            else entries.any { address_entry_matches(addr_spec, it, case_sensitive) }
        }
        AddressOp.IS_NOT -> !address_matches(address, AddressOp.IS, value, case_sensitive)
        AddressOp.CONTAINS -> {
            val needle = fold_case(value, case_sensitive)
            needle.isNotEmpty() && fold_case(address, case_sensitive).contains(needle)
        }
        AddressOp.DOES_NOT_CONTAIN -> !address_matches(address, AddressOp.CONTAINS, value, case_sensitive)
        AddressOp.STARTS_WITH -> {
            val needle = fold_case(value, case_sensitive)
            needle.isNotEmpty() && fold_case(addr_spec, case_sensitive).startsWith(needle)
        }
        AddressOp.ENDS_WITH -> {
            val needle = fold_case(value, case_sensitive)
            needle.isNotEmpty() && fold_case(addr_spec, case_sensitive).endsWith(needle)
        }
        AddressOp.MATCHES_DOMAIN -> {
            val domains = domain_list_entries(value)
            val domain = domain_of(addr_spec)
            if (domains.isEmpty()) domain.isEmpty() else domains.any { domain_matches(domain, it) }
        }
        AddressOp.DOES_NOT_MATCH_DOMAIN -> !address_matches(address, AddressOp.MATCHES_DOMAIN, value, case_sensitive)
        AddressOp.IS_EMPTY -> addr_spec.isEmpty()
        AddressOp.MATCHES_REGEX -> rule_regex_matches(value, case_sensitive, addr_spec)
    }
}

fun any_address_matches(addresses: List<String>, op: AddressOp, value: String, case_sensitive: Boolean): Boolean =
    if (op in negative_address_ops) addresses.all { address_matches(it, op, value, case_sensitive) }
    else addresses.any { address_matches(it, op, value, case_sensitive) }

fun text_matches(text: String, op: TextOp, value: String, case_sensitive: Boolean): Boolean {
    if (op == TextOp.IS_EMPTY) return text.isEmpty()
    if (op == TextOp.MATCHES_REGEX) return rule_regex_matches(value, case_sensitive, text)
    val needle = fold_case(value, case_sensitive)
    if (needle.isEmpty()) {
        return when (op) {
            TextOp.IS -> text.isEmpty()
            TextOp.IS_NOT -> text.isNotEmpty()
            else -> op == TextOp.DOES_NOT_CONTAIN
        }
    }
    val haystack = fold_case(text, case_sensitive)
    return when (op) {
        TextOp.IS -> haystack == needle
        TextOp.IS_NOT -> haystack != needle
        TextOp.CONTAINS -> haystack.contains(needle)
        TextOp.DOES_NOT_CONTAIN -> !haystack.contains(needle)
        TextOp.STARTS_WITH -> haystack.startsWith(needle)
        TextOp.ENDS_WITH -> haystack.endsWith(needle)
        TextOp.IS_EMPTY, TextOp.MATCHES_REGEX -> false
    }
}
