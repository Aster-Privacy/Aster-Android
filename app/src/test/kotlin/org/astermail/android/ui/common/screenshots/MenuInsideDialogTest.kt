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

package org.astermail.android.ui.common.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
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
@Config(sdk = [28, 35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuInsideDialogTest {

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
    val compose_rule = createComposeRule()

    private var menu_open by mutableStateOf(false)
    private var typed by mutableStateOf("")
    private var chosen by mutableStateOf("first.example")

    @Test
    fun picking_from_a_menu_in_a_dialog_works_while_a_field_has_focus() {
        compose_rule.setContent {
            AsterTheme {
                AsterDialog(
                    on_dismiss = {},
                    title = "Create",
                    body = {
                        Column {
                            BasicTextField(
                                value = typed,
                                onValueChange = { typed = it },
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("field"),
                            )
                            Box(Modifier.fillMaxWidth()) {
                                Text(
                                    text = "current $chosen",
                                    modifier = Modifier.testTag("anchor").clickable { menu_open = true },
                                )
                                aster_menu(expanded = menu_open, on_dismiss = { menu_open = false }) {
                                    listOf("first.example", "second.example").forEach { name ->
                                        aster_menu_item(
                                            label = name,
                                            selected = name == chosen,
                                            on_click = {
                                                menu_open = false
                                                chosen = name
                                            },
                                        )
                                    }
                                }
                            }
                            AndroidView(
                                factory = { WebView(it) },
                                modifier = Modifier.fillMaxWidth().height(72.dp),
                            )
                        }
                    },
                    footer = {},
                )
            }
        }
        compose_rule.onNodeWithTag("field").performClick()
        compose_rule.onNodeWithTag("field").performTextInput("sample")
        compose_rule.onNodeWithTag("anchor").performClick()
        compose_rule.onNodeWithText("second.example").performClick()
        compose_rule.waitForIdle()

        assertEquals("second.example", chosen)
        assertEquals("sample", typed)
    }
}
