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
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import compose.icons.TablerIcons
import compose.icons.tablericons.Archive
import compose.icons.tablericons.Trash
import java.io.File
import kotlin.math.abs
import org.astermail.android.design.AcrylicSource
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.local_acrylic
import org.astermail.android.ui.mail.Email
import org.astermail.android.ui.mail.ThreadInboxRow
import org.astermail.android.ui.mail.conversation_stack_height
import org.astermail.android.ui.mail.conversation_stack_pref
import org.astermail.android.ui.mail.group_by_thread
import org.astermail.android.ui.mail.inbox_card_horizontal_margin
import org.astermail.android.ui.mail.inbox_group_shape
import org.astermail.android.ui.mail.inbox_group_split
import org.astermail.android.ui.mail.register_compose_activity
import org.astermail.android.ui.mail.show_conversation_stack
import org.astermail.android.ui.mail.swipe_action_row
import org.astermail.android.ui.settings.detail.section_label
import org.astermail.android.ui.settings.detail.settings_toggle_row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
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
@Config(sdk = [35], qualifiers = "w411dp-h1000dp-xhdpi", application = Application::class)
class ConversationStackRowTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun reset_pref() {
        context.getSharedPreferences("aster_conversation_stack", 0).edit().clear().commit()
        conversation_stack_pref.load(context)
    }

    private fun email(id: String, sender: String, subject: String, preview: String, count: Int, unread: Boolean) =
        Email(
            id = id,
            sender_name = sender,
            sender_email = "$id@example.org",
            subject = subject,
            preview = preview,
            received_at = 1_765_500_000_000L - id.removePrefix("r").toLong() * 3_600_000L,
            is_read = !unread,
            is_starred = false,
            has_attachment = false,
            thread_id = "t_$id",
            thread_message_count = count,
        )

    private val today = listOf(
        email("r1", "Jordan Lee", "Dinner on Friday", "Does seven work for you?", 4, true),
        email("r2", "Garden Club", "Spring meetup", "We meet at the park at noon.", 1, true),
        email("r3", "Sam Rivera", "Photos from the trip", "I uploaded the rest today.", 2, false),
    )

    private val earlier = listOf(
        email("r4", "Priya Nair", "Project notes", "I added my comments to the last page.", 2, true),
        email("r5", "City Library", "Your loan ends soon", "Two books are due next week.", 1, false),
        email("r6", "Alex Chen", "Flat viewing", "The agent can do Tuesday at ten.", 12, false),
        email("r7", "Morgan Diaz", "Invoice for March", "The file is attached.", 3, false),
        email("r8", "Book Fair", "Your ticket", "Show this code at the door.", 1, false),
    )

    @Composable
    private fun row(email: Email, index: Int, last: Int, selected: Set<String>) {
        val thread = group_by_thread(listOf(email)).single()
        Box(Modifier.testTag("row_${email.id}")) {
            ThreadInboxRow(
                thread = thread,
                on_click = {},
                on_long_click = {},
                on_toggle_star = {},
                is_selected = thread.thread_id in selected,
                select_mode = selected.isNotEmpty(),
                is_first = index == 0,
                is_last = index == last,
            )
        }
    }

    @Composable
    private fun heading(text: String) {
        Text(
            text = text,
            color = AsterMaterial.colors.text_secondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(start = 26.dp, top = 14.dp, bottom = 8.dp),
        )
    }

    @Composable
    private fun list(selected: Set<String>, page: Color) {
        Column(Modifier.width(411.dp).background(page).padding(bottom = 12.dp).testTag("shot")) {
            heading("Today")
            today.forEachIndexed { index, item -> row(item, index, today.lastIndex, selected) }
            heading("Earlier")
            earlier.forEachIndexed { index, item -> row(item, index, earlier.lastIndex, selected) }
        }
    }

    private fun show(dark: Boolean, selected: Set<String> = emptySet()) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) { list(selected, AsterMaterial.colors.bg_primary) }
        }
        compose_rule.waitForIdle()
    }

    private fun set_stack(on: Boolean) {
        compose_rule.runOnIdle { conversation_stack_pref.set(context, on) }
        compose_rule.waitForIdle()
    }

    private fun capture(tag: String = "shot"): Bitmap {
        compose_rule.waitForIdle()
        return compose_rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
    }

    private fun save(name: String) {
        val dir = File(System.getProperty("user.dir"), "build/screenshots/conversation_stack").apply { mkdirs() }
        repeat(10) {
            Thread.sleep(100)
            compose_rule.waitForIdle()
        }
        val bitmap = capture()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun channel_gap(first: Int, second: Int): Int =
        listOf(0, 8, 16, 24).maxOf { shift -> abs((first shr shift and 255) - (second shr shift and 255)) }

    private fun height_of(id: String): Float =
        compose_rule.onNodeWithTag("row_$id").getUnclippedBoundsInRoot().height.value

    @Test
    fun only_conversations_grow_when_stacking_is_on() {
        show(dark = true)
        val ids = listOf("r2", "r3", "r7", "r8")
        val before = ids.associateWith { height_of(it) }
        val singles = listOf("r2", "r8").map { capture("row_$it") }
        set_stack(true)
        assertEquals(before.getValue("r2"), height_of("r2"), 0.01f)
        assertEquals(before.getValue("r8"), height_of("r8"), 0.01f)
        assertEquals(before.getValue("r3") + 11f, height_of("r3"), 0.5f)
        assertEquals(before.getValue("r7") + 20f, height_of("r7"), 0.5f)
        listOf("r2", "r8").forEachIndexed { index, id ->
            val was = singles[index]
            val now = capture("row_$id")
            val differing = (0 until minOf(was.height, now.height)).flatMap { y ->
                (0 until was.width).filter { x -> channel_gap(was.getPixel(x, y), now.getPixel(x, y)) > 1 }.map { x -> x to y }
            }
            assertTrue(
                "$id ${was.height}/${now.height} ${differing.size} x=${differing.minOfOrNull { it.first }}..${differing.maxOfOrNull { it.first }} y=${differing.minOfOrNull { it.second }}..${differing.maxOfOrNull { it.second }}",
                was.height == now.height && differing.isEmpty(),
            )
        }
        set_stack(false)
        ids.forEach { assertEquals(before.getValue(it), height_of(it), 0.01f) }
    }

    @Test
    fun cards_share_the_blurred_backdrop_of_the_row_under_an_image_theme() {
        conversation_stack_pref.set(context, true)
        compose_rule.setContent {
            AsterTheme(use_dark_theme = true, glass = true, glass_opacity = 0.38f) {
                CompositionLocalProvider(local_acrylic provides AcrylicSource { drawRect(Color.Red) }) {
                    list(emptySet(), Color.Blue)
                }
            }
        }
        val bitmap = capture("row_r6")
        for (y in listOf(5f, 14f, 30f)) {
            val pixel = bitmap.getPixel(bitmap.width / 2, (y * 2f).toInt())
            assertTrue("at $y", AndroidColor.red(pixel) > 130 && AndroidColor.blue(pixel) < 60)
        }
        val gap = bitmap.getPixel(bitmap.width / 2, 19)
        assertTrue("gap", AndroidColor.blue(gap) > 200)
    }

    private fun assert_cards_match_a_normal_row(dark: Boolean) {
        conversation_stack_pref.set(context, true)
        show(dark = dark)
        val single = capture("row_r8")
        val expected = single.getPixel(single.width / 2, 8)
        val stacked = capture("row_r7")
        for (y in listOf(10, 28, 50)) {
            assertEquals("at $y", expected, stacked.getPixel(stacked.width / 2, y))
        }
    }

    @Test fun cards_match_a_normal_row_in_light() = assert_cards_match_a_normal_row(dark = false)

    @Test fun cards_match_a_normal_row_in_dark() = assert_cards_match_a_normal_row(dark = true)

    private fun render_list(name: String, dark: Boolean, on: Boolean = true, selected: Set<String> = emptySet()) {
        conversation_stack_pref.set(context, on)
        show(dark = dark, selected = selected)
        save(name)
    }

    @Test fun list_light() = render_list("1_stacked_light", dark = false)

    @Test fun list_dark() = render_list("2_stacked_dark", dark = true)

    @Test fun selected_light() = render_list("3_selected_light", dark = false, selected = setOf("t_r1", "t_r3", "t_r5", "t_r6"))

    @Test fun selected_dark() = render_list("4_selected_dark", dark = true, selected = setOf("t_r1", "t_r3", "t_r5", "t_r6"))

    private fun render_swipe(name: String, dark: Boolean) {
        conversation_stack_pref.set(context, true)
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.width(411.dp).background(AsterMaterial.colors.bg_primary).padding(vertical = 12.dp).testTag("shot")) {
                    today.forEachIndexed { index, item ->
                        val top = conversation_stack_height(item.thread_message_count, show_conversation_stack())
                        val is_last = index == today.lastIndex
                        swipe_action_row(
                            start_action = "archive",
                            end_action = "trash",
                            start_label = "Archive",
                            end_label = "Delete",
                            start_icon = TablerIcons.Archive,
                            end_icon = TablerIcons.Trash,
                            start_color = AsterMaterial.colors.accent_blue,
                            end_color = Color(0xFFF4605C),
                            on_swipe_start = {},
                            on_swipe_end = {},
                            modifier = Modifier.testTag("swipe_${item.id}"),
                            background_shape = inbox_group_shape(index == 0, is_last),
                            background_padding = PaddingValues(
                                start = inbox_card_horizontal_margin,
                                top = top,
                                end = inbox_card_horizontal_margin,
                                bottom = if (is_last) 0.dp else inbox_group_split,
                            ),
                        ) {
                            row(item, index, today.lastIndex, emptySet())
                        }
                    }
                }
            }
        }
        compose_rule.waitForIdle()
        compose_rule.onNodeWithTag("swipe_r1").performTouchInput {
            down(center)
            repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(-24f, 0f)) }
        }
        save(name)
    }

    @Test fun swipe_light() = render_swipe("5_swiping_light", dark = false)

    @Test fun swipe_dark() = render_swipe("6_swiping_dark", dark = true)

    private fun render_image_theme(name: String, dark: Boolean) {
        conversation_stack_pref.set(context, true)
        val wallpaper = Brush.linearGradient(
            if (dark) listOf(Color(0xFF14324A), Color(0xFF4A2140)) else listOf(Color(0xFFB7DCF2), Color(0xFFF2C9C0)),
        )
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark, glass = true, glass_opacity = 0.5f) {
                CompositionLocalProvider(local_acrylic provides AcrylicSource { drawRect(wallpaper) }) {
                    Box(Modifier.background(wallpaper)) { list(emptySet(), Color.Transparent) }
                }
            }
        }
        save(name)
    }

    @Test fun image_theme_light() = render_image_theme("7_image_theme_light", dark = false)

    @Test fun image_theme_dark() = render_image_theme("8_image_theme_dark", dark = true)

    private fun render_setting(name: String, dark: Boolean) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.width(411.dp).background(AsterMaterial.colors.bg_primary).padding(16.dp).testTag("shot")) {
                    section_label(context.getString(org.astermail.android.R.string.conversation_stack))
                    AsterCard(modifier = Modifier.fillMaxWidth()) {
                        settings_toggle_row(
                            title = context.getString(org.astermail.android.R.string.conversation_stack),
                            subtitle = context.getString(org.astermail.android.R.string.conversation_stack_subtitle),
                            checked = show_conversation_stack(),
                            on_change = {},
                        )
                    }
                }
            }
        }
        save(name)
    }

    @Test fun setting_light() = render_setting("9_setting_default_light", dark = false)
}
