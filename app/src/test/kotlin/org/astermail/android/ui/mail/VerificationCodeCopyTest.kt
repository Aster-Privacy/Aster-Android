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
package org.astermail.android.ui.mail

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.common.write_sensitive_to_clipboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VerificationCodeCopyTest {

    private class stub_resources(base: Resources) :
        Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = "label"
    }

    private class stub_context(base: Context) : ContextWrapper(base) {
        private val stubbed = stub_resources(base.resources)
        override fun getResources(): Resources = stubbed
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

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun copies_reported(copy_works: Boolean): Int {
        mockkStatic("org.astermail.android.ui.common.Copy_feedbackKt")
        every { write_sensitive_to_clipboard(any(), any(), any()) } returns copy_works
        every { show_copy_failed_toast(any()) } returns Unit
        var reported = 0
        compose_rule.setContent {
            CompositionLocalProvider(LocalContext provides stub_context(LocalContext.current)) {
                AsterTheme(use_dark_theme = false) {
                    verification_code_card("482913", on_copied = { reported++ })
                }
            }
        }
        compose_rule.onNodeWithTag("verification_code_copy").performClick()
        compose_rule.waitForIdle()
        return reported
    }

    @Test
    fun a_working_copy_reports_once() {
        assertEquals(1, copies_reported(copy_works = true))
    }

    @Test
    fun a_failed_copy_reports_nothing() {
        assertEquals(0, copies_reported(copy_works = false))
    }
}
