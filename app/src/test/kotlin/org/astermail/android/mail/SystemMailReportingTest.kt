//
// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program.  If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.mail

import org.astermail.android.api.mail.MailItem
import org.astermail.android.notifications.NotificationActionChoices
import org.astermail.android.ui.mail.Email
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.block_sender_offered
import org.astermail.android.ui.mail.block_sender_target
import org.astermail.android.ui.mail.message_report_target
import org.astermail.android.ui.mail.offers_phishing_report
import org.astermail.android.ui.mail.offers_spam_toggle
import org.astermail.android.ui.mail.system_row_keys
import org.astermail.android.ui.mail.thread_report_target
import org.astermail.android.ui.search.search_report_mode
import org.astermail.android.ui.search.search_report_mode_of
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemMailReportingTest {

    private val system_address = "noreply@astermail.org"

    private fun item(
        id: String,
        system_origin: Boolean = false,
        is_external: Boolean = false,
        sender: String = system_address,
    ) = InboxItem(
        id = id,
        thread_token = null,
        thread_message_count = 1,
        sender_name = "a",
        sender_email = sender,
        subject = "s",
        preview = "p",
        timestamp = "2026-08-01T00:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = false,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = id, system_origin = system_origin, is_external = is_external),
    )

    private fun message(
        id: String,
        system_origin: Boolean = false,
        is_external: Boolean = false,
        sender: String = system_address,
    ) = ThreadMessage(
        id = id,
        sender_name = "x",
        sender_email = sender,
        to_label = "me",
        timestamp = 0L,
        body = "",
        item_type = "received",
        system_origin = system_origin,
        is_external = is_external,
    )

    private fun email(id: String, thread_id: String, system_origin: Boolean) = Email(
        id = id,
        sender_name = "x",
        sender_email = system_address,
        subject = "s",
        preview = "p",
        received_at = 0L,
        is_read = true,
        is_starred = false,
        has_attachment = false,
        thread_id = thread_id,
        system_origin = system_origin,
    )

    @Test
    fun only_the_server_origin_marks_system_mail() {
        assertTrue(item("1", system_origin = true).is_system_mail)
        assertFalse(item("2").is_system_mail)
        assertFalse(item("3", system_origin = true, is_external = true).is_system_mail)
        assertTrue(item("4", system_origin = true, sender = "someone@aster.cx").is_system_mail)
    }

    @Test
    fun system_mail_is_left_out_of_a_report_selection() {
        val known = listOf(
            item("sys", system_origin = true),
            item("look", is_external = true),
            item("friend", sender = "friend@x.org"),
        ).associateBy { it.id }
        val picked = report_selection_of(listOf("sys", "look", "friend"), known)
        assertEquals(listOf("look", "friend"), picked.ids)
        assertEquals(listOf(system_address, "friend@x.org"), picked.sender_emails)
        assertTrue(report_selection_of(listOf("sys"), known).ids.isEmpty())
        assertFalse(selection_offers_report_actions("inbox", listOf(known.getValue("sys"))))
    }

    @Test
    fun known_system_ids_are_dropped_before_reporting() {
        assertEquals(listOf("a", "c"), without_system_ids(listOf("a", "b", "c"), setOf("b")))
    }

    @Test
    fun undoing_not_spam_never_reports_system_mail_again() {
        val known = listOf(
            item("sys", system_origin = true),
            item("friend", sender = "friend@x.org"),
        ).associateBy { it.id }
        val only_system = respam_plan(listOf("sys"), setOf("sys"), known, listOf(system_address))
        assertTrue(only_system.ids.isEmpty())
        assertTrue(only_system.sender_emails.isEmpty())
        val mixed = respam_plan(listOf("sys", "friend"), setOf("sys"), known, listOf(system_address, "friend@x.org"))
        assertEquals(listOf("friend"), mixed.ids)
        assertEquals(listOf("friend@x.org"), mixed.sender_emails)
    }

    @Test
    fun system_conversation_offers_only_not_spam() {
        val target = thread_report_target(listOf(message("s", system_origin = true)), "s", null, "inbox")
        assertFalse(offers_spam_toggle(target, is_spam = false))
        assertTrue(offers_spam_toggle(target, is_spam = true))
        assertFalse(offers_phishing_report(target))
        val loading = thread_report_target(emptyList(), "s", item("s", system_origin = true), "inbox")
        assertFalse(offers_spam_toggle(loading, is_spam = false))
        assertFalse(offers_phishing_report(loading))
    }

    @Test
    fun lookalike_mail_stays_reportable() {
        val target = thread_report_target(listOf(message("e", is_external = true)), "e", null, "inbox")
        assertTrue(offers_spam_toggle(target, is_spam = false))
        assertTrue(offers_phishing_report(target))
        assertTrue(offers_phishing_report(message_report_target(message("e", system_origin = true, is_external = true))))
        assertFalse(offers_phishing_report(message_report_target(message("s", system_origin = true))))
    }

    @Test
    fun mixed_conversation_reports_the_other_message() {
        val messages = listOf(message("other", sender = "friend@x.org"), message("s", system_origin = true))
        val target = thread_report_target(messages, "s", null, "inbox")
        assertEquals("friend@x.org", target?.sender_email)
        assertEquals("other", target?.item_id)
        assertNull(thread_report_target(messages, "other", null, "inbox")?.item_id)
    }

    @Test
    fun block_sender_hides_only_for_system_mail() {
        assertFalse(block_sender_offered(listOf(message("s", system_origin = true)), null, system_address))
        assertTrue(
            block_sender_offered(
                listOf(message("s", system_origin = true), message("e", is_external = true)),
                null,
                system_address,
            ),
        )
        assertFalse(block_sender_offered(emptyList(), item("s", system_origin = true), system_address))
        assertTrue(block_sender_offered(emptyList(), item("e", is_external = true), system_address))
    }

    @Test
    fun a_row_is_system_only_when_every_message_is() {
        val emails = listOf(email("1", "t1", true), email("2", "t2", true), email("3", "t2", false))
        assertEquals(setOf("t1"), system_row_keys(emails, grouping_enabled = true))
        assertEquals(setOf("1", "2"), system_row_keys(emails, grouping_enabled = false))
        assertEquals("none", row_swipe_action("spam", all_system = true))
        assertEquals("archive", row_swipe_action("archive", all_system = true))
        assertEquals("spam", row_swipe_action("spam", all_system = false))
    }

    @Test
    fun move_targets_drop_spam_for_system_selections() {
        assertFalse("spam" in system_move_targets("inbox", all_starred = false, report_blocked = true))
        assertTrue("trash" in system_move_targets("inbox", all_starred = false, report_blocked = true))
        assertTrue("spam" in system_move_targets("inbox", all_starred = false))
    }

    @Test
    fun search_selection_of_system_mail_hides_report_actions() {
        assertEquals(search_report_mode.hidden, search_report_mode_of(false, all_spam = false, all_system = true))
        val in_spam = search_report_mode_of(false, all_spam = true, all_system = true)
        assertEquals(search_report_mode.not_spam_only, in_spam)
        assertFalse(in_spam.toolbar_allows("spam"))
        assertFalse(in_spam.toolbar_allows("phishing"))
    }

    @Test
    fun notifications_leave_spam_out_for_system_mail() {
        val chosen = listOf(NotificationActionChoices.ARCHIVE, NotificationActionChoices.SPAM)
        assertEquals(
            listOf(NotificationActionChoices.ARCHIVE),
            NotificationActionChoices.visible(chosen, has_code = false, system_mail = true),
        )
        assertEquals(chosen, NotificationActionChoices.visible(chosen, has_code = false))
    }

    @Test
    fun blocking_a_conversation_targets_the_other_person_after_your_own_reply() {
        val theirs = message("1", is_external = true, sender = "spam@example.com")
        val mine = message("2", sender = "me@aster.cx").copy(item_type = "sent")
        val opened = item("2", sender = "me@aster.cx")
        assertEquals("spam@example.com", block_sender_target(listOf(theirs, mine), opened))
    }

    @Test
    fun blocking_uses_the_opened_row_until_the_conversation_loads() {
        val opened = item("1", is_external = true, sender = "spam@example.com")
        assertEquals("spam@example.com", block_sender_target(emptyList(), opened))
    }

    @Test
    fun blocking_is_not_offered_without_another_sender() {
        val mine = message("1", sender = "me@aster.cx").copy(item_type = "sent")
        val sent_row = item("1", sender = "me@aster.cx").let { it.copy(raw_item = it.raw_item.copy(item_type = "sent")) }
        assertNull(block_sender_target(listOf(mine), sent_row))
        assertNull(block_sender_target(emptyList(), sent_row))
        assertNull(block_sender_target(listOf(message("2", system_origin = true)), null))
        assertNull(block_sender_target(emptyList(), null))
    }
}
