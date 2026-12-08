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

package org.astermail.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSubjectFallbackTest {
    @Test
    fun readable_mail_without_a_subject_says_so() {
        assertEquals("(no subject)", MailPollingWorker.subject_line("", readable = true, no_subject = "(no subject)"))
        assertEquals("(no subject)", MailPollingWorker.subject_line("  ", readable = true, no_subject = "(no subject)"))
        assertEquals("Lunch", MailPollingWorker.subject_line("Lunch", readable = true, no_subject = "(no subject)"))
    }

    @Test
    fun unreadable_mail_is_never_labeled_as_without_a_subject() {
        assertEquals("", MailPollingWorker.subject_line("", readable = false, no_subject = "(no subject)"))
    }

    @Test
    fun only_fully_opened_mail_counts_as_readable() {
        assertTrue(MailPollingWorker.is_text_readable(false, false, false))
        assertFalse(MailPollingWorker.is_text_readable(true, false, false))
        assertFalse(MailPollingWorker.is_text_readable(true, true, false))
        assertFalse(MailPollingWorker.is_text_readable(false, true, false))
        assertFalse(MailPollingWorker.is_text_readable(false, false, true))
    }
}
