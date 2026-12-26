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

package org.astermail.android.accountlink

import io.mockk.coVerify
import io.mockk.every
import io.mockk.verify
import org.junit.Assert.assertNull
import org.junit.Test

class AccountLinkProviderApprovedTest : AccountLinkProviderConfirmTest() {

    @Test
    fun a_confirmed_request_continues_once() {
        val request = AccountLinkRequest(code, account_id, binding_tag, "")
        val id = AccountLinkApprovals.shared.open(request, AccountLinkPrompt("Aster Calendar", "a@example.org"))
        AccountLinkApprovals.shared.approve(id)

        runCatching { provider.call(AccountLinkProvider.METHOD_LINK, null, link_extras()) }
        runCatching { provider.call(AccountLinkProvider.METHOD_LINK, null, link_extras()) }

        verify(exactly = 1) { session_key_store.get_passphrase() }
        coVerify(exactly = 1) { device_code_api.verify_code(code) }
    }

    @Test
    fun a_session_for_another_account_never_reads_the_passphrase() {
        every { session_key_store.get_user_id() } returns "acct-2"
        val request = AccountLinkRequest(code, account_id, binding_tag, "")
        val id = AccountLinkApprovals.shared.open(request, AccountLinkPrompt("Aster Calendar", "a@example.org"))
        AccountLinkApprovals.shared.approve(id)

        runCatching { provider.call(AccountLinkProvider.METHOD_LINK, null, link_extras()) }

        verify(exactly = 0) { session_key_store.get_passphrase() }
        coVerify(exactly = 0) { device_code_api.verify_code(any()) }
    }

    @Test
    fun a_request_the_dialog_finished_is_reported_without_linking_again() {
        val request = AccountLinkRequest(code, account_id, binding_tag, "")
        val id = AccountLinkApprovals.shared.open(request, AccountLinkPrompt("Aster Calendar", "a@example.org"))
        AccountLinkApprovals.shared.finish(id, null)

        runCatching { provider.call(AccountLinkProvider.METHOD_LINK, null, link_extras()) }

        assertNull(AccountLinkApprovals.shared.take_result(request))
        verify(exactly = 0) { session_key_store.get_passphrase() }
        coVerify(exactly = 0) { device_code_api.verify_code(any()) }
    }
}
