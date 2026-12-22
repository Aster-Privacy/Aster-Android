// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.common.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.app_toast_host
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ToastWindowSecureTest {
    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addOrUpdateActivity(
                ActivityInfo().apply {
                    name = ComponentActivity::class.java.name
                    packageName = app.packageName
                    theme = R.style.Theme_Aster
                },
            )
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun clear_toast() {
        app_toast.dismiss()
    }

    @Test
    fun a_dismissed_toast_leaves_no_secure_window_behind() {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        rule.runOnUiThread { rule.activity.window.addFlags(flag) }
        rule.setContent { AsterTheme { app_toast_host() } }
        rule.runOnUiThread { app_toast.show("Saved") }
        rule.waitUntil(5_000) { toast_window_params() != null }
        rule.waitForIdle()
        assertEquals(flag, toast_window_params()!!.flags and flag)

        rule.runOnUiThread { app_toast.dismiss() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(0, toast_window_params()!!.flags and flag)
    }

    private fun toast_window_params(): WindowManager.LayoutParams? {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val instance = type.getMethod("getInstance").invoke(null)
        val field = type.getDeclaredField("mViews").apply { isAccessible = true }
        val views = (field.get(instance) as List<*>).filterIsInstance<View>()
        return views.firstOrNull { it.javaClass.simpleName == "toast_window_view" }
            ?.layoutParams as? WindowManager.LayoutParams
    }
}
