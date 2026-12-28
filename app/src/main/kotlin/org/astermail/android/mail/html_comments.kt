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

internal val raw_text_tags = setOf("style", "script", "title", "textarea", "xmp", "iframe", "noembed", "noframes")

private const val comment_open = "<!--"

private val revealed_block_end = Regex("<!--\\s*<!\\[endif\\]\\s*--\\s*>", RegexOption.IGNORE_CASE).toPattern()

private fun is_ascii_letter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

private fun abrupt_comment_end(html: String, start: Int): Int {
    val content = start + comment_open.length
    return when {
        html.startsWith(">", content) -> content + 1
        html.startsWith("->", content) -> content + 2
        else -> -1
    }
}

internal fun html_comment_end(html: String, start: Int): Int {
    val abrupt = abrupt_comment_end(html, start)
    if (abrupt >= 0) return abrupt

    var dashes = html.indexOf("--", start + comment_open.length)
    while (dashes >= 0) {
        if (html.startsWith(">", dashes + 2)) return dashes + 3
        if (html.startsWith("!>", dashes + 2)) return dashes + 4
        dashes = html.indexOf("--", dashes + 1)
    }

    return -1
}

private fun attribute_aware_tag_end(html: String, from: Int): Int {
    var i = from
    var value_expected = false

    while (i < html.length) {
        val c = html[i]
        when {
            c == '>' -> return i
            c == '=' && !value_expected -> value_expected = true
            c.isWhitespace() || !value_expected -> Unit
            c == '"' || c == '\'' -> {
                i = html.indexOf(c, i + 1)
                if (i < 0) return -1
                value_expected = false
            }
            else -> {
                while (i < html.length && !html[i].isWhitespace() && html[i] != '>') i++
                value_expected = false
                continue
            }
        }
        i++
    }

    return -1
}

private class html_comment_scan(private val html: String) {
    private val unclosed_names = HashSet<String>()
    private var quotes_unbalanced = false
    private var tags_finished = false
    private var comments_unclosed = false
    private var conditions_unclosed = false

    fun comment_end(start: Int): Int {
        val abrupt = abrupt_comment_end(html, start)
        if (abrupt >= 0) return abrupt
        if (comments_unclosed) return -1

        val end = html_comment_end(html, start)
        if (end < 0) comments_unclosed = true
        return end
    }

    fun unclosed_comment_resume(start: Int): Int {
        val content = start + comment_open.length
        if (conditions_unclosed || !html.startsWith("[if", content, ignoreCase = true)) return content

        val condition_end = html.indexOf('>', content)
        if (condition_end < 0) conditions_unclosed = true
        return if (condition_end < 0) content else condition_end + 1
    }

    fun next_after_tag(lt: Int): Int {
        if (tags_finished) return lt + 1

        val next = html.getOrNull(lt + 1) ?: return lt + 1
        if (is_ascii_letter(next)) return next_after_start_tag(lt)

        val is_markup = next == '!' || next == '?' || next == '/'
        return if (is_markup) next_after_bracket(lt) else lt + 1
    }

    private fun next_after_start_tag(lt: Int): Int {
        val name = read_tag_name(html, lt + 1)
        val end = tag_end(lt + 1 + name.length)
        if (end < 0) return lt + 1
        if (name !in raw_text_tags || name in unclosed_names) return end + 1

        val close = index_of_closing_tag(html, name, end + 1)
        if (close < 0) unclosed_names.add(name)
        return if (close < 0) end + 1 else close
    }

    private fun tag_end(from: Int): Int {
        if (!quotes_unbalanced) {
            val end = attribute_aware_tag_end(html, from)
            if (end >= 0) return end
            quotes_unbalanced = true
        }

        val end = html.indexOf('>', from)
        if (end < 0) tags_finished = true
        return end
    }

    private fun next_after_bracket(lt: Int): Int {
        val end = html.indexOf('>', lt + 1)
        if (end < 0) tags_finished = true
        return if (end < 0) lt + 1 else end + 1
    }
}

private fun trim_trailing_whitespace(out: StringBuilder) {
    var length = out.length
    while (length > 0 && out[length - 1].isWhitespace()) length--
    out.setLength(length)
}

fun remove_html_comments(html: String, replacement: String = ""): String {
    if (html.indexOf(comment_open) < 0) return html

    val scan = html_comment_scan(html)
    val block_end = revealed_block_end.matcher(html)
    val out = StringBuilder(html.length)
    var copied = 0
    var i = 0

    while (true) {
        val lt = html.indexOf('<', i)
        if (lt < 0) break

        if (!html.startsWith(comment_open, lt)) {
            i = scan.next_after_tag(lt)
            continue
        }

        out.append(html, copied, lt)

        val ends_revealed_block = block_end.region(lt, html.length).lookingAt()
        val end = if (ends_revealed_block) block_end.end() else scan.comment_end(lt)
        i = if (end < 0) scan.unclosed_comment_resume(lt) else end

        if (ends_revealed_block) trim_trailing_whitespace(out)
        if (html.startsWith("<!--[if !mso]><!-->", lt, ignoreCase = true)) {
            while (i < html.length && html[i].isWhitespace()) i++
        }

        if (replacement.isEmpty() && out.endsWith('<')) out.append(' ')
        out.append(replacement)
        copied = i
    }

    out.append(html, copied, html.length)
    return out.toString()
}
