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

import org.astermail.android.api.mail.MailItem
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.block_sender_offered
import org.astermail.android.ui.mail.is_official_sender
import org.astermail.android.ui.mail.is_system_mail
import org.astermail.android.ui.mail.message_report_target
import org.astermail.android.ui.mail.offers_spam_toggle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialSupportSenderTest {

    private val support_address = "hello@astermail.org"

    private fun item(
        sender: String = support_address,
        system_origin: Boolean = false,
        is_external: Boolean = false,
        verification: String? = null,
    ) = InboxItem(
        id = "1",
        thread_token = null,
        thread_message_count = 1,
        sender_name = "Aster",
        sender_email = sender,
        subject = "s",
        preview = "p",
        timestamp = "2026-12-01T00:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = false,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = "1", system_origin = system_origin, is_external = is_external),
        sender_verification = verification,
    )

    private fun message(
        sender: String = support_address,
        system_origin: Boolean = false,
        is_external: Boolean = false,
        verification: String? = null,
    ) = ThreadMessage(
        id = "m1",
        sender_name = "Aster",
        sender_email = sender,
        to_label = "me",
        timestamp = 0L,
        body = "",
        item_type = "received",
        system_origin = system_origin,
        is_external = is_external,
        trust_message = SenderTrustMessage(sender_email = sender, is_external = is_external, sender_verification = verification),
    )

    @Test
    fun spoofed_outside_support_mail_keeps_report_actions_and_no_badge() {
        listOf(
            item(is_external = true),
            item(is_external = true, system_origin = true),
            item(is_external = true, verification = "verified"),
        ).forEach {
            assertFalse(it.is_system_mail)
            assertTrue(it.is_reportable)
        }
        val spoofed = message(is_external = true, system_origin = true, verification = "verified")
        assertFalse(is_official_sender(spoofed))
        assertFalse(spoofed.is_system_mail)
        assertTrue(offers_spam_toggle(message_report_target(spoofed), is_spam = false))
        assertTrue(block_sender_offered(listOf(spoofed), null, support_address))
    }

    @Test
    fun internal_support_mail_shows_badge_and_hides_report_actions() {
        val internal = message(system_origin = true)
        assertTrue(is_official_sender(internal))
        assertTrue(internal.is_system_mail)
        assertFalse(offers_spam_toggle(message_report_target(internal), is_spam = false))
        assertFalse(block_sender_offered(listOf(internal), null, support_address))
        assertFalse(item(system_origin = true).is_reportable)
    }

    @Test
    fun verified_support_signature_hides_report_actions_with_the_badge() {
        val signed = message(verification = "verified")
        assertTrue(is_official_sender(signed))
        assertTrue(signed.is_system_mail)
        assertFalse(item(verification = "verified").is_reportable)
        assertTrue(item(verification = "unsigned").is_reportable)
        assertTrue(item(verification = "invalid").is_reportable)
    }

    @Test
    fun unproven_support_address_keeps_report_actions() {
        val bare = message()
        assertFalse(is_official_sender(bare))
        assertFalse(bare.is_system_mail)
        assertTrue(item().is_reportable)
    }

    @Test
    fun regular_senders_keep_report_actions() {
        assertTrue(item(sender = "friend@astermail.org", verification = "verified").is_reportable)
        assertTrue(item(sender = "hello@example.com", system_origin = false, verification = "verified").is_reportable)
    }

    @Test
    fun system_sender_behavior_is_unchanged() {
        val notice = message(sender = "noreply@astermail.org", system_origin = true)
        assertTrue(is_official_sender(notice))
        assertTrue(notice.is_system_mail)
        assertFalse(item(sender = "noreply@astermail.org", system_origin = true).is_reportable)
        assertTrue(item(sender = "noreply@astermail.org", is_external = true).is_reportable)
    }
}
