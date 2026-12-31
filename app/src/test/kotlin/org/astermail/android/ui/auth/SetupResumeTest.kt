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

package org.astermail.android.ui.auth

import org.astermail.android.ui.common.launch_start
import org.astermail.android.ui.common.launch_start_for
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupResumeTest {
    private val day = 24L * 60L * 60L * 1000L

    @Test
    fun reopening_the_app_returns_to_the_import_page() {
        assertEquals(
            setup_resume(RegisterStep.bring_mail, "icloud"),
            resumable_setup("u1", "u1", "bring_mail", "icloud", day),
        )
        assertEquals(launch_start.setup, launch_start_for(true, false, false, has_unfinished_setup = true))
    }

    @Test
    fun another_account_old_progress_and_early_pages_do_not_resume() {
        assertNull(resumable_setup("u2", "u1", "bring_mail", "icloud", day))
        assertNull(resumable_setup(null, "u1", "bring_mail", "icloud", day))
        assertNull(resumable_setup("u1", "u1", "bring_mail", "icloud", 8 * day))
        assertNull(resumable_setup("u1", "u1", "password", null, day))
        assertNull(resumable_setup("u1", "u1", null, null, day))
    }

    @Test
    fun a_finished_setup_opens_the_inbox() {
        assertEquals(launch_start.inbox, launch_start_for(true, false, false))
    }

    @Test
    fun a_required_recovery_email_stays_required_after_reopening() {
        fun resumed(required: Boolean) = resumable_setup(
            account_id = "u1",
            saved_account_id = "u1",
            step_name = RegisterStep.recovery_email.name,
            source = "gmail",
            age_ms = 1_000L,
            recovery_email_required = required,
        )
        assertEquals(true, resumed(true)?.recovery_email_required)
        assertEquals(false, resumed(false)?.recovery_email_required)
    }
}
