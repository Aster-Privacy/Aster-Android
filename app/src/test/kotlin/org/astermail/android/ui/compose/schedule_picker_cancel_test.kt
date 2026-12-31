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

package org.astermail.android.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class schedule_picker_cancel_test {
    private val now = java.time.Instant.parse("2026-10-25T09:00:00Z").toEpochMilli()
    private val one_hour_ms = 3_600_000L

    @Test
    fun a_time_that_was_already_set_survives_a_cancel() {
        assertTrue(schedule_kept_after_cancel("2026-10-26T09:00:00Z", true))
    }

    @Test
    fun a_cancel_without_a_time_leaves_the_message_unscheduled() {
        assertFalse(schedule_kept_after_cancel(null, true))
        assertFalse(schedule_kept_after_cancel(null, false))
    }

    @Test
    fun a_cancel_never_turns_scheduling_on() {
        assertFalse(schedule_kept_after_cancel("2026-10-26T09:00:00Z", false))
    }

    @Test
    fun the_picker_opens_on_the_time_already_set() {
        assertEquals(now + 24 * one_hour_ms, schedule_picker_start_ms("2026-10-26T09:00:00Z", now))
    }

    @Test
    fun the_picker_opens_on_a_time_that_can_be_accepted() {
        assertEquals(now + one_hour_ms, schedule_picker_start_ms(null, now))
        assertEquals(now + one_hour_ms, schedule_picker_start_ms("2026-10-24T09:00:00Z", now))
    }
}
