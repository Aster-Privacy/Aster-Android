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

import io.mockk.mockk
import io.mockk.verify
import org.astermail.android.mail.MailViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledRowRemovalTest {

    @Test
    fun `a scheduled row stays listed until the cancel succeeds`() {
        val row = mockk<Email>(relaxed = true)
        val mail_vm = mockk<MailViewModel>(relaxed = true)
        val emails = mutableListOf(row)

        execute_swipe_action("delete", listOf("s1"), mail_vm, emails, row.id, "scheduled", false)

        verify(exactly = 1) { mail_vm.cancel_scheduled("s1") }
        assertEquals(1, emails.size)
    }
}
