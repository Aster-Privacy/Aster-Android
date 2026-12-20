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

import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.recovery.InitiateEmailRecoveryResponse
import org.astermail.android.api.recovery.RecoveryApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecoveryViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var application: android.app.Application
    private lateinit var recovery_api: RecoveryApi
    private lateinit var vm: RecoveryViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        application = mockk(relaxed = true)
        every { application.getString(org.astermail.android.R.string.error_password_min_length) } returns
            "Password must be at least 12 characters"
        every { application.getString(org.astermail.android.R.string.error_passwords_no_match) } returns
            "Passwords do not match"
        every { application.getString(org.astermail.android.R.string.error_invalid_recovery_code) } returns
            "Invalid recovery code format"
        every { application.getString(org.astermail.android.R.string.error_send_reset_link) } returns
            "failed to send recovery email"
        every { application.getString(org.astermail.android.R.string.error_invalid_code) } returns
            "invalid recovery code"
        every { application.getString(org.astermail.android.R.string.error_enter_full_email_address) } returns
            "enter your full email address"
        every { application.getString(org.astermail.android.R.string.error_sign_in_domain_unsupported) } returns
            "sign in with your astermail address"
        every { application.getString(org.astermail.android.R.string.error_recovery_failed) } returns
            "recovery could not be completed"
        recovery_api = mockk(relaxed = true)
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        vm = RecoveryViewModel(application, recovery_api, mockk(relaxed = true))
        vm.compute_dispatcher = dispatcher
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state has correct defaults`() {
        val state = vm.state.value
        assertEquals(RecoveryStep.email, state.step)
        assertFalse(state.is_loading)
        assertNull(state.error)
        assertEquals("", state.processing_status)
        assertTrue(state.new_codes.isEmpty())
    }

    @Test
    fun `send_recovery_email sets loading then transitions to email_sent`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("User@AsterMail.org")
        assertTrue(vm.state.value.is_loading)
        assertNull(vm.state.value.error)

        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(RecoveryStep.email_sent, state.step)
        assertFalse(state.is_loading)
        assertNull(state.error)
    }

    @Test
    fun `sending again during the cooldown reuses the link already sent`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("user@astermail.org")
        runCurrent()
        vm.go_to_other_ways()
        vm.send_reset_link()
        runCurrent()

        assertEquals(RecoveryStep.email_sent, vm.state.value.step)
        assertTrue(vm.state.value.resend_seconds > 0)
        coVerify(exactly = 1) { recovery_api.initiate_email(any()) }
    }

    @Test
    fun `going back to the email step clears the cooldown`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("user@astermail.org")
        runCurrent()
        assertTrue(vm.state.value.resend_seconds > 0)

        vm.go_to_email_step()

        assertEquals(0, vm.state.value.resend_seconds)
        assertEquals("", vm.state.value.email)

        vm.send_recovery_email("other@astermail.org")
        advanceUntilIdle()

        assertEquals(RecoveryStep.email_sent, vm.state.value.step)
        coVerify(exactly = 2) { recovery_api.initiate_email(any()) }
    }

    @Test
    fun `send_recovery_email trims and lowercases email`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("  User@AsterMail.org  ")
        advanceUntilIdle()

        coVerify {
            recovery_api.initiate_email(
                match { it.username == "user" && it.email_domain == "astermail.org" },
            )
        }
    }

    @Test
    fun `send_recovery_email rejects an address without a domain`() = runTest {
        vm.send_recovery_email("user")
        advanceUntilIdle()

        assertEquals("enter your full email address", vm.state.value.error)
        assertFalse(vm.state.value.is_loading)
        coVerify(exactly = 0) { recovery_api.initiate_email(any()) }
    }

    @Test
    fun `send_recovery_email rejects an unsupported domain`() = runTest {
        vm.send_recovery_email("user@mycompany.com")
        advanceUntilIdle()

        assertEquals("sign in with your astermail address", vm.state.value.error)
        assertFalse(vm.state.value.is_loading)
        coVerify(exactly = 0) { recovery_api.initiate_email(any()) }
    }

    @Test
    fun `send_recovery_email api failure sets error`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } throws RuntimeException("server down")

        vm.send_recovery_email("user@astermail.org")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(RecoveryStep.email, state.step)
        assertFalse(state.is_loading)
        assertEquals("failed to send recovery email", state.error)
    }

    @Test
    fun `send_recovery_email null message gives fallback error`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } throws object : Throwable(null as String?) {}

        vm.send_recovery_email("user@astermail.org")
        advanceUntilIdle()

        assertEquals("failed to send recovery email", vm.state.value.error)
    }

    @Test
    fun `go_to_code_step transitions to code and clears error`() {
        vm.go_to_code_step()

        val state = vm.state.value
        assertEquals(RecoveryStep.code, state.step)
        assertNull(state.error)
    }

    @Test
    fun `verify_code rejects code without aster prefix`() {
        vm.verify_code("WRONG-ABCDE-FGHI-JKL")

        val state = vm.state.value
        assertEquals("Invalid recovery code format", state.error)
        assertFalse(state.is_loading)
    }

    @Test
    fun `verify_code rejects code with wrong length too short`() {
        vm.verify_code("ASTER-AB")

        assertEquals("Invalid recovery code format", vm.state.value.error)
    }

    @Test
    fun `verify_code accepts the current format and sets loading`() = runTest {
        coEvery { recovery_api.initiate(any()) } throws RuntimeException("test")

        vm.verify_code("ASTER-ABCD-EFGH-IJKL-MNOP")
        assertTrue(vm.state.value.is_loading)
        advanceUntilIdle()
    }

    @Test
    fun `verify_code trims and uppercases input`() = runTest {
        coEvery { recovery_api.initiate(any()) } throws RuntimeException("test")

        vm.verify_code("  aster-abcd-efgh-ijkl-mnop  ")
        assertTrue(vm.state.value.is_loading)
        advanceUntilIdle()
    }

    @Test
    fun `verify_code api failure sets error`() = runTest {
        coEvery { recovery_api.initiate(any()) } throws RuntimeException("invalid code")

        vm.verify_code("ASTER-ABCD-EFGH-IJKL-MNOP")
        Thread.sleep(500)
        advanceUntilIdle()
        Thread.sleep(100)
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.is_loading)
        assertTrue(state.error != null)
    }

    @Test
    fun `verify_code null throwable message gives fallback`() = runTest {
        coEvery { recovery_api.initiate(any()) } throws object : Throwable(null as String?) {}

        vm.verify_code("ASTER-ABCD-EFGH-IJKL-MNOP")
        Thread.sleep(500)
        advanceUntilIdle()
        Thread.sleep(100)
        advanceUntilIdle()

        assertEquals("invalid recovery code", vm.state.value.error)
    }

    @Test
    fun `verify_code 19 chars rejected`() {
        vm.verify_code("ASTER-ABCD-EFG-IJKL")
        assertEquals("Invalid recovery code format", vm.state.value.error)
    }

    @Test
    fun `verify_code 21 chars rejected`() {
        vm.verify_code("ASTER-ABCDE-FGHI-JKLM")
        assertEquals("Invalid recovery code format", vm.state.value.error)
    }

    @Test
    fun `submit_new_password rejects short password`() {
        vm.submit_new_password("short", "short")
        assertEquals("Password must be at least 12 characters", vm.state.value.error)
    }

    @Test
    fun `submit_new_password rejects mismatched passwords`() {
        vm.submit_new_password("password12345!", "password12345?")
        assertEquals("Passwords do not match", vm.state.value.error)
    }

    @Test
    fun `submit_new_password without a recovery token reports an error instead of doing nothing`() {
        vm.submit_new_password("password12345!", "password12345!")

        val state = vm.state.value
        assertEquals("recovery could not be completed", state.error)
        assertEquals(RecoveryStep.code, state.step)
        assertFalse(state.is_loading)
    }

    @Test
    fun `submit_new_password 11 chars rejected`() {
        vm.submit_new_password("12345678901", "12345678901")
        assertEquals("Password must be at least 12 characters", vm.state.value.error)
    }

    @Test
    fun `go_to_review_security transitions to review_security and clears codes`() {
        vm.go_to_review_security()

        val state = vm.state.value
        assertEquals(RecoveryStep.review_security, state.step)
        assertTrue(state.new_codes.isEmpty())
    }

    @Test
    fun `clear_error clears error while preserving step`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } throws RuntimeException("boom")

        vm.send_recovery_email("test@astermail.org")
        advanceUntilIdle()
        assertEquals("failed to send recovery email", vm.state.value.error)

        vm.clear_error()

        assertNull(vm.state.value.error)
        assertEquals(RecoveryStep.email, vm.state.value.step)
    }

    @Test
    fun `go_back from code goes to email`() {
        vm.go_to_code_step()
        assertEquals(RecoveryStep.code, vm.state.value.step)

        vm.go_back()
        assertEquals(RecoveryStep.email, vm.state.value.step)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `go_back from email_sent returns to the confirm step`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("test@astermail.org")
        runCurrent()
        assertEquals(RecoveryStep.email_sent, vm.state.value.step)

        vm.go_back()
        assertEquals(RecoveryStep.reset_email_confirm, vm.state.value.step)
    }

    @Test
    fun `resend_reset_link waits for the cooldown then sends again`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("test@astermail.org")
        runCurrent()
        assertEquals(RecoveryStep.email_sent, vm.state.value.step)
        assertEquals(60, vm.state.value.resend_seconds)

        vm.resend_reset_link()
        runCurrent()
        coVerify(exactly = 1) { recovery_api.initiate_email(any()) }

        advanceTimeBy(61_000)
        runCurrent()
        assertEquals(0, vm.state.value.resend_seconds)

        vm.resend_reset_link()
        runCurrent()
        coVerify(exactly = 2) { recovery_api.initiate_email(any()) }
        assertEquals(RecoveryStep.email_sent, vm.state.value.step)
        assertNull(vm.state.value.error)
        assertEquals(60, vm.state.value.resend_seconds)
    }

    @Test
    fun `go_back from email does nothing`() {
        assertEquals(RecoveryStep.email, vm.state.value.step)
        vm.go_back()
        assertEquals(RecoveryStep.email, vm.state.value.step)
    }

    @Test
    fun `go_back from review_security does nothing`() {
        vm.go_to_review_security()
        vm.go_back()
        assertEquals(RecoveryStep.review_security, vm.state.value.step)
    }

    @Test
    fun `go_back from other_ways returns to email`() {
        vm.go_to_code_step()
        vm.go_to_other_ways()
        assertEquals(RecoveryStep.other_ways, vm.state.value.step)

        vm.go_back()
        assertEquals(RecoveryStep.email, vm.state.value.step)
    }

    @Test
    fun `submit_email opens the recovery method choice`() {
        vm.submit_email("User@astermail.org")

        assertEquals(RecoveryStep.other_ways, vm.state.value.step)
        assertEquals("user@astermail.org", vm.state.value.email)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `submit_email without a domain stays on the email step`() {
        vm.submit_email("user")

        assertEquals(RecoveryStep.email, vm.state.value.step)
        assertEquals("enter your full email address", vm.state.value.error)
    }

    @Test
    fun `go_back from code returns to the method choice once an account is entered`() {
        vm.submit_email("user@astermail.org")
        vm.go_to_code_step()

        vm.go_back()
        assertEquals(RecoveryStep.other_ways, vm.state.value.step)

        vm.go_back()
        assertEquals(RecoveryStep.email, vm.state.value.step)
        assertEquals("user@astermail.org", vm.state.value.email)
    }

    @Test
    fun `go_back from reset_email_confirm returns to other_ways`() {
        vm.go_to_other_ways()
        vm.go_to_reset_email_confirm()
        assertEquals(RecoveryStep.reset_email_confirm, vm.state.value.step)

        vm.go_back()
        assertEquals(RecoveryStep.other_ways, vm.state.value.step)
    }

    @Test
    fun `send_recovery_email ignores a second tap while in flight`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } returns
            InitiateEmailRecoveryResponse(success = true)

        vm.send_recovery_email("user@astermail.org")
        vm.send_recovery_email("user@astermail.org")
        advanceUntilIdle()

        coVerify(exactly = 1) { recovery_api.initiate_email(any()) }
    }

    @Test
    fun `verify_code ignores a second tap while in flight`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } coAnswers {
            kotlinx.coroutines.delay(1_000L)
            InitiateEmailRecoveryResponse(success = true)
        }

        vm.send_recovery_email("user@astermail.org")
        assertTrue(vm.state.value.is_loading)

        vm.verify_code("not-a-code")

        assertNull(vm.state.value.error)

        advanceUntilIdle()
    }

    @Test
    fun `go_back is ignored while a request is in flight`() = runTest {
        coEvery { recovery_api.initiate_email(any()) } coAnswers {
            kotlinx.coroutines.delay(1_000L)
            InitiateEmailRecoveryResponse(success = true)
        }

        vm.send_recovery_email("user@astermail.org")
        vm.go_back()

        assertEquals(RecoveryStep.email, vm.state.value.step)
        assertTrue(vm.state.value.is_loading)

        advanceUntilIdle()
        assertEquals(RecoveryStep.email_sent, vm.state.value.step)
    }

    @Test
    fun `recovery_step enum has all expected values`() {
        val steps = RecoveryStep.entries
        assertEquals(10, steps.size)
        assertTrue(steps.contains(RecoveryStep.email))
        assertTrue(steps.contains(RecoveryStep.email_sent))
        assertTrue(steps.contains(RecoveryStep.code))
        assertTrue(steps.contains(RecoveryStep.other_ways))
        assertTrue(steps.contains(RecoveryStep.reset_email_confirm))
        assertTrue(steps.contains(RecoveryStep.support))
        assertTrue(steps.contains(RecoveryStep.password))
        assertTrue(steps.contains(RecoveryStep.processing))
        assertTrue(steps.contains(RecoveryStep.new_codes))
        assertTrue(steps.contains(RecoveryStep.review_security))
    }
}
