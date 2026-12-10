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

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.StoredAccount
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DefaultAccountTest {

    private val first = StoredAccount(id = "first", email = "first@example.test", added_at = 10L)
    private val second = StoredAccount(id = "second", email = "second@example.test", added_at = 20L)
    private val third = StoredAccount(id = "third", email = "third@example.test", added_at = 30L)
    private val accounts = listOf(second, third, first)

    @After
    fun tear_down() {
        unmockkAll()
    }

    @Test
    fun default_is_the_earliest_added_account() {
        assertEquals("first", default_account_id(accounts) { true })
    }

    @Test
    fun default_moves_to_the_next_earliest_when_the_first_is_signed_out() {
        assertEquals("second", default_account_id(accounts) { it.id != "first" })
    }

    @Test
    fun default_uses_list_order_when_accounts_were_added_at_the_same_time() {
        val a = StoredAccount(id = "a", email = "a@example.test", added_at = 5L)
        val b = StoredAccount(id = "b", email = "b@example.test", added_at = 5L)
        assertEquals("b", default_account_id(listOf(b, a)) { true })
    }

    @Test
    fun default_is_empty_without_signed_in_accounts() {
        assertNull(default_account_id(accounts) { false })
        assertNull(default_account_id(emptyList()) { true })
    }

    @Test
    fun default_moves_to_the_next_earliest_when_the_first_is_removed() {
        val store = AccountStore(null)
        store.add_or_update(first)
        store.add_or_update(second)
        store.add_or_update(third)
        assertEquals("first", default_account_id(store.get_all()) { true })

        store.remove("first")

        assertEquals("second", default_account_id(store.get_all()) { true })
    }

    @Test
    fun cold_start_opens_the_default_when_another_account_was_last_used() {
        assertEquals("first", cold_start_account_id(default_account_id(accounts) { true }, "third"))
    }

    @Test
    fun cold_start_does_nothing_when_the_default_is_already_open() {
        assertNull(cold_start_account_id("first", "first"))
    }

    @Test
    fun cold_start_does_nothing_without_a_default() {
        assertNull(cold_start_account_id(null, "second"))
    }

    @Test
    fun stored_explicit_default_from_an_earlier_build_is_ignored() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("test_accounts_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().putString(
            "accounts_data",
            """{"accounts":[""" +
                """{"id":"first","email":"first@example.test","added_at":10},""" +
                """{"id":"second","email":"second@example.test","added_at":20}],""" +
                """"current_account_id":"second","default_account_id":"second"}""",
        ).commit()
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns prefs

        val store = AccountStore(context)

        assertEquals(listOf("first", "second"), store.get_all().map { it.id })
        assertEquals("second", store.get_current_id())
        val default_id = default_account_id(store.get_all()) { true }
        assertEquals("first", default_id)
        assertEquals("first", cold_start_account_id(default_id, store.get_current_id()))
    }
}
