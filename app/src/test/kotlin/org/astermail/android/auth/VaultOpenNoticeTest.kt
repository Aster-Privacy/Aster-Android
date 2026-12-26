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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultOpenNoticeTest {
    @Test
    fun `a vault that cannot be opened stays reported until it is dismissed`() {
        var saved = emptySet<String>()
        val notice = VaultOpenNotice(load = { saved }, save = { saved = it })
        assertTrue(notice.failed.value.isEmpty())
        notice.report_failed("a")
        assertTrue("a" in VaultOpenNotice(load = { saved }).failed.value)
        notice.dismiss("a")
        assertFalse("a" in notice.failed.value)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `opening one account does not clear the notice for another`() {
        val notice = VaultOpenNotice()
        notice.report_failed("a")
        notice.report_failed("b")
        notice.report_opened("a")
        assertFalse("a" in notice.failed.value)
        assertTrue("b" in notice.failed.value)
    }

    @Test
    fun `only a vault the password cannot open counts as a failure`() {
        assertTrue(is_definite_vault_open_failure(javax.crypto.AEADBadTagException()))
        assertFalse(is_definite_vault_open_failure(org.astermail.android.crypto.UnboundVaultBelowBindingFloorException()))
        assertFalse(is_definite_vault_open_failure(org.json.JSONException("broken")))
        assertFalse(is_definite_vault_open_failure(java.io.IOException()))
        assertFalse(is_definite_vault_open_failure(OutOfMemoryError()))
    }
}
