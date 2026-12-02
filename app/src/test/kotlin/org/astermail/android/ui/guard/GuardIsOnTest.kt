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

import org.astermail.android.api.guard.GuardStatus
import org.astermail.android.api.guard.GuardSwitch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardIsOnTest {

    @Test
    fun enrolled_account_with_every_switch_off_is_off() {
        val status = GuardStatus(switches = 0, enrolled_at = "2026-11-01T00:00:00Z")
        assertFalse(guard_is_on(status))
    }

    @Test
    fun never_enrolled_account_is_off() {
        assertFalse(guard_is_on(GuardStatus()))
    }

    @Test
    fun any_switch_on_means_guard_is_on() {
        val status = GuardStatus(switches = GuardSwitch.NEW_DEVICE_APPROVAL, enrolled_at = "2026-11-01T00:00:00Z")
        assertTrue(guard_is_on(status))
    }
}
