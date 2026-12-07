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
package org.astermail.android

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class compose_launch_flags_test {

    @Test
    fun separate_window_requests_a_new_document() {
        assertEquals(Intent.FLAG_ACTIVITY_NEW_DOCUMENT, compose_launch_flags(true, true))
        assertEquals(Intent.FLAG_ACTIVITY_NEW_DOCUMENT, compose_launch_flags(true, false))
    }

    @Test
    fun single_window_never_requests_a_new_document() {
        assertEquals(0, compose_launch_flags(false, true) and Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        assertEquals(0, compose_launch_flags(false, false) and Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
    }

    @Test
    fun single_window_reuses_one_compose_screen() {
        assertTrue(compose_launch_flags(false, true) and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(compose_launch_flags(false, false) and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
    }

    @Test
    fun single_window_from_a_non_activity_context_joins_the_app_task() {
        assertTrue(compose_launch_flags(false, false) and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(0, compose_launch_flags(false, true) and Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
