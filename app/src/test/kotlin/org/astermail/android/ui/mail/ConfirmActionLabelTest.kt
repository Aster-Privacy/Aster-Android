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

import org.astermail.android.R
import org.astermail.android.design.components.DialogConfirmStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfirmActionLabelTest {

    @Test
    fun `the confirm button names what it does`() {
        assertEquals(R.string.swipe_archive, confirm_action_label("archive"))
        assertEquals(R.string.report_spam, confirm_action_label("spam"))
        assertEquals(R.string.swipe_delete, confirm_action_label("delete"))
        assertEquals(R.string.swipe_delete, confirm_action_label("trash"))
        assertEquals(R.string.swipe_delete_forever, confirm_action_label("delete_permanent"))
        assertEquals(DialogConfirmStyle.primary, confirm_action_style("archive"))
        assertEquals(DialogConfirmStyle.destructive, confirm_action_style("spam"))
        assertEquals(DialogConfirmStyle.destructive, confirm_action_style("delete_permanent"))
    }
}
