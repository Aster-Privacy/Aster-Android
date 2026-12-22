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

package org.astermail.android.guard

import android.app.Application
import android.app.KeyguardManager
import android.os.Bundle
import android.os.Looper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.security.Signature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GuardSignPromptTest {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val shown_after_state_was_saved = mutableListOf<Boolean>()
    private lateinit var controller: ActivityController<FragmentActivity>

    @Before
    fun set_up() {
        controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(activity.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        mockkStatic(BiometricManager::class)
        every { BiometricManager.from(any()) } returns mockk {
            every { canAuthenticate(any()) } returns BiometricManager.BIOMETRIC_SUCCESS
        }
        mockkObject(GuardActionKey)
        every { GuardActionKey.prepare_signature(any()) } returns
            guard_sign_prep.ready(Signature.getInstance("SHA256withECDSA"), needs_crypto_object = true)
        mockkConstructor(BiometricPrompt::class)
        every { anyConstructed<BiometricPrompt>().authenticate(any(), any()) } answers {
            shown_after_state_was_saved += activity.supportFragmentManager.isStateSaved
        }
    }

    @After
    fun tear_down() {
        scope.cancel()
        unmockkAll()
    }

    private fun sign(): Deferred<guard_sign_result> =
        scope.async { guard_sign(controller.get(), "prompt_alias", ByteArray(4), "title", "subtitle") }

    private fun settle(done: () -> Boolean = { false }) {
        repeat(50) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun prompt_shows_at_once_while_the_app_is_open() {
        val result = sign()
        settle { shown_after_state_was_saved.isNotEmpty() }
        assertEquals(listOf(false), shown_after_state_was_saved)
        assertFalse(result.isCompleted)
    }

    @Test
    fun prompt_waits_until_the_app_is_open_again() {
        controller.pause().stop().saveInstanceState(Bundle())
        val result = sign()
        settle()
        verify(exactly = 1) { GuardActionKey.prepare_signature("prompt_alias") }
        assertEquals(emptyList<Boolean>(), shown_after_state_was_saved)
        assertFalse(result.isCompleted)
        controller.start().resume()
        settle { shown_after_state_was_saved.isNotEmpty() }
        assertEquals(listOf(false), shown_after_state_was_saved)
    }

    @Test
    fun closing_the_screen_while_waiting_counts_as_canceled() {
        controller.pause().stop()
        val result = sign()
        settle()
        controller.destroy()
        settle { result.isCompleted }
        assertTrue(result.isCompleted)
        assertEquals(guard_sign_result.canceled, result.getCompleted())
    }
}
