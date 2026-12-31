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

package org.astermail.android.ui.common.screenshots

import android.app.Application
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.accountlink.AccountLinkApprovals
import org.astermail.android.accountlink.AccountLinkPrompt
import org.astermail.android.accountlink.AccountLinkRequest
import org.astermail.android.accountlink.AccountLinkUiState
import org.astermail.android.accountlink.AccountLinkViewModel
import org.astermail.android.accountlink.account_link_confirm_dialog
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.common.post_quantum_consent_dialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DecisionDialogButtonsTest : ComposeWindowTest() {

    private fun assert_full_button(tag: String) {
        val height = rule.onNodeWithTag(tag).fetchSemanticsNode().size.height
        assertEquals(with(rule.density) { 44.dp.toPx() }, height.toFloat(), 1f)
    }

    @Test
    fun `sending without the stronger protection uses a full button`() {
        var sent = 0
        show {
            post_quantum_consent_dialog(
                missing = listOf("a@example.org"),
                downgraded = emptyList(),
                on_cancel = {},
                on_send_anyway = { sent++ },
            )
        }
        assert_full_button("post_quantum_send_anyway")
        tap(rule.onNodeWithTag("post_quantum_send_anyway"))
        assertEquals(1, sent)
    }

    @Test
    fun `linking an account uses a full button`() {
        val vm = mockk<AccountLinkViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(AccountLinkUiState())
        val id = AccountLinkApprovals.shared.open(
            AccountLinkRequest("ABCD", "acct-1", "tag-1", "org.astermail.calendar"),
            AccountLinkPrompt("Aster Calendar", "a@example.org"),
        )
        try {
            show { account_link_confirm_dialog(request_id = id, on_done = {}, vm = vm) }
            assert_full_button("account_link_confirm")
            tap(rule.onNodeWithTag("account_link_confirm"))
            verify(exactly = 1) { vm.confirm(id) }
        } finally {
            AccountLinkApprovals.shared.decline(id)
        }
    }
}
