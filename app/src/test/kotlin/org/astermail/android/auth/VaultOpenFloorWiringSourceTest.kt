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

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultOpenFloorWiringSourceTest {

    private fun read(name: String): String =
        File("src/main/kotlin/org/astermail/android/auth/$name").readText().replace("\r\n", "\n")

    private fun body_of(source: String, signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("missing $signature", start >= 0)
        val next = Regex("""\n    (private |internal |override |)(suspend )?fun """).find(source, start + signature.length)
        return source.substring(start, next?.range?.first ?: source.length)
    }

    @Test
    fun recovery_records_the_floor_for_the_recovered_account() {
        val source = read("RecoveryViewModel.kt")
        val writes = Regex("""VaultOpenFloor\.note_written\(([^)]*)\)""").findAll(source).map { it.groupValues[1] }.toList()
        assertEquals(2, writes.size)
        writes.forEach { arguments ->
            assertTrue("recovery must name the recovered account: $arguments", arguments.endsWith(", backup_binding.user_id"))
        }
    }

    @Test
    fun removing_a_stored_account_forgets_its_floor() {
        val body = body_of(read("AuthRepository.kt"), "suspend fun remove_stored_account(")
        assertTrue("VaultOpenFloor.forget(account_id)" in body)
    }

    @Test
    fun deleting_the_account_forgets_its_floor() {
        val body = body_of(read("AuthRepository.kt"), "suspend fun delete_account(")
        assertTrue("VaultOpenFloor.forget(current_id)" in body)
    }

    @Test
    fun signing_out_keeps_the_floor_for_the_next_sign_in() {
        val body = body_of(read("AuthRepository.kt"), "private suspend fun sign_out_internal(")
        assertTrue("sign-out must keep the floor", "VaultOpenFloor.forget" !in body)
    }

    @Test
    fun sign_in_and_password_change_pass_the_recovered_write_count() {
        val source = read("AuthRepository.kt")
        assertTrue("login_resp.vault_recovered_write_count" in source)
        assertTrue("?.vault_recovered_write_count" in source)
    }

    @Test
    fun the_vault_refresh_passes_the_recovered_write_count_and_never_saves_a_refused_vault() {
        val body = body_of(read("AuthRepository.kt"), "suspend fun try_refresh_vault_keys(")
        assertTrue("recovered_write_count = vault.vault_recovered_write_count" in body)
        val opened_at = body.indexOf("CryptoNative.unwrap_vault(")
        val saved_after = body.indexOf("store_server_vault()", opened_at)
        assertTrue("the refreshed vault must be saved only after it opens", opened_at in 0 until saved_after)
        val refused_at = body.indexOf("catch (refused: org.astermail.android.crypto.VaultOpenRefusedException)")
        assertTrue("a refused vault must not be saved", refused_at > opened_at && body.indexOf("throw refused", refused_at) > refused_at)
    }
}
