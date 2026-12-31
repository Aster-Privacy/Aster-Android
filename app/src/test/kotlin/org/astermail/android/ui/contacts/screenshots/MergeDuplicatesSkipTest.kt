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

package org.astermail.android.ui.contacts.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.contacts.DuplicateCluster
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.merge_dialog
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MergeDuplicatesSkipTest {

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

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun cluster(key: String, vararg ids: String) =
        DuplicateCluster(key = key, contacts = ids.map { Contact(id = it, name = "Name $it", email = "") }, score = 90)

    @Test
    fun skip_moves_on_to_the_next_pair() {
        var shown by mutableStateOf(cluster("a", "a", "b"))
        rule.setContent {
            AsterTheme {
                merge_dialog(
                    cluster = shown,
                    is_busy = false,
                    on_dismiss = {},
                    on_skip = { shown = cluster("c", "c", "d") },
                    on_merge = {},
                )
            }
        }

        rule.onNodeWithText(text(R.string.onboarding_skip)).performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Name c").assertExists()
        rule.onNodeWithText("Name a").assertDoesNotExist()
    }

    @Test
    fun a_pair_that_reuses_a_key_starts_from_its_own_first_contact() {
        var shown by mutableStateOf(cluster("a", "a", "b"))
        val merged = mutableListOf<List<String>>()
        rule.setContent {
            AsterTheme {
                merge_dialog(
                    cluster = shown,
                    is_busy = false,
                    on_dismiss = {},
                    on_skip = null,
                    on_merge = { ordered -> merged += ordered.map { it.id } },
                )
            }
        }
        rule.onNodeWithText("Name b").performClick()
        rule.runOnIdle { shown = cluster("a", "a", "d") }
        rule.waitForIdle()

        rule.onNodeWithText(text(R.string.onboarding_skip)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.merge)).performClick()
        rule.waitForIdle()

        assertEquals(listOf(listOf("a", "d")), merged)
    }
}
