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
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.EntryPoints
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.contacts.ContactsUiState
import org.astermail.android.contacts.ContactsViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.ContactDetailScreen
import org.astermail.android.mail.safety.SafetyNumberRepository
import org.astermail.android.ui.contacts.ContactEditScreen
import org.astermail.android.ui.safety.SafetyNumberDeps
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class ContactPronounsScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val register_activity = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val name = ComponentName(app, ComponentActivity::class.java)
            val packages = Shadows.shadowOf(app.packageManager)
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
        every { repository.read_state(any()) } returns null
        val deps = mockk<SafetyNumberDeps>()
        every { deps.safety_number_repository() } returns repository
        every { deps.mail_repository() } returns mockk(relaxed = true)
        mockkStatic(EntryPoints::class)
        every { EntryPoints.get(any(), SafetyNumberDeps::class.java) } returns deps
    }

    @After
    fun release() = unmockkStatic(EntryPoints::class)

    private val long_value = "they/them with family, she/her at work, and any pronouns with close friends"

    private fun contact(pronouns: String) = Contact(
        id = "c1",
        name = "Avery Stone",
        email = "avery@example.org",
        phone = "+1 555 0100",
        company = "Garden Club",
        title = "Organizer",
        pronouns = pronouns,
    )

    private fun view_model(contact: Contact): ContactsViewModel {
        val state = MutableStateFlow(
            ContactsUiState(
                contacts = listOf(contact),
                selected_contact = contact,
                contacts_loaded = true,
                contacts_settled = true,
            ),
        )
        return mockk<ContactsViewModel>(relaxed = true).also { every { it.state } returns state }
    }

    private fun show(rtl: Boolean, content: @Composable () -> Unit) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    content = content,
                )
            }
        }
        compose_rule.waitForIdle()
    }

    private fun save(name: String) {
        compose_rule.waitForIdle()
        val bitmap = compose_rule.onRoot().captureToImage().asAndroidBitmap()
        val folder = File(System.getProperty("user.dir"), "build/screenshots/contact_pronouns").apply { mkdirs() }
        File(folder, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun shoot_view(name: String, pronouns: String, rtl: Boolean = false) {
        val vm = view_model(contact(pronouns))
        show(rtl) { ContactDetailScreen(contact_id = "c1", on_back = {}, on_edit = {}, vm = vm) }
        compose_rule.onNodeWithText("Avery Stone").assertIsDisplayed()
        if (pronouns.isNotEmpty()) compose_rule.onNodeWithText(pronouns).assertIsDisplayed()
        save(name)
    }

    private fun shoot_edit(name: String, pronouns: String, rtl: Boolean = false) {
        val vm = view_model(contact(pronouns))
        show(rtl) { ContactEditScreen(contact_id = "c1", on_back = {}, on_saved = {}, vm = vm) }
        if (pronouns.isEmpty()) {
            val label = ApplicationProvider.getApplicationContext<Application>().getString(R.string.contact_pronouns)
            compose_rule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        } else {
            compose_rule.onNode(hasSetTextAction() and hasText(pronouns)).performScrollTo().assertIsDisplayed()
        }
        save(name)
    }

    @Test
    fun view_with_value() = shoot_view("view", "they/them")

    @Test
    fun view_without_value() = shoot_view("view_empty", "")

    @Test
    fun view_long_value() = shoot_view("view_long", long_value)

    @Test
    @Config(qualifiers = "ar-w411dp-h891dp-xhdpi")
    fun view_right_to_left() = shoot_view("view_arabic", "\u0647\u064A/\u0647\u0627", rtl = true)

    @Test
    fun edit_with_value() = shoot_edit("edit", "they/them")

    @Test
    fun edit_without_value() = shoot_edit("edit_empty", "")

    @Test
    fun edit_long_value() = shoot_edit("edit_long", long_value)

    @Test
    @Config(qualifiers = "ar-w411dp-h891dp-xhdpi")
    fun edit_right_to_left() = shoot_edit("edit_arabic", "\u0647\u064A/\u0647\u0627", rtl = true)
}
