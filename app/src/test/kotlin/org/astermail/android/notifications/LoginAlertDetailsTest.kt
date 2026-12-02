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

import org.astermail.android.api.settings.SessionInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class LoginAlertDetailsTest {

    private val session = SessionInfo(
        id = "s1",
        device_type = "Desktop",
        browser = "Firefox",
        created_at = "2026-11-25T10:00:00Z",
    )

    @Test
    fun content_free_push_takes_details_from_the_session() {
        val details = login_alert_details("", "", "", "", session)

        assertEquals("Desktop", details.device)
        assertEquals("Firefox", details.browser)
        assertEquals("", details.location)
        assertEquals("2026-11-25T10:00:00Z", details.time)
    }

    @Test
    fun push_details_win_when_present() {
        val details = login_alert_details("Phone", "App", "Berlin", "2026-11-25T09:00:00Z", session)

        assertEquals(LoginAlertDetails("Phone", "App", "Berlin", "2026-11-25T09:00:00Z"), details)
    }

    @Test
    fun missing_session_leaves_blank_fields_for_the_generic_alert() {
        val details = login_alert_details("", "", "", "", null)

        assertEquals(LoginAlertDetails("", "", "", ""), details)
    }

    @Test
    fun session_fields_are_cleaned_like_push_fields() {
        val noisy = SessionInfo(
            id = "s2",
            device_type = "Desk\u0000top\n\u0085evil",
            browser = "Fire\tfox " + "x".repeat(400),
            created_at = "\u00072026-11-25T10:00:00Z\r\n",
        )

        val details = login_alert_details("", "", "", "", noisy)

        assertEquals("Desktopevil", details.device)
        assertEquals("Firefox " + "x".repeat(88), details.browser)
        assertEquals("2026-11-25T10:00:00Z", details.time)
    }
}
