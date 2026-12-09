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

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailSpamPlacementTest {

    private val screen = File("src/main/kotlin/org/astermail/android/ui/mail/mail_detail_screen.kt")
        .readText()
        .replace("\r\n", "\n")

    private fun section(start: String, end: String): String {
        val start_at = screen.indexOf(start)
        assertTrue("missing $start", start_at >= 0)
        val end_at = screen.indexOf(end, start_at)
        assertTrue("missing $end after $start", end_at > start_at)
        return screen.substring(start_at, end_at)
    }

    @Test
    fun top_bar_has_no_report_spam_button() {
        val top_bar = section("fun detail_top_bar(", "\nprivate fun detail_bottom_bar(")
        assertFalse(top_bar.contains("topbar_report_spam"))
        assertFalse(top_bar.contains("topbar_not_spam"))
        assertFalse(top_bar.contains("spam_in_bottom_toolbar"))
    }

    @Test
    fun overflow_menu_carries_report_spam_with_the_same_action() {
        val top_bar = section("fun detail_top_bar(", "\nprivate fun detail_bottom_bar(")
        val menu = top_bar.substring(top_bar.indexOf("detail_overflow_menu("))
        val spam_item = section("internal fun detail_spam_menu_item(", "\n}\n")
        assertTrue(
            menu.contains(
                "if (report_target != null && offers_spam_toggle(report_target, is_spam)) detail_spam_menu_item(is_spam) {\n" +
                    "                show_topbar_menu = false\n" +
                    "                toggle_thread_spam()\n",
            ),
        )
        assertTrue(spam_item.contains("test_tag = if (is_spam) \"not_spam\" else \"report_spam\""))
        assertTrue(spam_item.contains("if (is_spam) stringResource(R.string.swipe_not_spam) else stringResource(R.string.report_spam)"))
    }
}
