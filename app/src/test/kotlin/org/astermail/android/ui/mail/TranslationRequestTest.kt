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

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TranslationRequestTest {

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
    val compose_rule = createComposeRule()

    private var shown by mutableStateOf(emptyList<String>())
    private var enabled by mutableStateOf(true)
    private val translated = mutableListOf<String>()

    private fun show(vararg ids: String) {
        shown = ids.toList()
        compose_rule.setContent {
            shown.forEach { id ->
                androidx.compose.runtime.key(id) {
                    translation_request_effect(id, enabled) { translated += id }
                }
            }
        }
        compose_rule.waitForIdle()
    }

    private fun request(id: String) {
        compose_rule.runOnIdle { translation_requests.request(id) }
        compose_rule.waitForIdle()
    }

    private fun change(block: () -> Unit) {
        compose_rule.runOnIdle(block)
        compose_rule.waitForIdle()
    }

    @Test
    fun `an open body translates once for each request`() {
        show("open_a", "open_b")

        request("open_a")
        assertEquals(listOf("open_a"), translated)
        assertNull(translation_requests.pending)

        request("open_a")
        assertEquals(listOf("open_a", "open_a"), translated)
    }

    @Test
    fun `a message without an open body is not offered`() {
        show("shown_message")

        assertTrue(translation_requests.can_translate("shown_message"))
        assertFalse(translation_requests.can_translate("hidden_message"))
    }

    @Test
    fun `a body that cannot be translated is not offered`() {
        enabled = false
        show("sending_message")

        assertFalse(translation_requests.can_translate("sending_message"))
    }

    @Test
    fun `a request does not wait for a message opened later`() {
        show("first_message")

        request("later_message")
        change { shown = listOf("later_message") }

        assertEquals(emptyList<String>(), translated)
        assertNull(translation_requests.pending)
    }

    @Test
    fun `closing the message drops its request`() {
        show("closing_message")

        change {
            translation_requests.request("closing_message")
            shown = emptyList()
        }
        assertNull(translation_requests.pending)
        val handled = translated.size

        change { shown = listOf("closing_message") }

        assertEquals(handled, translated.size)
    }

    @Test
    fun `a message shown twice stays available until both bodies close`() {
        translation_requests.body_opened("shared_message")
        translation_requests.body_opened("shared_message")

        translation_requests.body_closed("shared_message")
        assertTrue(translation_requests.can_translate("shared_message"))

        translation_requests.body_closed("shared_message")
        assertFalse(translation_requests.can_translate("shared_message"))
    }
}
