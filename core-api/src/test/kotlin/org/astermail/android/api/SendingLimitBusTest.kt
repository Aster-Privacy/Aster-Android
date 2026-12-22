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
import kotlinx.serialization.json.Json
import org.astermail.android.api.account.AccountStatusResponse
import org.astermail.android.api.settings.AliasInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SendingLimitBusTest {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = ApiClient(
        base_url = "http://127.0.0.1:1",
        token_provider = object : TokenProvider {
            override suspend fun load(): BearerTokens? = null
            override suspend fun refresh(): BearerTokens? = null
            override suspend fun clear() {}
        },
        allow_cleartext_for_test = true,
    )

    @Before
    @After
    fun reset() = SendingLimitBus.reset()

    private fun refusal(can_verify: Boolean) =
        """{"error":"Sending is limited","code":"SENDING_LIMITED","details":{"upgrade_url":"https://app.astermail.org/settings/billing","can_verify_by_upgrade":$can_verify}}"""

    @Test
    fun `a refused send marks the account limited and keeps its own error type`() {
        val err = client.map_http_status(403, refusal(true))

        assertEquals(SENDING_LIMITED_CODE, (err as ApiError.ForbiddenError).code)
        assertEquals(SendingLimitState(limited = true, can_verify_by_upgrade = true), SendingLimitBus.state.value)
        assertTrue(SendingLimitBus.take_notice())
        assertFalse(SendingLimitBus.take_notice())
    }

    @Test
    fun `a refusal without the upgrade option is remembered`() {
        client.map_http_status(403, refusal(false))

        assertEquals(SendingLimitState(limited = true, can_verify_by_upgrade = false), SendingLimitBus.state.value)
    }

    @Test
    fun `other refusals leave sending alone`() {
        client.map_http_status(403, """{"error":"no","code":"SENDER_NOT_AUTHORIZED"}""")

        assertFalse(SendingLimitBus.state.value.limited)
        assertFalse(SendingLimitBus.take_notice())
    }

    @Test
    fun `quick repeated sends raise one notice and the next send raises another`() {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        SendingLimitBus.block_send()
        SendingLimitBus.block_send()
        assertTrue(SendingLimitBus.take_notice())
        assertFalse(SendingLimitBus.take_notice())
        SendingLimitBus.block_send()
        assertTrue(SendingLimitBus.take_notice())
    }

    @Test
    fun `a blocked send raises the notice and an open account does not`() {
        assertFalse(SendingLimitBus.block_send())
        assertFalse(SendingLimitBus.take_notice())

        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        assertFalse(SendingLimitBus.take_notice())
        assertTrue(SendingLimitBus.block_send())
        assertTrue(SendingLimitBus.take_notice())

        SendingLimitBus.on_status(limited = false, can_verify_by_upgrade = false)
        assertFalse(SendingLimitBus.block_send())
    }

    @Test
    fun `missing fields mean not limited and not removed`() {
        val status = json.decodeFromString<AccountStatusResponse>("{}")
        assertFalse(status.sending_limited)
        assertEquals(null, status.sending_limit_can_verify_by_upgrade)
        assertFalse(json.decodeFromString<AliasInfo>("""{"id":"a"}""").removed_for_safety)
    }

    @Test
    fun `a removed alias cannot send even when it is still enabled`() {
        assertTrue(json.decodeFromString<AliasInfo>("""{"id":"a","is_enabled":true}""").can_send)
        assertFalse(json.decodeFromString<AliasInfo>("""{"id":"a","is_enabled":true,"removed_for_safety":true}""").can_send)
    }
}
