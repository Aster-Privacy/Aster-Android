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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import org.astermail.android.design.AcrylicSource
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.dark_semantic_colors
import org.astermail.android.design.local_acrylic
import org.astermail.android.ui.mail.Email
import org.astermail.android.ui.mail.ThreadInboxRow
import org.astermail.android.ui.mail.ThreadRow
import org.astermail.android.ui.mail.conversation_stack_color
import org.astermail.android.ui.mail.group_by_thread
import org.astermail.android.ui.mail.inbox_row_surface_color
import org.astermail.android.ui.mail.register_compose_activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class ConversationStackRowTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private fun thread(count: Int): ThreadRow = group_by_thread(
        listOf(
            Email(
                id = "m$count",
                sender_name = "Jordan Lee",
                sender_email = "jordan@example.org",
                subject = "Quarterly report",
                preview = "Here is the final version.",
                received_at = 1_765_500_000_000L,
                is_read = true,
                is_starred = false,
                has_attachment = false,
                thread_id = "t$count",
                thread_message_count = count,
            ),
        ),
    ).single()

    @Composable
    private fun rows(counts: List<Int>, page: Color) {
        Column(Modifier.width(411.dp)) {
            counts.forEach { count ->
                Box(Modifier.testTag("row_$count").background(page)) {
                    ThreadInboxRow(
                        thread = thread(count),
                        on_click = {},
                        on_long_click = {},
                        on_toggle_star = {},
                        is_first = false,
                        is_last = true,
                    )
                }
            }
        }
    }

    private fun show_rows(vararg counts: Int) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = true) { rows(counts.toList(), AsterMaterial.colors.bg_primary) }
        }
        compose_rule.waitForIdle()
    }

    private fun show_image_theme_rows(vararg counts: Int) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = true, glass = true, glass_opacity = 0.38f) {
                CompositionLocalProvider(local_acrylic provides AcrylicSource { drawRect(Color.Red) }) {
                    rows(counts.toList(), Color.Blue)
                }
            }
        }
        compose_rule.waitForIdle()
    }

    private fun height_of(count: Int): Float =
        compose_rule.onNodeWithTag("row_$count").getUnclippedBoundsInRoot().height.value

    private fun centre_pixel(count: Int, y_dp: Float): Int {
        val bitmap = compose_rule.onNodeWithTag("row_$count").captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width / 2, (y_dp * 2f).toInt())
    }

    @Test
    fun stacked_rows_grow_only_by_the_cards_above_them() {
        show_rows(1, 2, 3)
        assertEquals(height_of(1) + 4f, height_of(2), 0.5f)
        assertEquals(height_of(1) + 8f, height_of(3), 0.5f)
    }

    @Test
    fun cards_are_drawn_above_the_row_and_single_rows_stay_plain() {
        show_rows(1, 2, 3)
        val card = inbox_row_surface_color(dark_semantic_colors).toArgb()
        val front = conversation_stack_color(Color(card), dark_semantic_colors, 1).toArgb()
        val back = conversation_stack_color(Color(card), dark_semantic_colors, 2).toArgb()
        assertEquals(card, centre_pixel(1, 2f))
        assertEquals(front, centre_pixel(2, 2f))
        assertEquals(card, centre_pixel(2, 6f))
        assertEquals(back, centre_pixel(3, 2f))
        assertEquals(front, centre_pixel(3, 6f))
        assertEquals(card, centre_pixel(3, 10f))
    }

    @Test
    fun cards_share_the_blurred_backdrop_of_the_row_under_an_image_theme() {
        show_image_theme_rows(1, 3)
        for ((count, y) in listOf(1 to 2f, 3 to 2f, 3 to 6f, 3 to 10f)) {
            val pixel = centre_pixel(count, y)
            assertTrue("row $count at $y", AndroidColor.red(pixel) > 130 && AndroidColor.blue(pixel) < 60)
        }
    }
}
