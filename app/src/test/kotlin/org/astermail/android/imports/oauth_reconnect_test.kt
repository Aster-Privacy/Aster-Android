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

package org.astermail.android.imports

import org.astermail.android.api.external_accounts.ExternalAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class oauth_reconnect_test {
    private fun account(
        token: String,
        provider: String?,
        updated_at: String,
        needs_reauth: Boolean = false,
        last_sync_at: String? = null,
    ) = ExternalAccount(
        account_token = token,
        oauth_provider = provider,
        updated_at = updated_at,
        needs_reauth = needs_reauth,
        last_sync_at = last_sync_at,
    )

    @Test
    fun finds_the_existing_account_that_was_signed_in_again() {
        val before = listOf(account("t1", "microsoft", "a"), account("t2", "yahoo", "a"))
        val after = listOf(account("t1", "microsoft", "b"), account("t2", "yahoo", "b"))
        assertEquals("t1", reauthorized_account(before, after, "microsoft")?.account_token)
    }

    @Test
    fun ignores_unchanged_new_and_still_broken_accounts() {
        val before = listOf(account("t1", "microsoft", "a"), account("t2", "microsoft", "a", true))
        val after = listOf(
            account("t1", "microsoft", "a"),
            account("t2", "microsoft", "b", true),
            account("t3", "microsoft", "b"),
        )
        assertNull(reauthorized_account(before, after, "microsoft"))
    }

    @Test
    fun ignores_an_account_that_only_finished_a_background_sync() {
        val before = listOf(account("t1", "microsoft", "a", last_sync_at = "a"))
        val after = listOf(account("t1", "microsoft", "b", last_sync_at = "b"))
        assertNull(reauthorized_account(before, after, "microsoft"))
    }

    @Test
    fun accepts_an_account_whose_sign_in_was_repaired() {
        val before = listOf(account("t1", "microsoft", "a", true, "a"))
        val after = listOf(account("t1", "microsoft", "b", false, "b"))
        assertEquals("t1", reauthorized_account(before, after, "microsoft")?.account_token)
    }
}
