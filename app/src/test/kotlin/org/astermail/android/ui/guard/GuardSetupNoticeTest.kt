//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.guard

import androidx.biometric.BiometricPrompt
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.R
import org.astermail.android.guard.GuardKeysNotSavedException
import org.astermail.android.guard.GuardNoLockScreenException
import org.astermail.android.guard.LOCKOUT_REASON
import org.astermail.android.guard.guard_error_message
import org.astermail.android.guard.guard_error_message_for
import org.astermail.android.guard.guard_sign_result
import org.astermail.android.guard.map_prompt_error
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardSetupNoticeTest {
    @Test
    fun a_phone_without_a_screen_lock_never_reaches_key_creation() = runTest {
        val deps = default_guard_setup_deps(mockk(), mockk()) { false }
        val failure = runCatching { deps.create_action_key("notice_alias") }.exceptionOrNull()
        assertTrue(failure is GuardNoLockScreenException)
    }

    @Test
    fun each_sign_result_has_its_own_notice() {
        assertEquals(guard_setup_notice.locked_out, guard_sign_notice(map_prompt_error(BiometricPrompt.ERROR_LOCKOUT)))
        assertEquals(guard_setup_notice.locked_out, guard_sign_notice(guard_sign_result.failed(LOCKOUT_REASON)))
        assertEquals(guard_setup_notice.key_lost, guard_sign_notice(guard_sign_result.key_lost))
        assertEquals(guard_setup_notice.no_lock_screen, guard_sign_notice(guard_sign_result.no_lock_screen))
        assertEquals(guard_setup_notice.canceled, guard_sign_notice(guard_sign_result.canceled))
        assertEquals(guard_setup_notice.failed, guard_sign_notice(guard_sign_result.failed("prompt_1")))
    }

    @Test
    fun unsaved_keys_say_to_check_storage() {
        assertEquals(
            guard_error_message(R.string.guard_error_keys_not_saved),
            guard_error_message_for(GuardKeysNotSavedException()),
        )
    }
}
