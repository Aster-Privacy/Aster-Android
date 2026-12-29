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
import org.astermail.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxEmptyFolderMenuTest {

    private val screen = File("src/main/kotlin/org/astermail/android/ui/mail/inbox_screen.kt")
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
    fun spam_and_trash_map_to_their_own_wording() {
        val spam = empty_folder_action_for("spam")
        val trash = empty_folder_action_for("trash")
        assertEquals(R.string.empty_spam, spam?.label)
        assertEquals(R.string.empty_spam_confirm, spam?.confirm_message)
        assertEquals(R.string.empty_trash, trash?.label)
        assertEquals(R.string.empty_trash_confirm, trash?.confirm_message)
        assertNull(empty_folder_action_for("inbox"))
        assertNull(empty_folder_action_for("archive"))
        assertNull(empty_folder_action_for("all"))
    }

    @Test
    fun overflow_menu_offers_empty_spam_in_spam() {
        val top_bar = section("internal fun inbox_top_bar(", "\n}\n")
        assertTrue("top bar needs an empty spam callback", top_bar.contains("on_empty_spam: () -> Unit"))
        val menu = section("val overflow_button: @Composable () -> Unit = {", "aster_menu_section_label(stringResource(R.string.sort_by))")
        assertTrue(
            "overflow menu must offer the empty action for the open folder",
            menu.contains("empty_folder_action_for(current_folder)?.let { action ->"),
        )
        assertTrue("menu item must use the folder's label", menu.contains("label = stringResource(action.label)"))
        assertTrue("spam item must call on_empty_spam", menu.contains("empty_folder_action.spam -> on_empty_spam()"))
        assertTrue("trash item must still call on_empty_trash", menu.contains("empty_folder_action.trash -> on_empty_trash()"))
    }

    @Test
    fun empty_spam_confirms_with_spam_wording_then_empties_spam() {
        assertTrue(
            "screen must open the spam confirmation",
            screen.contains("on_empty_spam = { empty_folder_pending = empty_folder_action.spam }"),
        )
        val dialog = section("empty_folder_pending?.let { action ->", "if (confirm_action_pending != null)")
        assertTrue("screen must show the folder dialog", dialog.contains("inbox_empty_folder_dialog("))
        val overlay = File("src/main/kotlin/org/astermail/android/ui/mail/inbox_overlays.kt")
            .readText()
            .substringAfter("internal fun inbox_empty_folder_dialog(")
        assertTrue("dialog title must follow the folder", overlay.contains("title = stringResource(action.label)"))
        assertTrue("dialog message must follow the folder", overlay.contains("message = stringResource(action.confirm_message)"))
        assertTrue("confirming spam must empty spam", dialog.contains("empty_folder_action.spam -> mail_vm.empty_spam()"))
        assertTrue("confirming trash must empty trash", dialog.contains("empty_folder_action.trash -> mail_vm.empty_trash()"))
    }
}
