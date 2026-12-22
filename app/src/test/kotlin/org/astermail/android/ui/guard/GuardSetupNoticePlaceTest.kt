//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//


package org.astermail.android.ui.guard

import org.astermail.android.R
import org.astermail.android.guard.GuardKeysNotSavedException
import org.astermail.android.guard.guard_error_message
import org.astermail.android.guard.guard_error_message_for
import org.astermail.android.guard.guard_step_up_field
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardSetupNoticePlaceTest {

    private fun rejected(notice: guard_setup_notice, field: guard_step_up_field) = guard_setup_ui(
        notice = notice,
        error = guard_error_message(R.string.guard_setup_failed, step_up_field = field),
    )

    @Test
    fun only_a_wrong_password_marks_the_password_field() {
        guard_setup_notice.entries.forEach { notice ->
            assertEquals(
                notice.name,
                notice == guard_setup_notice.wrong_password,
                guard_setup_notice_on_password(guard_setup_ui(notice = notice)),
            )
        }
        assertTrue(guard_setup_notice_on_password(rejected(guard_setup_notice.failed, guard_step_up_field.password)))
        assertFalse(guard_setup_notice_on_password(rejected(guard_setup_notice.wrong_password, guard_step_up_field.key)))
        assertFalse(guard_setup_notice_on_password(rejected(guard_setup_notice.failed, guard_step_up_field.all)))
        assertFalse(guard_setup_notice_on_password(rejected(guard_setup_notice.failed, guard_step_up_field.code)))
        assertFalse(guard_setup_notice_on_password(guard_setup_ui()))
    }

    @Test
    fun unsaved_keys_have_no_lead() {
        val unsaved = guard_error_message_for(GuardKeysNotSavedException())
        guard_setup_phase.entries.forEach { phase ->
            assertNull(guard_setup_failure_lead(guard_setup_ui(failed_phase = phase, error = unsaved)))
        }
    }

    @Test
    fun other_failures_keep_their_lead() {
        val update = guard_error_message(R.string.error_client_upgrade_required)
        assertEquals(
            R.string.guard_setup_failed_register,
            guard_setup_failure_lead(guard_setup_ui(failed_phase = guard_setup_phase.register, error = update)),
        )
        assertEquals(
            R.string.guard_setup_failed_keys,
            guard_setup_failure_lead(guard_setup_ui(failed_phase = guard_setup_phase.keys)),
        )
        assertEquals(R.string.guard_setup_failed, guard_setup_failure_lead(guard_setup_ui()))
        assertNull(guard_setup_failure_lead(guard_setup_ui(error = update)))
    }
}
