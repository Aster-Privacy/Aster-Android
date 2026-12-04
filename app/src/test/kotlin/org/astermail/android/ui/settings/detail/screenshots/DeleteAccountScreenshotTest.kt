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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.astermail.android.design.AsterTheme
import org.astermail.android.settings.DeleteAccountUiState
import org.astermail.android.ui.settings.detail.delete_account_content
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
class DeleteAccountScreenshotTest(
    private val name: String,
    private val locale: String,
    private val typed: String,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("1_de_before_typing", "de", ""),
            arrayOf("2_de_typed_loeschen", "de", "LÖSCHEN"),
            arrayOf("3_de_typed_delete", "de", "delete"),
            arrayOf("4_de_typed_wrong", "de", "LÖSCHE"),
            arrayOf("5_tr_typed_sil", "tr", "sil"),
            arrayOf("6_en_before_typing", "en", ""),
        )
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/delete_account").apply { mkdirs() }

    @Test
    fun render() {
        RuntimeEnvironment.setQualifiers("$locale-w411dp-h960dp-xhdpi")
        val state = DeleteAccountUiState(
            password = "correct horse",
            confirm_phrase = typed,
            totp_status_loading = false,
        )
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = false) {
                delete_account_content(
                    state = state,
                    on_back = {},
                    on_password_change = {},
                    on_toggle_show_password = {},
                    on_totp_change = {},
                    on_retry_totp_status = {},
                    on_confirm_phrase_change = {},
                    on_submit = {},
                )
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
