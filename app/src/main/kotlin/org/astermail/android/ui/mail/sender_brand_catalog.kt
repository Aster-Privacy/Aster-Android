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

package org.astermail.android.ui.mail

import androidx.compose.ui.graphics.Color

internal data class sender_brand(
    val name: String,
    val color_hex: String,
    val monogram: String,
)

private val second_level_labels = setOf(
    "co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "mil", "sch", "web", "my", "nom", "ltd", "plc",
)

private val abused_country_tlds = setOf("tk", "ml", "ga", "cf", "gq", "cc", "pw", "ws", "su", "to")

private val monogram_skipped_words = setOf("of", "the", "and", "&")

internal fun sender_registrable_root(domain: String): String {
    val parts = domain.trim().trimEnd('.').lowercase().split(".")
    if (parts.size <= 2) return parts.joinToString(".")
    val tld = parts.last()
    val second = parts[parts.size - 2]
    val take = if (tld.length == 2 && second in second_level_labels) 3 else 2
    return parts.takeLast(take).joinToString(".")
}

internal fun sender_brand_monogram(name: String): String {
    val words = name.split(' ', '-').filter { it.isNotBlank() && it.lowercase() !in monogram_skipped_words }
    val letters = words.mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
    return when {
        letters.isEmpty() -> "?"
        words.size == 1 -> name.filter { it.isLetterOrDigit() }.take(1).uppercase()
        else -> letters.take(2).joinToString("").uppercase()
    }
}

private fun is_regional_suffix(suffix: String): Boolean {
    if (suffix == "com") return true
    val parts = suffix.split(".")
    val country = parts.last()
    if (country.length != 2 || country in abused_country_tlds) return false
    return when (parts.size) {
        1 -> true
        2 -> parts[0] in second_level_labels
        else -> false
    }
}

internal class sender_brand_index(
    val exact: Map<String, sender_brand>,
    val regional: Map<String, sender_brand>,
    val brand_count: Int,
    val duplicate_keys: List<String>,
)

internal fun parse_sender_brand_catalog(source: String): sender_brand_index {
    val exact = HashMap<String, sender_brand>()
    val regional = HashMap<String, sender_brand>()
    val duplicates = ArrayList<String>()
    var count = 0
    for (line in source.lines()) {
        val fields = line.trim().split("|")
        if (fields.size != 3) continue
        val brand = sender_brand(fields[0], fields[1], sender_brand_monogram(fields[0]))
        count += 1
        for (raw_key in fields[2].split(",")) {
            val key = raw_key.trim().lowercase()
            if (key.isEmpty()) continue
            if (key.endsWith(".*")) {
                val label = key.removeSuffix(".*")
                if (regional.putIfAbsent(label, brand) != null) duplicates.add(key)
            } else if (exact.putIfAbsent(key, brand) != null) {
                duplicates.add(key)
            }
        }
    }
    return sender_brand_index(exact, regional, count, duplicates)
}

internal val sender_brand_catalog: sender_brand_index by lazy { parse_sender_brand_catalog(sender_brand_catalog_source) }

internal fun sender_brand_for(domain: String, index: sender_brand_index = sender_brand_catalog): sender_brand? {
    val host = domain.trim().trimEnd('.').lowercase()
    if (host.isEmpty() || !host.contains('.')) return null
    val root = sender_registrable_root(host)
    index.exact[root]?.let { return it }
    index.exact[host]?.let { return it }
    val dot = root.indexOf('.')
    if (dot <= 0) return null
    val label = root.substring(0, dot)
    val suffix = root.substring(dot + 1)
    val brand = index.regional[label] ?: return null
    return if (is_regional_suffix(suffix)) brand else null
}

internal fun sender_brand_background(brand: sender_brand): Color =
    parse_profile_color(brand.color_hex) ?: Color.Gray

internal fun sender_brand_foreground(brand: sender_brand): Color =
    contrast_text_for_hex(brand.color_hex)
