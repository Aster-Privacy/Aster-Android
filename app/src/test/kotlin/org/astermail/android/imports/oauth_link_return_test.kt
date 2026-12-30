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

package org.astermail.android.imports

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.api.external_accounts.ExternalAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class oauth_link_return_test {
    private val link_state = "ab".repeat(32)

    private fun link(expires_at: Long = Long.MAX_VALUE, token: String = "new") =
        pending_oauth_link(link_state, "yahoo", token, expires_at)

    @Test
    fun reads_a_code_or_a_reason_from_the_return_link() {
        assertEquals(
            oauth_return(link_state, code = "a/b+c"),
            parse_oauth_return("aster://oauth/callback?state=$link_state&code=a%2Fb%2Bc"),
        )
        assertEquals(
            oauth_return(link_state, error = "provider_denied"),
            parse_oauth_return("aster://oauth/callback?state=$link_state&error=provider_denied"),
        )
        assertEquals("unknown", parse_oauth_return("aster://oauth/callback?state=$link_state&error=%3Cb%3E")?.error)
    }

    @Test
    fun refuses_links_that_are_not_a_sign_in_result() {
        listOf(
            null,
            "",
            "https://oauth/callback?state=$link_state&code=x",
            "aster://oauth/callback/more?state=$link_state&code=x",
            "aster://oauth.example.com/callback?state=$link_state&code=x",
            "aster://oauth/callback?state=short&code=x",
            "aster://oauth/callback?state=$link_state",
            "aster://oauth/callback?state=$link_state&code=%ZZ",
            "aster://oauth/callback?state=$link_state&code=" + "x".repeat(2049),
        ).forEach { assertNull(it, parse_oauth_return(it)) }
    }

    @Test
    fun reads_the_state_the_server_issued() {
        assertEquals(link_state, oauth_state_of("https://api.login.yahoo.com/oauth2/request_auth?client_id=a&state=$link_state"))
        assertNull(oauth_state_of("https://api.login.yahoo.com/oauth2/request_auth?client_id=a"))
    }

    @Test
    fun only_a_sign_in_this_app_started_is_accepted_and_only_once() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        PendingOAuthLinks(app).expect(link())
        val restarted = PendingOAuthLinks(app)
        assertNull(restarted.take("cd".repeat(32)))
        assertEquals(link(), restarted.take(link_state))
        assertNull(restarted.take(link_state))
    }

    @Test
    fun an_old_sign_in_is_expired() {
        assertTrue(link(expires_at = 10).is_expired(now = 10))
        assertFalse(link(expires_at = 11).is_expired(now = 10))
    }

    @Test
    fun finds_the_account_the_sign_in_added_or_repaired() {
        val old = ExternalAccount(account_token = "old", oauth_provider = "yahoo", updated_at = "b")
        val added = ExternalAccount(account_token = "new", oauth_provider = "yahoo", updated_at = "a")
        val other = ExternalAccount(account_token = "other", oauth_provider = "microsoft", updated_at = "c")
        assertEquals("new", linked_account(listOf(other, old, added), link())?.account_token)
        assertEquals("old", linked_account(listOf(other, old), link())?.account_token)
        assertNull(linked_account(listOf(other), link()))
    }

    @Test
    fun every_reason_has_its_own_message() {
        assertEquals(ExternalAccountsError.OAUTH_DENIED, oauth_failure_for("provider_denied"))
        assertEquals(ExternalAccountsError.OAUTH_EXPIRED, oauth_failure_for("expired_state"))
        assertEquals(ExternalAccountsError.OAUTH_EXPIRED, oauth_failure_for("invalid_state"))
        assertEquals(ExternalAccountsError.OAUTH_LIMIT, oauth_failure_for("external_account_limit"))
        assertEquals(ExternalAccountsError.OAUTH_NOT_CONNECTED, oauth_failure_for("token_exchange_failed"))
        assertEquals(ExternalAccountsError.OAUTH_NOT_CONNECTED, oauth_failure_for(null))
    }
}
