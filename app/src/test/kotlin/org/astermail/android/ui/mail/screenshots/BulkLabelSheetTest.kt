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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.api.tags.TagItem
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.bulk_label_sheet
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
@Config(sdk = [35], qualifiers = "w411dp-h1300dp-xhdpi", application = Application::class)
class BulkLabelSheetTest {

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

    private val tokens = mutableStateMapOf<String, List<String>>("a" to emptyList(), "b" to emptyList())
    private val is_open = mutableStateOf(true)
    private val closes = mutableListOf<Boolean>()

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun tag(name: String) = TagItem(
        id = name,
        tag_token = name,
        encrypted_name = name,
        name_nonce = "",
        encrypted_color = "#3b82f6",
    )

    private fun show() {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                if (is_open.value) {
                    bulk_label_sheet(
                        tags = listOf(tag("Work"), tag("Travel")),
                        selected_ids = listOf("a", "b"),
                        tag_tokens_of = { ids -> tokens.filterKeys { it in ids }.values.toList() },
                        gather = { deliver -> deliver(listOf("a", "b")) },
                        on_apply = { ids, token, _ -> ids.forEach { tokens[it] = tokens.getValue(it) + token } },
                        on_remove = { ids, token, _ -> ids.forEach { tokens[it] = tokens.getValue(it) - token } },
                        create_tag = { name, _, _, _, on_created -> on_created("token_$name") },
                        on_close = { changed ->
                            is_open.value = false
                            closes += changed
                        },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun pick(name: String) {
        rule.onNodeWithText(name).performClick()
        rule.waitForIdle()
    }

    @Test
    fun the_sheet_stays_open_while_several_labels_are_picked() {
        show()
        pick("Work")
        pick("Travel")
        assertEquals(listOf("Work", "Travel"), tokens["a"])
        assertEquals(listOf("Work", "Travel"), tokens["b"])

        pick("Work")
        assertEquals(listOf("Travel"), tokens["a"])
        rule.onNodeWithText("Travel").assertExists()
        assertEquals(emptyList<Boolean>(), closes)
    }

    @Test
    fun a_created_label_is_applied_and_the_sheet_stays_open() {
        show()
        pick(text(R.string.create_label))
        rule.onNode(hasSetTextAction()).performTextInput("Bills")
        pick(text(R.string.create))

        assertEquals(listOf("token_Bills"), tokens["a"])
        assertEquals(listOf("token_Bills"), tokens["b"])
        rule.onNodeWithText("Work").assertExists()
        assertEquals(emptyList<Boolean>(), closes)
    }
}
