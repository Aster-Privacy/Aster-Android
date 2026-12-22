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
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.TopToastState
import org.astermail.android.ui.common.current_toast_clearance_px
import org.astermail.android.ui.common.keeps_toast_above
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.common.toast_edge_for
import org.astermail.android.ui.common.top_toast_overlay
import org.astermail.android.ui.mail.select_mode_bottom_bar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h480dp-xxhdpi", application = Application::class)
class BottomToastScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            val component = ComponentName(app, ComponentActivity::class.java)
            val package_manager = Shadows.shadowOf(app.packageManager)
            package_manager.addActivityIfNotPresent(component)
            package_manager.addIntentFilterForActivity(
                component,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private var root: View? = null

    private fun save(name: String) {
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/bottom_toast").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun show(obstacle: @Composable (Modifier) -> Unit) {
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors)) {
                    obstacle(Modifier.testTag("obstacle"))
                    val edge = toast_edge_for(null)
                    val clearance = with(LocalDensity.current) { current_toast_clearance_px().toDp() }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        top_toast_overlay(
                            state = TopToastState(message = "Archived", undo_label = "Undo", on_undo = {}, key = 1L),
                            on_dismiss = {},
                            edge = edge,
                            bottom_clearance = clearance,
                        )
                    }
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
    }

    private fun bounds_of_obstacle(): Rect =
        compose_rule.onNodeWithTag("obstacle", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun assert_toast_is_above_the_obstacle() {
        val message = compose_rule.onNodeWithText("Archived", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val obstacle = bounds_of_obstacle()
        val gap = with(compose_rule.density) { 10.dp.toPx() }
        assertTrue("toast ${message.bottom} obstacle ${obstacle.top}", message.bottom + gap <= obstacle.top)
        val middle = with(compose_rule.density) { 240.dp.toPx() }
        assertTrue("toast ${message.top} should be in the lower half", message.top > middle)
    }

    @Test
    fun the_toast_sits_above_the_compose_button() {
        show { tag ->
            Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomEnd) {
                Box(tag.size(56.dp).background(AsterMaterial.colors.accent_blue, CircleShape))
            }
        }
        save("compose_button")
        assert_toast_is_above_the_obstacle()
    }

    @Test
    fun the_toast_sits_above_the_selection_bar() {
        show { tag ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                select_mode_bottom_bar(
                    selected_count = 2,
                    custom_actions = listOf("archive", "delete", "mark_read"),
                    on_action = {},
                    on_more = {},
                    current_folder = "inbox",
                    modifier = tag,
                )
            }
        }
        save("selection_bar")
        assert_toast_is_above_the_obstacle()
    }

    @Test
    fun the_toast_sits_above_a_tall_reply_bar() {
        show { tag ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Box(tag.fillMaxWidth().keeps_toast_above().height(108.dp).background(AsterMaterial.colors.border_primary))
            }
        }
        save("tall_bar")
        assert_toast_is_above_the_obstacle()
        val expected = with(compose_rule.density) { 108.dp.toPx() }
        assertEquals(expected, bounds_of_obstacle().height, 1f)
    }
}
