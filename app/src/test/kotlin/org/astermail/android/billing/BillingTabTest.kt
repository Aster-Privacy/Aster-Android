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

package org.astermail.android.billing

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.mail.mail_link_requests
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BillingTabTest {
    private val application: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tear_down() {
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    private val links = listOf(
        "https://checkout.example/session",
        "https://play.google.com/store/account/subscriptions",
    )

    @Test
    fun billing_pages_show_their_address_in_lockdown() {
        LockdownStore.set_enabled(application, true)
        for (link in links) {
            assertFalse(link, open_billing_tab(application, link))
            assertNull(link, shadowOf(application).nextStartedActivity)
            assertEquals(link, mail_link_requests.current.value?.link)
        }
    }

    @Test
    fun billing_pages_open_outside_lockdown() {
        for (link in links) {
            assertTrue(link, open_billing_tab(application, link))
            val started = shadowOf(application).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(link, started.dataString)
        }
        assertNull(mail_link_requests.current.value)
    }
}
