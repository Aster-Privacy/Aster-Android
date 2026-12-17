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

package org.astermail.android.imports

import org.astermail.android.api.external_accounts.ExternalAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalSendFromNameTest {
    private fun state(display_name: String, email: String = "jane@example.com") = ExternalAccountsUiState(
        accounts = listOf(
            ExternalAccount(
                id = "1",
                account_token = "token-1",
                protocol = "imap",
                is_enabled = true,
            ),
        ),
        decrypted = mapOf(
            "token-1" to ExternalAccountData(
                email = email,
                display_name = display_name,
                created_at = "2026-12-16T00:00:00Z",
            ),
        ),
    )

    private fun request(state: ExternalAccountsUiState) = external_send_request(
        state = state,
        account_token = "token-1",
        to = listOf("friend@example.com"),
        cc = emptyList(),
        bcc = emptyList(),
        subject = "Hello",
        body = "<p>Hi</p>",
        attachments = emptyList(),
    )

    @Test
    fun send_request_carries_the_account_display_name() {
        assertEquals("Jane Doe", request(state("  Jane Doe ")).from_name)
    }

    @Test
    fun send_request_omits_a_blank_display_name() {
        assertNull(request(state("   ")).from_name)
    }

    @Test
    fun send_request_omits_a_display_name_that_is_only_the_address() {
        assertNull(request(state("Jane@Example.com")).from_name)
    }

    @Test
    fun send_request_keeps_the_message_fields() {
        val built = request(state("Jane Doe"))
        assertEquals("token-1", built.account_token)
        assertEquals(listOf("friend@example.com"), built.to)
        assertNull(built.attachments)
    }
}
