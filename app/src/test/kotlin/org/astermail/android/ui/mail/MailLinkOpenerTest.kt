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

package org.astermail.android.ui.mail

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.MainActivity
import org.astermail.android.security.LockdownStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MailLinkOpenerTest {
    private val application: Application = ApplicationProvider.getApplicationContext()
    private val link = "https://shop.example/page"

    @After
    fun tear_down() {
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    @Test
    fun web_links_can_only_be_copied_in_lockdown() {
        for (warn in listOf(true, false)) {
            assertEquals(MailLinkAction.copy_only, mail_link_action_for(link, lockdown = true, warn = warn))
            assertEquals(MailLinkAction.copy_only, mail_link_action_for("HTTP://shop.example", lockdown = true, warn = warn))
        }
    }

    @Test
    fun links_open_or_ask_first_outside_lockdown() {
        assertEquals(MailLinkAction.open, mail_link_action_for(link, lockdown = false, warn = false))
        assertEquals(MailLinkAction.confirm, mail_link_action_for(link, lockdown = false, warn = true))
        assertEquals(MailLinkAction.open, mail_link_action_for("tel:+15550100", lockdown = false, warn = false))
    }

    @Test
    fun other_schemes_do_not_open() {
        for (other in listOf("javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/a", "shop.example")) {
            assertEquals(other, MailLinkAction.refuse, mail_link_action_for(other, lockdown = false, warn = false))
        }
    }

    @Test
    fun launching_starts_the_browser_only_outside_lockdown() {
        LockdownStore.set_enabled(application, true)
        assertFalse(launch_mail_link(application, link))
        assertNull(shadowOf(application).nextStartedActivity)
        LockdownStore.set_enabled(application, false)
        assertTrue(launch_mail_link(application, link))
        val started = shadowOf(application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(link, started.dataString)
    }

    @Test
    fun a_family_invite_opens_inside_the_app() {
        val invite = "https://app.astermail.org/join/family?token=" + "a".repeat(24)
        for (lockdown in listOf(true, false)) {
            assertEquals(MailLinkAction.open_in_app, mail_link_action_for(invite, lockdown, warn = true))
        }
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(launch_mail_link(activity, invite))
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals(invite, started.dataString)
        assertEquals(
            MailLinkAction.copy_only,
            mail_link_action_for("https://app.astermail.org/join/other", lockdown = true, warn = true),
        )
    }

    @Test
    fun each_request_reports_one_result() {
        val results = mutableListOf<String>()
        mail_link_requests.open(link) { results += "first $it" }
        mail_link_requests.open(link) { results += "second $it" }
        val request = mail_link_requests.current.value!!
        mail_link_requests.finish(request, MailLinkResult.opened)
        mail_link_requests.finish(request, MailLinkResult.failed)
        assertEquals(listOf("first closed", "second opened"), results)
        assertNull(mail_link_requests.current.value)
    }

    @Test
    fun mail_screens_open_links_through_the_shared_function() {
        for (name in listOf("mail_detail_screen", "invite_card", "mailing_lists_screen", "order_details_card")) {
            val source = File("src/main/kotlin/org/astermail/android/ui/mail/$name.kt").readText()
            assertTrue(name, "open_mail_link(" in source)
        }
    }
}
