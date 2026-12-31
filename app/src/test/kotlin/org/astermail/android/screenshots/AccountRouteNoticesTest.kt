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

package org.astermail.android.screenshots

import android.app.Application
import org.astermail.android.account_limit_notice
import org.astermail.android.session_expired_email
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccountRouteNoticesTest {

    private val resources get() = RuntimeEnvironment.getApplication().resources

    @Test
    fun `a full plan says how many accounts it allows`() {
        assertEquals(
            "Your plan allows up to 3 signed-in accounts. Upgrade to add more.",
            account_limit_notice(resources, can_add_more = false, max_accounts = 3),
        )
        assertEquals(
            "Your plan allows up to 1 signed-in account. Upgrade to add more.",
            account_limit_notice(resources, can_add_more = false, max_accounts = 1),
        )
    }

    @Test
    fun `a plan with room says nothing`() {
        assertNull(account_limit_notice(resources, can_add_more = true, max_accounts = 3))
    }

    @Test
    fun `an ended session goes back to the same saved account`() {
        assertEquals(
            "jane@aster.me",
            session_expired_email("Jane@aster.me", listOf("sam@aster.me", "jane@aster.me")),
        )
    }

    @Test
    fun `an ended session falls back to the only saved account`() {
        assertEquals("sam@aster.me", session_expired_email(null, listOf("sam@aster.me")))
        assertNull(session_expired_email(null, listOf("sam@aster.me", "jane@aster.me")))
        assertNull(session_expired_email("jane@aster.me", emptyList()))
    }
}
