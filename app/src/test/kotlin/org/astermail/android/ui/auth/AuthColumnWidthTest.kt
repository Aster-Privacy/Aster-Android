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

package org.astermail.android.ui.auth

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.astermail.android.design.AsterSpacing
import org.astermail.android.ui.common.ComposeWindowTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1000dp-h800dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuthColumnWidthTest : ComposeWindowTest() {

    private fun assert_field(screen: Dp, left: Dp, width: Dp) {
        show {
            Box(Modifier.requiredWidth(screen).testTag("screen")) {
                auth_centered_column {
                    Box(Modifier.fillMaxWidth().height(50.dp).testTag("field"))
                }
            }
        }
        val outer = rule.onNodeWithTag("screen").fetchSemanticsNode().positionInRoot.x
        val field = rule.onNodeWithTag("field").fetchSemanticsNode()
        with(rule.density) {
            assertEquals(left.toPx(), field.positionInRoot.x - outer, 1f)
            assertEquals(width.toPx(), field.size.width.toFloat(), 1f)
        }
    }

    @Test
    fun `a wide screen keeps the form in a centered column`() {
        assert_field(screen = 1000.dp, left = 260.dp, width = 480.dp)
    }

    @Test
    fun `a phone keeps its usual margins`() {
        assert_field(screen = 360.dp, left = AsterSpacing.xxl, width = 360.dp - AsterSpacing.xxl * 2)
    }
}
