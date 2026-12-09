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

package org.astermail.android.ui.common

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import org.astermail.android.design.AsterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmptyStateTextTest {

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

    @Test
    fun `empty state text is centered with balanced line breaks`() {
        val style = empty_state_text_style(TextStyle())
        assertEquals(TextAlign.Center, style.textAlign)
        assertEquals(LineBreak.Heading, style.lineBreak)
    }

    private fun assert_lines_centered(tag: String) {
        val node = compose_rule.onNodeWithTag(tag).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val layout = results.single()
        val width = layout.size.width.toFloat()
        assertTrue("expected the text to wrap", layout.lineCount >= 2)
        for (line in 0 until layout.lineCount) {
            val left_gap = layout.getLineLeft(line)
            val right_gap = width - layout.getLineRight(line)
            assertTrue(
                "line $line is not centered: left $left_gap, right $right_gap",
                abs(left_gap - right_gap) <= 2f,
            )
        }
    }

    @Test
    fun `a wrapped empty state message centers every line`() {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Box(modifier = Modifier.width(180.dp)) {
                    empty_state_message(
                        text = "Drafts you are working on will appear here",
                        modifier = Modifier.testTag("message"),
                    )
                }
            }
        }
        assert_lines_centered("message")
    }

    @Test
    fun `a wrapped empty state title centers every line`() {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Box(modifier = Modifier.width(140.dp)) {
                    empty_state_title(
                        text = "Keine geplanten Nachrichten vorhanden",
                        modifier = Modifier.testTag("title"),
                    )
                }
            }
        }
        assert_lines_centered("title")
    }
}
