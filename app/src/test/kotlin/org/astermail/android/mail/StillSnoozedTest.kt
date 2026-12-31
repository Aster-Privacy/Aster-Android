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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillSnoozedTest {

    private val now_ms = java.time.Instant.parse("2026-09-03T09:00:00Z").toEpochMilli()

    private fun item(snoozed_until: String?) = InboxItem(
        id = "a",
        thread_token = null,
        thread_message_count = 1,
        sender_name = "",
        sender_email = "",
        subject = "",
        preview = "",
        timestamp = "2026-09-01T09:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = "a", snoozed_until = snoozed_until),
    )

    @Test
    fun `only a return time still ahead offers unsnooze`() {
        assertTrue(is_still_snoozed(item("2026-09-04T09:00:00+00:00"), now_ms))
        assertFalse(is_still_snoozed(item("2026-09-02T09:00:00+00:00"), now_ms))
        assertFalse(is_still_snoozed(item(null), now_ms))
        assertFalse(is_still_snoozed(null, now_ms))
    }

    @Test
    fun `a new time keeps the row only in the snoozed folder`() {
        assertTrue(snooze_keeps_row("snoozed"))
        assertFalse(snooze_keeps_row("inbox"))
    }
}
