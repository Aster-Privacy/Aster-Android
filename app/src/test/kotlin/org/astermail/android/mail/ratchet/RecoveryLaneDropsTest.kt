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

package org.astermail.android.mail.ratchet

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecoveryLaneDropsTest {
    @Before
    fun setup() {
        RecoveryLaneDrops.clear()
    }

    @After
    fun teardown() {
        RecoveryLaneDrops.clear()
    }

    @Test
    fun `compose recipients match a noted drop regardless of case or display name`() {
        RecoveryLaneDrops.note_drop("Bob@Example.org")

        val shown = RecoveryLaneDrops.dropped_among(
            listOf("Bob Smith <bob@example.org>", "carol@example.org", "BOB@example.org"),
            RecoveryLaneDrops.drops.value,
        )

        assertEquals(listOf("bob@example.org"), shown)
    }

    @Test
    fun `a returning key clears only a drop whose notice was shown`() {
        RecoveryLaneDrops.note_drop("bob@example.org")
        RecoveryLaneDrops.note_key_present("bob@example.org")
        assertTrue(RecoveryLaneDrops.is_dropped("bob@example.org"))

        RecoveryLaneDrops.mark_shown(listOf("bob@example.org"))
        RecoveryLaneDrops.note_drop("bob@example.org")
        RecoveryLaneDrops.note_key_present("bob@example.org")
        assertFalse(RecoveryLaneDrops.is_dropped("bob@example.org"))
    }

    @Test
    fun `dismissing removes the notice`() {
        RecoveryLaneDrops.note_drop("bob@example.org")
        RecoveryLaneDrops.dismiss("BOB@example.org")

        assertFalse(RecoveryLaneDrops.is_dropped("bob@example.org"))
        assertTrue(RecoveryLaneDrops.dropped_among(listOf("bob@example.org"), RecoveryLaneDrops.drops.value).isEmpty())
    }
}
