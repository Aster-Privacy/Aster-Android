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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import org.astermail.android.R
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.mail.format_full_datetime
import org.astermail.android.ui.mail.snooze_sheet
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1300dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnoozeSheetLabelTest : ComposeWindowTest() {

    @Test
    fun `a quick choice reports the date shown on its row`() {
        val picked = mutableListOf<Pair<String, String>>()
        show { snooze_sheet(on_close = {}, on_pick = { iso, label -> picked += iso to label }) }

        tap(rule.onNode(hasText(text(R.string.snooze_next_week)) and hasClickAction()))

        val (iso, label) = picked.single()
        assertEquals(java.time.Instant.parse(iso).toEpochMilli().format_full_datetime(), label)
        rule.onNode(hasText(text(R.string.snooze_next_week)) and hasText(label)).assertExists()
    }
}
