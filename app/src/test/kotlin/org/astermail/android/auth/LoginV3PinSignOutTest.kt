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

class LoginV3PinSignOutTest {

    private val repository = File("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt")
        .readText()
        .replace("\r\n", "\n")

    private fun body_of(signature: String): String {
        val start = repository.indexOf(signature)
        assertTrue("missing $signature", start >= 0)
        val end = repository.indexOf("\n    @", start + 1).let { annotated ->
            val plain = Regex("\n    (private |internal )?(suspend )?fun ").find(repository, start + signature.length)?.range?.first ?: -1
            listOf(annotated, plain).filter { it > start }.minOrNull() ?: repository.length
        }
        return repository.substring(start, end)
    }

    @Test
    fun sign_out_keeps_the_newer_sign_in_pins() {
        val body = body_of("private suspend fun sign_out_internal(")
        assertFalse("sign-out must not remove newer sign-in pins", body.contains("login_pins."))
    }

    @Test
    fun deleting_the_account_removes_its_pins() {
        val body = body_of("suspend fun delete_account(")
        assertTrue(body.contains("login_pins.unpin_v3_for_account("))
    }
}
