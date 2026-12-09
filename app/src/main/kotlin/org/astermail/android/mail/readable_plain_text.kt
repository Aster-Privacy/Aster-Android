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

private val ANCHOR_PATTERN = Regex(
    """<a\b([^>]*)>(.*?)</a\s*>""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)

private val HREF_PATTERN = Regex(
    """\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
    RegexOption.IGNORE_CASE,
)

private val WEB_URL_PATTERN = Regex("""^https?://\S+$""", RegexOption.IGNORE_CASE)

private fun anchor_href(attributes: String): String? {
    val match = HREF_PATTERN.find(attributes) ?: return null
    val raw = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return null
    val href = html_to_plain_text(raw).trim()
    return href.takeIf { WEB_URL_PATTERN.matches(it) }
}

fun html_link_urls(html: String): List<String> =
    ANCHOR_PATTERN.findAll(html).mapNotNull { anchor_href(it.groupValues[1]) }.distinct().toList()

fun html_to_readable_plain_text(html: String): String {
    var previous_href = ""
    val with_urls = ANCHOR_PATTERN.replace(html) { match ->
        val inner = match.groupValues[2]
        val href = anchor_href(match.groupValues[1]) ?: return@replace inner
        val label = html_to_plain_text(inner).replace(Regex("""\s+"""), "")
        if (href == previous_href || label.contains(href)) return@replace inner
        previous_href = href
        "$inner $href "
    }
    return html_to_plain_text(with_urls)
}

fun readable_plain_body(body: String, plain_fallback: String?, body_html: String?): String {
    val base = when {
        body.isNotBlank() -> body
        plain_fallback != null -> plain_fallback
        else -> ""
    }
    if (body_html.isNullOrBlank()) return base
    val urls = html_link_urls(body_html)
    if (base.isNotBlank() && urls.all { base.contains(it) }) return base
    return html_to_readable_plain_text(body_html)
}
