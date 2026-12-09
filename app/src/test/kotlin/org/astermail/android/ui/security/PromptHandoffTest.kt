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
package org.astermail.android.ui.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptHandoffTest {

    @Test
    fun enrollment_waits_for_the_sheet_to_hand_focus_back() {
        assertTrue(prompt_handoff_should_wait(prompt_attached = false, window_focused = false, wait_for_focus = true, steps = 0, finishing = false))
        assertFalse(prompt_handoff_should_wait(prompt_attached = false, window_focused = true, wait_for_focus = true, steps = 0, finishing = false))
    }

    @Test
    fun callers_that_do_not_ask_for_focus_keep_the_old_behavior() {
        assertFalse(prompt_handoff_should_wait(prompt_attached = false, window_focused = false, wait_for_focus = false, steps = 0, finishing = false))
        assertTrue(prompt_handoff_should_wait(prompt_attached = true, window_focused = true, wait_for_focus = false, steps = 0, finishing = false))
    }

    @Test
    fun the_wait_is_bounded() {
        assertFalse(prompt_handoff_should_wait(prompt_attached = true, window_focused = false, wait_for_focus = true, steps = PROMPT_HANDOFF_MAX_STEPS, finishing = false))
        assertFalse(prompt_handoff_should_wait(prompt_attached = true, window_focused = false, wait_for_focus = true, steps = 0, finishing = true))
    }
}
