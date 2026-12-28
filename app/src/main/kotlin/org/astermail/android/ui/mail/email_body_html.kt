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

import org.astermail.android.mail.body_starts_with
import org.astermail.android.mail.looks_like_html_body

internal const val EMAIL_VIEWPORT_META =
    "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no\">"

private val WIDE_WIDTH_ATTRIBUTE_VALUE = Regex("""(?:[4-9]\d{2}|[1-9]\d{3})(?:\.\d+)?(?:px)?""", RegexOption.IGNORE_CASE)

internal fun fit_wide_width_attributes(body: String): String {
    if (!body.contains("width", ignoreCase = true)) return body
    return try {
        val doc = org.jsoup.Jsoup.parseBodyFragment(body)
        doc.outputSettings(org.jsoup.nodes.Document.OutputSettings().prettyPrint(false))
        var changed = false
        for (element in doc.select("[width]")) {
            if (WIDE_WIDTH_ATTRIBUTE_VALUE.matches(element.attr("width").trim())) {
                element.attr("width", "100%")
                changed = true
            }
        }
        if (changed) doc.body().html() else body
    } catch (_: Throwable) {
        body
    }
}

private val NARROW_FIXED_STYLE_WIDTH = Regex("""(?<![a-z-])width\s*:\s*([1-3]\d{2})(?:\.\d+)?px""", RegexOption.IGNORE_CASE)

private val NARROW_FIXED_WIDTH_ATTRIBUTE = Regex("""^([1-3]\d{2})(?:px)?$""", RegexOption.IGNORE_CASE)

internal fun fluid_narrow_fixed_tables(body: String): String {
    if (!body.contains("<table", ignoreCase = true)) return body
    return try {
        val doc = org.jsoup.Jsoup.parseBodyFragment(body)
        doc.outputSettings(org.jsoup.nodes.Document.OutputSettings().prettyPrint(false))
        var changed = false
        for (table in doc.select("table")) {
            val style = table.attr("style")
            val from_style = NARROW_FIXED_STYLE_WIDTH.find(style)?.groupValues?.get(1)
            val from_attribute = NARROW_FIXED_WIDTH_ATTRIBUTE.find(table.attr("width").trim())?.groupValues?.get(1)
            val fixed = from_style ?: from_attribute ?: continue
            if (from_attribute != null) table.attr("width", "100%")
            val base = if (from_style != null) NARROW_FIXED_STYLE_WIDTH.replace(style, "width:100%") else style
            val separator = if (base.isBlank() || base.trimEnd().endsWith(";")) "" else ";"
            table.attr("style", "$base${separator}width:100%;max-width:${fixed}px!important")
            changed = true
        }
        if (changed) doc.body().html() else body
    } catch (_: Throwable) {
        body
    }
}

private val FLUID_WIDTH_SKIP_TAGS = setOf("table", "thead", "tbody", "tfoot", "tr", "td", "th", "col", "colgroup")

private val WIDE_FIXED_STYLE_WIDTH = Regex(
    """(?<![a-z-])(min-width|width)\s*:\s*((?:[3-9]\d{2}|[1-9]\d{3})(?:\.\d+)?)px(\s*!important)?(?!\s*;\s*(?:min-)?width\s*:\s*min\()""",
    RegexOption.IGNORE_CASE,
)

private val WIDE_TABLE_STYLE_WIDTH = Regex("""(?<![a-z-])width\s*:\s*[1-9]\d{3}(?:\.\d+)?px""", RegexOption.IGNORE_CASE)

