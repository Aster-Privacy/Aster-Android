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
import android.graphics.Color as AndroidColor
import android.os.Looper
import android.util.Base64
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.EventListener
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.contacts.ContactPhotoDirectory
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.AsterProfileResolver
import org.astermail.android.mail.AsterProfileResolverHolder
import org.astermail.android.mail.OwnAddressAvatars
import org.astermail.android.mail.SenderLookupSettings
import org.astermail.android.notifications.SenderPictureRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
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
class SenderAvatarPictureSourceTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val inline_picture = contact_photo_data_uri(AndroidColor.rgb(0x7C, 0x3A, 0xED))
    private val control_picture = "https://api.astermail.org/pictures/control.png"
    private val requests = CopyOnWriteArrayList<Request>()
    private val loaded = CopyOnWriteArrayList<Any>()

    @Before
    fun set_up() {
        ContactPhotoDirectory.clear()
        OwnAddressAvatars.clear()
        AsterProfileResolverHolder.shared = AsterProfileResolver(
            dagger.Lazy<AuthApi> { throw IllegalStateException("no network in this test") },
        )
        val png = Base64.decode(inline_picture.substringAfter(','), Base64.DEFAULT)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests.add(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(png.toResponseBody("image/png".toMediaType()))
                    .build()
            }
            .build()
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
    }

    @After
    fun tear_down() {
        AsterProfileResolverHolder.shared = null
        OwnAddressAvatars.clear()
        ContactPhotoDirectory.clear()
        Coil.reset()
    }

    private fun wait_until(condition: () -> Boolean) = compose_rule.waitUntil(timeoutMillis = 10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun render(passed: String? = null, resolved: String? = null) {
        val resolver = checkNotNull(AsterProfileResolverHolder.shared)
        resolver.prime("mallory@astermail.org", "Mallory", resolved, "#123456")
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Column {
                    SenderAvatar(
                        email = "mallory@astermail.org",
                        name = "Mallory",
                        size = 40.dp,
                        profile_picture_url = passed,
                    )
                    SenderAvatar(
                        email = "control@astermail.org",
                        name = "Control",
                        size = 40.dp,
                        profile_picture_url = control_picture,
                    )
                }
            }
        }
        wait_until { control_picture in loaded }
        compose_rule.waitForIdle()
    }

    private fun requested_urls(): Set<String> = requests.map { it.url.toString() }.toSet()

    private fun wait_for_initial() = wait_until {
        compose_rule.onAllNodesWithText("M").fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun a_passed_picture_on_another_host_shows_the_initial_and_is_never_requested() {
        render(passed = "https://images.example.net/passed.png")
        wait_for_initial()
        assertEquals(setOf(control_picture), requested_urls())
    }

    @Test
    fun a_resolved_picture_on_another_host_shows_the_initial_and_is_never_requested() {
        render(resolved = "https://images.example.net/resolved.png")
        wait_for_initial()
        assertEquals(setOf(control_picture), requested_urls())
    }

    @Test
    fun inline_pictures_still_load() {
        render(passed = inline_picture)
        wait_until { loaded.any { it is ByteArray } }
        assertEquals(setOf(control_picture), requested_urls())
    }

    @Test
    fun aster_hosted_pictures_still_load() {
        val hosted = "https://api.astermail.org/pictures/resolved.png"
        render(resolved = hosted)
        wait_until { hosted in loaded }
        assertEquals(setOf(control_picture, hosted), requested_urls())
    }

    private fun render_with_pictures_off(passed: String? = null, resolved: String? = null) {
        val settings = mockk<SenderLookupSettings>()
        every { settings.lookups_allowed() } returns false
        val resolver = AsterProfileResolver(
            dagger.Lazy<AuthApi> { throw IllegalStateException("no network in this test") },
            settings,
        )
        AsterProfileResolverHolder.shared = resolver
        resolver.prime("mallory@astermail.org", "Mallory", resolved, "#123456")
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                SenderAvatar(
                    email = "mallory@astermail.org",
                    name = "Mallory",
                    size = 40.dp,
                    profile_picture_url = passed,
                )
            }
        }
        wait_for_initial()
        compose_rule.waitForIdle()
    }

    @Test
    fun a_passed_picture_is_not_loaded_when_pictures_are_off() {
        render_with_pictures_off(passed = "https://api.astermail.org/pictures/passed.png")
        assertEquals(emptySet<String>(), requested_urls())
    }

    @Test
    fun a_resolved_picture_is_not_loaded_when_pictures_are_off() {
        render_with_pictures_off(resolved = "https://api.astermail.org/pictures/resolved.png")
        assertEquals(emptySet<String>(), requested_urls())
    }

    @Test
    fun picture_requests_carry_the_sender_picture_tag() {
        render(resolved = "https://api.astermail.org/pictures/resolved.png")
        assertTrue(requests.isNotEmpty())
        assertTrue(requests.all { it.tag(SenderPictureRequest::class.java) === SenderPictureRequest })
    }
}
