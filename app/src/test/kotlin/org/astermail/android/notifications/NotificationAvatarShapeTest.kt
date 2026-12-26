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
import android.graphics.drawable.BitmapDrawable
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.astermail.android.ui.mail.sender_logo_padding_ratio
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "xxhdpi", application = Application::class)
class NotificationAvatarShapeTest {

    private val size = 192
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val initials_plan = notification_initials_plan("Dana", "dana@example.org")

    private fun solid(width: Int, height: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(Color.BLUE) }

    private fun assert_round(label: String, avatar: Bitmap) {
        val icon = requireNotNull(sender_person("Dana", "dana@example.org", avatar).icon)
        val shown = (icon.loadDrawable(context) as BitmapDrawable).bitmap
        val last = shown.width - 1
        val mid = shown.width / 2
        assertEquals("$label is square", shown.width, shown.height)
        listOf(0 to 0, last to 0, 0 to last, last to last).forEach { (x, y) ->
            assertEquals("$label corner $x,$y", 0, Color.alpha(shown.getPixel(x, y)))
        }
        listOf(mid to 1, 1 to mid, last - 1 to mid, mid to last - 1, mid to mid).forEach { (x, y) ->
            assertEquals("$label pixel $x,$y", avatar.getPixel(x, y), shown.getPixel(x, y))
        }
    }

    @Test
    fun a_sender_photo_is_round() {
        assert_round("photo", square_photo_bitmap(solid(240, 160), size, Color.WHITE))
    }

    @Test
    fun a_solid_brand_logo_is_round() {
        assert_round("solid logo", sender_logo_bitmap(solid(180, 180), size, Color.WHITE))
    }

    @Test
    fun a_plated_brand_logo_is_round() {
        assert_round("plated logo", square_logo_bitmap(solid(40, 40), size, Color.WHITE, sender_logo_padding_ratio))
    }

    @Test
    fun the_aster_logo_is_round() {
        val plan = NotificationAvatarPlan.SystemLogo("system@astermail.org", initials_plan)
        val avatar = runBlocking { NotificationAvatars.large_icon(context, plan, NotificationAvatarBudget()) }
        assert_round("aster logo", requireNotNull(avatar))
    }

    @Test
    fun initials_are_round() {
        assert_round("initials", requireNotNull(NotificationAvatars.offline_icon(context, initials_plan)))
    }
}
