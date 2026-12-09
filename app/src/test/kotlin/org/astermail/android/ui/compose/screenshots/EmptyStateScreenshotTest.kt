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

package org.astermail.android.ui.compose.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.empty_category_state
import org.astermail.android.ui.mail.empty_inbox_state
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
class EmptyStateScreenshotTest(
    private val name: String,
    private val locale: String,
    private val folder: String,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf("en", "de", "fr", "ru").flatMap { locale ->
            listOf("drafts", "scheduled", "spam", "trash", "category").map { folder ->
                arrayOf<Any>("empty_${folder}_$locale", locale, folder)
            }
        }
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/empty_state").apply { mkdirs() }

    @Test
    fun render() {
        RuntimeEnvironment.setQualifiers("$locale-w360dp-h480dp-xhdpi")
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = false) {
                Box(modifier = Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) {
                    if (folder == "category") empty_category_state(category_label = "Newsletters") else empty_inbox_state(folder)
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
