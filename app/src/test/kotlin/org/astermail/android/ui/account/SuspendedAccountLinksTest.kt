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

package org.astermail.android.ui.account

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.SITE_APPEAL_URL
import org.astermail.android.SITE_TERMS_URL
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.mail.mail_link_requests
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SuspendedAccountLinksTest {
    private val application: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tear_down() {
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    @Test
    fun the_terms_link_shows_its_address_in_lockdown() {
        LockdownStore.set_enabled(application, true)
        open_suspended_account_link(application, SITE_TERMS_URL)
        assertNull(shadowOf(application).nextStartedActivity)
        assertEquals(SITE_TERMS_URL, mail_link_requests.current.value?.link)
    }

    @Test
    fun the_terms_link_opens_outside_lockdown() {
        open_suspended_account_link(application, SITE_TERMS_URL)
        assertEquals(SITE_TERMS_URL, shadowOf(application).nextStartedActivity.dataString)
        assertNull(mail_link_requests.current.value)
    }

    @Test
    fun the_appeal_link_shows_its_address_in_lockdown() {
        LockdownStore.set_enabled(application, true)
        open_suspended_account_link(application, "$SITE_APPEAL_URL?source=app")
        assertNull(shadowOf(application).nextStartedActivity)
        assertEquals("$SITE_APPEAL_URL?source=app", mail_link_requests.current.value?.link)
    }

    @Test
    fun the_appeal_link_opens_outside_lockdown() {
        open_suspended_account_link(application, "$SITE_APPEAL_URL?source=app")
        assertEquals("$SITE_APPEAL_URL?source=app", shadowOf(application).nextStartedActivity.dataString)
        assertNull(mail_link_requests.current.value)
    }
}
