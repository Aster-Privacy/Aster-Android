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

package org.astermail.android.crypto.storage_rotation

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedSweepEntryTest {

    private val entries = mutableMapOf<String, String>()

    private val prefs: SharedPreferences = mockk {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            entries[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            entries.remove(firstArg<String>())
            editor
        }
        every { edit() } returns editor
        every { all } answers { entries.toMutableMap() }
    }

    @Test
    fun a_saved_blocked_sweep_is_found_until_it_is_cleared() {
        val store = blocked_sweep_store(prefs, "user1")
        assertFalse(has_blocked_sweep_entry(prefs))

        store.save(ResealProgress("marker"))
        assertTrue(has_blocked_sweep_entry(prefs))

        store.clear()
        assertFalse(has_blocked_sweep_entry(prefs))
    }
}
