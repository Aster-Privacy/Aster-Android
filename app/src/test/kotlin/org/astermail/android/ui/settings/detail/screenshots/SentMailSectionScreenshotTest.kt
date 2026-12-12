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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.sent_mail_section
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class SentMailSectionScreenshotTest(
    private val name: String,
    private val locale: String,
    private val dark: Boolean,
    private val saves: Boolean,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("sent_mail_on_light_en", "en", false, true),
            arrayOf("sent_mail_off_light_en", "en", false, false),
            arrayOf("sent_mail_off_dark_en", "en", true, false),
            arrayOf("sent_mail_off_light_de", "de", false, false),
        )
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/sent_mail").apply { mkdirs() }

    @Test
    fun render() {
        RuntimeEnvironment.setQualifiers("$locale-w411dp-h300dp-xhdpi")
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AsterMaterial.colors.bg_primary)
                        .padding(16.dp),
                ) {
                    sent_mail_section(saves_sent_copies = saves, available = true, on_change = {})
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        compose_rule.waitForIdle()
        val bitmap = compose_rule.runOnIdle {
            val main = requireNotNull(root).rootView
            val out = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
            main.draw(Canvas(out))
            out
        }
        File(out_dir(), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
