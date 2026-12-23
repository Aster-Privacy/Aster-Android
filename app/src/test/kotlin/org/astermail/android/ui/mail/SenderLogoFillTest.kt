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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.EventListener
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.astermail.android.design.AsterTheme
import org.astermail.android.notifications.sender_logo_bitmap
import org.junit.After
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class SenderLogoFillTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private var compose_view: View? = null
    private val loaded = CopyOnWriteArrayList<Any>()

    @After
    fun tear_down() = Coil.reset()

    private fun opaque_logo(side: Int): Bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = side * 0.42f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText("AB", side / 2f, side * 0.65f, paint)
    }

    private fun margin_logo(side: Int): Bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
        val inset = side / 5f
        Canvas(it).drawRect(inset, inset, side - inset, side - inset, Paint().apply { color = Color.BLACK })
    }

    private fun render(logo: Bitmap, domain: String): Bitmap {
        val png = ByteArrayOutputStream().also { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(png.toResponseBody("image/png".toMediaType())).build()
        }.build()
        Coil.setImageLoader(
            ImageLoader.Builder(ApplicationProvider.getApplicationContext<Application>())
                .okHttpClient(client)
                .diskCache(null)
                .eventListener(object : EventListener {
                    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                        loaded.add(request.data)
                    }
                })
                .build(),
        )
        compose_rule.setContent {
            compose_view = LocalView.current
            AsterTheme(use_dark_theme = false) {
                Box(Modifier.background(androidx.compose.ui.graphics.Color.Green)) {
                    SenderAvatar(email = "website@$domain", name = "Studio", size = 48.dp, sender_authenticated = true)
                }
            }
        }
        compose_rule.waitUntil(timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            get_favicon_url(domain) in loaded
        }
        compose_rule.waitForIdle()
        val view = checkNotNull(compose_view)
        val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose_rule.runOnIdle { view.draw(Canvas(shot)) }
        val avatar = Bitmap.createBitmap(shot, 0, 0, 96, 96)
        save(avatar, domain)
        return avatar
    }

    private fun save(image: Bitmap, name: String) {
        val dir = File(System.getProperty("user.dir"), "build/screenshots/sender_logo").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun ring(avatar: Bitmap): List<Int> = (0 until 24).map { step ->
        val angle = 2 * Math.PI * step / 24
        avatar.getPixel((48 + cos(angle) * 45).toInt(), (48 + sin(angle) * 45).toInt())
    }

    private fun near(color: Int, level: Int): Boolean =
        listOf(Color.red(color), Color.green(color), Color.blue(color)).all { abs(it - level) <= 6 }

    @Test
    fun opaque_logo_reaches_the_edge_of_the_circle() {
        assertTrue(ring(render(opaque_logo(180), "studio-opaque.com")).all { near(it, 0) })
    }

    @Test
    fun opaque_logo_reaches_the_edge_of_the_notification_icon() {
        val icon = sender_logo_bitmap(opaque_logo(180), 96, Color.WHITE)
        save(icon, "studio-notification")
        assertTrue(ring(icon).all { near(it, 0) })
    }

    @Test
    fun small_opaque_logo_reaches_the_edge_of_the_circle() {
        assertTrue(ring(render(opaque_logo(32), "studio-small.com")).all { near(it, 0) })
    }

    @Test
    fun logo_with_a_clear_margin_keeps_its_plate() {
        val avatar = render(margin_logo(180), "studio-margin.com")
        assertTrue(ring(avatar).all { near(it, 255) })
        assertTrue(near(avatar.getPixel(48, 48), 0))
    }
}
