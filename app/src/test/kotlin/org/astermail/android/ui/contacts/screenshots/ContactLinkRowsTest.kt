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

package org.astermail.android.ui.contacts.screenshots

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.EntryPoints
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.contacts.ContactsUiState
import org.astermail.android.contacts.ContactsViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.safety.SafetyNumberRepository
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.ContactDetailScreen
import org.astermail.android.ui.mail.mail_link_requests
import org.astermail.android.ui.safety.SafetyNumberDeps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class ContactLinkRowsTest {
    private val application: Application = ApplicationProvider.getApplicationContext()
    private val link = "https://garden.example/about"
    private val postal_text = "1 Main St\nDublin"

    @get:Rule(order = 0)
    val register_activity = object : ExternalResource() {
        override fun before() {
            val name = ComponentName(application, ComponentActivity::class.java)
            val packages = shadowOf(application.packageManager)
            packages.addActivityIfNotPresent(name)
            packages.addIntentFilterForActivity(
                name,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    @Before
    fun provide_safety_numbers() {
        val repository = mockk<SafetyNumberRepository>(relaxed = true)
        every { repository.revision } returns MutableStateFlow(0L)
        val deps = mockk<SafetyNumberDeps>()
        every { deps.safety_number_repository() } returns repository
        mockkStatic(EntryPoints::class)
        every { EntryPoints.get(any(), SafetyNumberDeps::class.java) } returns deps
    }

    @After
    fun tear_down() {
        unmockkStatic(EntryPoints::class)
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    private fun show(lockdown: Boolean) {
        LockdownStore.set_enabled(application, lockdown)
        val contact = Contact(
            id = "c1",
            name = "Avery Stone",
            email = "avery@example.org",
            address = "1 Main St",
            city = "Dublin",
            website = link,
        )
        val state = MutableStateFlow(
            ContactsUiState(
                contacts = listOf(contact),
                selected_contact = contact,
                contacts_loaded = true,
                contacts_settled = true,
            ),
        )
        val vm = mockk<ContactsViewModel>(relaxed = true).also { every { it.state } returns state }
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                ContactDetailScreen(contact_id = "c1", on_back = {}, on_edit = {}, vm = vm)
            }
        }
        compose_rule.waitForIdle()
        shadowOf(application).clearNextStartedActivities()
    }

    @Test
    fun the_postal_address_is_plain_text_in_lockdown() {
        show(lockdown = true)
        compose_rule.onNodeWithText(postal_text).performScrollTo().assertIsDisplayed().assertHasNoClickAction()
    }

    @Test
    fun the_website_row_shows_its_address_in_lockdown() {
        show(lockdown = true)
        compose_rule.onNodeWithText(link).performScrollTo().performClick()
        compose_rule.waitForIdle()
        assertNull(shadowOf(application).nextStartedActivity)
        assertEquals(link, mail_link_requests.current.value?.link)
    }

    @Test
    fun both_rows_open_outside_lockdown() {
        show(lockdown = false)
        compose_rule.onNodeWithText(postal_text).performScrollTo().assertHasClickAction().performClick()
        compose_rule.waitForIdle()
        assertEquals("geo", shadowOf(application).nextStartedActivity.data?.scheme)
        compose_rule.onNodeWithText(link).performScrollTo().performClick()
        compose_rule.waitForIdle()
        assertEquals(link, shadowOf(application).nextStartedActivity.dataString)
        assertNull(mail_link_requests.current.value)
    }
}
