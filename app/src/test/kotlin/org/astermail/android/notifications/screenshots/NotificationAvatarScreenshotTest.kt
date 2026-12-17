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


package org.astermail.android.notifications.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.notifications.NotificationAvatars
import org.astermail.android.notifications.notification_initials_plan
import org.astermail.android.notifications.square_logo_bitmap
import org.astermail.android.notifications.square_photo_bitmap
import org.astermail.android.ui.mail.sender_logo_padding_ratio
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class NotificationAvatarScreenshotTest {

    private val icon_px = 192
    private val row_h = 240
    private val width = 1080

    private fun sample_photo(): Bitmap {
        val photo = Bitmap.createBitmap(300, 220, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(photo)
        val sky = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 220f, Color.rgb(120, 170, 220), Color.rgb(70, 130, 60), Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, 300f, 220f, sky)
        val fur = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(176, 120, 72) }
        canvas.drawOval(RectF(95f, 40f, 205f, 200f), fur)
        canvas.drawOval(RectF(70f, 30f, 120f, 120f), fur.apply { color = Color.rgb(120, 80, 45) })
        canvas.drawOval(RectF(180f, 30f, 230f, 120f), fur)
        val eye = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 25, 20) }
        canvas.drawCircle(130f, 100f, 9f, eye)
        canvas.drawCircle(170f, 100f, 9f, eye)
        canvas.drawOval(RectF(137f, 130f, 163f, 150f), eye)
        return photo
    }

    private fun sample_logo(): Bitmap {
        val logo = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(logo)
        canvas.drawRoundRect(RectF(4f, 4f, 44f, 44f), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 90, 220) })
        return logo
    }

    private fun draw_masked(canvas: Canvas, icon: Bitmap, left: Float, top: Float) {
        canvas.save()
        canvas.clipPath(Path().apply { addCircle(left + icon_px / 2f, top + icon_px / 2f, icon_px / 2f, Path.Direction.CW) })
        canvas.drawBitmap(icon, null, RectF(left, top, left + icon_px, top + icon_px), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
    }

    private fun draw_row(canvas: Canvas, index: Int, app_icon: Bitmap?, large_icon: Bitmap?, title: String, dark: Boolean) {
        val top = 24f + index * (row_h + 24f)
        val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) Color.rgb(40, 42, 48) else Color.WHITE }
        canvas.drawRoundRect(RectF(24f, top, width - 24f, top + row_h), 48f, 48f, card)
        val icon_top = top + (row_h - icon_px) / 2f
        if (app_icon != null) draw_masked(canvas, app_icon, 48f, icon_top)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.WHITE else Color.rgb(20, 20, 24)
            textSize = 48f
        }
        canvas.drawText(title, 48f + icon_px + 36f, top + row_h / 2f + 16f, text)
        if (large_icon != null) draw_masked(canvas, large_icon, width - 48f - icon_px, icon_top)
    }

    private fun shoot(dark: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val app_icon = NotificationAvatars.app_icon(context)
        val initials = requireNotNull(NotificationAvatars.offline_icon(context, notification_initials_plan("Dana", "dana@example.org")))
        val photo = square_photo_bitmap(sample_photo(), icon_px, Color.WHITE)
        val logo = square_logo_bitmap(sample_logo(), icon_px, Color.WHITE, sender_logo_padding_ratio)
        val rows = listOf("Photo" to photo, "Initials" to initials, "Logo" to logo, "App icon" to app_icon)
        val output = Bitmap.createBitmap(width, 24 + rows.size * (row_h + 24), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(if (dark) Color.rgb(16, 16, 20) else Color.rgb(226, 228, 234))
        rows.forEachIndexed { index, (title, icon) -> draw_row(canvas, index, app_icon, icon, title, dark) }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/notifications").apply { mkdirs() }
        File(dir, "notification_avatar_${if (dark) "dark" else "light"}.png").outputStream().use {
            output.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun light() = shoot(dark = false)

    @Test
    fun dark() = shoot(dark = true)
}
