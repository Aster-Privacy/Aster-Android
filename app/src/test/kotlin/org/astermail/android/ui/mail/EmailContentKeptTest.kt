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

package org.astermail.android.ui.mail

import org.astermail.android.mail.html_to_plain_text
import org.astermail.android.mail.quotable_html
import org.astermail.android.mail.remove_html_comments
import org.astermail.android.mail.strip_html_comments
import org.astermail.android.mail.strip_script_like_blocks
import org.astermail.android.ui.compose.build_forward_inner_html
import org.astermail.android.ui.compose.sanitize_forward_seed
import org.astermail.android.ui.compose.wrap_forward_block
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailContentKeptTest {

    private val code = "Code 123456"

    private val shown = "<p>$code</p>"

    private fun document(head: String = "", body: String = shown): String =
        "<!doctype html><html><head><meta charset=\"utf-8\"><title>Subject line</title>$head</head><body>$body</body></html>"

    private val unusual_comments = mapOf(
        "comment closed at once" to "<html><body><!-->$shown</body></html>",
        "comment closed after a dash" to "<html><body><!--->$shown</body></html>",
        "comment closed with a bang" to "<html><body><!-- header --!>$shown</body></html>",
        "comment never closed" to "<html><body><!-- header $shown</body></html>",
        "two comments never closed" to "<html><body><!-- one <p>First</p><!-- two $shown</body></html>",
        "comment opened in a style" to "<html><head><style><!-- .a{color:red} </style></head><body>$shown</body></html>",
        "comment opened in a title" to "<html><head><title>a <!-- b</title></head><body>$shown</body></html>",
        "comment opened in an attribute" to "<html><body><p title=\"<!--\">$code</p></body></html>",
        "comment opened in a style and closed later" to
            "<html><head><style><!-- .a{color:red} </style></head><body>$shown<p>a --> b</p></body></html>",
    )

    private val hidden_parts = mapOf(
        "font link" to "<link href=\"https://fonts.example/a.css\" rel=\"stylesheet\">",
        "style" to "<style>.a{color:red}</style>",
        "meta tag" to "<meta http-equiv=\"X-UA-Compatible\" content=\"IE=edge\">",
        "visible block" to "<p>x</p>",
    )

    private val revealed_block_ends = listOf("<!--<![endif]-->", "<!-- <![endif]-->")

    private val later_comments = mapOf(
        "no later comment" to "",
        "a later comment" to "<!-- footer --><p>Tail</p>",
        "a later office block" to "<!--[if mso]><p>office</p><![endif]--><p>Tail</p>",
    )

    private val wrapped_blocks: Map<String, String> = buildMap {
        for (condition in listOf("[if !mso]", "[if !IE]")) {
            for ((part, markup) in hidden_parts) {
                for (end in revealed_block_ends) {
                    for ((later, trailer) in later_comments) {
                        val block = "<!--$condition>$markup$end"
                        put("$condition $part in the head, $end, $later", document(head = block, body = shown + trailer))
                        put("$condition $part in the body, $end, $later", document(body = block + shown + trailer))
                    }
                }
            }
        }
    }

    private val office_blocks: Map<String, String> = buildMap {
        for (condition in listOf("[if mso]", "[if gte mso 9]", "[if (gte mso 9)|(IE)]", "[if IE]")) {
            val block = "<!--$condition><table><tr><td>office</td></tr></table><![endif]-->"
            put("$condition in the head", document(head = block))
            put("$condition around the body", document(body = "$block$shown$block"))
        }
        put("[if !mso]><!-->", document(body = "<!--[if !mso]><!-->$shown<!--<![endif]-->"))
        put("[if !mso]><!-- -->", document(body = "<!--[if !mso]><!-- -->$shown<!-- <![endif]-->"))
        put("[if !mso]> <!-- -->", document(body = "<!--[if !mso]> <!-- -->$shown<!-- <![endif]-->"))
        put("revealed block without a comment", document(body = "<![if !mso]>$shown<![endif]>"))
    }

    private val document_shapes = mapOf(
        "text after the document" to "<html><body><div></div></body></html>$shown",
        "body end in a comment" to "<html><body><p>Hello</p><!-- </body> -->$shown</html>",
        "text and style after the document" to
            "<html><body><p>Hello</p></body><style>.a{color:red}</style></html>$shown",
        "text in an object" to "<html><body><object>$shown</object></body></html>",
        "text in an applet" to "<html><body><applet>$shown</applet></body></html>",
    )

    private val aligned_blocks = mapOf(
        "left table" to document(body = "<table align=\"left\" width=\"100%\"><tr><td>$code</td></tr></table>"),
        "right table" to document(body = "<table align=\"right\" width=\"100%\"><tr><td>$code</td></tr></table>"),
        "left table and a pixel" to document(
            body = "<table align=\"left\"><tr><td>$code</td></tr></table>" +
                "<img src=\"https://t.example/open/a.gif\" width=\"1\" height=\"1\">",
        ),
        "left table and a clear" to document(
            body = "<table align=\"left\"><tr><td>$code</td></tr></table><br clear=\"all\">",
        ),
        "two left tables" to document(
            body = "<table align=\"left\"><tr><td>First</td></tr></table><table align=\"left\"><tr><td>$code</td></tr></table>",
        ),
        "floated block" to document(body = "<div style=\"float:left\">$code</div>"),
        "block without height" to document(body = "<div style=\"height:0\">$shown</div>"),
    )

    private val ordinary_designs = mapOf(
        "hidden preview text" to document(
            body = "<div style=\"display:none;max-height:0;overflow:hidden\">Preview</div>$shown",
        ),
        "mobile and desktop blocks" to document(
            head = "<style>.mobile{display:none} @media (max-width:600px){.mobile{display:block}.desktop{display:none}}</style>",
            body = "<div class=\"desktop\">Wide</div><div class=\"mobile\">$code</div>",
        ),
        "white text on a color" to document(
            body = "<table bgcolor=\"#1a73e8\"><tr><td style=\"color:#ffffff\">$code</td></tr></table>",
        ),
        "white text on a gradient" to document(
            body = "<div style=\"background:linear-gradient(#123456,#654321);color:#ffffff\">$code</div>",
        ),
        "white text on a picture" to document(
            body = "<div style=\"background:url(https://img.example/a.png);color:#ffffff\">$code</div>",
        ),
    )

    private val every_email: Map<String, String> =
        unusual_comments + wrapped_blocks + office_blocks + document_shapes + aligned_blocks + ordinary_designs

    private fun text_of(html: String): String = Jsoup.parseBodyFragment(html).body().text()

    private fun assert_every_email(check: (String) -> String) {
        val lost = every_email.filterNot { (_, html) -> check(html).contains(code) }.keys
        assertTrue("content lost in: $lost", lost.isEmpty())
    }

    private fun render(sanitized: String, is_dark: Boolean, force_dark: Boolean = false): String =
        build_email_html(
            body = sanitized,
            is_dark = is_dark,
            fg_hex = if (is_dark) "#eeeeee" else "#111111",
            link_hex = "#3b82f6",
            forwarded_label = "Forwarded",
            image_failed_label = "Image failed",
            force_dark_emails = force_dark,
            dyslexia_font = false,
            translate_mode = "off",
        )

    private fun shown_text(rendered: String): String =
        Jsoup.parse(rendered).selectFirst("#m")?.text().orEmpty()

    @Test
    fun every_email_keeps_its_content_when_cleaned() {
        assert_every_email { text_of(EmailHtmlSanitizer.sanitize(it)) }
    }

    @Test
    fun every_email_keeps_its_content_when_shown() {
        assert_every_email { shown_text(render(EmailHtmlSanitizer.sanitize(it), is_dark = false)) }
        assert_every_email { shown_text(render(EmailHtmlSanitizer.sanitize(it), is_dark = true)) }
        assert_every_email { shown_text(render(EmailHtmlSanitizer.sanitize(it), is_dark = true, force_dark = true)) }
    }

    @Test
    fun every_email_keeps_its_content_with_images_blocked() {
        assert_every_email {
            val blocked = EmailHtmlSanitizer.replace_blocked_images(EmailHtmlSanitizer.sanitize(it))
            shown_text(render(EmailHtmlSanitizer.neutralize_blocked_backgrounds(blocked), is_dark = false))
        }
    }

    @Test
    fun every_email_keeps_its_content_when_forwarded() {
        assert_every_email {
            val original = sanitize_forward_seed(quotable_html(it, ""))
            val block = wrap_forward_block(build_forward_inner_html("<div>header</div>", original))
            Jsoup.parseBodyFragment(block).selectFirst(".aster_forward_body")?.text().orEmpty()
        }
    }

    @Test
    fun every_email_keeps_its_content_as_plain_text() {
        assert_every_email { html_to_plain_text(it) }
    }

    @Test
    fun content_hidden_from_the_reader_stays_hidden() {
        for ((name, html) in office_blocks) {
            assertFalse(name, text_of(EmailHtmlSanitizer.sanitize(html)).contains("office"))
        }
        val wrapped = document(body = "<!--[if !mso]><p>outside</p><!--<![endif]-->$shown")
        assertFalse(text_of(EmailHtmlSanitizer.sanitize(wrapped)).contains("outside"))
        val preview = render(EmailHtmlSanitizer.sanitize(ordinary_designs.getValue("hidden preview text")), is_dark = false)
        assertTrue(Jsoup.parse(preview).select("div:containsOwn(Preview)").attr("style").contains("display:none"))
    }

    @Test
    fun the_message_column_grows_with_aligned_content() {
        val column = render(shown, is_dark = false).substringAfter("html>body>div#m{").substringBefore("}")

        assertTrue(column.contains("display:flow-root!important"))
    }

    @Test
    fun a_block_without_height_is_opened_only_when_it_holds_everything() {
        val alone = render("<div style=\"height:0;color:red\"><p>$code</p></div>", is_dark = false)
        assertFalse(Jsoup.parse(alone).select("#m div[style]").attr("style").contains("height"))

        val beside_text = render("<div style=\"height:0\"><p>Overlay</p></div>$shown", is_dark = false)
        assertTrue(Jsoup.parse(beside_text).select("#m div[style]").attr("style").contains("height:0"))
    }

    @Test
    fun styles_after_the_document_are_kept_once() {
        val out = EmailHtmlSanitizer.sanitize(document_shapes.getValue("text and style after the document"))

        assertEquals(1, Regex(Regex.escape(".a{color:red}")).findAll(out).count())
    }

    @Test
    fun blocked_markup_stays_blocked_around_comments() {
        val samples = listOf(
            "<scr<!-- -->ipt>alert(1)</scr<!-- -->ipt>",
            "<<!-- -->script>alert(1)</script>",
            "<<!--script>alert(1)</script>",
            "<!--><script>alert(1)</script>-->",
            "<!-- --!><script>alert(1)</script>",
            "<!-- <script>alert(1)</script>",
            "<style><!--</style><script>alert(1)</script>-->",
            "<title><!--</title><img src=x onerror=alert(1)>-->",
            "<object data=\"https://t.example/a\"><param name=\"movie\" value=\"https://t.example/b\">" +
                "<embed src=\"https://t.example/c\"><script>alert(1)</script><iframe src=\"https://t.example/d\"></iframe></object>",
            "<html><body></body></html><script>alert(1)</script><iframe src=\"https://t.example/d\"></iframe>" +
                "<img src=\"https://t.example/open/a.gif\" width=\"1\" height=\"1\"><form action=\"https://t.example/f\"></form>",
        )
        for (sample in samples) {
            val out = Jsoup.parseBodyFragment(EmailHtmlSanitizer.sanitize("$sample$shown")).body()

            assertTrue(sample, out.select("script, iframe, object, applet, embed, param, form, svg, link, meta, base").isEmpty())
            assertTrue(sample, out.allElements.none { el -> el.attributes().any { it.key.startsWith("on") } })
            assertFalse(sample, out.html().contains("t.example"))
        }
    }

    @Test
    fun a_cleaned_email_never_loses_all_its_text() {
        val unbalanced = "<iframe src=x' ></iframe><p>$code</p><p>a &lt; b</p>"
        val out = EmailHtmlSanitizer.sanitize(unbalanced)

        assertTrue(strip_script_like_blocks(unbalanced).isBlank())
        assertEquals("<p>$code</p><p>a &lt; b</p>", out.replace("<br>", "</p><p>"))
    }

    @Test
    fun the_text_fallback_leaves_out_what_a_reader_never_sees() {
        assertEquals("", EmailHtmlSanitizer.readable_text_fallback("<title>Subject</title><script>alert(1)</script>"))
        assertEquals("", EmailHtmlSanitizer.readable_text_fallback("<iframe>frame</iframe><noscript>none</noscript>"))
        assertEquals("", EmailHtmlSanitizer.readable_text_fallback("<div>&nbsp;&zwnj;</div>"))
        assertEquals("", EmailHtmlSanitizer.sanitize("<script>alert(1)</script>").trim())
    }

    @Test
    fun an_email_without_anything_to_show_uses_its_plain_text() {
        val blank = "<html><head><title>Subject</title><style>p{color:red}</style></head><body><div>&nbsp;</div></body></html>"
        val picture = "<html><body><img src=\"https://img.example/a.png\"></body></html>"

        assertTrue(quotable_html(blank, code).contains(code))
        assertEquals(blank, quotable_html(blank, ""))
        assertEquals(picture, quotable_html(picture, code))
        assertNull(select_display_html(code, blank))
        assertEquals(blank, select_display_html("", blank))
        assertEquals(picture, select_display_html(code, picture))
        assertEquals(shown, select_display_html(code, shown))
    }

    @Test
    fun comments_end_where_a_browser_ends_them() {
        assertEquals("ab", remove_html_comments("a<!-- x -->b"))
        assertEquals("ab", remove_html_comments("a<!---->b"))
        assertEquals("ab", remove_html_comments("a<!-->b"))
        assertEquals("ab", remove_html_comments("a<!--->b"))
        assertEquals("ab", remove_html_comments("a<!-- x --!>b"))
        assertEquals("ab", remove_html_comments("a<!-- x ---->b"))
        assertEquals("ab", remove_html_comments("a<!--[if mso]><i>x</i><![endif]-->b"))
        assertEquals("a x b", remove_html_comments("a<!-- x b"))
        assertEquals("<style><!-- a --></style>", remove_html_comments("<style><!-- a --></style>"))
        assertEquals("<a b='<!-- '>-->", remove_html_comments("<a b='<!-- '>-->"))
        assertEquals("<p title=it's>b</p>", remove_html_comments("<p title=it's><!-- ' -->b</p>"))
        assertEquals("a b", strip_html_comments("a<!-- x -->b"))
    }

    @Test(timeout = 2_000)
    fun long_runs_of_broken_markup_finish_quickly() {
        val openers = listOf(
            "<!--", "<!---", "<!--[if", "<!--[if mso]>", "<!--[if !mso]><style>", "<!--<![endif]", "<!-- -- ", "<a \"", "<a b=\"",
            "<a b=\"><!--", "<style><!--", "<title>", "<textarea>", "<iframe>", "</", "<!", "<?", "<", "<<!-- -->",
        )
        for (opener in openers) {
            val run = opener.repeat(20_000)
            remove_html_comments(run)
            remove_html_comments("$run>")
            strip_script_like_blocks(run)
        }
    }

    @Test(timeout = 4_000)
    fun long_runs_of_unfinished_conditions_finish_quickly() {
        val out = remove_html_comments("<!--[if".repeat(500_000))

        assertEquals("[if".repeat(500_000), out)
    }

    @Test(timeout = 4_000)
    fun long_runs_of_closed_comments_finish_quickly() {
        val out = EmailHtmlSanitizer.sanitize("<!--[if !mso]><p>x</p><!--<![endif]-->".repeat(20_000) + shown)

        assertTrue(out.contains(code))
    }
}
