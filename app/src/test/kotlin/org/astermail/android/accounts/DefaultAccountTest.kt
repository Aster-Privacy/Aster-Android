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

package org.astermail.android.accounts

import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.StoredAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultAccountTest {

    private val first = StoredAccount(id = "first", email = "first@example.test", added_at = 10L)
    private val second = StoredAccount(id = "second", email = "second@example.test", added_at = 20L)
    private val accounts = listOf(second, first)

    @Test
    fun badge_is_hidden_when_no_default_is_set() {
        assertNull(default_badge_account_id(accounts, null))
    }

    @Test
    fun badge_follows_the_explicit_default() {
        assertEquals("second", default_badge_account_id(accounts, "second"))
    }

    @Test
    fun badge_is_hidden_when_the_explicit_default_was_removed() {
        assertNull(default_badge_account_id(accounts, "gone"))
    }

    @Test
    fun unbadged_oldest_account_matches_cold_start_opening_the_last_used_account() {
        val badge = default_badge_account_id(accounts, null)
        assertNull(badge)
        assertNull(cold_start_account_id(null, "second", accounts.map { it.id }))
        assertTrue(accounts.all { it.id != badge })
    }

    @Test
    fun badge_is_empty_without_accounts() {
        assertNull(default_badge_account_id(emptyList(), "second"))
    }

    @Test
    fun cold_start_keeps_the_last_used_account_when_no_default_is_set() {
        assertNull(cold_start_account_id(null, "second", listOf("first", "second")))
    }

    @Test
    fun cold_start_opens_the_explicit_default() {
        assertEquals("first", cold_start_account_id("first", "second", listOf("first", "second")))
    }

    @Test
    fun cold_start_does_nothing_when_the_default_is_already_open() {
        assertNull(cold_start_account_id("first", "first", listOf("first", "second")))
    }

    @Test
    fun cold_start_ignores_a_removed_default() {
        assertNull(cold_start_account_id("gone", "second", listOf("first", "second")))
    }

    @Test
    fun account_store_keeps_the_default_across_updates_and_clears_it_on_removal() {
        val store = AccountStore(null)
        store.add_or_update(first)
        store.add_or_update(second)
        assertNull(store.get_default_id())

        store.set_default("first")
        store.add_or_update(second.copy(display_name = "Second"))
        assertEquals("first", store.get_default_id())

        store.remove("first")
        assertNull(store.get_default_id())
    }
}
