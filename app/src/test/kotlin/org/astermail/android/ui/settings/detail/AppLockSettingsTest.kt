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

package org.astermail.android.ui.settings.detail

import org.astermail.android.R
import org.astermail.android.security.AppLockTimeout
import org.astermail.android.ui.settings.settings_search_index
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockSettingsTest {

    private fun position(label_res: Int): Int = settings_search_index.indexOfFirst { it.label_res == label_res }

    @Test
    fun search_lists_the_lock_under_app_access_ahead_of_authentication_and_vanguard() {
        val app_access = position(R.string.section_app_access)
        assertTrue(app_access >= 0)
        listOf(R.string.app_lock_pin, R.string.app_lock_use_biometric, R.string.app_lock_timeout_title).forEach {
            assertTrue(position(it) > app_access)
            assertTrue(position(it) < position(R.string.section_authentication))
            assertTrue(position(it) < position(R.string.section_vanguard))
        }
    }

    @Test
    fun offers_the_timeouts_the_feature_promises() {
        val labels = AppLockTimeout.entries.map { app_lock_timeout_label(it) }
        assertEquals(AppLockTimeout.entries.size, labels.toSet().size)
        assertTrue(
            AppLockTimeout.entries.containsAll(
                listOf(
                    AppLockTimeout.IMMEDIATELY,
                    AppLockTimeout.ONE_MINUTE,
                    AppLockTimeout.FIVE_MINUTES,
                    AppLockTimeout.FIFTEEN_MINUTES,
                ),
            ),
        )
    }
}
