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

package org.astermail.android.ui.auth.screenshots

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import org.astermail.android.auth.RecoveryReview
import org.astermail.android.ui.auth.review_security_step
import org.astermail.android.ui.common.ComposeWindowTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewSecurityIconTest : ComposeWindowTest() {

    private fun show_review(recovery_email_set: Boolean) = show {
        Column {
            review_security_step(
                review = RecoveryReview(
                    codes_remaining = 8,
                    second_factors_removed = true,
                    recovery_email_set = recovery_email_set,
                ),
                account_address = "",
                keys_left_locked = false,
                on_sign_in = {},
            )
        }
    }

    @Test
    fun `a missing recovery email gets the warning icon`() {
        show_review(recovery_email_set = false)
        rule.onAllNodesWithTag("review_row_warning", useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithTag("review_row_check", useUnmergedTree = true).assertCountEquals(3)
    }

    @Test
    fun `a kept recovery email gets the check icon`() {
        show_review(recovery_email_set = true)
        rule.onAllNodesWithTag("review_row_warning", useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithTag("review_row_check", useUnmergedTree = true).assertCountEquals(4)
    }
}
