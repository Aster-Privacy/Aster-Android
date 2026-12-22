// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dagger.hilt.EntryPoints
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkClass
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.safety.SafetyNumberRepository
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.add_kept_sender
import org.astermail.android.ui.mail.expanded_message
import org.astermail.android.ui.mail.is_sender_kept
import org.astermail.android.ui.safety.SafetyNumberDeps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h360dp-xxhdpi", application = Application::class)
class UnsubscribePromptScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            val component = ComponentName(app, ComponentActivity::class.java)
            val package_manager = Shadows.shadowOf(app.packageManager)
            package_manager.addActivityIfNotPresent(component)
            package_manager.addIntentFilterForActivity(
                component,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private var root: View? = null

    private fun save(name: String) {
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/unsubscribe_prompt").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private var kept by mutableStateOf<List<String>>(emptyList())
    private var message by mutableStateOf(newsletter("first", "newsletter@news.example"))

    private fun newsletter(id: String, sender: String) = ThreadMessage(
        id = id,
        sender_name = "Weekly News",
        sender_email = sender,
        to_label = "me@aster.cx",
        to_addresses = listOf("me@aster.cx"),
        timestamp = 1_791_300_000_000L,
        body = "Three new articles this week.",
        is_encrypted = false,
        is_external = true,
        spf_result = "pass",
        dkim_result = "pass",
        dmarc_result = "pass",
        raw_headers = listOf(
            "List-Unsubscribe" to "<https://news.example/unsub?u=8f2c>",
            "List-Unsubscribe-Post" to "List-Unsubscribe=One-Click",
        ),
    )

    @After
    fun release() = unmockkStatic(EntryPoints::class)

    private fun provide_dependencies() {
        val safety_numbers = mockk<SafetyNumberRepository>(relaxed = true)
        every { safety_numbers.revision } returns MutableStateFlow(0L)
        every { safety_numbers.read_state(any()) } returns null
        val safety_deps = mockk<SafetyNumberDeps>()
        every { safety_deps.safety_number_repository() } returns safety_numbers
        mockkStatic(EntryPoints::class)
        every { EntryPoints.get(any(), any<Class<Any>>()) } answers {
            val type = secondArg<Class<Any>>()
            if (type == SafetyNumberDeps::class.java) safety_deps else mockkClass(type.kotlin, relaxed = true)
        }
    }

    private fun show() {
        provide_dependencies()
        val settings = mockk<SettingsViewModel>(relaxed = true)
        every { settings.state } returns MutableStateFlow(SettingsUiState())
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors)) {
                    Column(Modifier.padding(top = 24.dp)) {
                        expanded_message(
                            msg = message,
                            is_last = true,
                            my_email = "me@aster.cx",
                            show_unsub = !is_sender_kept(kept, message.sender_email),
                            on_dismiss_unsub = { kept = add_kept_sender(kept, message.sender_email) },
                            on_collapse = {},
                            on_reply = {},
                            on_reply_all = {},
                            on_forward = {},
                            on_more = {},
                            translation_enabled = false,
                            settings_vm = settings,
                        )
                    }
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
    }

    private fun prompts() = compose_rule.onAllNodesWithTag("unsubscribe_link", useUnmergedTree = true)

    @Test
    fun keeping_a_sender_hides_the_prompt_for_later_mail() {
        show()
        prompts().assertCountEquals(1)
        save("prompt")

        compose_rule.onNodeWithTag("unsubscribe_keep").performClick()
        compose_rule.mainClock.advanceTimeBy(1_500)
        assertEquals(listOf("newsletter@news.example"), kept)
        prompts().assertCountEquals(0)
        save("kept")

        compose_rule.runOnUiThread { message = newsletter("second", "Newsletter@News.example") }
        compose_rule.mainClock.advanceTimeBy(1_500)
        prompts().assertCountEquals(0)

        compose_rule.runOnUiThread { message = newsletter("third", "offers@shop.example") }
        compose_rule.mainClock.advanceTimeBy(1_500)
        prompts().assertCountEquals(1)
    }

    @Test
    fun both_choices_share_one_line_and_stay_easy_to_tap() {
        show()
        val link = compose_rule.onNodeWithTag("unsubscribe_link").fetchSemanticsNode()
        val keep = compose_rule.onNodeWithTag("unsubscribe_keep").fetchSemanticsNode()
        assertEquals(link.boundsInRoot.top, keep.boundsInRoot.top, 1f)
        assertTrue(keep.boundsInRoot.left >= link.boundsInRoot.right)
        val minimum = with(compose_rule.density) { 48.dp.toPx() } - 1f
        assertTrue(keep.touchBoundsInRoot.height >= minimum)
    }
}
