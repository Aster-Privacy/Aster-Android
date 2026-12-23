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

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SenderPictureRedirectTest {

    private val api_host = "app.astermail.org"

    private lateinit var picture_server: MockWebServer
    private lateinit var other_server: MockWebServer

    @Before
    fun set_up() {
        picture_server = MockWebServer().apply { start() }
        other_server = MockWebServer().apply { start() }
    }

    @After
    fun tear_down() {
        picture_server.shutdown()
        other_server.shutdown()
    }

    private fun fetch(tagged: Boolean): Int {
        val client = OkHttpClient.Builder()
            .addNetworkInterceptor(sender_picture_redirect_guard { it.port == picture_server.port })
            .build()
        val request = Request.Builder()
            .url(picture_server.url("/a.png"))
            .apply { if (tagged) tag(SenderPictureRequest::class.java, SenderPictureRequest) }
            .build()
        return client.newCall(request).execute().use { it.code }
    }

    private fun redirect_to(url: HttpUrl) =
        MockResponse().setResponseCode(302).setHeader("Location", url.toString())

    private fun picture() = MockResponse().setResponseCode(200).setBody("img")

    @Test
    fun a_sender_picture_never_follows_a_redirect_to_another_host() {
        picture_server.enqueue(redirect_to(other_server.url("/x.png")))
        other_server.enqueue(picture())
        assertEquals(302, fetch(tagged = true))
        assertEquals(0, other_server.requestCount)
    }

    @Test
    fun a_later_redirect_to_another_host_is_refused_too() {
        picture_server.enqueue(redirect_to(picture_server.url("/b.png")))
        picture_server.enqueue(redirect_to(other_server.url("/x.png")))
        other_server.enqueue(picture())
        assertEquals(302, fetch(tagged = true))
        assertEquals(2, picture_server.requestCount)
        assertEquals(0, other_server.requestCount)
    }

    @Test
    fun a_sender_picture_loads_directly_or_through_an_allowed_redirect() {
        picture_server.enqueue(picture())
        assertEquals(200, fetch(tagged = true))
        picture_server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/b.png"))
        picture_server.enqueue(picture())
        assertEquals(200, fetch(tagged = true))
        assertEquals(3, picture_server.requestCount)
    }

    @Test
    fun other_images_still_follow_redirects() {
        picture_server.enqueue(redirect_to(other_server.url("/x.png")))
        other_server.enqueue(picture())
        assertEquals(200, fetch(tagged = false))
        assertEquals(1, other_server.requestCount)
    }

    @Test
    fun only_secure_aster_urls_are_allowed_redirect_targets() {
        for (url in listOf("https://app.astermail.org/a.png", "https://cdn.astermail.org/a.png", "https://aster.cx/a.png")) {
            assertTrue(url, is_aster_picture_url(url.toHttpUrl(), api_host))
        }
        for (url in listOf("https://images.example.net/a.png", "https://astermail.org.example.net/a.png", "http://app.astermail.org/a.png")) {
            assertFalse(url, is_aster_picture_url(url.toHttpUrl(), api_host))
        }
    }

    @Test
    fun only_inline_and_aster_pictures_are_allowed() {
        for (url in listOf("data:image/png;base64,AAAA", "https://api.astermail.org/a.png", "https://aster.cx/a.png")) {
            assertEquals(url, allowed_profile_picture(" $url ", api_host))
        }
        val refused = listOf(
            null,
            " ",
            "https://images.example.net/a.png",
            "https://astermail.org@example.net/a.png",
            "https://astermail.org.example.net/a.png",
            "https://example.net\\@astermail.org/a.png",
            "http://astermail.org/a.png",
            "content://media/external/images/1",
        )
        for (url in refused) assertNull(url, allowed_profile_picture(url, api_host))
    }
}
