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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        every { prefs.getBoolean(any(), any()) } answers { stored[firstArg<String>()] as? Boolean ?: secondArg() }
        every { prefs.getString(any(), any()) } answers { stored[firstArg<String>()] as? String ?: secondArg() }
        every { prefs.contains(any()) } answers { stored.containsKey(firstArg()) }
        every { prefs.edit() } answers {
            val editor = mockk<SharedPreferences.Editor>(relaxed = true)
            val removed = mutableListOf<String>()
            every { editor.putBoolean(any(), any()) } answers { stored[firstArg()] = secondArg<Boolean>(); editor }
            every { editor.putString(any(), any()) } answers { stored[firstArg()] = secondArg<String>(); editor }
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

    @Test
    fun protected_folders_are_known_only_to_the_account_that_loaded_them() {
        val context = fake_context()
        MailPollingWorker.set_protected_folder_tokens(context, "account-a", listOf("locked"))

        assertEquals(setOf("locked"), MailPollingWorker.stored_protected_folder_tokens(context, "account-a"))
        assertNull(MailPollingWorker.stored_protected_folder_tokens(context, "account-b"))
        assertNull(MailPollingWorker.stored_protected_folder_tokens(context, ""))
    }

    @Test
    fun a_protected_folder_list_without_an_account_is_not_used() {
        val context = fake_context()
        stored["protected_folder_tokens_known"] = true

        assertNull(MailPollingWorker.stored_protected_folder_tokens(context, "account-a"))
    }
}
