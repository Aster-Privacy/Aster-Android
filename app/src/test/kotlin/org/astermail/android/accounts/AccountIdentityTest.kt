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

import org.astermail.android.api.auth.UserInfo
import org.astermail.android.storage.StoredAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountIdentityTest {

    private val first = StoredAccount(
        id = "user-a",
        email = "first@astermail.org",
        display_name = "First Person",
        profile_color = "#111111",
        profile_picture = "https://example.invalid/a.png",
        added_at = 1L,
    )
    private val second = StoredAccount(
        id = "user-b",
        email = "second@astermail.org",
        display_name = "Second Person",
        profile_color = "#222222",
        profile_picture = null,
        added_at = 2L,
    )
    private val first_profile = UserInfo(
        user_id = "user-a",
        email = "first@astermail.org",
        display_name = "First Person",
        profile_color = "#111111",
        profile_picture = "https://example.invalid/a.png",
    )

    @Test
    fun menu_email_follows_the_switched_account_while_the_old_profile_is_still_loaded() {
        val email = current_account_email(
            profile_user_id = first_profile.user_id,
            profile_email = first_profile.email,
            accounts = listOf(first, second),
            current_account_id = second.id,
        )
        assertEquals("second@astermail.org", email)
    }

    @Test
    fun menu_email_uses_the_live_profile_once_it_matches_the_current_account() {
        val email = current_account_email(
            profile_user_id = "USER-B",
            profile_email = "renamed@astermail.org",
            accounts = listOf(first, second),
            current_account_id = second.id,
        )
        assertEquals("renamed@astermail.org", email)
    }

    @Test
    fun menu_email_falls_back_to_the_stored_account_without_a_profile() {
        val email = current_account_email(
            profile_user_id = null,
            profile_email = null,
            accounts = listOf(first, second),
            current_account_id = second.id,
        )
        assertEquals("second@astermail.org", email)
    }

    @Test
    fun identity_never_mixes_the_old_profile_with_the_new_account() {
        val identity = current_account_identity(first_profile, second)
        assertEquals("second@astermail.org", identity.email)
        assertEquals("Second Person", identity.display_name)
        assertEquals("#222222", identity.profile_color)
        assertNull(identity.profile_picture)
    }

    @Test
    fun identity_uses_the_live_profile_for_the_same_account() {
        val identity = current_account_identity(first_profile.copy(display_name = "New Name"), first)
        assertEquals("first@astermail.org", identity.email)
        assertEquals("New Name", identity.display_name)
        assertEquals("https://example.invalid/a.png", identity.profile_picture)
    }

    @Test
    fun profile_ownership_check_rejects_another_account() {
        assertFalse(profile_belongs_to_current_account("user-a", "user-b"))
        assertTrue(profile_belongs_to_current_account("user-b", "user-b"))
        assertTrue(profile_belongs_to_current_account("user-a", null))
    }
}
