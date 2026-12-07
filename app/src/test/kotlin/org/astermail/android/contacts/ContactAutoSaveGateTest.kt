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

package org.astermail.android.contacts

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.contacts.CreateContactResponse
import org.astermail.android.api.preferences.UserPreferences
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContactAutoSaveGateTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: ContactsRepository
    private lateinit var vm: ContactsViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        repository = mockk(relaxed = true)
        coEvery { repository.list_group_memberships() } returns Result.success(emptyMap())
        coEvery { repository.search_contacts(any(), any(), any()) } returns Result.success(emptyList())
        coEvery { repository.create_contact(any()) } returns Result.success(mockk<CreateContactResponse>(relaxed = true))
        vm = ContactsViewModel(repository, mockk(relaxed = true))
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private val on = UserPreferences(auto_save_recent_recipients = true)
    private val off = UserPreferences(auto_save_recent_recipients = false)

    @Test
    fun `gate stays off when the setting is off`() {
        assertFalse(should_auto_save_contacts(off, preferences_authoritative = true, preferences_cached = false, preferences_locked = false))
    }

    @Test
    fun `gate stays off before preferences load`() {
        assertFalse(should_auto_save_contacts(null, preferences_authoritative = false, preferences_cached = false, preferences_locked = false))
    }

    @Test
    fun `gate stays off for fallback defaults that were never loaded`() {
        assertFalse(should_auto_save_contacts(UserPreferences(), preferences_authoritative = false, preferences_cached = false, preferences_locked = false))
    }

    @Test
    fun `gate stays off while preferences are locked`() {
        assertFalse(should_auto_save_contacts(UserPreferences(), preferences_authoritative = false, preferences_cached = true, preferences_locked = true))
    }

    @Test
    fun `gate turns on for a loaded setting that is on`() {
        assertTrue(should_auto_save_contacts(on, preferences_authoritative = true, preferences_cached = false, preferences_locked = false))
        assertTrue(should_auto_save_contacts(on, preferences_authoritative = false, preferences_cached = true, preferences_locked = false))
    }

    @Test
    fun `disabled auto save never looks up or creates a contact`() {
        vm.auto_save_recipients(listOf("spam@example.com"), own_addresses = emptySet(), enabled = false)

        coVerify(exactly = 0) { repository.search_contacts(any(), any(), any()) }
        coVerify(exactly = 0) { repository.create_contact(any()) }
    }

    @Test
    fun `enabled auto save creates a contact for a new recipient`() {
        vm.auto_save_recipients(listOf("friend@example.com"), own_addresses = setOf("me@astermail.org"), enabled = true)

        coVerify(timeout = 5_000, exactly = 1) {
            repository.create_contact(match { it.email == "friend@example.com" })
        }
    }

    @Test
    fun `enabled auto save skips own addresses`() {
        vm.auto_save_recipients(listOf("me@astermail.org"), own_addresses = setOf("me@astermail.org"), enabled = true)

        coVerify(exactly = 0) { repository.create_contact(any()) }
    }
}
