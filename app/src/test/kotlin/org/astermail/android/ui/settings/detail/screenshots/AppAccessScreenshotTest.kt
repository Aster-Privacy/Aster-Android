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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.EntryPoints
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkClass
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.security.AppLockMode
import org.astermail.android.security.AppLockStore
import org.astermail.android.security.AppLockTimeout
import org.astermail.android.security.AppLockViewModel
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.guard.GuardEntryViewModel
import org.astermail.android.ui.guard.guard_entry_ui
import org.astermail.android.ui.settings.detail.SecurityScreen
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class AppAccessScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createAndroidComposeRule<ComponentActivity>()

    private var root: View? = null

    @After
    fun release() = unmockkStatic(EntryPoints::class)

    private fun lock_store(configured: Boolean): AppLockStore {
        val store = mockk<AppLockStore>(relaxed = true)
        every { store.config_version } returns MutableStateFlow(0)
        every { store.is_configured() } returns configured
        every { store.unlock_mode() } returns AppLockMode.DEVICE
        every { store.timeout() } returns AppLockTimeout.IMMEDIATELY
        return store
    }

    private fun show_security_screen(vanguard_enabled: Boolean, lock_configured: Boolean) {
        val settings = mockk<SettingsViewModel>(relaxed = true)
        every { settings.state } returns MutableStateFlow(
            SettingsUiState(
                security_status = mockk(relaxed = true),
                preferences = mockk(relaxed = true),
                login_alerts_enabled = true,
                hardware_keys_loaded = true,
                vanguard_enabled = vanguard_enabled,
                vanguard_eligible = vanguard_enabled,
            ),
        )
        every { settings.preference_save_failures } returns emptyFlow()
        val guard = mockk<GuardEntryViewModel>(relaxed = true)
        every { guard.state } returns MutableStateFlow(guard_entry_ui(loaded = true))
        val lock = AppLockViewModel(lock_store(lock_configured))
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
                SettingsViewModel::class.java -> settings
                GuardEntryViewModel::class.java -> guard
                else -> lock
            } as T
        }
        mockkStatic(EntryPoints::class)
        every { EntryPoints.get(any(), any<Class<Any>>()) } answers { mockkClass(secondArg<Class<Any>>().kotlin, relaxed = true) }
        compose_rule.runOnUiThread {
            val provider = ViewModelProvider(compose_rule.activity.viewModelStore, factory)
            provider[SettingsViewModel::class.java]
            provider[GuardEntryViewModel::class.java]
            provider[AppLockViewModel::class.java]
        }
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) {
                    SecurityScreen(on_back = {})
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(5_000)
        compose_rule.waitForIdle()
    }

    private fun shoot(name: String) {
        val bitmap = compose_rule.runOnIdle {
            val main = requireNotNull(root).rootView
            Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888).also { main.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/app_access").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun text(id: Int): String = compose_rule.activity.getString(id)

    @Test
    fun lock_is_offered_without_vanguard_above_authentication() {
        show_security_screen(vanguard_enabled = false, lock_configured = false)
        val lock_top = compose_rule.onNodeWithTag("app_lock_toggle", useUnmergedTree = true)
            .fetchSemanticsNode().positionInRoot.y
        val authentication_top = compose_rule.onNodeWithText(text(R.string.section_authentication).uppercase(), ignoreCase = true)
            .fetchSemanticsNode().positionInRoot.y
        assertTrue(lock_top < authentication_top)
        compose_rule.onNode(
            hasTestTag("app_lock_toggle") and hasAnyAncestor(hasTestTag("app_access_card")),
            useUnmergedTree = true,
        ).assertExists()
        shoot("1_security_top_lock_off")
    }

    @Test
    fun existing_lock_stays_on_without_vanguard() {
        show_security_screen(vanguard_enabled = false, lock_configured = true)
        compose_rule.onNodeWithText(text(R.string.app_lock_status_screen_lock)).assertExists()
        shoot("2_security_top_lock_on")
    }

    @Test
    @Config(qualifiers = "w411dp-h4200dp-xhdpi")
    fun vanguard_section_no_longer_holds_the_lock() {
        show_security_screen(vanguard_enabled = true, lock_configured = true)
        compose_rule.onNode(
            hasTestTag("app_lock_toggle") and hasAnyAncestor(hasTestTag("vanguard_card")),
            useUnmergedTree = true,
        ).assertDoesNotExist()
        compose_rule.onNodeWithTag("vanguard_card").assertExists()
        shoot("3_security_full_page")
    }
}
