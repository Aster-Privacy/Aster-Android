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

package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.auth.SecurityKeyNfcStatus
import org.astermail.android.auth.SecurityKeyTransports
import org.astermail.android.auth.SecurityKeyUiState
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.settings.ReauthPrompt
import org.astermail.android.ui.settings.detail.ReauthKeyReader
import org.astermail.android.ui.settings.detail.ReauthSubmission
import org.astermail.android.ui.settings.detail.reauth_dialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class ReauthDialogTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addOrUpdateActivity(
                ActivityInfo().apply {
                    name = ComponentActivity::class.java.name
                    packageName = app.packageName
                },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val confirm_label = "Confirm"
    private val key_state = MutableStateFlow<SecurityKeyUiState>(SecurityKeyUiState.Idle)
    private var prompt by mutableStateOf(ReauthPrompt())
    private var submitted: ReauthSubmission? = null
    private var submitted_pin: String? = null
    private var cancelled = 0
    private var dismissed = 0
    private var retried = 0
    private var root: View? = null

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun tagged(tag: String) = compose_rule.onNodeWithTag(tag, useUnmergedTree = true)

    private fun field(tag: String) =
        compose_rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)

    private fun show(initial: ReauthPrompt) {
        prompt = initial
        val reader = ReauthKeyReader(
            state = key_state,
            run = null,
            submit_pin = { submitted_pin = String(it) },
            cancel = { cancelled++ },
        )
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary))
                reauth_dialog(
                    title = text(R.string.recovery_email),
                    message = text(R.string.recovery_step_up_description),
                    confirm_label = confirm_label,
                    prompt = prompt,
                    on_dismiss = { dismissed++ },
                    on_retry_keys = { retried++ },
                    on_confirm = { submitted = it },
                    key_reader = reader,
                )
            }
        }
        compose_rule.waitForIdle()
    }

    private fun shoot(name: String) {
        compose_rule.waitForIdle()
        val global_class = Class.forName("android.view.WindowManagerGlobal")
        val global = global_class.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
        val get_root = global_class.getMethod("getRootView", String::class.java)
        val bitmap = compose_rule.runOnUiThread {
            val main = requireNotNull(root).rootView
            val out = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            main.draw(canvas)
            names.mapNotNull { get_root.invoke(global, it) as? View }
                .filter { it !== main && it.width > 0 && it.height > 0 }
                .forEach { view ->
                    val save = canvas.save()
                    canvas.translate((main.width - view.width) / 2f, (main.height - view.height) / 2f)
                    view.draw(canvas)
                    canvas.restoreToCount(save)
                }
            out
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/reauth_dialog").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun an_account_with_both_starts_on_the_code_and_can_switch_to_the_key() {
        show(ReauthPrompt(needs_code = true, key_available = true))
        field("reauth_password").performTextInput("password")
        field("reauth_code").performTextInput("123456")
        shoot("code")
        compose_rule.onNodeWithText(text(R.string.totp_use_security_key)).performClick()
        compose_rule.onAllNodesWithTag("reauth_code", useUnmergedTree = true).assertCountEquals(0)
        shoot("key")
        compose_rule.onNodeWithText(confirm_label).performClick()
        compose_rule.waitForIdle()
        assertEquals("password", submitted?.password)
        assertTrue(submitted!!.use_key)
        assertNull(submitted!!.totp_code)
    }

    @Test
    fun switching_back_asks_for_a_fresh_code() {
        show(ReauthPrompt(needs_code = true, key_available = true, error = "Incorrect code"))
        field("reauth_password").performTextInput("password")
        field("reauth_code").performTextInput("123456")
        tagged("reauth_error").assertIsDisplayed()
        tagged("reauth_method_switch").performClick()
        compose_rule.onAllNodesWithTag("reauth_error", useUnmergedTree = true).assertCountEquals(0)
        compose_rule.onNodeWithText(text(R.string.totp_use_authenticator)).performClick()
        compose_rule.onNodeWithText(confirm_label).assertIsNotEnabled()
        field("reauth_code").performTextInput("654321")
        compose_rule.onNodeWithText(confirm_label).performClick()
        compose_rule.waitForIdle()
        assertEquals("654321", submitted?.totp_code)
        assertFalse(submitted!!.use_key)
    }

    @Test
    fun an_account_without_a_key_keeps_the_code_only() {
        show(ReauthPrompt(needs_code = true))
        field("reauth_code").assertExists()
        compose_rule.onAllNodesWithTag("reauth_method_switch", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun a_failed_key_lookup_is_shown_with_retry_while_the_code_still_works() {
        show(ReauthPrompt(needs_code = true, keys_load_failed = true))
        compose_rule.onNodeWithText(text(R.string.failed_to_load), useUnmergedTree = true).assertExists()
        field("reauth_password").performTextInput("password")
        field("reauth_code").performTextInput("123456")
        shoot("retry")
        compose_rule.onNodeWithText(confirm_label).assertIsEnabled()
        tagged("reauth_keys_retry").performClick()
        assertEquals(1, retried)
        prompt = ReauthPrompt(needs_code = true, key_available = true)
        compose_rule.waitForIdle()
        compose_rule.onAllNodesWithTag("reauth_keys_failed", useUnmergedTree = true).assertCountEquals(0)
        tagged("reauth_method_switch").assertExists()
    }

    @Test
    fun an_account_without_a_code_is_asked_for_the_password_only() {
        show(ReauthPrompt(key_available = true))
        compose_rule.onAllNodesWithTag("reauth_code", useUnmergedTree = true).assertCountEquals(0)
        compose_rule.onAllNodesWithTag("reauth_method_switch", useUnmergedTree = true).assertCountEquals(0)
        field("reauth_password").performTextInput("password")
        compose_rule.onNodeWithText(confirm_label).assertIsEnabled()
    }

    @Test
    fun a_pending_key_check_can_be_stopped_and_can_take_a_pin() {
        show(ReauthPrompt(needs_code = true, key_available = true, busy = true))
        key_state.value = SecurityKeyUiState.Waiting(
            transports = SecurityKeyTransports(nfc = SecurityKeyNfcStatus.ready, usb = true),
            tap_again = false,
            from_fallback = true,
        )
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText(text(R.string.security_key_waiting), useUnmergedTree = true).assertIsDisplayed()
        shoot("waiting")
        compose_rule.onNodeWithText(text(R.string.cancel)).performClick()
        compose_rule.waitForIdle()
        assertEquals(1, cancelled)
        assertEquals(0, dismissed)

        key_state.value = SecurityKeyUiState.NeedPin(retries = 8, wrong = false)
        compose_rule.waitForIdle()
        compose_rule.onNode(hasSetTextAction(), useUnmergedTree = true).performTextInput("1234")
        shoot("pin")
        compose_rule.onNodeWithText(text(R.string.action_continue)).performClick()
        compose_rule.waitForIdle()
        assertEquals("1234", submitted_pin)
        assertNull(submitted)
    }
}
