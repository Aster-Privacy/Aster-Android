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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailHtmlSanitizerTest {

    @Test
    fun remote_font_policy_handles_quoted_braces() {
        val html = """<style>@font-face {font-family:"A}B"; src:url(https://example.org/font.woff2)} p {color:red}</style><p>Hello</p>"""
        val out = EmailHtmlSanitizer.sanitize(html, EmailHtmlSanitizer.SanitizeOptions(block_remote_css = false))
        assertFalse(out.contains("font.woff2"))
        assertTrue(out.contains("Hello"))
    }

    @Test
    fun keeps_an_inline_raster_image_data_url() {
        val html = """<img src="data:image/png;base64,iVBORw0KGgo=">"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("data:image/png;base64,"))
    }

    @Test
    fun drops_a_scalable_vector_data_url_that_the_web_client_also_blocks() {
        val html = """<img src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=">"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("svg+xml"))
    }

    @Test
    fun drops_a_data_url_background_that_is_not_an_image() {
        val html = """<td background="data:application/octet-stream;base64,AAAA">cell</td>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("octet-stream"))
    }

    @Test
    fun keeps_the_layout_attributes_newsletters_rely_on() {
        val html = """<img src="cid:hero" alt="hero" align="left" border="0" hspace="8" vspace="4">"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("align=\"left\""))
        assertTrue(out.contains("border=\"0\""))
        assertTrue(out.contains("hspace=\"8\""))
        assertTrue(out.contains("vspace=\"4\""))
    }

    @Test
    fun keeps_downlevel_revealed_button_and_drops_mso_fallback() {
        val html = """
            <html><body>
            <p>please confirm your email by clicking the button below:</p>
            <!--[if mso]>
            <v:roundrect xmlns:v="urn:schemas-microsoft-com:vml" href="https://example.com/confirm" style="height:40px;width:220px;">
            <center>Confirm email subscription</center>
            </v:roundrect>
            <![endif]-->
            <!--[if !mso]><!-->
            <a href="https://example.com/confirm" style="background-color:#000000;color:#ffffff;padding:12px 24px;">Confirm email subscription button</a>
            <!--<![endif]-->
            <p>Rest assured, we respect your privacy.</p>
            </body></html>
        """.trimIndent()
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("Confirm email subscription button"))
        assertTrue(out.contains("https://example.com/confirm"))
        assertFalse(out.contains("roundrect"))
        assertFalse(out.contains("urn:schemas-microsoft-com"))
        assertTrue(out.contains("respect your privacy"))
    }

    @Test
    fun keeps_revealed_content_with_spaced_marker_variant() {
        val html = """<!--[if !mso]> <!-- --><a href="https://example.com/go">Go now</a><!-- <![endif]-->"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("Go now"))
        assertTrue(out.contains("https://example.com/go"))
    }

    @Test
    fun drops_hidden_mso_xml_block() {
        val html = """<!--[if gte mso 9]><xml><o:OfficeDocumentSettings><o:PixelsPerInch>96</o:PixelsPerInch></o:OfficeDocumentSettings></xml><![endif]--><p>Hello</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("PixelsPerInch"))
        assertTrue(out.contains("Hello"))
    }

    @Test
    fun drops_non_mso_conditional_comment_content() {
        val html = """<!--[if IE]><p>ie only</p><![endif]--><p>everyone</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("ie only"))
        assertTrue(out.contains("everyone"))
    }

    @Test
    fun revealed_button_survives_when_hidden_block_follows() {
        val html = """
            <!--[if !mso]><!--><a href="https://example.com/a">Button A</a><!--<![endif]-->
            <!--[if mso]><p>outlook only</p><![endif]-->
        """.trimIndent()
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("Button A"))
        assertFalse(out.contains("outlook only"))
    }

    @Test
    fun still_strips_scripts_and_forms() {
        val html = """<p>hi</p><script>alert(1)</script><form action="https://evil.example"><input name="x"></form>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("alert(1)"))
        assertFalse(out.contains("evil.example"))
        assertTrue(out.contains("hi"))
    }

    @Test
    fun keeps_content_inside_form_wrapper() {
        val html = """<form action="https://sender.example/submit"><p>survey question</p><a href="https://sender.example/answer">Answer here</a></form>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("survey question"))
        assertTrue(out.contains("https://sender.example/answer"))
        assertFalse(out.contains("<form"))
        assertFalse(out.contains("sender.example/submit"))
    }

    @Test
    fun unwraps_unknown_tags_keeping_content() {
        val html = """<mj-text><p>mj inside</p></mj-text><o:p><span>office text</span></o:p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("mj inside"))
        assertTrue(out.contains("office text"))
    }

    @Test
    fun strips_tracking_params_from_links() {
        val html = """<a href="https://x.example/p?utm_source=nl&utm_campaign=c&id=5&fbclid=abc">link</a>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("https://x.example/p?id=5"))
        assertFalse(out.contains("utm_source"))
        assertFalse(out.contains("fbclid"))
    }

    @Test
    fun keeps_links_without_tracking_params_unchanged() {
        val url = "https://x.example/p?id=5&page=2"
        val out = EmailHtmlSanitizer.sanitize("""<a href="$url">link</a>""")
        assertTrue(out.contains(url.replace("&", "&amp;")))
    }

    @Test
    fun autolinks_bare_urls_in_text() {
        val out = EmailHtmlSanitizer.sanitize("<p>visit https://example.com/page now</p>")
        assertTrue(out.contains("""<a href="https://example.com/page""""))
        assertTrue(out.contains("visit"))
        assertTrue(out.contains("now"))
    }

    @Test
    fun does_not_autolink_inside_existing_anchor() {
        val out = EmailHtmlSanitizer.sanitize("""<a href="https://a.example"><span>see https://b.example</span></a>""")
        assertFalse(out.contains("""href="https://b.example""""))
    }

    @Test
    fun replaces_blocked_remote_images_with_placeholder() {
        val html = """<p>text</p><img src="https://x.example/banner.png" alt="Banner" width="600" height="200">"""
        val out = EmailHtmlSanitizer.replace_blocked_images(html)
        val img = org.jsoup.Jsoup.parseBodyFragment(out).selectFirst("img")!!
        assertTrue(img.hasClass("blocked-image"))
        assertEquals("https://x.example/banner.png", img.attr("data-original-src"))
        assertTrue(img.attr("src").startsWith("data:image/svg+xml,"))
        assertEquals("Image blocked: Banner", img.attr("aria-label"))
        assertTrue(out.contains("text"))
    }

    @Test
    fun blocked_image_without_alt_is_labelled_image_blocked() {
        val out = EmailHtmlSanitizer.replace_blocked_images(
            """<img src="https://x.example/hero.jpg" width="600" height="300" style="display:block">""",
        )
        val img = org.jsoup.Jsoup.parseBodyFragment(out).selectFirst("img")!!
        assertEquals("Image blocked", img.attr("title"))
        assertTrue(java.net.URLDecoder.decode(img.attr("src").substringAfter(','), "UTF-8").contains(">Image blocked</text>"))
    }

    @Test
    fun blocked_tracking_pixels_keep_their_footprint_without_the_remote_source() {
        val out = EmailHtmlSanitizer.replace_blocked_images(
            """<p>hi</p><img src="https://track.example/o.gif" width="1" height="1">""",
        )
        val img = org.jsoup.Jsoup.parseBodyFragment(out).selectFirst("img")!!
        assertEquals("1", img.attr("width"))
        assertEquals("1", img.attr("height"))
        assertEquals("true", img.attr("data-tracking-pixel"))
        assertEquals("Tracking pixel blocked", img.attr("aria-label"))
        assertTrue(img.attr("src").startsWith("data:image/svg+xml,"))
        assertFalse(img.attr("src").contains("track.example"))
        assertTrue(out.contains("hi"))
    }

    @Test
    fun replace_blocked_images_keeps_data_and_cid_images() {
        val html = """<img src="data:image/png;base64,AAAA" alt="inline"><img src="cid:part1" alt="attached">"""
        val out = EmailHtmlSanitizer.replace_blocked_images(html)
        assertTrue(out.contains("data:image/png;base64,AAAA"))
        assertTrue(out.contains("cid:part1"))
        assertFalse(out.contains("blocked-image"))
    }

    @Test
    fun keeps_background_image_attribute_on_table_cells() {
        val html = """
            <table><tr><td background="https://cdn.example/btn.png" bgcolor="#000000">
            <a href="https://ex.com/c" style="color:#ffffff;padding:15px 30px;display:inline-block">Confirm email subscription button</a>
            </td></tr></table>
        """.trimIndent()
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("background=\"https://cdn.example/btn.png\""))
        assertTrue(out.contains("bgcolor=\"#000000\""))
        assertTrue(out.contains("Confirm email subscription button"))
    }

    @Test
    fun keeps_css_background_url_in_inline_style() {
        val html = """<a href="https://ex.com/c" style="background:url('https://cdn.example/btn.png') no-repeat;color:#ffffff">Go</a>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("cdn.example/btn.png"))
        assertTrue(out.contains("url("))
    }

    @Test
    fun keeps_css_background_url_in_style_block() {
        val html = """<html><head><style>.b{background:url(https://cdn.example/btn.png) center;color:#fff}</style></head><body><a class="b" href="https://ex.com/c">Go</a></body></html>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("cdn.example/btn.png"))
    }

    @Test
    fun blocked_background_image_button_gets_readable_placeholder() {
        val html = """<table><tr><td background="https://cdn.example/btn.png"><a href="https://ex.com/c" style="color:#ffffff;padding:15px 30px;display:inline-block">Confirm email subscription button</a></td></tr></table>"""
        val out = EmailHtmlSanitizer.neutralize_blocked_backgrounds(html)
        assertFalse(out.contains("cdn.example/btn.png"))
        assertTrue(out.contains("background-color:#6b7280"))
        assertTrue(out.contains("Confirm email subscription button"))
    }

    @Test
    fun blocked_inline_style_background_gets_placeholder() {
        val html = """<a href="https://ex.com/c" style="background:url('https://cdn.example/btn.png') center;color:#ffffff;padding:15px 30px">Go</a>"""
        val out = EmailHtmlSanitizer.neutralize_blocked_backgrounds(html)
        assertFalse(out.contains("cdn.example/btn.png"))
        assertTrue(out.contains("background-color:#6b7280"))
    }

    @Test
    fun blocked_background_keeps_existing_solid_color_no_placeholder() {
        val html = """<table><tr><td background="https://cdn.example/btn.png" bgcolor="#000000"><a style="color:#fff">x</a></td></tr></table>"""
        val out = EmailHtmlSanitizer.neutralize_blocked_backgrounds(html)
        assertFalse(out.contains("cdn.example/btn.png"))
        assertTrue(out.contains("bgcolor=\"#000000\""))
        assertFalse(out.contains("#6b7280"))
    }

    @Test
    fun blocked_background_shorthand_with_color_keeps_color() {
        val html = """<a style="background:#000000 url('https://cdn.example/btn.png') center;color:#fff">x</a>"""
        val out = EmailHtmlSanitizer.neutralize_blocked_backgrounds(html)
        assertFalse(out.contains("cdn.example/btn.png"))
        assertTrue(out.contains("#000000"))
        assertFalse(out.contains("#6b7280"))
    }

    @Test
    fun neutralize_leaves_non_background_content_alone() {
        val html = """<p style="color:#111">hello <a href="https://ex.com">link</a></p>"""
        val out = EmailHtmlSanitizer.neutralize_blocked_backgrounds(html)
        assertFalse(out.contains("#6b7280"))
        assertTrue(out.contains("hello"))
        assertTrue(out.contains("https://ex.com"))
    }

    @Test
    fun strips_dark_mode_media_from_style_blocks() {
        val html = """<html><head><style>p{color:#111}@media (prefers-color-scheme: dark){p{color:#eee;background:#000}}h1{margin:0}</style></head><body><p>hi</p></body></html>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("prefers-color-scheme"))
        assertTrue(out.contains("color:#111"))
        assertTrue(out.contains("h1{margin:0}"))
    }

    @Test
    fun fixed_and_sticky_positions_become_static() {
        val pinned = Regex("position\\s*:\\s*(-[a-z]+-)?(fixed|sticky)", RegexOption.IGNORE_CASE)
        listOf("fixed", "sticky", "-webkit-sticky", "FIXED", " fixed ").forEach { value ->
            val inline = EmailHtmlSanitizer.sanitize("<div style=\"position:$value;top:0\">a</div>")
            val block = sanitize_style(".a{position :$value;top:0}")
            listOf(inline, block).forEach { out ->
                assertFalse(out, pinned.containsMatchIn(out))
                assertTrue(out, out.contains("position: static"))
            }
        }
        val escaped = sanitize_style(".a{position:\\66 ixed;top:0}")
        assertFalse(escaped, pinned.containsMatchIn(escaped))
    }

    @Test
    fun absolute_overlays_become_static() {
        val absolute = Regex("position\\s*:\\s*(-[a-z]+-)?absolute", RegexOption.IGNORE_CASE)
        listOf("absolute", "ABSOLUTE", " absolute ", "absolute!important").forEach { value ->
            val inline = EmailHtmlSanitizer.sanitize(
                "<div style=\"position:$value;top:0;left:0;width:100%;height:100%;z-index:9999\">a</div>",
            )
            val block = sanitize_style(".overlay{position :$value;inset:0;z-index:9999}")
            listOf(inline, block).forEach { out ->
                assertFalse(out, absolute.containsMatchIn(out))
                assertTrue(out, out.contains("position: static"))
            }
        }
        val escaped = sanitize_style(".overlay{position:\\61 bsolute;inset:0}")
        assertFalse(escaped, absolute.containsMatchIn(escaped))
        val relative = EmailHtmlSanitizer.sanitize("<div style=\"position:relative;top:2px\">a</div>")
        assertTrue(relative, relative.contains("relative"))
    }

    private fun sanitize_style(css: String): String =
        EmailHtmlSanitizer.sanitize("""<html><head><style>$css</style></head><body><p>hi</p></body></html>""")

    @Test
    fun strips_dark_mode_media_with_a_media_type_prefix() {
        listOf(
            "@media screen and (prefers-color-scheme: dark){p{color:#eee}}",
            "@media only screen and (prefers-color-scheme: dark){p{color:#eee}}",
            "@media all and (prefers-color-scheme:dark) and (max-width: 600px){p{color:#eee}}",
            "@MEDIA ONLY SCREEN AND (PREFERS-COLOR-SCHEME: DARK){p{color:#eee}}",
            "@media   screen\n  and   (  prefers-color-scheme  :  dark  )  {p{color:#eee}}",
        ).forEach { rule ->
            val out = sanitize_style("p{color:#111}" + rule + "h1{margin:0}")
            assertFalse(rule + " -> " + out, out.contains("color:#eee"))
            assertFalse(rule + " -> " + out, out.contains("prefers-color-scheme", ignoreCase = true))
            assertTrue(rule + " -> " + out, out.contains("p{color:#111}"))
            assertTrue(rule + " -> " + out, out.contains("h1{margin:0}"))
        }
    }

    @Test
    fun strips_nested_rules_inside_a_dark_mode_media_block() {
        val css = "p{color:#111}" +
            "@media screen and (prefers-color-scheme: dark){" +
            "@supports (display:grid){.a{color:#eee}}" +
            "@media (max-width:600px){.b{color:#ddd}}" +
            ".c{content:\"}\";color:#ccc}" +
            "}h1{margin:0}"
        val out = sanitize_style(css)
        assertFalse(out, out.contains("#eee"))
        assertFalse(out, out.contains("#ddd"))
        assertFalse(out, out.contains("#ccc"))
        assertTrue(out, out.contains("p{color:#111}"))
        assertTrue(out, out.contains("h1{margin:0}"))
    }

    @Test
    fun strips_dark_mode_media_nested_inside_another_block() {
        val out = sanitize_style("@supports (display:grid){.g{display:grid}@media screen and (prefers-color-scheme: dark){.g{color:#eee}}}")
        assertFalse(out, out.contains("#eee"))
        assertTrue(out, out.contains(".g{display:grid}"))
    }

    @Test
    fun drops_only_the_dark_query_from_a_media_query_list() {
        val out = sanitize_style("@media (max-width: 600px), screen and (prefers-color-scheme: dark){.m{width:100%}}")
        assertFalse(out, out.contains("prefers-color-scheme"))
        assertTrue(out, out.contains("@media (max-width: 600px) {.m{width:100%}}"))

        val all_dark = sanitize_style("@media (prefers-color-scheme: dark), only screen and (prefers-color-scheme: dark){.d{color:#eee}}p{color:#111}")
        assertFalse(all_dark, all_dark.contains("#eee"))
        assertTrue(all_dark, all_dark.contains("p{color:#111}"))
    }

    @Test(timeout = 20000)
    fun scans_unterminated_media_rules_in_linear_time() {
        listOf("@media ", "@media(", "@media (prefers-color-scheme: dark) and ").forEach { rule ->
            val out = sanitize_style("p{color:#111}" + rule.repeat(40000))
            assertTrue(out.contains("p{color:#111}"))
        }
    }

    @Test
    fun leaves_media_statements_and_longer_at_keywords_alone() {
        val css = "@mediax (prefers-color-scheme: dark){p{color:#eee}}@media (prefers-color-scheme: dark);h1{margin:0}"
        assertTrue(sanitize_style(css).contains(css))
    }

    @Test
    fun keeps_light_negated_and_unrelated_media_queries() {
        listOf(
            "@media (prefers-color-scheme: light){p{color:#222}}",
            "@media screen and (prefers-color-scheme: light){p{color:#222}}",
            "@media not all and (prefers-color-scheme: dark){p{color:#222}}",
            "@media screen and (max-width: 600px){p{color:#222}}",
            "@media only screen and (min-width:480px) and (max-width:600px){p{color:#222}}",
        ).forEach { rule ->
            val out = sanitize_style(rule)
            assertTrue(rule + " -> " + out, out.contains(rule))
        }
    }

    @Test
    fun analyze_trackers_counts_spy_pixels_by_domain() {
        val html = """
            <p>hello</p>
            <img src="https://track.example.com/open/abc.gif" width="1" height="1">
            <img src="https://track.example.com/wf/open?id=2" width="1" height="1">
            <img src="https://cdn.example.org/logo.png" width="200" height="60" alt="logo">
        """
        val report = EmailHtmlSanitizer.analyze_trackers(html)
        assertEquals(2, report.pixel_count)
        assertEquals(listOf("track.example.com" to 2), report.pixel_domains)
    }

    @Test
    fun analyze_trackers_counts_cleaned_link_params() {
        val html = """
            <a href="https://shop.example.com/a?utm_source=news&utm_medium=email&id=7">one</a>
            <a href="https://shop.example.com/b?utm_source=news">two</a>
            <a href="https://shop.example.com/c">three</a>
            <a href="mailto:someone@example.com?utm_source=x">mail</a>
        """
        val report = EmailHtmlSanitizer.analyze_trackers(html)
        assertEquals(2, report.cleaned_link_count)
        assertEquals(listOf("utm_source" to 2, "utm_medium" to 1), report.param_counts)
        assertEquals(2, report.total)
    }

    @Test
    fun strip_tracking_params_keeps_real_params_and_fragment() {
        val out = EmailHtmlSanitizer.strip_tracking_params("https://ex.com/p?id=9&utm_campaign=spring&fbclid=zz#top")
        assertEquals("https://ex.com/p?id=9#top", out)
    }

    @Test
    fun url_host_handles_ports_userinfo_and_ipv6() {
        assertEquals("ex.com", EmailHtmlSanitizer.url_host("https://ex.com:8443/a?b=1"))
        assertEquals("evil.com", EmailHtmlSanitizer.url_host("https://user:pw@evil.com/path"))
        assertEquals("[::1]", EmailHtmlSanitizer.url_host("http://[::1]:9000/x"))
    }

    @Test
    fun repair_comment_markup_keeps_body_after_unterminated_conditional() {
        val html = "<div>MID: 6425522</div>" +
            "<!--[if mso]>" +
            "<div><a href=\"https://my.account.sony.com/verify\">Verify Now</a></div>" +
            "<div>You can review or update your registration details.</div>"

        val repaired = EmailHtmlSanitizer.repair_comment_markup(html)

        assertTrue(repaired.contains("Verify Now"))
        assertTrue(repaired.contains("registration details"))
        assertFalse(repaired.contains("[if mso]"))
    }

    @Test
    fun repair_comment_markup_keeps_body_after_unterminated_plain_comment() {
        val repaired = EmailHtmlSanitizer.repair_comment_markup("<p>before</p><!-- never closed<p>after</p>")

        assertTrue(repaired.contains("after"))
    }

    @Test
    fun repair_comment_markup_still_drops_a_well_formed_conditional() {
        val repaired = EmailHtmlSanitizer.repair_comment_markup(
            "<p>keep</p><!--[if mso]><p>drop</p><![endif]-->",
        )

        assertTrue(repaired.contains("keep"))
        assertFalse(repaired.contains("drop"))
    }

    @Test
    fun reserves_image_box_and_loads_eagerly() {
        val out = EmailHtmlSanitizer.sanitize(
            """<img src="https://example.com/a.png" width="600" height="300" loading="lazy" style="border:0">""",
        )
        assertTrue(out.contains("aspect-ratio:auto 600/300"))
        assertTrue(out.contains("loading=\"eager\""))
        assertFalse(out.contains("loading=\"lazy\""))
    }

    @Test
    fun reserved_image_box_yields_to_the_loaded_image_ratio() {
        val out = EmailHtmlSanitizer.sanitize(
            """<img src="https://example.com/a.png" width="600" height="400">""",
        )
        assertFalse(Regex("aspect-ratio:\\s*\\d").containsMatchIn(out))
        assertTrue(out.contains("aspect-ratio:auto 600/400"))
    }

    @Test
    fun leaves_images_without_plain_dimensions_alone() {
        val out = EmailHtmlSanitizer.sanitize("""<img src="https://example.com/a.png" width="100%" height="auto">""")
        assertFalse(out.contains("aspect-ratio"))
    }

    @Test
    fun a_forward_keeps_the_text_that_precedes_the_quoted_document() {
        val html = """
            <div>Passing this along.</div>
            <div class="aster-quote">
            <div>From: the sender</div>
            <div>Subject: Welcome</div>
            <html><head><style>p{color:#111}</style></head><body><p>Original body</p></body></html>
            </div>
        """.trimIndent()
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("Passing this along."))
        assertTrue(out.contains("From: the sender"))
        assertTrue(out.contains("Subject: Welcome"))
        assertTrue(out.contains("Original body"))
    }

    @Test
    fun a_real_document_wrapper_is_still_unwrapped() {
        val html = """<!DOCTYPE html><html><head><title>t</title></head><body><p>Only this</p></body></html>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("Only this"))
        assertFalse(out.contains("<body"))
        assertFalse(out.contains("t</"))
    }

    @Test
    fun a_wrapper_holding_a_nested_document_keeps_the_trailing_content() {
        val html = """<html><body><div>Note</div><html><body><p>Inner</p></body></html><div>Tail</div></body></html>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("Note"))
        assertTrue(out.contains("Inner"))
        assertTrue(out.contains("Tail"))
    }

    @Test
    fun marks_a_styled_call_to_action_link_as_a_button() {
        val html = """<a href="https://billing.example.com/update" style="background-color:#635bff;padding:12px 24px;color:#fff;line-height:44px">Update payment method</a>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("aster-email-button"))
    }

    @Test
    fun marks_a_table_cell_call_to_action_as_a_button() {
        val html = """<table><tr><td bgcolor="#635bff"><a href="https://billing.example.com/update" style="line-height:44px">Update payment method</a></td></tr></table>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertTrue(out.contains("aster-email-button"))
    }

    @Test
    fun leaves_an_ordinary_body_link_alone() {
        val html = """<p>Read the <a href="https://example.com/terms">terms</a> before you continue.</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("aster-email-button"))
    }

    @Test
    fun leaves_a_long_styled_paragraph_link_alone() {
        val html = """<a href="https://example.com" style="background-color:#eee">This sentence is far too long to be a button label on any email</a>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("aster-email-button"))
    }

    @Test
    fun removes_an_import_spliced_together_by_a_stripped_dark_media_block() {
        val html = """<style>@im@media (prefers-color-scheme: dark){}port url("https://tracker.example.com/a.css"); p { color: red; }</style><p>Hi</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("@import", ignoreCase = true))
        assertFalse(out.contains("tracker.example.com"))
    }

    @Test
    fun removes_an_import_spliced_together_by_a_stripped_at_rule() {
        val html = """<style>@im@charset "x";port url("https://tracker.example.com/a.css"); p { color: red; }</style><p>Hi</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("@import", ignoreCase = true))
        assertFalse(out.contains("tracker.example.com"))
    }

    @Test
    fun removes_an_expression_spliced_together_in_a_style_attribute() {
        val html = """<p style="width: expr@import x;ession(alert(1))">Hi</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("expression(", ignoreCase = true))
    }

    @Test
    fun drops_css_that_never_stops_splicing() {
        val nested = "@im".repeat(40) + "@import x;" + "port y;".repeat(40)
        val html = """<style>$nested p { color: red; }</style><p>Hi</p>"""
        val out = EmailHtmlSanitizer.sanitize(html)
        assertFalse(out.contains("@import", ignoreCase = true))
    }
}
