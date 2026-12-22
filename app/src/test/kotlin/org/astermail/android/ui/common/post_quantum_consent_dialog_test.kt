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

import org.junit.Assert.assertEquals
import org.junit.Test

class post_quantum_consent_dialog_test {
    @Test
    fun `every recipient covered by the consent is named once`() {
        val groups = group_post_quantum_consent(
            missing = listOf("a@astermail.org", "B@astermail.org", "c@astermail.org"),
            downgraded = listOf("b@astermail.org"),
            unverified = listOf("c@astermail.org"),
        )

        assertEquals(
            post_quantum_consent_groups(
                downgraded = listOf("b@astermail.org"),
                unverified = listOf("c@astermail.org"),
                unavailable = listOf("a@astermail.org"),
            ),
            groups,
        )
    }

    @Test
    fun `a single group is named as before`() {
        val named = listOf("a@astermail.org", "b@astermail.org")

        assertEquals(named, group_post_quantum_consent(named, emptyList(), emptyList()).unavailable)
        assertEquals(emptyList<String>(), group_post_quantum_consent(named, named, emptyList()).unavailable)
        assertEquals(emptyList<String>(), group_post_quantum_consent(named, emptyList(), named).unavailable)
    }
}
