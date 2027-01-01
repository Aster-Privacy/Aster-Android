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

package org.astermail.android.ui.security

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.compose_lock_gate
import org.astermail.android.design.AsterTheme
import org.astermail.android.lock_sign_out_cover
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class compose_lock_gate_test {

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
    val rule = createComposeRule()

    private var is_locked by mutableStateOf(true)
    private var is_signing_out by mutableStateOf(false)

    private fun show() {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                compose_lock_gate(
                    is_locked = is_locked,
                    is_revealing = false,
                    is_signing_out = is_signing_out,
                    background_argb = 0,
                    lock_screen = { Text("lock") },
                    hosts = {},
                    cover = { Text("cover") },
                ) { Text("draft") }
            }
        }
    }

    private fun assert_shown(draft: Int, lock: Int) {
        rule.waitForIdle()
        rule.onAllNodesWithText("draft").assertCountEquals(draft)
        rule.onAllNodesWithText("lock").assertCountEquals(lock)
        rule.onAllNodesWithText("cover").assertCountEquals(lock)
    }

    @Test
    fun the_draft_stays_hidden_when_signing_out_opens_the_lock() {
        show()
        assert_shown(draft = 0, lock = 1)

        is_signing_out = true
        is_locked = false
        assert_shown(draft = 0, lock = 0)
    }

    @Test
    fun unlocking_shows_the_draft() {
        show()
        is_locked = false
        assert_shown(draft = 1, lock = 0)
    }

    @Test
    fun signing_out_from_the_main_window_stays_covered_until_it_finishes() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var shown by mutableStateOf(true)
        var welcome_opened = 0
        lateinit var activity: ComponentActivity
        rule.setContent {
            activity = androidx.compose.ui.platform.LocalContext.current as ComponentActivity
            AsterTheme(use_dark_theme = false) {
                Text("inbox")
                if (shown) {
                    lock_sign_out_cover(
                        background_argb = android.graphics.Color.WHITE,
                        started_here = true,
                        is_signed_in = { false },
                        sign_out = { gate.await() },
                        open_welcome = { welcome_opened++ },
                        on_finished = { shown = false },
                    )
                }
            }
        }
        rule.waitForIdle()
        org.junit.Assert.assertTrue(shown)
        rule.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        org.junit.Assert.assertTrue(shown)
        org.junit.Assert.assertFalse(activity.isFinishing)
        gate.complete(Unit)
        rule.waitForIdle()
        org.junit.Assert.assertFalse(shown)
        org.junit.Assert.assertEquals(1, welcome_opened)
    }

    private fun restore(signed_in: Boolean): List<String> {
        val calls = mutableListOf<String>()
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                lock_sign_out_cover(
                    background_argb = android.graphics.Color.WHITE,
                    started_here = false,
                    is_signed_in = { signed_in },
                    sign_out = { calls += "sign_out" },
                    open_welcome = { calls += "welcome" },
                    on_finished = { calls += "finished" },
                )
            }
        }
        rule.waitForIdle()
        return calls
    }

    @Test
    fun a_restored_window_leaves_a_signed_in_account_alone() {
        org.junit.Assert.assertEquals(listOf("finished"), restore(signed_in = true))
    }

    @Test
    fun a_restored_window_opens_welcome_when_nobody_is_signed_in() {
        org.junit.Assert.assertEquals(listOf("welcome", "finished"), restore(signed_in = false))
    }

    private fun task(id: Int, activity: Class<*>): android.app.ActivityManager.AppTask {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val info = android.app.ActivityManager.RecentTaskInfo().apply {
            this.id = id
            baseIntent = android.content.Intent(app, activity)
        }
        return io.mockk.mockk(relaxed = true) { io.mockk.every { taskInfo } returns info }
    }

    private fun context_with(vararg tasks: android.app.ActivityManager.AppTask): android.content.Context {
        val manager = io.mockk.mockk<android.app.ActivityManager> {
            io.mockk.every { appTasks } returns tasks.toList()
        }
        return io.mockk.mockk {
            io.mockk.every { getSystemService(android.content.Context.ACTIVITY_SERVICE) } returns manager
        }
    }

    @Test
    fun a_window_that_is_already_gone_does_not_keep_the_others_open() {
        val gone = io.mockk.mockk<android.app.ActivityManager.AppTask> {
            io.mockk.every { taskInfo } throws IllegalArgumentException("gone")
        }
        val main = task(1, org.astermail.android.MainActivity::class.java)
        val draft = task(2, org.astermail.android.ComposeActivity::class.java)
        org.astermail.android.close_compose_windows(context_with(gone, main, draft))
        io.mockk.verify(exactly = 1) { draft.finishAndRemoveTask() }
        io.mockk.verify(exactly = 0) { main.finishAndRemoveTask() }
    }

    @Test
    fun signing_out_from_a_draft_closes_every_other_window() {
        val main = task(1, org.astermail.android.MainActivity::class.java)
        val draft = task(2, org.astermail.android.ComposeActivity::class.java)
        val current = task(3, org.astermail.android.ComposeActivity::class.java)
        org.astermail.android.close_other_windows(context_with(main, draft, current), kept_task_id = 3)
        io.mockk.verify(exactly = 1) { main.finishAndRemoveTask() }
        io.mockk.verify(exactly = 1) { draft.finishAndRemoveTask() }
        io.mockk.verify(exactly = 0) { current.finishAndRemoveTask() }
    }
}
