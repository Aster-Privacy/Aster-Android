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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import compose.icons.TablerIcons
import compose.icons.tablericons.At
import compose.icons.tablericons.Key
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterCard
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.recover_data_settings_row
import org.astermail.android.ui.settings.detail.section_label
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h360dp-xxhdpi", application = Application::class)
class RecoverDataRowTest {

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

    private fun render(dark: Boolean, on_click: () -> Unit = {}): View? {
        var root: View? = null
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary).padding(16.dp)) {
                    section_label("Recovery")
                    AsterCard(modifier = Modifier.fillMaxWidth()) {
                        detail_row(title = "Recovery codes", subtitle = "8 codes left", icon = TablerIcons.Key, on_click = {})
                        settings_row_gap()
                        detail_row(title = "Recovery email", subtitle = "Not set", icon = TablerIcons.At, on_click = {})
                        settings_row_gap()
                        recover_data_settings_row(on_click = on_click)
                    }
                }
            }
        }
        return root
    }

    private fun save(root: View?, name: String) {
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/recover_data_row").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun recover_data_row_opens_the_recovery_dialog() {
        var clicks = 0
        val root = render(dark = false, on_click = { clicks++ })

        compose_rule.onNodeWithText("Recover data").assertExists()
        compose_rule.onNodeWithText("Some of your older encrypted data is locked.").assertExists()
        compose_rule.onNodeWithText("Recover data").performClick()
        assertEquals(1, clicks)
        save(root, "recover_data_row_light")
    }

    @Test
    fun recover_data_row_dark() {
        val root = render(dark = true)

        compose_rule.onNodeWithText("Recover data").assertExists()
        save(root, "recover_data_row_dark")
    }
}
