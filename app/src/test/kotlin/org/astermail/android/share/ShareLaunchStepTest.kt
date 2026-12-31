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

package org.astermail.android.share

import org.junit.Assert.assertEquals
import org.junit.Test

class ShareLaunchStepTest {

    @Test
    fun `a share while signed out asks to sign in`() {
        assertEquals(
            share_launch_step.ask_to_sign_in,
            share_launch_step_for(has_share = true, is_signed_in = false, is_locked = false),
        )
    }

    @Test
    fun `a share while signed in opens the message`() {
        assertEquals(
            share_launch_step.open,
            share_launch_step_for(has_share = true, is_signed_in = true, is_locked = false),
        )
    }

    @Test
    fun `nothing happens without a share or behind the lock`() {
        assertEquals(
            share_launch_step.wait,
            share_launch_step_for(has_share = false, is_signed_in = false, is_locked = false),
        )
        assertEquals(
            share_launch_step.wait,
            share_launch_step_for(has_share = true, is_signed_in = true, is_locked = true),
        )
        assertEquals(
            share_launch_step.wait,
            share_launch_step_for(has_share = true, is_signed_in = false, is_locked = true),
        )
    }
}
