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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordChangeRefusalSourceTest {

    private val source = File("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt")
        .readText()
        .replace("\r\n", "\n")

    @Test
    fun a_refused_vault_open_is_not_reported_as_a_wrong_password() {
        val start = source.indexOf("suspend fun change_password(")
        assertTrue(start >= 0)
        val body = source.substring(start)
        val refusal = body.indexOf("catch (_: org.astermail.android.crypto.VaultOpenRefusedException)")
        val wrong_password = body.indexOf("R.string.current_password_incorrect")
        assertTrue("change_password must map a refused vault open", refusal >= 0)
        assertTrue("the refusal must be caught before the wrong password fallback", refusal < wrong_password)
        assertTrue(
            "the refusal must use its own message",
            body.substring(refusal, wrong_password).contains("R.string.password_change_vault_refused"),
        )
    }

    private fun after(start: String, from: String, until: String): String {
        val body = source.substring(source.indexOf(start).also { assertTrue(start, it >= 0) })
        return body.substring(body.indexOf(from).also { assertTrue(from, it >= 0) }).substringBefore(until)
    }

    @Test
    fun an_older_vault_copy_is_not_reported_as_a_connection_problem() {
        val refusal = after("suspend fun change_password(", "is_rolled_back_vault(", "val replaced_storage_key")
        assertTrue(refusal.contains("R.string.password_change_vault_refused"))
        assertFalse(refusal.contains("ApiError.NetworkError"))
    }
}
