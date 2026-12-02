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
package org.astermail.android.notifications

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSwitchNotificationsTest {

    private val stored = linkedMapOf<String, Any>(
        "cached_unread_count" to 12,
        "cached_notifiable_count" to 9,
        "baseline_ms" to 1_700_000_000_000L,
        "notified_item_ids" to "a,b",
    )

    private fun fake_context(): Context {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.contains(any()) } answers { stored.containsKey(firstArg()) }
        every { prefs.edit() } answers {
            val editor = mockk<SharedPreferences.Editor>(relaxed = true)
            val removed = mutableListOf<String>()
            every { editor.remove(any()) } answers { removed.add(firstArg()); editor }
            every { editor.apply() } answers { removed.forEach { stored.remove(it) } }
            every { editor.commit() } answers { removed.forEach { stored.remove(it) }; true }
            editor
        }
        val context = mockk<Context>(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns prefs
        return context
    }

    @Test
    fun switching_accounts_drops_the_previous_accounts_poll_baseline() {
        val context = fake_context()
        assertTrue(stored.containsKey("cached_unread_count"))
        AccountSwitchNotifications.reset_for_new_account(context)
        assertFalse(stored.containsKey("cached_unread_count"))
        assertFalse(stored.containsKey("cached_notifiable_count"))
        assertFalse(stored.containsKey("baseline_ms"))
    }
}
