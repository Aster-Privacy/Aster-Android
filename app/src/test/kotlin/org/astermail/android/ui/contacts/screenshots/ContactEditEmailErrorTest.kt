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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.contacts.ContactsUiState
import org.astermail.android.contacts.ContactsViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.reset_app_toast
import org.astermail.android.ui.contacts.ContactEditScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Before
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContactEditEmailErrorTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val info = ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = app.packageName
            }
            shadowOf(app.packageManager).addOrUpdateActivity(info)
        }
    }

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    @Before
    fun reset_toast() {
        reset_app_toast()
    }

    @Test
    fun `saving with a mistyped email says what is wrong`() {
        app_toast.dismiss()
        val model = mockk<ContactsViewModel>(relaxed = true)
        every { model.state } returns MutableStateFlow(ContactsUiState())
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                ContactEditScreen(contact_id = null, on_back = {}, on_saved = {}, vm = model)
            }
        }
        rule.onAllNodes(hasSetTextAction())[2].performTextInput("robin@")
        rule.onNodeWithText(text(R.string.save)).performClick()
        rule.waitForIdle()
        assertEquals(text(R.string.error_invalid_email), app_toast.state.value?.message)
        verify(exactly = 0) { model.save_contact(any(), any()) }
        app_toast.dismiss()
    }
}
