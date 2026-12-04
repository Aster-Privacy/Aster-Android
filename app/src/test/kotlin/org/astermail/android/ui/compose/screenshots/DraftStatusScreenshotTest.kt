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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.compose.draft_save_status
import org.astermail.android.ui.compose.draft_status_indicator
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
class DraftStatusScreenshotTest(
    private val name: String,
    private val locale: String,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("compose_status_en", "en"),
            arrayOf("compose_status_de", "de"),
        )
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/compose_status").apply { mkdirs() }

    private val cases = listOf(
        Triple("idle, no draft", draft_save_status.idle, false),
        Triple("idle, saved draft", draft_save_status.idle, true),
        Triple("saving", draft_save_status.saving, true),
        Triple("saved", draft_save_status.saved, true),
        Triple("failed", draft_save_status.failed, true),
    )

    @Test
    fun render() {
        RuntimeEnvironment.setQualifiers("$locale-w411dp-h400dp-xhdpi")
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = false) {
                val colors = AsterMaterial.colors
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.bg_primary)
                        .padding(16.dp),
                ) {
                    cases.forEach { (label, status, has_draft) ->
                        Row(modifier = Modifier.padding(vertical = 8.dp)) {
                            Text(text = label, color = colors.text_primary, modifier = Modifier.width(160.dp))
                            Column {
                                draft_status_indicator(
                                    status = status,
                                    has_saved_draft = has_draft,
                                    reduce_motion = true,
                                    start_padding = false,
                                )
                            }
                        }
                    }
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