internal fun fluid_wide_fixed_widths(body: String): String {
    if (!body.contains("width", ignoreCase = true)) return body
    return try {
        val doc = org.jsoup.Jsoup.parseBodyFragment(body)
        doc.outputSettings(org.jsoup.nodes.Document.OutputSettings().prettyPrint(false))
        var changed = false
        for (element in doc.select("[style]")) {
            val style = element.attr("style")
            if (element.tagName().lowercase() in FLUID_WIDTH_SKIP_TAGS) {
                val full = WIDE_TABLE_STYLE_WIDTH.replace(style, "width:100%")
                if (full != style) {
                    element.attr("style", full)
                    changed = true
                }
                continue
            }
            val fluid = WIDE_FIXED_STYLE_WIDTH.replace(style) { match ->
                val property = match.groupValues[1].lowercase()
                val value = match.groupValues[2]
                val important = match.groupValues[3].trim()
                "$property:${value}px$important;$property:min(${value}px,100%)$important"
            }
            if (fluid != style) {
                element.attr("style", fluid)
                changed = true
            }
        }
        if (changed) doc.body().html() else body
    } catch (_: Throwable) {
        body
    }
}

private val SIDE_MARGIN_LENGTH = Regex("""^(?:\d+(?:\.\d+)?|\.\d+)(?:px|em|rem|pt|%)$""", RegexOption.IGNORE_CASE)

private val ZERO_LENGTH = Regex("""^0*(?:\.0*)?(?:px|em|rem|pt|%)?$""", RegexOption.IGNORE_CASE)

private fun side_margin_length(value: String?): String? {
    val token = value?.trim()?.lowercase() ?: return null
    if (ZERO_LENGTH.matches(token) || !SIDE_MARGIN_LENGTH.matches(token)) return null
    return token
}

private fun style_declarations(style: String): List<Pair<String, String>> =
    style.split(';').mapNotNull { declaration ->
        val colon = declaration.indexOf(':')
        if (colon <= 0) return@mapNotNull null
        val property = declaration.substring(0, colon).trim().lowercase()
        val value = declaration.substring(colon + 1).replace(Regex("""!\s*important""", RegexOption.IGNORE_CASE), "").trim()
        if (property.isEmpty()) null else property to value
    }

private fun horizontal_margins(declarations: List<Pair<String, String>>): Pair<String?, String?> {
    var left: String? = null
    var right: String? = null
    for ((property, value) in declarations) {
        when (property) {
            "margin" -> {
                val parts = value.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                when (parts.size) {
                    1 -> { left = parts[0]; right = parts[0] }
                    2, 3 -> { left = parts[1]; right = parts[1] }
                    4 -> { left = parts[3]; right = parts[1] }
                }
            }
            "margin-left" -> left = value
            "margin-right" -> right = value
        }
    }
    return side_margin_length(left) to side_margin_length(right)
}

private fun is_full_width(value: String): Boolean = value.trim().replace(" ", "") == "100%"

internal fun fit_full_width_margins(body: String): String {
    if (!body.contains("margin", ignoreCase = true)) return body
    return try {
        val doc = org.jsoup.Jsoup.parseBodyFragment(body)
        doc.outputSettings(org.jsoup.nodes.Document.OutputSettings().prettyPrint(false))
        var changed = false
        for (element in doc.select("[style*=margin]")) {
            val style = element.attr("style")
            val declarations = style_declarations(style)
            val style_width = declarations.lastOrNull { it.first == "width" }?.second
            val full_width = if (style_width != null) is_full_width(style_width) else is_full_width(element.attr("width"))
            if (!full_width) continue
            val (left, right) = horizontal_margins(declarations)
            val margins = listOfNotNull(left, right)
            if (margins.isEmpty()) continue
            val separator = if (style.isBlank() || style.trimEnd().endsWith(";")) "" else ";"
            val width = margins.joinToString(separator = " - ", prefix = "calc(100% - ", postfix = ")")
            element.attr("style", "$style${separator}width:$width!important")
            changed = true
        }
        if (changed) doc.body().html() else body
    } catch (_: Throwable) {
        body
    }
}

