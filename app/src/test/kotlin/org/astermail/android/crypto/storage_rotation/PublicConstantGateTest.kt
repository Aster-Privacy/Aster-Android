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

package org.astermail.android.crypto.storage_rotation

import io.mockk.every
import io.mockk.mockk
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicConstantGateTest {

    private fun store(mail_retired: Boolean, readable: Boolean = true): SessionKeyStore {
        val store = mockk<SessionKeyStore>()
        every { store.public_constants_retired() } returns false
        every { store.legacy_storage_keys_retired() } returns true
        every { store.mail_legacy_retired() } returns mail_retired
        every { store.mail_legacy_retirement_readable() } returns readable
        return store
    }

    private fun due(store: SessionKeyStore): Boolean =
        public_constant_verify_due_for(
            store = store,
            data_kek_random = true,
            key_matches = true,
            envelope_clean = true,
        )

    @Test
    fun the_service_gate_waits_for_mail_retirement() {
        assertFalse(due(store(mail_retired = false)))
    }

    @Test
    fun the_service_gate_opens_once_mail_is_retired() {
        assertTrue(due(store(mail_retired = true)))
    }

    @Test
    fun an_unreadable_mail_retirement_marker_never_opens_the_gate() {
        assertFalse(due(store(mail_retired = true, readable = false)))
    }
}
