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

package org.astermail.android.auth

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OlderRecoveryBackupTest {

    private fun vault() = JSONObject().put("recovery_codes", JSONArray(listOf("ASTER-AAAA-BBBB-CCCC-DDDD")))

    @Test
    fun `an unversioned backup is older`() {
        assertTrue(is_older_recovery_backup(vault()))
    }

    @Test
    fun `a versioned backup is current`() {
        assertFalse(is_older_recovery_backup(vault().put(RecoveryBackupVaultFields.FORMAT_V2, true)))
        assertFalse(is_older_recovery_backup(vault().put(RecoveryBackupVaultFields.GENERATION, 1024L)))
    }

    @Test
    fun `an account without codes is left alone`() {
        assertFalse(is_older_recovery_backup(JSONObject()))
    }
}
