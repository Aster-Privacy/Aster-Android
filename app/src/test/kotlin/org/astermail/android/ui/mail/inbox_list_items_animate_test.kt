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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxListItemsAnimateTest {
    @Test
    fun animates_when_scope_is_settled() {
        assertTrue(inbox_list_items_animate("newest|inbox|primary", "newest|inbox|primary", false))
    }

    @Test
    fun holds_animation_right_after_a_category_switch() {
        assertFalse(inbox_list_items_animate("newest|inbox|social", "newest|inbox|primary", false))
    }

    @Test
    fun holds_animation_while_the_scroll_reset_is_pending() {
        assertFalse(inbox_list_items_animate("newest|inbox|social", "newest|inbox|social", true))
    }
}
