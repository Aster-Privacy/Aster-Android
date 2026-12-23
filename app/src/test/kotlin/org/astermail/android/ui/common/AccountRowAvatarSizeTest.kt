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

package org.astermail.android.ui.common

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountRowAvatarSizeTest {
    @Test
    fun picture_without_ring_matches_ringed_outer_size() {
        val ringed_outer = account_row_avatar_size(true) + (plan_ring_stroke + plan_ring_gap) * 2
        assertEquals(ringed_outer, account_row_avatar_size(false))
    }

    @Test
    fun ringed_picture_keeps_its_size() {
        assertEquals(32.dp, account_row_avatar_size(true))
    }
}
