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

package org.astermail.android

import org.astermail.android.mail.ratchet.RatchetIdentityPinStore
import org.astermail.android.mail.ratchet.RatchetPlaintextCache
import org.astermail.android.mail.ratchet.RatchetStateStore
import org.astermail.android.storage.TrustedDeviceStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupSecurePrefsTest {

    private val auth_gate_graph_stores = listOf(
        RatchetStateStore.prefs_name,
        RatchetIdentityPinStore.prefs_name,
        RatchetPlaintextCache.prefs_name,
        TrustedDeviceStore.prefs_name,
        org.astermail.android.guard.GuardDeviceStore.PREFS_NAME,
    )

    @Test
    fun auth_gate_graph_stores_open_before_the_first_frame() {
        auth_gate_graph_stores.forEach { name ->
            assertTrue(name, name in startup_secure_prefs.first_frame)
        }
    }

    @Test
    fun auth_gate_graph_stores_are_not_left_for_the_deferred_warm() {
        auth_gate_graph_stores.forEach { name ->
            assertFalse(name, name in startup_secure_prefs.deferred)
        }
    }

    @Test
    fun no_namespace_is_listed_twice() {
        val all = startup_secure_prefs.first_frame + startup_secure_prefs.deferred
        assertTrue(all.size == all.toSet().size)
    }
}
