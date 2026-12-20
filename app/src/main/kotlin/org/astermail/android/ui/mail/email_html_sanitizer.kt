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

package org.astermail.android.ui.mail

import org.astermail.android.mail.Autolink
import org.astermail.android.mail.degraded_email_html
import org.astermail.android.mail.strip_script_like_blocks
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

object EmailHtmlSanitizer {

    data class SanitizeOptions(
        val clean_tracking_links: Boolean = true,
        val remove_tracking_pixels: Boolean = true,
        val block_remote_fonts: Boolean = true,
        val block_remote_css: Boolean = true,
    )

    private val safelist: Safelist by lazy { build_safelist() }

    private val tracking_params = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "utm_id", "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid",
        "msclkid", "twclid", "li_fat_id", "mc_cid", "mc_eid", "oly_anon_id",
        "oly_enc_id", "_openstat", "vero_id", "wickedid", "yclid", "rb_clickid",
        "s_cid", "ml_subscriber", "ml_subscriber_hash", "igshid", "ref_src",
        "ref_url", "trk", "trkcampaign", "trkinfo", "sc_campaign", "sc_channel",
        "sc_content", "sc_medium", "sc_outcome", "sc_geo", "sc_country",
    )

    private val tracking_pixel_url_patterns = listOf(
        Regex("/track(?:ing)?(?:[/?.]|$)", RegexOption.IGNORE_CASE),
        Regex("/open/", RegexOption.IGNORE_CASE),
        Regex("/pixel(?:[/?.]|$)", RegexOption.IGNORE_CASE),
        Regex("/beacon(?:[/?.]|$)", RegexOption.IGNORE_CASE),
        Regex("/wf/open", RegexOption.IGNORE_CASE),
        Regex("/o\\.gif", RegexOption.IGNORE_CASE),
        Regex("/t\\.gif", RegexOption.IGNORE_CASE),
        Regex("/e\\.gif", RegexOption.IGNORE_CASE),
        Regex("(?:^|[./])doubleclick\\.net(?:/|$)", RegexOption.IGNORE_CASE),
        Regex("(?:^|[./])sparkpostmail(?:/|$)", RegexOption.IGNORE_CASE),
        Regex("(?:^|[./])returnpath\\.net(?:/|$)", RegexOption.IGNORE_CASE),
        Regex("emltrk\\.", RegexOption.IGNORE_CASE),
        Regex("bsn\\.sendgrid", RegexOption.IGNORE_CASE),
    )

    private class TrackerUrlPattern(val host: Regex, val pattern: Regex, val segment_stops: CharArray?)

    private val tracker_line_stops = charArrayOf('\n', '\r', '\u0085', '\u2028', '\u2029')

    private val tracking_pixel_host_patterns = listOf(
        TrackerUrlPattern(
            Regex("(?:^|[./])mailchimp\\.com", RegexOption.IGNORE_CASE),
            Regex("(?:^|[./])mailchimp\\.com.*/track", RegexOption.IGNORE_CASE),
            null,
        ),
        TrackerUrlPattern(
            Regex("(?:^|[./])list-manage\\.com", RegexOption.IGNORE_CASE),
            Regex("(?:^|[./])list-manage\\.com.*/track", RegexOption.IGNORE_CASE),
            null,
        ),
        TrackerUrlPattern(
            Regex("(?:^|[./])sendgrid\\.net", RegexOption.IGNORE_CASE),
            Regex("(?:^|[./])sendgrid\\.net.*/wf/", RegexOption.IGNORE_CASE),
            null,
        ),
        TrackerUrlPattern(
            Regex("(?:^|[./])amazonses\\.com/", RegexOption.IGNORE_CASE),
            Regex("(?:^|[./])amazonses\\.com/(?:[^?#]*/)?(?:open|track)(?:[/?.]|$)", RegexOption.IGNORE_CASE),
            charArrayOf('?', '#'),
        ),
        TrackerUrlPattern(
            Regex("(?:^|[./])mailgun\\.org", RegexOption.IGNORE_CASE),
            Regex("(?:^|[./])mailgun\\.org.*/o/", RegexOption.IGNORE_CASE),
            null,
        ),
    )

    private fun matches_tracker_host_pattern(src: String, tracker: TrackerUrlPattern): Boolean {
        val matcher = tracker.pattern.toPattern().matcher(src)
        var from = 0
        while (from < src.length) {
            val host = tracker.host.find(src, from) ?: return false
            val stop = if (tracker.segment_stops == null) {
                src.indexOfAny(tracker_line_stops, host.range.last + 1).let { if (it < 0) src.length else it }
            } else {
                src.indexOfAny(tracker.segment_stops, host.range.last + 1).let { if (it < 0) src.length else it + 1 }
            }
            matcher.region(host.range.first, stop).useTransparentBounds(true).useAnchoringBounds(false)
            if (matcher.lookingAt()) return true
            from = maxOf(stop, host.range.first + 1)
        }
        return false
    }

    private fun is_tracking_pixel_url(src: String): Boolean =
        tracking_pixel_url_patterns.any { it.containsMatchIn(src) } ||
            tracking_pixel_host_patterns.any { matches_tracker_host_pattern(src, it) }

    private val tracking_pixel_style_patterns = listOf(
        Regex("(?:^|[;{\\s])width\\s*[:=]\\s*[\"']?[01](?!\\d)\\s*(?:px)?\\s*(?:;|$|[\"'])", RegexOption.IGNORE_CASE),
        Regex("(?:^|[;{\\s])height\\s*[:=]\\s*[\"']?[01](?!\\d)\\s*(?:px)?\\s*(?:;|$|[\"'])", RegexOption.IGNORE_CASE),
    )

    private const val max_pixel_dimension = 4.0

    private fun style_dimension_regex(prop: String): Regex =
        Regex("(?:^|[;{\\s])$prop\\s*:\\s*([0-9.]+)(px|%|em|rem)?", RegexOption.IGNORE_CASE)

    private val style_width_regex = style_dimension_regex("width")
    private val style_height_regex = style_dimension_regex("height")

    private fun raw_output_settings(): org.jsoup.nodes.Document.OutputSettings =
        org.jsoup.nodes.Document.OutputSettings().prettyPrint(false)

    private const val max_sanitizer_input_chars = 4_000_000

    fun sanitize(raw_html: String, options: SanitizeOptions = SanitizeOptions()): String {
        if (raw_html.isBlank()) return ""
        return try {
            sanitize_unsafe(raw_html, options)
        } catch (_: Throwable) {
            degraded_email_html(raw_html.take(max_sanitizer_input_chars))
        }
    }

    private fun bounded_input(raw_html: String): String =
        if (raw_html.length > max_sanitizer_input_chars) raw_html.take(max_sanitizer_input_chars) else raw_html

    private fun clean_body(body_html: String, clean_tracking_links: Boolean): Document {
        val dirty = Jsoup.parseBodyFragment(body_html, "https://mail-content.invalid/")
        drop_blank_image_sources(dirty)
        dirty.select("title").remove()
        val doc = Cleaner(safelist).clean(dirty).apply { outputSettings(raw_output_settings()) }
        scrub_attributes(doc, clean_tracking_links)
        remove_sourceless_images(doc)
        return doc
    }

    private fun sanitize_unsafe(raw_html: String, options: SanitizeOptions): String {
        val pre = strip_dangerous_blocks(bounded_input(raw_html))
        val parts = split_document(pre)
        val doc = clean_body(parts.body, options.clean_tracking_links)
        if (options.remove_tracking_pixels) remove_tracking_pixels(doc)
        scrub_style_blocks(doc, options)
        autolink_bare_urls(doc, options.clean_tracking_links)
        mark_email_buttons(doc)
        val sb = StringBuilder()
        for (css in parts.styles) {
            val safe_css = sanitize_css_block(css, options)
            if (safe_css.isNotBlank()) sb.append("<style>").append(safe_css).append("</style>")
        }
        sb.append(doc.body().html())
        return sb.toString()
    }

    private fun drop_blank_image_sources(doc: Document) {
        for (img in doc.select("img[src]")) {
            if (img.attr("src").isBlank()) img.removeAttr("src")
        }
    }

    private fun remove_sourceless_images(doc: Document) {
        for (img in doc.select("img")) {
            if (img.attr("src").isBlank() && img.attr("srcset").isBlank()) img.remove()
        }
    }

    private fun remove_tracking_pixels(doc: Document) {
        for (img in doc.select("img")) {
            if (remote_image_source(img) != null && is_tracking_pixel(img)) img.remove()
        }
    }

    fun strip_tracking_params(url: String): String {
        val q_idx = url.indexOf('?')
        if (q_idx == -1) return url
        val hash_idx = url.indexOf('#', q_idx)
        val query = if (hash_idx == -1) url.substring(q_idx + 1) else url.substring(q_idx + 1, hash_idx)
        if (query.isEmpty()) return url
        val fragment = if (hash_idx == -1) "" else url.substring(hash_idx)
        val params = query.split('&')
        val kept = params.filter { it.substringBefore('=').lowercase() !in tracking_params }
        if (kept.size == params.size) return url
        val base = url.substring(0, q_idx)
        return if (kept.isEmpty()) base + fragment else base + "?" + kept.joinToString("&") + fragment
    }

    fun removed_tracking_params(url: String): List<String> {
        val q_idx = url.indexOf('?')
        if (q_idx == -1) return emptyList()
        val hash_idx = url.indexOf('#', q_idx)
        val query = if (hash_idx == -1) url.substring(q_idx + 1) else url.substring(q_idx + 1, hash_idx)
        if (query.isEmpty()) return emptyList()
        return query.split('&')
            .map { it.substringBefore('=') }
            .filter { it.lowercase() in tracking_params }
    }

    data class TrackerReport(
        val pixel_domains: List<Pair<String, Int>> = emptyList(),
        val param_counts: List<Pair<String, Int>> = emptyList(),
        val pixel_count: Int = 0,
        val cleaned_link_count: Int = 0,
        val image_count: Int = 0,
        val pixel_urls: List<String> = emptyList(),
        val image_urls: List<String> = emptyList(),
    ) {
        val total: Int get() = pixel_count + cleaned_link_count
    }

    private const val TRACKER_URL_LIST_CAP = 60

    private fun image_sources(img: Element): Sequence<String> = sequence {
        yield(img.attr("src").trim())
        for (item in img.attr("srcset").splitToSequence(',')) {
            val candidate = item.trimStart().takeWhile { !it.isWhitespace() }
            if (candidate.contains(':') || candidate.startsWith("//")) yield(candidate)
        }
    }.filter { it.isNotBlank() && !is_local_image_source(it) }

    internal fun remote_image_source(img: Element): String? = image_sources(img).firstOrNull()

    fun analyze_trackers(html: String?): TrackerReport {
        if (html.isNullOrBlank()) return TrackerReport()
        return try {
            val doc = clean_body(strip_dangerous_blocks(bounded_input(html)), clean_tracking_links = false)
            val domains = LinkedHashMap<String, Int>()
            var pixels = 0
            var images = 0
            val pixel_urls = mutableListOf<String>()
            val image_urls = mutableListOf<String>()
            for (img in doc.select("img")) {
                val src = remote_image_source(img) ?: continue
                if (!is_tracking_pixel(img)) {
                    images++
                    if (image_urls.size < TRACKER_URL_LIST_CAP) image_urls.add(src)
                    continue
                }
                pixels++
                if (pixel_urls.size < TRACKER_URL_LIST_CAP) pixel_urls.add(src)
                val host = url_host(src) ?: src
                domains[host] = (domains[host] ?: 0) + 1
            }
            val params = LinkedHashMap<String, Int>()
            var cleaned_links = 0
            for (a in doc.select("a[href]")) {
                val href = a.attr("href").trim()
                val lower = href.lowercase()
                if (!lower.startsWith("http://") && !lower.startsWith("https://")) continue
                val removed = removed_tracking_params(href)
                if (removed.isEmpty()) continue
                cleaned_links++
                for (p in removed.distinct()) params[p] = (params[p] ?: 0) + 1
            }
            TrackerReport(
                pixel_domains = domains.entries.map { it.key to it.value },
                param_counts = params.entries.sortedByDescending { it.value }.map { it.key to it.value },
                pixel_count = pixels,
                cleaned_link_count = cleaned_links,
                image_count = images,
                pixel_urls = pixel_urls,
                image_urls = image_urls,
            )
        } catch (_: Throwable) {
            TrackerReport()
        }
    }

    fun url_host(url: String): String? {
        val scheme_idx = url.indexOf("//")
        if (scheme_idx == -1) return null
        var authority = url.substring(scheme_idx + 2)
        val end = authority.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (end >= 0) authority = authority.substring(0, end)
        val at_idx = authority.lastIndexOf('@')
        if (at_idx >= 0) authority = authority.substring(at_idx + 1)
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close > 0) return authority.substring(0, close + 1).lowercase()
        }
        val host = authority.substringBefore(':').lowercase()
        return host.takeIf { it.isNotEmpty() }
    }

    private fun attribute_dimension_is_big(value: String?): Boolean {
        val number = value?.trim()?.removeSuffix("px")?.trim()?.toDoubleOrNull() ?: return false
        return number > max_pixel_dimension
    }

    private fun style_dimension_is_big(style: String, regex: Regex): Boolean {
        val match = regex.find(style) ?: return false
        val number = match.groupValues[1].toDoubleOrNull() ?: return false
        return when (match.groupValues[2].lowercase()) {
            "%" -> number > 5.0
            "em", "rem" -> number * 16.0 > max_pixel_dimension
            else -> number > max_pixel_dimension
        }
    }

    private fun looks_like_content_image(img: Element): Boolean {
        if (img.attr("alt").isNotBlank()) return true
        if (attribute_dimension_is_big(img.attr("width")) || attribute_dimension_is_big(img.attr("height"))) return true
        val style = img.attr("style")
        return style_dimension_is_big(style, style_width_regex) || style_dimension_is_big(style, style_height_regex)
    }

    fun is_tracker_url(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.isNotEmpty() && tracking_pixel_url_patterns.any { it.containsMatchIn(trimmed) }
    }

    fun is_tracking_pixel(img: Element): Boolean {
        val sources = image_sources(img)
        if (sources.none() && img.attr("src").isNotBlank()) return false
        val width = img.attr("width").trim().ifEmpty { null }
        val height = img.attr("height").trim().ifEmpty { null }
        val style = img.attr("style")
        val alt_empty = img.attr("alt").isBlank()
        val tiny = setOf("0", "1", "0px", "1px")
        if (width in tiny && height in tiny) return true
        if ((width in tiny || height in tiny) && alt_empty) return true
        if (tracking_pixel_style_patterns.all { it.containsMatchIn(style) }) return true
        if (tracking_pixel_style_patterns.any { it.containsMatchIn(style) } && alt_empty) return true
        if (sources.any { is_tracking_pixel_url(it) }) {
            return !looks_like_content_image(img)
        }
        return false
    }

    private val url_ignorable_characters = Regex("[\\u0000-\\u0020\\u007F]")

    private fun is_local_image_source(src: String): Boolean {
        val compact = src.replace(url_ignorable_characters, "").lowercase()
        if (compact.isEmpty()) return true
        if (compact.startsWith("data:") || compact.startsWith("cid:")) return true
        return src.trim().startsWith(INLINE_IMAGE_URL_PREFIX)
    }

    internal fun replace_blocked_images(
        html: String,
        labels: BlockedImageLabels = BlockedImageLabels.ENGLISH,
    ): String {
        if (html.isBlank()) return html
        val doc = Jsoup.parseBodyFragment(html).apply { outputSettings(raw_output_settings()) }
        for (img in doc.select("img")) {
            val src = remote_image_source(img)
            val primary = img.attr("src").trim()
            if (src == null || (primary.isNotEmpty() && is_local_image_source(primary))) {
                img.removeAttr("srcset")
                img.removeAttr("sizes")
                continue
            }
            BlockedImagePlaceholder.prepare(img, src, is_tracking_pixel(img), labels)
        }
        for (element in doc.select("[srcset]")) {
            element.removeAttr("srcset")
            element.removeAttr("sizes")
        }
        for (element in doc.select("[src]")) {
            if (element.normalName() == "img") continue
            if (!is_local_image_source(element.attr("src"))) element.removeAttr("src")
        }
        return doc.body().html()
    }

    private val remote_url_prefix = Regex(
        """^(?!\s*(?:data:|cid:|#))\s*\S""",
        RegexOption.IGNORE_CASE,
    )

    private val css_url_open = Regex("""url\(""", RegexOption.IGNORE_CASE)
    private val css_local_target = Regex("""^(?:data:|cid:|#)""", RegexOption.IGNORE_CASE)
    private val css_hex_escape = Regex("""\\([0-9a-fA-F]{1,6})(\r\n|[ \t\r\n\u000C])?""")
    private val css_char_escape = Regex("""\\([g-zG-Z\-])""")
    private val css_bare_import = Regex("""@import\b[^;]*;?""", RegexOption.IGNORE_CASE)
    private val css_any_image_set = Regex("""(?:-webkit-)?image-set\s*\(""", RegexOption.IGNORE_CASE)
    private val css_any_cross_fade = Regex("""(?:-webkit-)?cross-fade\s*\(""", RegexOption.IGNORE_CASE)

    private fun closed_ranges(css: String, opener: Regex, close: Char): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val open = opener.find(css, from) ?: break
            val end = if (close == '}') css_block_end(css, open.range.last + 1) - 1
                else css.indexOf(close, open.range.last + 1)
            if (end < 0) break
            ranges.add(open.range.first..end)
            from = end + 1
        }
        return ranges
    }

    private fun replace_ranges(css: String, ranges: List<IntRange>, replacement: (String) -> String): String {
        if (ranges.isEmpty()) return css
        val out = StringBuilder(css.length)
        var cursor = 0
        for (range in ranges) {
            out.append(css, cursor, range.first).append(replacement(css.substring(range.first, range.last + 1)))
            cursor = range.last + 1
        }
        out.append(css, cursor, css.length)
        return out.toString()
    }

    private fun replace_css_calls(css: String, opener: Regex): String =
        replace_ranges(css, closed_ranges(css, opener, ')')) { "none" }

    private fun has_css_call(css: String, opener: Regex): Boolean {
        val open = opener.find(css) ?: return false
        return css.indexOf(')', open.range.last + 1) >= 0
    }

    private fun is_plain_css_letter(code: Int): Boolean =
        (code in 'a'.code..'z'.code) || (code in 'A'.code..'Z'.code) || code == '-'.code

    fun decode_css_escapes(css: String): String {
        if (!css.contains('\\')) return css
        val hex_decoded = css_hex_escape.replace(css) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && is_plain_css_letter(code)) code.toChar().toString() else m.value
        }
        return css_char_escape.replace(hex_decoded) { m -> m.groupValues[1] }
    }

    private data class CssUrlSpan(val start: Int, val end: Int, val target: String)

    private fun css_url_spans(css: String): List<CssUrlSpan> {
        val spans = mutableListOf<CssUrlSpan>()
        var from = 0
        while (from < css.length) {
            val open = css_url_open.find(css, from) ?: break
            var index = open.range.last + 1
            while (index < css.length && css[index].isWhitespace()) index++
            val quote = css.getOrNull(index)?.takeIf { it == '"' || it == '\'' }
            val target = StringBuilder()
            if (quote != null) {
                index++
                while (index < css.length && css[index] != quote) {
                    if (css[index] == '\\' && index + 1 < css.length) {
                        target.append(css[index + 1])
                        index += 2
                        continue
                    }
                    target.append(css[index])
                    index++
                }
                if (index < css.length) index++
                while (index < css.length && css[index] != ')') index++
            } else {
                while (index < css.length && css[index] != ')') {
                    target.append(css[index])
                    index++
                }
            }
            val end = if (index < css.length) index + 1 else css.length
            spans.add(CssUrlSpan(open.range.first, end, target.toString().trim()))
            from = end
        }
        return spans
    }

    fun has_remote_css_url(css: String): Boolean {
        val decoded = decode_css_escapes(strip_css_comments(css))
        if (css_bare_import.containsMatchIn(decoded)) return true
        if (has_css_call(decoded, css_any_image_set)) return true
        if (has_css_call(decoded, css_any_cross_fade)) return true
        return css_url_spans(decoded).any { !css_local_target.containsMatchIn(it.target) }
    }

    fun strip_remote_css_urls(css: String): String {
        val decoded = decode_css_escapes(strip_css_comments(css))
        val spans = css_url_spans(decoded)
        val out = StringBuilder(decoded.length)
        var cursor = 0
        for (span in spans) {
            out.append(decoded, cursor, span.start)
            if (css_local_target.containsMatchIn(span.target)) {
                out.append(decoded, span.start, span.end)
            } else {
                out.append("none")
            }
            cursor = span.end
        }
        out.append(decoded, cursor, decoded.length)
        val without_image_sets = replace_css_calls(out.toString(), css_any_image_set)
        return replace_css_calls(without_image_sets, css_any_cross_fade).replace(css_bare_import, "")
    }

    fun strip_css_comments(css: String): String {
        if (!css.contains("/*")) return css
        val out = StringBuilder(css.length)
        var index = 0
        var quote: Char? = null
        while (index < css.length) {
            val ch = css[index]
            if (quote != null) {
                out.append(ch)
                if (ch == '\\' && index + 1 < css.length) {
                    out.append(css[index + 1])
                    index += 2
                    continue
                }
                if (ch == quote) quote = null
                index++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                out.append(ch)
                index++
                continue
            }
            if (ch == '/' && index + 1 < css.length && css[index + 1] == '*') {
                val end = css.indexOf("*/", index + 2)
                index = if (end < 0) css.length else end + 2
                continue
            }
            out.append(ch)
            index++
        }
        return out.toString()
    }

    private val background_color_property = Regex("""background(?:-color)?\s*:\s*""", RegexOption.IGNORE_CASE)

    private val solid_bg_color_value = Regex(
        """#[0-9a-f]{3,8}|rgb|hsl|\b(?:black|white|red|green|blue|gray|grey|silver|navy|teal|maroon|purple|orange|yellow)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun has_solid_background_color(style: String): Boolean {
        val matcher = solid_bg_color_value.toPattern().matcher(style)
        var from = 0
        while (from < style.length) {
            val property = background_color_property.find(style, from) ?: return false
            val value_start = property.range.last + 1
            val value_end = style.indexOf(';', value_start).let { if (it < 0) style.length else it }
            matcher.region(value_start, value_end).useTransparentBounds(true)
            if (matcher.find()) return true
            from = maxOf(value_end, property.range.first + 1)
        }
        return false
    }

    fun neutralize_blocked_backgrounds(html: String): String {
        if (html.isBlank()) return html
        val doc = Jsoup.parseBodyFragment(html).apply { outputSettings(raw_output_settings()) }
        for (el in doc.select("[background]")) {
            if (remote_url_prefix.containsMatchIn(el.attr("background").trim())) {
                el.removeAttr("background")
                apply_bg_placeholder(el)
            }
        }
        for (el in doc.select("[style]")) {
            val style = el.attr("style")
            if (has_remote_css_url(style)) {
                el.attr("style", strip_remote_css_urls(style))
                apply_bg_placeholder(el)
            }
        }
        for (st in doc.select("style")) {
            val css = st.data()
            if (has_remote_css_url(css)) st.html(strip_remote_css_urls(css))
        }
        return doc.body().html()
    }

    private fun apply_bg_placeholder(el: Element) {
        if (el.attr("bgcolor").isNotBlank()) return
        val style = el.attr("style")
        if (has_solid_background_color(style)) return
        val sep = if (style.isBlank() || style.trimEnd().endsWith(";")) "" else ";"
        el.attr("style", style + sep + "background-color:#6b7280")
    }

    private fun autolink_bare_urls(doc: Document, clean_tracking_links: Boolean = true) {
        val skip_ancestors = setOf("a", "style", "script", "textarea", "code", "pre", "button")
        val text_nodes = mutableListOf<TextNode>()
        NodeTraversor.traverse(
            object : NodeVisitor {
                override fun head(node: Node, depth: Int) {
                    if (node is TextNode) text_nodes.add(node)
                }

                override fun tail(node: Node, depth: Int) {}
            },
            doc.body(),
        )
        for (tn in text_nodes) {
            var ancestor = tn.parent()
            var skip = false
            while (ancestor is Element) {
                if (ancestor.tagName().lowercase() in skip_ancestors) {
                    skip = true
                    break
                }
                ancestor = ancestor.parent()
            }
            if (skip) continue
            val segments = Autolink.split(tn.wholeText)
            if (segments.none { it.href != null }) continue
            val nodes = mutableListOf<Node>()
            for (segment in segments) {
                val href = segment.href
                if (href == null) {
                    nodes.add(TextNode(segment.text))
                    continue
                }
                val a = Element("a")
                val is_web = href.startsWith("http://") || href.startsWith("https://")
                a.attr("href", if (clean_tracking_links && is_web) strip_tracking_params(href) else href)
                a.attr("target", "_blank")
                a.attr("rel", "noopener noreferrer nofollow")
                a.text(segment.text)
                nodes.add(a)
            }
            var ref: Node = tn
            for (n in nodes) {
                ref.after(n)
                ref = n
            }
            tn.remove()
        }
    }

    private class DocumentParts(val body: String, val styles: List<String>)

    private class BlockKind(
        val opener: Regex,
        val closer: Regex,
        val opens_tag: Boolean = false,
        val required: Regex? = null,
    )

    private class BlockSpan(val kind: BlockKind, val start: Int, val content_start: Int, val content_end: Int, val end: Int)

    private fun block_spans(html: String, kinds: List<BlockKind>): List<BlockSpan> {
        val spans = mutableListOf<BlockSpan>()
        val next = arrayOfNulls<MatchResult>(kinds.size)
        val search_from = IntArray(kinds.size)
        val live = BooleanArray(kinds.size) { true }
        var from = 0
        while (true) {
            var best = -1
            for (k in kinds.indices) {
                if (!live[k]) continue
                val start_at = maxOf(from, search_from[k])
                val cached = next[k]
                val found = if (cached != null && cached.range.first >= start_at) {
                    cached
                } else {
                    kinds[k].opener.find(html, minOf(start_at, html.length))
                }
                next[k] = found
                if (found == null) {
                    live[k] = false
                    continue
                }
                if (best < 0 || found.range.first < next[best]!!.range.first) best = k
            }
            if (best < 0) break
            val kind = kinds[best]
            val open = next[best]!!
            var content_start = open.range.last + 1
            if (kind.opens_tag) {
                val tag_end = html.indexOf('>', content_start)
                if (tag_end < 0) {
                    live[best] = false
                    continue
                }
                val required = kind.required
                if (required != null && !required.toPattern().matcher(html).region(content_start, tag_end).find()) {
                    search_from[best] = tag_end + 1
                    continue
                }
                content_start = tag_end + 1
            }
            val close = kind.closer.find(html, content_start)
            if (close == null) {
                live[best] = false
                continue
            }
            spans.add(BlockSpan(kind, open.range.first, content_start, close.range.first, close.range.last + 1))
            from = close.range.last + 1
        }
        return spans
    }

    private fun remove_spans(html: String, ranges: List<IntRange>): String {
        if (ranges.isEmpty()) return html
        val out = StringBuilder(html.length)
        var cursor = 0
        for (range in ranges) {
            out.append(html, cursor, range.first)
            cursor = range.last + 1
        }
        out.append(html, cursor, html.length)
        return out.toString()
    }

    private fun remove_blocks(html: String, vararg kinds: BlockKind): String =
        remove_spans(html, block_spans(html, kinds.toList()).map { it.start until it.end })

    private fun tag_ranges(html: String, opener: Regex, required: Regex? = null): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var from = 0
        while (from < html.length) {
            val open = opener.find(html, from) ?: break
            val tag_end = if (open.value.endsWith('>')) open.range.last else html.indexOf('>', open.range.last + 1)
            if (tag_end < 0) break
            if (required == null || required.toPattern().matcher(html).region(open.range.last + 1, tag_end).find()) {
                ranges.add(open.range.first..tag_end)
            }
            from = tag_end + 1
        }
        return ranges
    }

    private fun remove_tags(html: String, opener: Regex, required: Regex? = null): String =
        remove_spans(html, tag_ranges(html, opener, required))

    private fun find_tag(html: String, opener: Regex): IntRange? {
        val open = opener.find(html) ?: return null
        val tag_end = html.indexOf('>', open.range.last + 1)
        return if (tag_end < 0) null else open.range.first..tag_end
    }

    private fun style_blocks(html: String): List<String> =
        block_spans(html, listOf(style_block, comment_block))
            .filter { it.kind === style_block }
            .map { html.substring(it.content_start, it.content_end) }

    private fun extract_head_styles(html: String): List<String> =
        block_spans(html, listOf(head_block)).flatMap { style_blocks(html.substring(it.start, it.end)) }

    private fun split_document(html: String): DocumentParts {
        val unsplit = DocumentParts(html, extract_head_styles(html))
        val open = find_tag(html, body_open_tag) ?: return unsplit
        val preamble = html.substring(0, open.first)
        if (!is_document_preamble(preamble)) return unsplit
        val close = body_close_regex.findAll(html).lastOrNull()
            ?: return DocumentParts(html.substring(open.last + 1), style_blocks(preamble))
        if (close.range.first < open.last) return unsplit
        val trailer = html.substring(close.range.last + 1)
        return DocumentParts(
            html.substring(open.last + 1, close.range.first),
            style_blocks(preamble) + style_blocks(trailer),
        )
    }

    private fun is_document_preamble(prefix: String): Boolean {
        var stripped = remove_blocks(prefix, comment_block)
        stripped = remove_blocks(stripped, processing_instruction_block)
        stripped = remove_tags(stripped, doctype_open)
        stripped = remove_tags(stripped, html_open_tag)
        stripped = remove_blocks(stripped, head_block)
        stripped = remove_blocks(stripped, style_block, title_block)
        stripped = remove_tags(stripped, document_shell_tag_open)
        return stripped.isBlank()
    }

    private fun build_safelist(): Safelist {
        return Safelist.relaxed()
            .addTags(
                "table", "thead", "tbody", "tfoot", "tr", "td", "th",
                "caption", "colgroup", "col", "div", "span", "section",
                "article", "header", "footer", "main", "nav", "aside",
                "details", "summary", "figure", "figcaption", "blockquote",
                "pre", "code", "kbd", "samp", "var", "mark", "small", "sub",
                "sup", "u", "s", "strike", "del", "ins", "abbr", "address",
                "cite", "dfn", "time", "br", "hr", "wbr", "center", "font",
                "style",
            )
            .addAttributes(":all", "style", "class", "id", "dir", "lang", "title", "align")
            .addAttributes("a", "target", "rel", "name")
            .addAttributes(
                "img", "src", "alt", "width", "height", "loading", "srcset",
                "sizes", "border", "hspace", "vspace",
            )
            .addAttributes(
                "table", "border", "cellpadding", "cellspacing", "bgcolor",
                "background", "width", "height", "align",
            )
            .addAttributes("td", "colspan", "rowspan", "bgcolor", "background", "valign", "align", "width", "height")
            .addAttributes("th", "colspan", "rowspan", "bgcolor", "background", "valign", "align", "width", "height")
            .addAttributes("tr", "bgcolor", "background", "valign", "align")
            .addAttributes("font", "color", "face", "size")
            .addAttributes("ol", "start", "reversed", "type")
            .addAttributes("ul", "type")
            .addAttributes("li", "value")
            .addAttributes("col", "span", "width")
            .addProtocols("a", "href", "http", "https", "mailto", "tel", "sms", "cid", "aster")
            .addProtocols("img", "src", "http", "https", "data", "cid")
            .addProtocols("blockquote", "cite", "http", "https")
            .preserveRelativeLinks(false)
    }

    private fun strip_mso_conditionals(html: String): String {
        var out = html
        out = remove_blocks(out, mso_conditional_block)
        out = out.replace(mso_downlevel_open_regex, "")
        out = out.replace(mso_downlevel_close_regex, "")
        out = out.replace(mso_downlevel_empty_regex, "")
        out = out.replace(mso_endif_regex, "")
        return out
    }

    fun neutralize_amp_markup(html: String): String {
        if (!html.contains("amp", ignoreCase = true)) return html
        var result = html
        for (pass in 0 until max_css_sanitize_passes) {
            val next = remove_blocks(result, amp_boilerplate_block)
            if (next == result) break
            result = next
        }
        return result
            .replace(amp_img_open_regex, "<img")
            .replace(amp_img_close_regex, "")
    }

    fun repair_comment_markup(html: String): String {
        return neutralize_unterminated_comments(strip_mso_conditionals(neutralize_amp_markup(html)))
    }

    private fun strip_dangerous_blocks(html: String): String {
        var out = neutralize_amp_markup(html)
        out = strip_mso_conditionals(out)
        out = strip_script_like_blocks(out)
        out = remove_tags(out, embed_tag_open)
        out = remove_tags(out, base_tag_open)
        out = remove_tags(out, meta_tag_open, meta_refresh_attribute)
        out = remove_tags(out, link_tag_open, link_preload_attribute)
        out = remove_tags(out, form_tag_open)
        return neutralize_unterminated_comments(out)
    }

    private val comment_end_regex = Regex("--!?>")

    private val meta_tag_open = Regex("<meta\\b", RegexOption.IGNORE_CASE)
    private val meta_refresh_attribute = Regex("http-equiv\\s*=\\s*[\"']?refresh", RegexOption.IGNORE_CASE)
    private val link_tag_open = Regex("<link\\b", RegexOption.IGNORE_CASE)
    private val link_preload_attribute = Regex("rel\\s*=\\s*[\"']?(?:import|prefetch|preload)", RegexOption.IGNORE_CASE)

    private val style_close_regex = Regex("</style\\s*>", RegexOption.IGNORE_CASE)
    private val style_block = BlockKind(Regex("<style\\b", RegexOption.IGNORE_CASE), style_close_regex, opens_tag = true)
    private val title_block =
        BlockKind(Regex("<title\\b", RegexOption.IGNORE_CASE), Regex("</title\\s*>", RegexOption.IGNORE_CASE), opens_tag = true)
    private val head_block =
        BlockKind(Regex("<head\\b[\\s>]", RegexOption.IGNORE_CASE), Regex("</head\\s*>", RegexOption.IGNORE_CASE))
    private val comment_block = BlockKind(Regex("<!--"), Regex("-->"))
    private val processing_instruction_block = BlockKind(Regex("<\\?"), Regex("\\?>"))
    private val amp_boilerplate_block = BlockKind(
        Regex("<style\\b", RegexOption.IGNORE_CASE),
        style_close_regex,
        opens_tag = true,
        required = Regex("\\samp(?:4email|4ads)?-boilerplate\\b", RegexOption.IGNORE_CASE),
    )
    private val mso_conditional_block = BlockKind(
        Regex("<!--\\[if\\s(?>[^\\]!]{0,200}?mso)[^\\]]{0,200}+\\]>", RegexOption.IGNORE_CASE),
        Regex("--!?>"),
    )
    private val body_open_tag = Regex("<body\\b", RegexOption.IGNORE_CASE)
    private val body_close_regex = Regex("</body\\s*>", RegexOption.IGNORE_CASE)
    private val doctype_open = Regex("<!doctype\\b", RegexOption.IGNORE_CASE)
    private val html_open_tag = Regex("<html\\b", RegexOption.IGNORE_CASE)
    private val document_shell_tag_open = Regex("</?(?:head|meta|link|title|base|style)\\b", RegexOption.IGNORE_CASE)
    private val mso_downlevel_open_regex = Regex("<!--\\[if\\s!mso\\]><!-->\\s*", RegexOption.IGNORE_CASE)
    private val mso_downlevel_close_regex = Regex("(?<!\\s)\\s*<!--<!\\[endif\\]\\s*--\\s*>", RegexOption.IGNORE_CASE)
    private val mso_downlevel_empty_regex = Regex("<!--\\[if\\s!mso\\]>\\s*<!--\\s*--\\s*>", RegexOption.IGNORE_CASE)
    private val mso_endif_regex = Regex("<!--\\s*<!\\[endif\\]\\s*--\\s*>", RegexOption.IGNORE_CASE)
    private val amp_img_open_regex = Regex("<amp-img\\b", RegexOption.IGNORE_CASE)
    private val amp_img_close_regex = Regex("</amp-img\\s*>", RegexOption.IGNORE_CASE)
    private val embed_tag_open = Regex("<embed\\b", RegexOption.IGNORE_CASE)
    private val base_tag_open = Regex("<base\\b", RegexOption.IGNORE_CASE)
    private val form_tag_open = Regex("</form\\s*>|<form\\b", RegexOption.IGNORE_CASE)
    private val javascript_uri_regex = Regex("^\\s*javascript\\s*:", RegexOption.IGNORE_CASE)
    private val data_html_uri_regex = Regex("^\\s*data\\s*:\\s*text/html", RegexOption.IGNORE_CASE)
    private val vbscript_uri_regex = Regex("^\\s*vbscript\\s*:", RegexOption.IGNORE_CASE)
    private val data_uri_regex = Regex("^\\s*data\\s*:", RegexOption.IGNORE_CASE)
    private const val css_escape_tail = """(?:\r\n|[ \t\r\n\u000C])?"""
    private const val css_open_paren = """(?:\(|\\0{0,4}28$css_escape_tail|\\\()"""
    private const val css_colon = """(?::|\\0{0,4}3a$css_escape_tail|\\:)"""
    private val css_expression_regex = Regex("""expression\s*$css_open_paren""", RegexOption.IGNORE_CASE)
    private val css_javascript_regex = Regex("""javascript\s*$css_colon""", RegexOption.IGNORE_CASE)
    private val css_vbscript_regex = Regex("""vbscript\s*$css_colon""", RegexOption.IGNORE_CASE)
    private val css_import_regex = Regex("@import\\b[^;]*;?", RegexOption.IGNORE_CASE)
    private val css_behavior_regex = Regex("behavior\\s*:[^;]*;?", RegexOption.IGNORE_CASE)
    private val css_moz_binding_regex = Regex("-moz-binding\\s*:[^;]*;?", RegexOption.IGNORE_CASE)
    private val css_out_of_flow_position_regex = Regex("position\\s*:\\s*(-[a-z]+-)?(fixed|sticky|absolute)", RegexOption.IGNORE_CASE)
    private val css_charset_regex = Regex("@charset\\b[^;]*;?", RegexOption.IGNORE_CASE)
    private val css_namespace_regex = Regex("@namespace\\b[^;]*;?", RegexOption.IGNORE_CASE)
    private val css_document_regex = Regex("@document\\b[^;]*;?", RegexOption.IGNORE_CASE)
    private val css_moz_document_open = Regex("-moz-document", RegexOption.IGNORE_CASE)
    private val css_image_set_open = Regex("image-set\\s*\\(", RegexOption.IGNORE_CASE)
    private val css_webkit_image_set_open = Regex("-webkit-image-set\\s*\\(", RegexOption.IGNORE_CASE)
    private val css_cross_fade_open = Regex("cross-fade\\s*\\(", RegexOption.IGNORE_CASE)

    private fun moz_document_ranges(css: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val open = css_moz_document_open.find(css, from) ?: break
            var i = open.range.last + 1
            while (i < css.length && css[i] != ';' && css[i] != '{') i++
            if (i >= css.length) break
            if (css[i] == ';') {
                from = i + 1
                continue
            }
            val end = css.indexOf('}', i + 1)
            if (end < 0) break
            ranges.add(open.range.first..end)
            from = end + 1
        }
        return ranges
    }
    private val css_closing_tag_regex = Regex("</(style|script)", RegexOption.IGNORE_CASE)
    private const val media_keyword = "@media"
    private const val max_css_sanitize_passes = 8
    private val media_prelude_terminators = charArrayOf('{', ';')
    private val dark_scheme_regex = Regex("prefers-color-scheme\\s*:\\s*dark", RegexOption.IGNORE_CASE)
    private val media_not_regex = Regex("(^|[\\s(])not\\b", RegexOption.IGNORE_CASE)

    private fun neutralize_unterminated_comments(html: String): String {
        if (!html.contains("<!--")) return html

        val out = StringBuilder()
        var cursor = 0

        while (true) {
            val open = html.indexOf("<!--", cursor)

            if (open < 0) break

            val body_start = open + 4
            val abrupt = when {
                html.startsWith("->", body_start) -> 2
                html.startsWith(">", body_start) -> 1
                else -> 0
            }

            if (abrupt > 0) {
                out.append(html, cursor, open)
                cursor = body_start + abrupt
                continue
            }

            val end = comment_end_regex.find(html, body_start)

            if (end == null) {
                out.append(html, cursor, open)
                cursor = body_start
                if (html.regionMatches(body_start, "[if", 0, 3, ignoreCase = true)) {
                    val tail = html.indexOf('>', body_start)

                    if (tail >= 0) cursor = tail + 1
                }
                break
            }

            out.append(html, cursor, end.range.last + 1)
            cursor = end.range.last + 1
        }

        out.append(html, cursor, html.length)

        return out.toString()
    }

    private val safe_image_data_uri = Regex(
        "^\\s*data:image/(?:jpeg|jpg|png|gif|webp|avif|bmp|tiff|heic|heif|x-icon|vnd\\.microsoft\\.icon)[;,]",
        RegexOption.IGNORE_CASE,
    )

    private fun is_safe_image_data_uri(value: String): Boolean = safe_image_data_uri.containsMatchIn(value)

    private fun scrub_attributes(doc: Document, clean_tracking_links: Boolean = true) {
        val js_uri = javascript_uri_regex
        val data_html_uri = data_html_uri_regex
        val vbscript_uri = vbscript_uri_regex
        val data_uri = data_uri_regex
        for (el in doc.allElements) {
            val to_remove = mutableListOf<String>()
            for (attr in el.attributes()) {
                val key_lower = attr.key.lowercase()
                if (key_lower.startsWith("on")) {
                    to_remove.add(attr.key); continue
                }
                if (key_lower == "srcdoc" || key_lower == "formaction" || key_lower == "ping") {
                    to_remove.add(attr.key); continue
                }
                if (key_lower == "href" || key_lower == "src" || key_lower == "action" || key_lower == "background") {
                    val v = attr.value
                    if (js_uri.containsMatchIn(v) || data_html_uri.containsMatchIn(v) || vbscript_uri.containsMatchIn(v)) {
                        to_remove.add(attr.key)
                    } else if (data_uri.containsMatchIn(v) && !is_safe_image_data_uri(v)) {
                        to_remove.add(attr.key)
                    }
                }
                if (key_lower == "style") {
                    val cleaned = sanitize_style_value(attr.value)
                    if (cleaned != attr.value) el.attr(attr.key, cleaned)
                }
            }
            for (k in to_remove) el.removeAttr(k)
            if (el.tagName().equals("img", ignoreCase = true)) reserve_image_box(el)
            if (el.tagName().equals("a", ignoreCase = true)) {
                el.attr("target", "_blank")
                el.attr("rel", "noopener noreferrer nofollow")
                val href = el.attr("href")
                val lower_href = href.trim().lowercase()
                if (clean_tracking_links && (lower_href.startsWith("http://") || lower_href.startsWith("https://"))) {
                    val cleaned_href = strip_tracking_params(href)
                    if (cleaned_href != href) el.attr("href", cleaned_href)
                }
            }
        }
    }

    private const val max_button_label_chars = 48

    private val button_background = Regex(
        "background(-color)?\\s*:\\s*(?!\\s*(transparent|none|inherit|initial))[^;]+",
        RegexOption.IGNORE_CASE,
    )

    fun is_email_button(anchor: Element): Boolean {
        val label = anchor.text().trim()
        if (label.isEmpty() || label.length > max_button_label_chars) return false
        if (anchor.selectFirst("img") != null) return false
        val own_style = anchor.attr("style")
        if (button_background.containsMatchIn(own_style)) return true
        val cell = anchor.parent() ?: return false
        if (!cell.normalName().equals("td", ignoreCase = true)) return false
        if (cell.text().trim() != label) return false
        return cell.hasAttr("bgcolor") || button_background.containsMatchIn(cell.attr("style"))
    }

    private fun mark_email_buttons(doc: Document) {
        for (anchor in doc.select("a")) {
            if (is_email_button(anchor)) anchor.addClass("aster-email-button")
        }
    }

    private val plain_dimension = Regex("^\\d{1,5}$")

    private fun reserve_image_box(img: Element) {
        if (img.hasAttr("loading")) img.attr("loading", "eager")
        val width = img.attr("width").trim()
        val height = img.attr("height").trim()
        if (!plain_dimension.matches(width) || !plain_dimension.matches(height)) return
        if (width == "0" || height == "0") return
        val style = img.attr("style")
        if (style.contains("aspect-ratio", ignoreCase = true)) return
        val ratio = "aspect-ratio:auto $width/$height"
        img.attr("style", if (style.isBlank()) ratio else style.trimEnd().trimEnd(';') + ";" + ratio)
    }

    private fun scrub_style_blocks(doc: Document, options: SanitizeOptions = SanitizeOptions()) {
        for (el in doc.select("style")) {
            el.html(sanitize_css_block(el.data(), options))
        }
    }

    private fun sanitize_until_stable(css: String, pass: (String) -> String): String {
        var current = css
        repeat(max_css_sanitize_passes) {
            val next = pass(current)
            if (next == current) return next
            current = next
        }
        return ""
    }

    private fun sanitize_style_value(css: String): String =
        sanitize_until_stable(css) { sanitize_style_value_pass(it) }

    private fun sanitize_style_value_pass(css: String): String {
        var out = decode_css_escapes(strip_css_comments(css))
        out = replace_css_calls(out, css_any_image_set)
        out = replace_css_calls(out, css_any_cross_fade)
        out = out.replace("<", "")
        out = out.replace(css_expression_regex, "blocked(")
        out = out.replace(css_javascript_regex, "blocked:")
        out = out.replace(css_vbscript_regex, "blocked:")
        out = out.replace(css_import_regex, "")
        out = out.replace(css_behavior_regex, "")
        out = out.replace(css_moz_binding_regex, "")
        out = out.replace(css_out_of_flow_position_regex, "position: static")
        return out
    }

    private val font_face_open = Regex("@font-face\\s*\\{", RegexOption.IGNORE_CASE)

    private fun sanitize_css_block(css: String, options: SanitizeOptions = SanitizeOptions()): String =
        sanitize_until_stable(css) { sanitize_css_block_pass(it, options) }

    private fun sanitize_css_block_pass(css: String, options: SanitizeOptions): String {
        var out = decode_css_escapes(strip_css_comments(css))
        if (options.block_remote_css) {
            out = out.replace(css_import_regex, "")
        }
        if (options.block_remote_fonts) {
            out = replace_ranges(out, closed_ranges(out, font_face_open, '}')) { block ->
                if (css_url_spans(block).any { !css_local_target.containsMatchIn(it.target) }) "" else block
            }
        }
        out = out.replace(css_charset_regex, "")
        out = out.replace(css_namespace_regex, "")
        out = out.replace(css_document_regex, "")
        out = remove_spans(out, moz_document_ranges(out))
        out = out.replace(css_expression_regex, "blocked(")
        out = out.replace(css_javascript_regex, "blocked:")
        out = out.replace(css_vbscript_regex, "blocked:")
        out = out.replace(css_behavior_regex, "")
        out = out.replace(css_moz_binding_regex, "")
        out = replace_css_calls(out, css_image_set_open)
        out = replace_css_calls(out, css_webkit_image_set_open)
        out = replace_css_calls(out, css_cross_fade_open)
        out = strip_dark_mode_media(out)
        out = out.replace(css_out_of_flow_position_regex, "position: static")
        out = out.replace(css_closing_tag_regex, """<\\/$1""")
        return out
    }

    private fun strip_dark_mode_media(css: String): String {
        val out = StringBuilder()
        var cursor = 0
        var search = 0
        while (true) {
            val at = css.indexOf(media_keyword, search, ignoreCase = true)
            if (at < 0) break
            val prelude_start = at + media_keyword.length
            val prelude_end = css.indexOfAny(media_prelude_terminators, prelude_start)
            if (prelude_end < 0) break
            val body_start = prelude_end + 1
            search = body_start
            val next = css[prelude_start]
            if (css[prelude_end] == ';' || next.isLetterOrDigit() || next == '_') continue
            val queries = split_media_queries(css.substring(prelude_start, prelude_end))
            val kept = queries.filterNot { requires_dark_scheme(it) }
            if (kept.size == queries.size) continue
            out.append(css, cursor, at)
            if (kept.isEmpty()) {
                cursor = css_block_end(css, body_start)
                search = cursor
            } else {
                out.append("@media ").append(kept.joinToString(", ") { it.trim() }).append(" {")
                cursor = body_start
            }
        }
        out.append(css, cursor, css.length)
        return out.toString()
    }

    private fun requires_dark_scheme(query: String): Boolean =
        dark_scheme_regex.containsMatchIn(query) && !media_not_regex.containsMatchIn(query)

    private fun split_media_queries(prelude: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var start = 0
        for (i in prelude.indices) {
            when (prelude[i]) {
                '(' -> depth++
                ')' -> if (depth > 0) depth--
                ',' -> if (depth == 0) {
                    parts.add(prelude.substring(start, i))
                    start = i + 1
                }
            }
        }
        parts.add(prelude.substring(start))
        return parts
    }

    private fun css_block_end(css: String, body_start: Int): Int {
        var depth = 1
        var quote: Char? = null
        var i = body_start
        while (i < css.length) {
            val c = css[i]
            if (quote != null) {
                if (c == '\\') i++ else if (c == quote) quote = null
            } else {
                when (c) {
                    '"', '\'' -> quote = c
                    '{' -> depth++
                    '}' -> if (--depth == 0) return i + 1
                }
            }
            i++
        }
        return css.length
    }

    fun rewrite_img_through_proxy(html: String, proxy_base: String, allow_external: Boolean): String {
        if (html.isBlank()) return html
        val doc = Jsoup.parseBodyFragment(html).apply { outputSettings(raw_output_settings()) }
        for (img in doc.select("img[src]")) {
            val src = img.attr("src")
            if (src.startsWith("cid:", ignoreCase = true)) continue
            if (src.startsWith("data:", ignoreCase = true)) continue
            if (!allow_external) {
                img.attr("data-blocked-src", src)
                img.removeAttr("src")
                continue
            }
            if (src.startsWith(proxy_base)) continue
            val encoded = java.net.URLEncoder.encode(secure_image_url(src), "UTF-8")
            img.attr("src", "$proxy_base?url=$encoded")
        }
        return doc.body().html()
    }
}
