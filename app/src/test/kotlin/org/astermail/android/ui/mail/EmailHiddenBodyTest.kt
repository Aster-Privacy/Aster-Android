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

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailHiddenBodyTest {

    private fun prepare(body: String): String = prepare_email_body(
        body = body,
        forwarded_label = "Forwarded message",
        image_failed_label = "Image unavailable",
        is_newsletter = false,
        simple_dark = false,
    )

    private fun style_text(prepared: String): String =
        Jsoup.parseBodyFragment(prepared).select("style").joinToString(" ") { it.data() }

    private val invite_table =
        "<table role=\"presentation\" width=\"100%\"><tbody><tr><td align=\"center\">" +
            "<table width=\"600\"><tbody><tr><td style=\"font-family:Arial\">" +
            "<h1>You are invited to join Room 4B</h1><p>Mr Harris invited you to Canva for Education.</p>" +
            "<a href=\"https://www.canva.com/join/abc\" style=\"background:#7d2ae8;color:#ffffff\">Join class</a>" +
            "</td></tr></tbody></table></td></tr></tbody></table>"

    @Test
    fun a_body_rule_that_hides_the_whole_message_is_removed() {
        val prepared = prepare("<style>body{visibility:hidden}</style>$invite_table")

        assertFalse(style_text(prepared).contains("visibility"))
        assertTrue(prepared.contains("You are invited"))
    }

    @Test
    fun an_html_rule_that_hides_the_whole_message_is_removed() {
        val prepared = prepare("<style>html{opacity:0}</style>$invite_table")

        assertFalse(style_text(prepared).contains("opacity"))
    }

    @Test
    fun a_combined_html_and_body_rule_is_removed_but_other_rules_stay() {
        val prepared = prepare(
            "<style>html,body{visibility:hidden;margin:0}.btn{color:#fff}</style>$invite_table",
        )

        val css = style_text(prepared)
        assertFalse(css.contains("visibility"))
        assertTrue(css.contains("margin:0"))
        assertTrue(css.contains(".btn{color:#fff}"))
    }

    @Test
    fun a_wrapper_class_hidden_until_a_remote_sheet_loads_is_shown() {
        val prepared = prepare(
            "<link rel=\"stylesheet\" href=\"https://static.example.test/invite.css\">" +
                "<style>.cv-wrapper{visibility:hidden}</style><div class=\"cv-wrapper\">$invite_table</div>",
        )

        assertTrue(prepared.contains("visibility:visible !important"))
    }

    @Test
    fun a_hidden_attribute_on_the_only_content_is_removed() {
        val prepared = prepare("<div hidden>$invite_table</div>")

        assertFalse(Jsoup.parseBodyFragment(prepared).select("[hidden]").isNotEmpty())
    }

    @Test
    fun a_zero_height_clip_around_the_only_content_is_removed() {
        val prepared = prepare("<div style=\"height:0;overflow:hidden\">$invite_table</div>")

        assertFalse(prepared.contains("height:0"))
        assertTrue(prepared.contains("You are invited"))
    }

    @Test
    fun a_zero_height_clip_stays_when_other_text_is_visible() {
        val prepared = prepare(
            "<div style=\"height:0;overflow:hidden\">Preview</div>$invite_table",
        )

        assertTrue(prepared.contains("height:0;overflow:hidden"))
    }

    @Test
    fun a_display_none_preheader_stays_hidden_above_a_visible_invite() {
        val preheader = "display:none;font-size:1px;max-height:0;overflow:hidden;mso-hide:all"
        val prepared = prepare("<div style=\"$preheader\">Join your class on Canva</div>$invite_table")

        assertTrue(prepared.contains(preheader))
    }

    @Test
    fun a_hidden_helper_and_tracking_pixel_stay_hidden_inside_a_visible_body() {
        val prepared = prepare(
            "<div hidden>helper</div>" +
                "<img src=\"https://t.example.test/o.gif\" width=\"1\" height=\"1\" style=\"display:none\">" +
                invite_table,
        )

        assertTrue(prepared.contains("hidden"))
        assertTrue(prepared.contains("display:none"))
    }

    @Test
    fun a_style_sheet_hiding_rule_on_a_helper_stays_when_the_body_is_visible() {
        val prepared = prepare("<style>body{margin:0}.pre{display:none}</style><div class=\"pre\">x</div>$invite_table")

        assertTrue(style_text(prepared).contains(".pre{display:none}"))
        assertFalse(prepared.contains("display:revert"))
    }

    @Test
    fun text_painted_in_the_background_color_yields_to_the_text_part() {
        val html = "<div style=\"background-color:#ffffff\"><p style=\"color:#fff\">You are invited</p></div>"

        assertNull(renderable_html_part(html, "You are invited to Room 4B"))
    }

    @Test
    fun a_style_sheet_that_paints_text_in_the_background_color_yields_to_the_text_part() {
        val html = "<style>body{background:#ffffff}.t{color:#ffffff}</style><p class=\"t\">You are invited</p>"

        assertNull(renderable_html_part(html, "You are invited to Room 4B"))
    }

    @Test
    fun transparent_text_yields_to_the_text_part() {
        assertNull(renderable_html_part("<p style=\"color:transparent\">You are invited</p>", "You are invited"))
    }

    @Test
    fun readable_colors_keep_the_html_part() {
        val html = "<div style=\"background-color:#ffffff\"><p style=\"color:#202124\">You are invited</p></div>"

        assertEquals(html, renderable_html_part(html, "You are invited to Room 4B"))
    }

    @Test
    fun an_html_part_with_only_camouflaged_text_and_no_text_part_falls_back_to_its_own_text() {
        val html = "<div style=\"background-color:#ffffff\"><p style=\"color:#ffffff\">You are invited</p></div>"

        assertNull(renderable_html_part(html, ""))
    }

    @Test
    fun an_html_part_hidden_by_rules_is_still_kept_so_the_rules_can_be_neutralized() {
        val html = "<style>body{visibility:hidden}</style>$invite_table"

        assertNotNull(renderable_html_part(html, ""))
        assertNotNull(renderable_html_part(html, "You are invited"))
    }
}
