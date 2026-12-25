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

package org.astermail.android.ui.contacts

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.mail.mail_link_requests
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ContactLinksTest {
    private val application: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tear_down() {
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    private val link = "https://garden.example/about"
    private val postal = ContactPostal(street = "1 Main St", city = "Dublin")

    @Test
    fun a_contact_link_shows_its_address_in_lockdown() {
        LockdownStore.set_enabled(application, true)
        open_contact_url(application, link)
        assertNull(shadowOf(application).nextStartedActivity)
        assertEquals(link, mail_link_requests.current.value?.link)
    }

    @Test
    fun a_contact_link_opens_outside_lockdown() {
        open_contact_url(application, link)
        assertEquals(link, shadowOf(application).nextStartedActivity.dataString)
        assertNull(mail_link_requests.current.value)
    }

    @Test
    fun a_postal_address_opens_maps_only_outside_lockdown() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        LockdownStore.set_enabled(application, true)
        open_contact_address(activity, postal)
        assertNull(shadowOf(activity).nextStartedActivity)
        LockdownStore.set_enabled(application, false)
        open_contact_address(activity, postal)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(build_contact_geo_uri(build_contact_map_query(postal)), started.dataString)
    }
}
