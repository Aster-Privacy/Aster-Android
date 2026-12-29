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

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LinkDeviceWarningTest {

    @Test
    fun `the warning names the keys and a code from someone else`() {
        val warning = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.link_device_confirm_warning)

        assertTrue(warning, "encryption keys" in warning)
        assertTrue(warning, "someone else gave you this code" in warning)
    }

    @Test
    fun `a device name is quoted, cleaned and cut short`() {
        assertEquals("\u201CAster  support\u201D", shown_device_name("Aster\n\u202Esupport"))
        assertEquals(66, shown_device_name("a".repeat(200))?.length)
        assertEquals(null, shown_device_name("  "))
    }
}
