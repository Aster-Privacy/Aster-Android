//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.ui.auth.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import kotlinx.coroutines.runBlocking
import org.astermail.android.auth.RecoveryReview
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterTopBar
import org.astermail.android.ui.auth.auth_centered_column
import org.astermail.android.ui.auth.code_step
import org.astermail.android.ui.auth.email_sent_step
import org.astermail.android.ui.auth.email_step
import org.astermail.android.ui.auth.new_codes_step
import org.astermail.android.ui.auth.other_ways_step
import org.astermail.android.ui.auth.password_step
import org.astermail.android.ui.auth.processing_step
import org.astermail.android.ui.auth.reset_email_confirm_step
import org.astermail.android.ui.auth.review_security_step
import org.astermail.android.ui.auth.support_step
import org.astermail.android.ui.common.page_surface
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val sample_email = "alex.morgan@astermail.org"

private val sample_codes = listOf(
    "ASTER-7K2M-QW9P-X4TB-R8NC",
    "ASTER-H3VD-6JZL-P2QF-M9WK",
    "ASTER-B5RT-Y8GN-4CXE-L7HU",
    "ASTER-N2PQ-K6WD-9FJA-T3ZM",
    "ASTER-E8XC-R4LV-2HBN-Q6YP",
    "ASTER-U9KF-3MTW-G7DS-A5JR",
    "ASTER-C4ZH-8QNE-6PVL-W2XB",
    "ASTER-F7JY-5RUC-K3TM-D9GQ",
)

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class RecoveryFlowScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/recovery").apply { mkdirs() }

    private fun capture(root: View?): Bitmap = compose_rule.runOnIdle {
        val view = requireNotNull(root).rootView
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    private fun save(name: String, bitmap: Bitmap) {
        val file = File(out_dir(), "${name}_${if (dark) "dark" else "light"}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shoot(name: String, show_back: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
        var root: View? = null
        var scroll: ScrollState? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                val colors = AsterMaterial.colors
                val scroll_state = rememberScrollState()
                scroll = scroll_state
                Box(Modifier.fillMaxSize().page_surface(colors)) {
                    Column(Modifier.fillMaxSize()) {
                        AsterTopBar(title = "", on_back = if (show_back) ({}) else null)
                        auth_centered_column(
                            modifier = Modifier.weight(1f),
                            scroll_state = scroll_state,
                            horizontal_alignment = Alignment.Start,
                            content = content,
                        )
                    }
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        save(name, capture(root))
        val state = requireNotNull(scroll)
        if (compose_rule.runOnIdle { state.maxValue } > 0) {
            compose_rule.runOnIdle { runBlocking { state.scrollTo(state.maxValue) } }
            compose_rule.mainClock.advanceTimeBy(500)
            save("${name}_bottom", capture(root))
        }
    }

    @Test
    fun s01_email() = shoot("01_email") {
        email_step(sample_email, false, null, {}, {}, {})
    }

    @Test
    fun s02_email_sent() = shoot("02_email_sent") {
        email_sent_step(sample_email, null, false, 42, {}, {}, {}, {})
    }

    @Test
    fun s03_code() = shoot("03_code") {
        code_step(sample_email, false, null, {}, {}, {})
    }

    @Test
    fun s04_other_ways() = shoot("04_other_ways") {
        other_ways_step(sample_email, false, {}, {}, {}, {}, {})
    }

    @Test
    fun s05_reset_email_confirm() = shoot("05_reset_email_confirm") {
        reset_email_confirm_step(sample_email, false, null, {}, {}, {})
    }

    @Test
    fun s06_support() = shoot("06_support") {
        support_step(sample_email, {}, {})
    }

    @Test
    fun s07_password() = shoot("07_password") {
        password_step(sample_email, "Winter-Lantern-42", "Winter-Lantern-42", {}, {}, false, null, { _, _ -> })
    }

    @Test
    fun s08_password_previous() = shoot("08_password_previous") {
        password_step(
            email = sample_email,
            password = "Winter-Lantern-42",
            confirm = "",
            on_password_change = {},
            on_confirm_change = {},
            is_loading = false,
            error = null,
            on_submit = { _, _ -> },
            needs_previous_password = true,
        )
    }

    @Test
    fun s09_password_previous_skipped() = shoot("09_password_previous_skipped") {
        password_step(
            email = sample_email,
            password = "Winter-Lantern-42",
            confirm = "Winter-Lantern-42",
            on_password_change = {},
            on_confirm_change = {},
            is_loading = false,
            error = null,
            on_submit = { _, _ -> },
            needs_previous_password = true,
            previous_password_skipped = true,
        )
    }

    @Test
    fun s10_code_error() = shoot("10_code_error") {
        code_step(sample_email, false, androidx.compose.ui.res.stringResource(org.astermail.android.R.string.error_invalid_code), {}, {}, {}, initial_code = "ASTER-7KQ2-M9XD-4TPL-8WQA")
    }

    @Test
    fun s11_processing() = shoot("11_processing", show_back = false) {
        processing_step("Re-encrypting your keys")
    }

    @Test
    fun s12_new_codes() = shoot("12_new_codes", show_back = false) {
        new_codes_step(sample_codes, sample_email, {})
    }

    @Test
    fun s13_review() = shoot("13_review") {
        review_security_step(RecoveryReview(codes_remaining = 8, second_factors_removed = true, recovery_email_set = true), sample_email, false, {})
    }

    @Test
    fun s14_review_keys_locked() = shoot("14_review_keys_locked") {
        review_security_step(RecoveryReview(codes_remaining = 8, second_factors_removed = false, recovery_email_set = false), sample_email, true, {})
    }
}
