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


package org.astermail.android.notifications

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.ui.mail.avatar_colors_for
import org.astermail.android.ui.mail.sender_logo_padding_ratio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "xxhdpi", application = Application::class)
class NotificationAvatarFillTest {

    private val size = 192
    private val photo_color = Color.rgb(176, 120, 72)
    private val logo_color = Color.rgb(30, 90, 220)

    private fun solid(width: Int, height: Int, color: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(color) }

    private fun edge_points(side: Int): List<Pair<Int, Int>> {
        val last = side - 1
        val mid = side / 2
        return listOf(0 to 0, last to 0, 0 to last, last to last, mid to 0, 0 to mid, last to mid, mid to last)
    }

    private fun assert_color(label: String, expected: Int, actual: Int) {
        val close = Color.alpha(actual) == 255 &&
            kotlin.math.abs(Color.red(expected) - Color.red(actual)) <= 2 &&
            kotlin.math.abs(Color.green(expected) - Color.green(actual)) <= 2 &&
            kotlin.math.abs(Color.blue(expected) - Color.blue(actual)) <= 2
        assertTrue("$label expected ${Integer.toHexString(expected)} got ${Integer.toHexString(actual)}", close)
    }

    private fun assert_filled(icon: Bitmap, expected: Int) {
        assertEquals(size, icon.width)
        assertEquals(size, icon.height)
        edge_points(size).forEach { (x, y) -> assert_color("pixel $x,$y", expected, icon.getPixel(x, y)) }
    }

    @Test
    fun wide_sender_photo_fills_every_edge_without_a_plate() {
        assert_filled(square_photo_bitmap(solid(240, 160, photo_color), size, Color.WHITE), photo_color)
    }

    @Test
    fun tall_sender_photo_fills_every_edge_without_a_plate() {
        assert_filled(square_photo_bitmap(solid(120, 200, photo_color), size, Color.WHITE), photo_color)
    }

    @Test
    fun small_sender_photo_is_scaled_up_to_fill_the_icon() {
        assert_filled(square_photo_bitmap(solid(96, 96, photo_color), size, Color.WHITE), photo_color)
    }

    @Test
    fun initials_fill_every_edge_of_the_icon() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val plan = notification_initials_plan("Dana", "dana@example.org")
        val icon = requireNotNull(NotificationAvatars.offline_icon(context, plan))
        assert_filled(icon, avatar_colors_for(plan.key).first.toArgb())
    }

    @Test
    fun sender_logo_plate_fills_every_edge_and_keeps_the_logo_centered() {
        val icon = square_logo_bitmap(solid(40, 40, logo_color), size, Color.WHITE, sender_logo_padding_ratio)
        assert_filled(icon, Color.WHITE)
        assert_color("center", logo_color, icon.getPixel(size / 2, size / 2))
    }

    @Test
    fun opaque_sender_logo_fills_every_edge_of_the_icon() {
        listOf(16, 64, 180, 256).forEach { side ->
            assert_filled(sender_logo_bitmap(solid(side, side, logo_color), size, Color.WHITE), logo_color)
        }
    }

    @Test
    fun opaque_logo_artwork_is_not_enlarged() {
        val logo = solid(180, 180, Color.BLACK)
        Canvas(logo).drawRect(45f, 45f, 135f, 135f, Paint().apply { color = Color.WHITE })
        val icon = sender_logo_bitmap(logo, size, Color.WHITE)
        assert_filled(icon, Color.BLACK)
        assert_color("artwork", Color.WHITE, icon.getPixel(size / 2, size / 4 + 3))
        assert_color("outside artwork", Color.BLACK, icon.getPixel(size / 2, size / 4 - 4))
    }

    @Test
    fun round_opaque_logo_reaches_the_circle_edge() {
        val logo = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        Canvas(logo).drawCircle(90f, 90f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = logo_color })
        val icon = sender_logo_bitmap(logo, size, Color.WHITE)
        assert_color("top", logo_color, icon.getPixel(size / 2, 1))
        assert_color("corner", logo_color, icon.getPixel(0, 0))
    }

    @Test
    fun wide_opaque_logo_is_not_cropped() {
        val icon = sender_logo_bitmap(solid(240, 96, logo_color), size, Color.WHITE)
        assert_filled(icon, Color.WHITE)
        assert_color("center", logo_color, icon.getPixel(size / 2, size / 2))
    }

    @Test
    fun logo_with_a_clear_margin_keeps_its_plate() {
        val logo = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        Canvas(logo).drawRect(30f, 30f, 150f, 150f, Paint().apply { color = logo_color })
        val icon = sender_logo_bitmap(logo, size, Color.WHITE)
        assert_filled(icon, Color.WHITE)
        assert_color("center", logo_color, icon.getPixel(size / 2, size / 2))
    }

    @Test
    fun app_icon_uses_the_full_bleed_adaptive_layers() {
        val layer = 324
        val mark = Bitmap.createBitmap(layer, layer, Bitmap.Config.ARGB_8888)
        Canvas(mark).drawRect(126f, 126f, 198f, 198f, Paint().apply { color = logo_color })
        val context = ApplicationProvider.getApplicationContext<Application>()
        val icon = AdaptiveIconDrawable(ColorDrawable(Color.WHITE), BitmapDrawable(context.resources, mark))
        val output = square_app_icon_bitmap(icon, size)
        assert_filled(output, Color.WHITE)
        val third = size / 3
        assert_color("mark start", logo_color, output.getPixel(third + 2, size / 2))
        assert_color("mark end", logo_color, output.getPixel(size - third - 3, size / 2))
        assert_color("outside mark", Color.WHITE, output.getPixel(third - 3, size / 2))
    }
}
