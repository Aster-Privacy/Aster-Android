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

package org.astermail.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class PushAttemptWindowTest {
    @Test
    fun failed_attempt_releases_the_cooldown() {
        assertEquals(0L, attempt_stamp_after(false, 1_700_000L))
    }

    @Test
    fun successful_attempt_keeps_its_timestamp() {
        assertEquals(1_700_000L, attempt_stamp_after(true, 1_700_000L))
    }
}
