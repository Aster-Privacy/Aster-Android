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

package org.astermail.android.mail

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.astermail.android.api.network.low_network_state
import org.astermail.android.security.LockdownStore
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SenderLookupSettingsTest {

    private var lockdown_enabled = false
    private var cached_preferences: String? = "{}"

    @Before
    fun setup() {
        low_network_state.reset()
        mockkObject(LockdownStore)
        every { LockdownStore.is_enabled(any()) } answers { lockdown_enabled }
    }

    @After
    fun teardown() {
        unmockkObject(LockdownStore)
        low_network_state.reset()
    }

    private fun settings(): SenderLookupSettings {
        val session_key_store = mockk<SessionKeyStore>()
        every { session_key_store.get_user_id() } returns "user_1"
        val preferences_cache = mockk<PreferencesCacheStore>()
        every { preferences_cache.read("user_1") } answers { cached_preferences }
        return SenderLookupSettings(
            mockk<Context>(relaxed = true),
            session_key_store,
            mockk<AccountStore>(relaxed = true),
            preferences_cache,
        )
    }

    @Test
    fun `lookups are allowed with the default settings`() {
        assertEquals(true, settings().lookups_allowed())
    }

    @Test
    fun `lookups stop when profile pictures are hidden`() {
        cached_preferences = "{\"show_profile_pictures\":false}"
        assertEquals(false, settings().lookups_allowed())
    }

    @Test
    fun `lookups stop in lockdown mode`() {
        lockdown_enabled = true
        assertEquals(false, settings().lookups_allowed())
    }

    @Test
    fun `lookups stop in low network mode`() {
        low_network_state.set_preference(true)
        assertEquals(false, settings().lookups_allowed())
    }

    @Test
    fun `the answer is unknown until preferences are cached`() {
        cached_preferences = null
        assertNull(settings().lookups_allowed())
    }
}
