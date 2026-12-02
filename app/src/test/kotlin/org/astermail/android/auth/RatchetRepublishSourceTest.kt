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
import org.junit.Assert.assertTrue
import org.junit.Test

class RatchetRepublishSourceTest {

    private val source = File("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt")
        .readText()
        .replace("\r\n", "\n")

    private fun body_of(signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("missing $signature", start >= 0)
        val next = Regex("""\n    (private |internal |)(suspend )?fun """).find(source, start + signature.length)
        return source.substring(start, next?.range?.first ?: source.length)
    }

    @Test
    fun unlock_of_a_signed_in_session_schedules_the_bundle_publish() {
        val body = body_of("private fun resume_after_unlock(")
        val signed_in = body.substringAfter("if (_is_signed_in.value) {").substringBefore("return")
        assertTrue(
            "resume_after_unlock must schedule the ratchet bundle publish for a signed-in session",
            "schedule_ratchet_bootstrap(bypass_debounce = true)" in signed_in,
        )
    }

    @Test
    fun password_change_schedules_the_bundle_publish() {
        val body = body_of("suspend fun change_password(")
        assertTrue(
            "change_password must schedule the ratchet bundle publish after the keys are rewrapped",
            "schedule_ratchet_bootstrap(bypass_debounce = true)" in body,
        )
    }
}
