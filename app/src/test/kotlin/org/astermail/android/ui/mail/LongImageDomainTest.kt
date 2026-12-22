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

package org.astermail.android.ui.mail

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.ui.settings.detail.trusted_image_domain_row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LongImageDomainTest {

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

    private val long_domain =
        List(3) { "a".repeat(63) }.joinToString(".") + "." + "b".repeat(57) + ".com"

    private fun layout_of(text: String, content: @Composable () -> Unit): TextLayoutResult {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Box(Modifier.width(320.dp)) { content() }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose_rule.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun assert_shown_in_full(text: String, layout: TextLayoutResult) {
        assertTrue(layout.lineCount > 2)
        assertEquals(Int.MAX_VALUE, layout.layoutInput.maxLines)
        assertFalse(layout.hasVisualOverflow)
        assertFalse((0 until layout.lineCount).any(layout::isLineEllipsized))
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
    }

    @Test
    fun `the menu shows every character of a long domain`() {
        assertEquals(253, long_domain.length)
        val label = "Always load images from $long_domain"
        assert_shown_in_full(label, layout_of(label) { trust_domain_menu_item(label) {} })
    }

    @Test
    fun `settings show every character of a long domain`() {
        assert_shown_in_full(
            long_domain,
            layout_of(long_domain) { trusted_image_domain_row(long_domain, "Remove") {} },
        )
    }

    @Test
    fun `other menu items keep the two line limit`() {
        val layout = layout_of(long_domain) { aster_menu_item(label = long_domain, on_click = {}) }
        assertEquals(2, layout.layoutInput.maxLines)
        assertTrue(layout.hasVisualOverflow)
    }
}
