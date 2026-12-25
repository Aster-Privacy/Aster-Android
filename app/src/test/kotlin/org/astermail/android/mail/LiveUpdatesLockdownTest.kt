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

package org.astermail.android.mail

import org.astermail.android.notifications.persistent_push_allowed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesLockdownTest {

    @Test
    fun live_sync_pauses_in_lockdown() {
        assertTrue(live_socket_allowed(lockdown = false))
        assertFalse(live_socket_allowed(lockdown = true))
    }

    @Test
    fun the_persistent_connection_follows_its_setting_and_pauses_in_lockdown() {
        assertTrue(persistent_push_allowed(enabled = true, lockdown = false))
        assertFalse(persistent_push_allowed(enabled = true, lockdown = true))
        assertFalse(persistent_push_allowed(enabled = false, lockdown = false))
    }
}