internal fun build_email_html(
    body: String,
    is_dark: Boolean,
    fg_hex: String,
    link_hex: String,
    forwarded_label: String,
    image_failed_label: String,
    force_dark_emails: Boolean,
    dyslexia_font: Boolean,
    translate_mode: String,
    email_font_id: String? = null,
    text_zoom: Int = 100,
    underline_links: Boolean = false,
    hide_quote_label: String? = null,
    show_quote_label: String? = null,
): String {
    val chip_scale = maxOf(1f, text_zoom.coerceIn(50, 300) / 100f)
    fun scaled_px(value: Float): String = String.format(java.util.Locale.US, "%.1fpx", value * chip_scale)
    val is_html_body = body_starts_with(body, "<") || looks_like_html_body(body)
    val has_table = is_html_body && body.contains(Regex("<table", RegexOption.IGNORE_CASE))
    val has_newsletter_layout = has_table && (
        body.contains(Regex("style\\s*=\\s*[\"'][^\"']*width\\s*:\\s*[456789]\\d{2}px", RegexOption.IGNORE_CASE)) ||
        body.contains(Regex("<table[^>]*(?:width|bgcolor|background)\\s*=", RegexOption.IGNORE_CASE)) ||
        (body.split(Regex("<table\\b", RegexOption.IGNORE_CASE)).size - 1) > 2
    )
    val render_body = if (has_newsletter_layout) {
        body
            .replace(Regex("""(?<!\(\s{0,8})\bmin-width\s*:\s*([1-9]\d{2,3})px""", RegexOption.IGNORE_CASE), "min-width:$1px;min-width:min($1px,100%)")
            .replace(Regex("""(?<!\(\s{0,8})(?<![a-z-])width\s*:\s*[4-9]\d{2,3}px""", RegexOption.IGNORE_CASE), "width:100%")
            .let { fit_wide_width_attributes(it) }
            .let { fluid_narrow_fixed_tables(it) }
            .let { fluid_wide_fixed_widths(it) }
            .let { fit_full_width_margins(it) }
    } else if (is_html_body) {
        fluid_wide_fixed_widths(body)
    } else {
        body
    }
    fun reads_designed_light(source: String, layout: Boolean): Pair<Boolean, Boolean> {
        val source_light = source.contains(Regex("color-scheme\\s*:\\s*(?:light\\s+only|only\\s+light)\\b", RegexOption.IGNORE_CASE))
        val source_light_bg = is_html_body && source.contains(
            Regex(
                "(?:background(?:-color)?\\s*:\\s*(?:#fff(?:fff)?|white|rgb\\(\\s*25[0-5])|bgcolor\\s*=\\s*[\"']?(?:#fff(?:fff)?|white))",
                RegexOption.IGNORE_CASE,
            ),
        )
        val designed = source_light || source_light_bg || layout ||
            background_reads_light(detect_body_background(source)) || (is_html_body && declares_light_background(source))
        val plain = is_dark && is_html_body && !source_light && !force_dark_emails && if (layout) {
            reads_as_plain_table_correspondence(source)
        } else {
            reads_as_plain_light_text(source)
        }
        return designed to plain
    }
    val seeded_background = detect_body_background(render_body)
    val reply_part = if (is_dark && is_html_body && !force_dark_emails) reply_without_quote(render_body) else null
    val (designed_light, plain_light) = if (reply_part != null) {
        val reply_tables = (reply_part.split(Regex("<table\\b", RegexOption.IGNORE_CASE)).size - 1) > 2 ||
            reply_part.contains(Regex("<table[^>]*(?:width|bgcolor|background)\\s*=", RegexOption.IGNORE_CASE))
        reads_designed_light(reply_part, reply_tables)
    } else {
        reads_designed_light(render_body, has_newsletter_layout)
    }
    val white_page = is_dark && is_html_body && designed_light && !force_dark_emails && !plain_light
    val simple_dark = is_dark && is_html_body && !white_page
    val force_light = is_html_body && !simple_dark
    val chip_dark = is_dark && !white_page

    val sys_font = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif"
    val web_font = org.astermail.android.design.email_web_font_for(email_font_id)
    val user_font = when {
        web_font != null -> "'${web_font.family}',${web_font.fallback}"
        else -> org.astermail.android.design.email_generic_font_stack(email_font_id) ?: sys_font
    }
    val body_font = if (dyslexia_font) sys_font else user_font
    val body_style = when {
        is_html_body && !has_newsletter_layout ->
            "background-color:transparent;color:${if (simple_dark) "#e5e5e5" else if (white_page) "#111827" else fg_hex};margin:0;padding:4px 16px 0 16px;font-family:$body_font;font-size:16px;line-height:1.6;word-wrap:break-word"
        is_html_body ->
            "background-color:transparent;margin:0;padding:4px 16px 0 16px"
        else ->
            "background-color:transparent;color:$fg_hex;margin:0;padding:4px 16px 6px 16px;font-family:$body_font;font-size:16px;line-height:1.55;word-wrap:break-word"
    }
    val user_font_css = if (!dyslexia_font && web_font != null) {
        web_font.faces.joinToString("") { face ->
            "@font-face{font-family:'${web_font.family}';font-style:normal;font-weight:${face.weight};font-display:swap;" +
                "src:url('$EMAIL_USER_FONT_PREFIX${web_font.id}__${face.slot}.ttf') format('truetype')}"
        } + "body,body *:not(code):not(pre):not(kbd):not(samp):not(font){font-family:$user_font!important}"
    } else if (!dyslexia_font && email_font_id == "system_mono") {
        "body,body *:not(code):not(pre):not(kbd):not(samp):not(font){font-family:$user_font!important}"
    } else {
        ""
    }

    val dark_css = when {
        simple_dark -> """
html{color-scheme:dark}
$DARK_PAGE_SELECTOR{background:transparent!important;color:#e8e8e8!important}
${image_paper_css()}
"""
        white_page -> """
html,body{background-color:#ffffff!important}
a{color:$PAPER_LINK}
"""
        else -> ""
    }

    val underline_css = if (underline_links) "a{text-decoration:underline!important}" else ""

    val dyslexia_css = if (dyslexia_font) {
        "@font-face{font-family:'AsterDyslexic';font-style:normal;font-weight:400;font-display:swap;src:url('$EMAIL_FONT_PATH') format('opentype')}" +
            "body,body *:not(code):not(pre):not(kbd):not(samp):not(font){font-family:'AsterDyslexic',$sys_font!important}"
    } else {
        ""
    }

    val table_css = if (has_newsletter_layout) {
        "#m{max-width:100%!important;overflow-x:visible!important;box-sizing:border-box!important}#m [style*=\"nowrap\" i],#m [nowrap]{white-space:normal!important}#m table{max-width:100%!important;box-sizing:border-box!important}#m img{max-width:100%!important;height:auto!important}#m img[src^=\"data:image/gif;base64,R0lGODlhAQABAAAAACH5\"]:not([height]){height:0!important}#m div,#m p,#m blockquote,#m section,#m article,#m figure,#m picture,#m form,#m pre,#m hr,#m iframe,#m video,#m embed,#m object,#m svg,#m canvas,#m input,#m textarea,#m select,#m button{box-sizing:border-box!important;max-width:100%!important}#m pre{white-space:pre-wrap!important}td,th{box-sizing:border-box!important;max-width:100%!important}#m,#m *{word-break:normal!important;overflow-wrap:break-word!important;word-wrap:break-word!important}#m a{overflow-wrap:anywhere!important}"
    } else {
        "#m img[src^=\"data:image/gif;base64,R0lGODlhAQABAAAAACH5\"]:not([height]){height:0!important}#m [style*=\"nowrap\" i],#m [nowrap]{white-space:normal!important}table{max-width:100%!important;border-collapse:collapse;width:100%!important}td,th{overflow-wrap:break-word}#m [data-aster-long-token]{overflow-wrap:anywhere}#m div,#m p,#m blockquote,#m section,#m article,#m pre,#m input,#m textarea,#m select,#m button{box-sizing:border-box!important;max-width:100%!important}"
    }
    val viewport_meta = EMAIL_VIEWPORT_META
    val color_scheme_meta = if (force_light) "<meta name=\"color-scheme\" content=\"light only\">" else ""

    val bq_border = if (simple_dark) "#4b5563" else "#dadce0"
    val bq_color = if (simple_dark) "#9ca3af" else "#5f6368"
    val bq_border2 = if (simple_dark) "#444" else "#dadce0"
    val bq_border3 = if (simple_dark) "#555" else "#c4c7cc"
    val detail_border = if (simple_dark) "#374151" else "#e5e7eb"
    val detail_color = if (simple_dark) "#9ca3af" else "#6b7280"

    val forced_dark_css = if (force_dark_emails) {
        forced_dark_mode_css(link_hex, "#4b5563", "#9ca3af")
    } else {
        ""
    }
    val dark_ready_body = when {
        force_dark_emails || plain_light -> lighten_dark_email_text(render_body)
        simple_dark -> lighten_dark_stylesheet_text(render_body)
        else -> render_body
    }

    val page_ink = when {
        simple_dark -> FORCED_DARK_INK
        white_page -> "#111827"
        has_newsletter_layout && is_html_body -> "#000000"
        else -> fg_hex
    }
    val page_surface = if (is_dark && !white_page) DARK_PAGE_SURFACE else "#ffffff"
    val painted_seed = seeded_background?.takeIf { seed ->
        !force_dark_emails && keeps_readable_contrast(seed, page_ink)
    }
    val contrast_ready_body = if (is_html_body) {
        enforce_text_contrast(
            body = dark_ready_body,
            page_background = painted_seed ?: page_surface,
            page_ink = page_ink,
            link_color = if (white_page) PAPER_LINK else link_hex,
            forced_dark = force_dark_emails,
        )
    } else {
        dark_ready_body
    }

    val prepared_body = prepare_email_body(
        body = contrast_ready_body,
        forwarded_label = forwarded_label,
        image_failed_label = image_failed_label,
        is_newsletter = has_newsletter_layout,
        simple_dark = simple_dark,
        hide_quote_label = hide_quote_label,
        show_quote_label = show_quote_label,
    )

    val html_style = when {
        simple_dark || force_dark_emails -> " style=\"color-scheme:dark!important\""
        is_html_body -> " style=\"background-color:transparent\""
        else -> ""
    }

    val csp_meta = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src https://app.astermail.org/api/images/v1/proxy https://mail-content.invalid data:; style-src 'unsafe-inline'; font-src https://mail-content.invalid data:; script-src 'none'; worker-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'; frame-src 'none'; object-src 'none'\">"

    return """<!DOCTYPE html><html${if (has_newsletter_layout) " data-nl=\"1\"" else ""}${if (white_page) " data-white=\"1\"" else ""}${if (simple_dark) " data-dark=\"1\"" else ""}${if (force_dark_emails) " data-dark-force=\"1\"" else ""}${html_style}><head>
$csp_meta
<meta charset="utf-8">
$viewport_meta
$color_scheme_meta
<style>
html{height:auto!important;min-height:0!important;background-color:transparent;-webkit-text-size-adjust:100%;text-size-adjust:100%}
body{height:auto!important;min-height:0!important;margin:0;overflow-x:auto;overflow-y:auto}
html>body>div#m{position:relative!important;overflow-y:clip!important;transform:translate(0,0)!important;display:flow-root!important}
*{box-sizing:border-box}
[height="100%"],[height='100%']{height:auto!important}
[style*="height:100%"],[style*="height: 100%"],[style*="height:100vh"],[style*="height: 100vh"],[style*="height:100dvh"],[style*="height: 100dvh"]{height:auto!important;min-height:0!important}
img{max-width:100%!important;height:auto!important}
img:not([data-blocked='true']):not(.blocked-image){cursor:zoom-in;-webkit-tap-highlight-color:rgba(128,128,128,0.22)}
a img{cursor:pointer}
a.aster-image-zoom{text-decoration:none;color:inherit;-webkit-tap-highlight-color:rgba(128,128,128,0.22)}
a.aster-image-zoom img{cursor:zoom-in}
a{color:$link_hex;text-decoration:underline;-webkit-tap-highlight-color:transparent}
pre,code{overflow-x:auto;max-width:100%}
#m img[data-aster-failed-label]::after{content:attr(data-aster-failed-label);display:inline-block;padding:4px 8px;border-radius:4px;font-size:12px;background-color:${if (simple_dark) "#1f1f1f" else "#f3f4f6"};color:#9ca3af;border:1px dashed ${if (simple_dark) "#374151" else "#e5e7eb"}}
img.blocked-image[data-blocked='true']{opacity:1!important;filter:none!important}
$table_css
a.aster-email-button,#m a.aster-email-button{white-space:nowrap!important;word-break:keep-all!important;overflow-wrap:normal!important;max-width:100%!important}
#m a.aster-email-button[$WRAP_BUTTON_LABEL_ATTRIBUTE]{white-space:normal!important}
.aster_quote,.gmail_quote,.protonmail_quote,.yahoo_quoted,.moz-cite-prefix{display:none}
.aster-quoted-content .aster_quote,.aster-quoted-content .gmail_quote,.aster-quoted-content .protonmail_quote,.aster-quoted-content .yahoo_quoted,.aster-quoted-content .moz-cite-prefix,.aster-forwarded-content .aster_quote,.aster-forwarded-content .gmail_quote,.aster-forwarded-content .protonmail_quote,.aster-forwarded-content .yahoo_quoted,.aster-forwarded-content .moz-cite-prefix{display:block;margin:0;padding:0}
blockquote{margin:8px 0;padding-left:12px;border-left:2px solid $bq_border;color:$bq_color}
details.aster-quoted-wrapper{margin-top:18px;margin-bottom:4px}
.aster-quote-toggle{display:flex;width:max-content;white-space:nowrap;align-items:center;justify-content:center;min-height:${scaled_px(28f)};min-width:${scaled_px(44f)};padding:0 ${scaled_px(16f)};margin:0;border-radius:${scaled_px(14f)};border:none;outline:none;background:${if (chip_dark) "rgba(255,255,255,0.12)" else "rgba(0,0,0,0.08)"};color:${if (chip_dark) "rgba(255,255,255,0.65)" else "rgba(0,0,0,0.55)"};cursor:pointer;font-family:inherit;font-size:0;letter-spacing:0;line-height:0;vertical-align:middle;user-select:none;list-style:none;-webkit-tap-highlight-color:transparent;position:relative}
.aster-quote-toggle::-webkit-details-marker{display:none}
.aster-quote-toggle::before{content:'';display:block;flex:none;width:${scaled_px(4f)};height:${scaled_px(4f)};border-radius:50%;background:currentColor;box-shadow:${scaled_px(-6.4f)} 0 0 currentColor,${scaled_px(6.4f)} 0 0 currentColor}
.aster-quote-toggle::marker{content:''}
.aster-quote-toggle,#m .aster-quote-toggle,details[open].aster-quoted-wrapper>.aster-quote-toggle{background:${if (chip_dark) "rgba(255,255,255,0.12)" else "rgba(0,0,0,0.08)"}!important;color:${if (chip_dark) "rgba(255,255,255,0.75)" else "rgba(0,0,0,0.65)"}!important}
.aster-quote-toggle:active,#m .aster-quote-toggle:active{background:${if (chip_dark) "rgba(255,255,255,0.18)" else "rgba(0,0,0,0.12)"}!important}
.aster-quoted-content{margin-top:14px;padding-top:14px;border-top:1px solid $detail_border;color:$bq_color;font-family:inherit;font-size:1em;line-height:1.45}
.aster-quoted-content.aster-quoted-solo{margin-top:0;padding-top:0;border-top:none}
a.aster-quote-close,a.aster-quote-cover{display:none}
details[open].aster-quoted-wrapper>.aster-quote-toggle::before{display:none}
details[open].aster-quoted-wrapper>.aster-quote-toggle>a.aster-quote-close,#m details[open].aster-quoted-wrapper>.aster-quote-toggle>a.aster-quote-close{display:flex;align-items:center;align-self:stretch;margin:0 -${scaled_px(16f)};padding:0 ${scaled_px(16f)};color:inherit!important;font-family:inherit;font-size:13px;font-weight:500;line-height:1;white-space:nowrap;text-decoration:none!important;-webkit-tap-highlight-color:transparent;pointer-events:auto}
details[open].aster-quoted-wrapper>.aster-quote-toggle>a.aster-quote-close::after{content:'';position:absolute;top:-${scaled_px(8f)};right:-${scaled_px(8f)};bottom:-${scaled_px(8f)};left:-${scaled_px(8f)}}
details[open].aster-quoted-wrapper>.aster-quote-toggle,details[open].aster-forwarded-collapse>summary{pointer-events:none}
details.aster-forwarded-collapse>summary{position:relative}
details.aster-quote-managed>summary{pointer-events:none!important}
a.aster-quote-open,#m a.aster-quote-open{display:block!important;position:absolute!important;top:-${scaled_px(8f)}!important;right:-${scaled_px(8f)}!important;bottom:-${scaled_px(8f)}!important;left:-${scaled_px(8f)}!important;margin:0!important;padding:0!important;border:none!important;background:transparent!important;font-size:0!important;line-height:0!important;text-decoration:none!important;pointer-events:auto!important;-webkit-tap-highlight-color:transparent}
details.aster-forwarded-collapse>summary>a.aster-quote-open,#m details.aster-forwarded-collapse>summary>a.aster-quote-open{top:0!important;right:0!important;bottom:0!important;left:0!important}
details[open]>summary>a.aster-quote-open,#m details[open]>summary>a.aster-quote-open{display:none!important}
details[open].aster-forwarded-collapse>summary>a.aster-quote-cover{display:block;position:absolute;top:0;right:0;bottom:0;left:0;pointer-events:auto}
.aster-quoted-content .aster_quote_attr,.aster-quoted-content .gmail_attr{color:$bq_color;font-size:0.82em;margin-bottom:4px}
.aster-quoted-content blockquote{margin:0;padding:0 0 0 12px;border-left:2px solid $bq_border2;color:$bq_color}
.aster-quoted-content blockquote blockquote{border-left-color:$bq_border3}
details.aster-forwarded-collapse{margin-top:12px;border-top:1px solid $detail_border;padding-top:4px}
details.aster-forwarded-collapse>summary{cursor:pointer;color:$detail_color;font-family:inherit;font-size:0.9em;padding:6px 0;user-select:none;list-style:none}
details.aster-forwarded-collapse>summary::-webkit-details-marker{display:none}
details.aster-forwarded-collapse>summary::before{content:'\25B6';display:inline-block;font-size:0.62em;margin-right:6px;transition:transform 0.15s ease}
details[open].aster-forwarded-collapse>summary::before{transform:rotate(90deg)}
details.aster-forwarded-collapse>.aster-forwarded-content{padding-top:8px}
$user_font_css
$underline_css
$dyslexia_css
$dark_css
$forced_dark_css
${if (is_html_body && contrast_ready_body.contains(INK_ATTRIBUTE)) text_contrast_css() else ""}
</style>
</head><body style="$body_style"><div id="m"${if (painted_seed != null) " style=\"background-color:$painted_seed\"" else ""}>$prepared_body</div>
</body></html>"""
}
