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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.sheet_container_color
import org.astermail.android.ui.mail.action_menu_sheet
import org.astermail.android.ui.mail.translation_source_list
import org.junit.Assert.assertEquals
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class TranslateMessageScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val register_activity = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val cn = ComponentName(app, ComponentActivity::class.java)
            val spm = Shadows.shadowOf(app.packageManager)
            spm.addActivityIfNotPresent(cn)
            spm.addIntentFilterForActivity(
                cn,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private fun save(name: String, tag: String) {
        compose_rule.waitForIdle()
        val bitmap = compose_rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val out = File(System.getProperty("user.dir"), "build/screenshots/translate_message").apply { mkdirs() }
        File(out, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun message_menu_offers_translate() {
        var requests = 0
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) {
                    action_menu_sheet(
                        expanded = true,
                        on_close = {},
                        on_reply = {},
                        on_reply_all = {},
                        on_forward = {},
                        on_star = {},
                        is_starred = false,
                        on_mark_unread = {},
                        on_archive = {},
                        on_trash = {},
                        on_spam = {},
                        is_spam = false,
                        on_translate = { requests++ },
                    )
                }
            }
        }
        val item = compose_rule.onNodeWithText("Translate")
        item.performScrollTo().assertIsDisplayed()
        save("message_menu", "action_menu")
        item.performClick()
        assertEquals(1, requests)
    }

    @Test
    fun language_list_returns_the_chosen_language() {
        var chosen: String? = null
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(
                    Modifier
                        .width(411.dp)
                        .background(sheet_container_color(AsterMaterial.colors))
                        .testTag("sheet"),
                ) {
                    translation_source_list("en") { chosen = it }
                }
            }
        }
        save("language_list", "sheet")
        compose_rule.onNodeWithTag("translation_source_de").performScrollTo().performClick()
        assertEquals("de", chosen)
    }
}
