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

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class VaultWriteFormatTest {

    private fun snapshot(format: Int) = ServerVaultSnapshot("vault", "nonce", "sha", server_vault_format = format)

    @Test
    fun `a write never sends a lower format than the server stores`() {
        val bare = JSONObject().put("identity_key", "identity")

        assertEquals(2, vault_format_for_write(bare, snapshot(2)))
    }

    @Test
    fun `a master key vault keeps its own format when the server reports less`() {
        val with_kek = JSONObject().put("data_kek", "a2V5")

        assertEquals(2, vault_format_for_write(with_kek, snapshot(1)))
        assertEquals(3, vault_format_for_write(JSONObject().put("vault_format", 3), snapshot(2)))
    }

    @Test
    fun `the stored format is read from the vault reply`() {
        assertEquals(2, parse_server_vault_format(buildJsonObject { put("vault_format", JsonPrimitive(2)) }))
        assertEquals(1, parse_server_vault_format(buildJsonObject { put("vault_sha256", JsonPrimitive("x")) }))
        assertEquals(1, parse_server_vault_format(null))
    }
}
