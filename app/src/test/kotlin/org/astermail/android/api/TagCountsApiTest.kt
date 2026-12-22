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

package org.astermail.android.api

import io.ktor.client.plugins.auth.providers.BearerTokens
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.astermail.android.api.tags.TagCountItem
import org.astermail.android.api.tags.TagsApiImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class TagCountsApiTest {
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun fetch(body: String) = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
        val tokens = object : TokenProvider {
            override suspend fun load(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun refresh(): BearerTokens? = null
            override suspend fun clear() {}
        }
        val client = ApiClient(
            base_url = server.url("/").toString().trimEnd('/'),
            token_provider = tokens,
            allow_cleartext_for_test = true,
        )
        TagsApiImpl(client).get_tag_counts()
    }

    @Test
    fun reads_the_unread_count_beside_the_total() {
        val response = fetch("""{"counts":[{"tag_token":"work","count":9,"unread_count":4}]}""")
        assertEquals(listOf(TagCountItem("work", 9, 4)), response.counts)
        assertEquals("/api/mail/v1/tags/counts", server.takeRequest().path)
    }

    @Test
    fun a_response_without_unread_counts_still_decodes() {
        val response = fetch("""{"counts":[{"tag_token":"work","count":9}]}""")
        assertEquals(9L, response.counts.single().count)
        assertNull(response.counts.single().unread_count)
    }
}
