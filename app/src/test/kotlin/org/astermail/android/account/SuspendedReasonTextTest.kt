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

package org.astermail.android.account

import org.astermail.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SuspendedReasonTextTest {

    @Test
    fun `each known category has its own text`() {
        assertEquals(
            listOf(
                R.string.suspended_reason_bulk_email,
                R.string.suspended_reason_impersonation,
                R.string.suspended_reason_too_many_accounts,
            ),
            listOf("bulk_email", "impersonation", "too_many_accounts")
                .map(SuspendedAccountViewModel::reason_text),
        )
    }

    @Test
    fun `a missing or unfamiliar category shows no reason`() {
        assertNull(SuspendedAccountViewModel.reason_text(null))
        assertNull(SuspendedAccountViewModel.reason_text("something_new"))
    }
}
