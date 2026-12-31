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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.ApiError
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var application: android.app.Application
    private lateinit var repository: AuthRepository
    private lateinit var vm: AuthViewModel

    private val fake_signed_in = MutableStateFlow(false)

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        io.mockk.mockkStatic(Dispatchers::class)
        io.mockk.every { Dispatchers.IO } returns dispatcher
        application = mockk(relaxed = true)
        stub_error_strings(application)
        repository = mockk(relaxed = true) {
            io.mockk.every { is_signed_in } returns fake_signed_in
        }
        vm = AuthViewModel(application, repository)
    }

    @After
    fun teardown() {
        io.mockk.unmockkStatic(Dispatchers::class)
        Dispatchers.resetMain()
    }

    private fun clear_dispatcher_records() {
        io.mockk.clearStaticMockk(
            Dispatchers::class,
            answers = false,
            recordedCalls = true,
            childMocks = false,
        )
    }

    private fun stub_error_strings(app: android.app.Application) {
        io.mockk.every { app.getString(org.astermail.android.R.string.error_invalid_email) } returns
            "enter a valid email"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_password_min_length) } returns
            "password must be at least 12 characters"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_passwords_no_match) } returns
            "passwords do not match"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_invalid_credentials) } returns
            "Invalid username or password"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_captcha_failed) } returns
            "Captcha verification failed. Please try again."
        io.mockk.every { app.getString(org.astermail.android.R.string.error_access_denied) } returns
            "Access denied"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_account_not_found) } returns
            "Account not found"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_no_connection) } returns
            "Could not connect to the server. Check your internet connection."
        io.mockk.every { app.getString(org.astermail.android.R.string.error_server) } returns
            "Server error. Please try again later."
        io.mockk.every { app.getString(org.astermail.android.R.string.error_invalid_request) } returns
            "Invalid request"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_timeout) } returns
            "Connection timed out. Please try again."
        io.mockk.every { app.getString(org.astermail.android.R.string.error_ssl) } returns
            "Secure connection failed. Please try again."
        io.mockk.every { app.getString(org.astermail.android.R.string.error_generic) } returns
            "Something went wrong. Please try again."
        io.mockk.every { app.getString(org.astermail.android.R.string.recovery_step_up_description) } returns
            "confirm your password first"
        io.mockk.every { app.getString(org.astermail.android.R.string.totp_code_required_error) } returns
            "enter your authentication code"
        io.mockk.every { app.getString(org.astermail.android.R.string.error_send_recovery) } returns
            "could not send the recovery email"
        io.mockk.every { app.getString(org.astermail.android.R.string.recovery_email_already_in_use) } returns
            "that email is already in use"
        io.mockk.every { app.getString(org.astermail.android.R.string.recovery_email_resend_cooldown) } returns
            "wait before requesting another email"
        io.mockk.every { app.getString(org.astermail.android.R.string.recovery_email_outside_aster) } returns
            "use an email outside Aster"
    }

    private fun fake_totp_challenge(): org.astermail.android.auth.TotpChallenge =
        org.astermail.android.auth.TotpChallenge(
            pending_login_token = "pending",
            available_methods = listOf("totp"),
            password_hash_bytes = ByteArray(4) { 7 },
            password_bytes = ByteArray(4) { 9 },
            salt_bytes = ByteArray(4) { 3 },
            email = "user@astermail.org",
            remember_me = true,
        )

    @Test
    fun `initial state is idle`() {
        assertEquals(AuthUiState.Idle, vm.ui_state.value)
        assertNull(vm.recovery_codes.value)
    }

    @Test
    fun `sign-up shows aster me first before the server has answered`() {
        assertEquals(listOf("aster.me", "astermail.org"), vm.signup_domains.value)
    }

    @Test
    fun `sign-up falls back when the first answer refuses aster me`() = runTest {
        coEvery { repository.check_username_availability(any(), "aster.me") } returns
            Result.failure(ApiError.ValidationError(listOf("Invalid domain")))

        vm.load_signup_domains()
        advanceUntilIdle()

        assertEquals(listOf("astermail.org"), vm.signup_domains.value)
    }

    @Test
    fun `sign-up offers aster me first once the server accepts it`() = runTest {
        coEvery { repository.check_username_availability(any(), "aster.me") } returns Result.success(true)

        vm.load_signup_domains()
        advanceUntilIdle()

        assertEquals(listOf("aster.me", "astermail.org"), vm.signup_domains.value)
    }

    @Test
    fun `sign-up drops aster me again when the server refuses it`() = runTest {
        coEvery { repository.check_username_availability(any(), "aster.me") } returnsMany listOf(
            Result.success(true),
            Result.failure(ApiError.ValidationError(listOf("Invalid domain"))),
        )

        vm.load_signup_domains()
        advanceUntilIdle()
        assertEquals("aster.me", vm.signup_domains.value.first())
        vm.load_signup_domains()
        advanceUntilIdle()

        assertEquals(listOf("astermail.org"), vm.signup_domains.value)
    }

    @Test
    fun `a failed connection keeps the sign-up domains as they were`() = runTest {
        coEvery { repository.check_username_availability(any(), "aster.me") } returnsMany listOf(
            Result.success(true),
            Result.failure(java.io.IOException("offline")),
        )

        vm.load_signup_domains()
        advanceUntilIdle()
        vm.load_signup_domains()
        advanceUntilIdle()

        assertEquals(listOf("aster.me", "astermail.org"), vm.signup_domains.value)
    }

    @Test
    fun `a refused sign-up domain stays on the address step and reloads the domains`() = runTest {
        coEvery { repository.check_username_availability("jane", "aster.cx") } returns
            Result.failure(ApiError.ValidationError(emptyList()))
        coEvery { repository.check_username_availability(any(), "aster.me") } returns Result.success(true)
        var continued = false

        vm.check_username_availability("jane", "aster.cx") { continued = true }
        advanceUntilIdle()

        assertEquals(false, continued)
        assertTrue((vm.ui_state.value as AuthUiState.Error).username_taken)
        assertEquals(listOf("aster.me", "astermail.org"), vm.signup_domains.value)
    }

    @Test
    fun `a failed connection during the name check still continues`() = runTest {
        coEvery { repository.check_username_availability("jane", any()) } returns
            Result.failure(java.io.IOException("offline"))
        var continued = false

        vm.check_username_availability("jane", "astermail.org") { continued = true }
        advanceUntilIdle()

        assertTrue(continued)
    }

    @Test
    fun `submit_login transitions to loading then success`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns Result.success(LoginOutcome.Success)

        vm.submit_login("user@astermail.org", "password123!")
        assertEquals(AuthUiState.Loading, vm.ui_state.value)

        advanceUntilIdle()

        assertEquals(AuthUiState.Success, vm.ui_state.value)
        coVerify { repository.login("user@astermail.org", "password123!", null, true) }
    }

    @Test
    fun `submit_login passes keep me signed in off through`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns Result.success(LoginOutcome.Success)

        vm.submit_login("user@astermail.org", "pass", null, remember_me = false)
        advanceUntilIdle()

        coVerify { repository.login("user@astermail.org", "pass", null, false) }
    }

    @Test
    fun `submit_login with captcha token passes it through`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns Result.success(LoginOutcome.Success)

        vm.submit_login("user@astermail.org", "pass", "captcha_abc")
        advanceUntilIdle()

        coVerify { repository.login("user@astermail.org", "pass", "captcha_abc", true) }
    }

    @Test
    fun `submit_login unauthorized error maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.UnauthorizedError)

        vm.submit_login("user@astermail.org", "wrong")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Invalid username or password", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login tries the other domain when the domain was not chosen`() = runTest {
        coEvery { repository.login("robin@astermail.org", any(), any(), any(), any(), any()) } returns
            Result.failure(ApiError.InvalidCredentials)
        coEvery { repository.login("robin@aster.cx", any(), any(), any(), any(), any()) } returns
            Result.success(LoginOutcome.Success)

        vm.submit_login("robin@astermail.org", "pass", other_addresses = listOf("robin@aster.cx"))
        advanceUntilIdle()

        assertEquals(AuthUiState.Success, vm.ui_state.value)
        coVerify { repository.login("robin@aster.cx", "pass", null, true, any(), any()) }
    }

    @Test
    fun `submit_login reports the first failure when no domain matches`() = runTest {
        coEvery { repository.login(any(), any(), any(), any(), any(), any()) } returns
            Result.failure(ApiError.InvalidCredentials)

        vm.submit_login("robin@astermail.org", "wrong", other_addresses = listOf("robin@aster.cx"))
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Invalid username or password", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login does not try another domain after a different error`() = runTest {
        coEvery { repository.login("robin@astermail.org", any(), any(), any(), any(), any()) } returns
            Result.failure(ApiError.NetworkError)

        vm.submit_login("robin@astermail.org", "pass", other_addresses = listOf("robin@aster.cx"))
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.login(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `submit_login network error maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.NetworkError)

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Could not connect to the server. Check your internet connection.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `submit_login server error maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.ServerError(500))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Server error. Please try again later.", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login not found error maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.NotFoundError)

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Account not found", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login forbidden captcha error maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.ForbiddenError("captcha verification failed"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Captcha verification failed. Please try again.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `submit_login forbidden non_captcha error maps to access denied`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.ForbiddenError("ip blocked"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Access denied", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login validation error hides field level detail`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.ValidationError(listOf("field1 bad", "field2 bad")))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Invalid request", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login validation error keeps a readable server message`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.ValidationError(listOf("Your account is not ready yet.")))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Your account is not ready yet.", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login unknown host exception maps to connection error`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(java.net.UnknownHostException("no such host"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Could not connect to the server. Check your internet connection.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `submit_login connect exception maps to connection error`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(java.net.ConnectException("refused"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Could not connect to the server. Check your internet connection.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `submit_login socket timeout maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(java.net.SocketTimeoutException("timed out"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Connection timed out. Please try again.", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login ssl exception maps correctly`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(javax.net.ssl.SSLException("handshake failed"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Secure connection failed. Please try again.", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login unknown error maps to generic message`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(IllegalStateException("random"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Something went wrong. Please try again.", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login ignores duplicate call while loading`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.success(LoginOutcome.Success)
        }

        vm.submit_login("user@astermail.org", "pass")
        assertEquals(AuthUiState.Loading, vm.ui_state.value)

        vm.submit_login("user@astermail.org", "pass2")

        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.login(any(), any(), any(), any()) }
    }

    @Test
    fun `submit_register transitions to loading then success with codes`() = runTest {
        val codes = listOf("ASTER-AAAA-BBBB-CCCC", "ASTER-DDDD-EEEE-FFFF")
        coEvery { repository.register(any(), any(), any()) } returns
            Result.success(RegisterSuccess(codes))

        vm.submit_register("test@astermail.org", "password12345!", "password12345!")
        assertEquals(AuthUiState.Loading, vm.ui_state.value)

        advanceUntilIdle()

        assertEquals(AuthUiState.Success, vm.ui_state.value)
        assertEquals(codes, vm.recovery_codes.value)
    }

    @Test
    fun `submit_register trims email before validation`() = runTest {
        coEvery { repository.register(any(), any(), any()) } returns
            Result.success(RegisterSuccess(listOf("ASTER-AAAA-BBBB-CCCC")))

        vm.submit_register("  test@astermail.org  ", "password12345!", "password12345!")
        advanceUntilIdle()

        coVerify { repository.register("test@astermail.org", "password12345!", null) }
    }

    @Test
    fun `submit_register rejects invalid email without at sign`() = runTest {
        vm.submit_register("noemailhere", "password12345!", "password12345!")

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("enter a valid email", (state as AuthUiState.Error).message)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.register(any(), any(), any()) }
    }

    @Test
    fun `submit_register rejects email with at at start`() = runTest {
        vm.submit_register("@domain.com", "password12345!", "password12345!")

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("enter a valid email", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_register rejects email with at at end`() = runTest {
        vm.submit_register("user@", "password12345!", "password12345!")

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("enter a valid email", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_register rejects email without dot in domain`() = runTest {
        vm.submit_register("user@localhost", "password12345!", "password12345!")

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("enter a valid email", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_register rejects password under 12 characters`() = runTest {
        vm.submit_register("test@astermail.org", "short", "short")

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("password must be at least 12 characters", (state as AuthUiState.Error).message)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.register(any(), any(), any()) }
    }

    @Test
    fun `submit_register accepts password exactly 12 characters`() = runTest {
        coEvery { repository.register(any(), any(), any()) } returns
            Result.success(RegisterSuccess(listOf("ASTER-AAAA-BBBB-CCCC")))

        vm.submit_register("test@astermail.org", "123456789012", "123456789012")
        advanceUntilIdle()

        assertEquals(AuthUiState.Success, vm.ui_state.value)
    }

    @Test
    fun `submit_register rejects mismatched passwords`() = runTest {
        vm.submit_register("test@astermail.org", "password12345!", "password12345?")

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("passwords do not match", (state as AuthUiState.Error).message)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.register(any(), any(), any()) }
    }

    @Test
    fun `submit_register api failure maps error`() = runTest {
        coEvery { repository.register(any(), any(), any()) } returns
            Result.failure(ApiError.UnknownError("email taken"))

        vm.submit_register("test@astermail.org", "password12345!", "password12345!")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Something went wrong. Please try again.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `submit_register ignores duplicate call while loading`() = runTest {
        coEvery { repository.register(any(), any(), any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.success(RegisterSuccess(listOf("ASTER-AAAA-BBBB-CCCC")))
        }

        vm.submit_register("test@astermail.org", "password12345!", "password12345!")
        assertEquals(AuthUiState.Loading, vm.ui_state.value)

        vm.submit_register("test@astermail.org", "password12345!", "password12345!")
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.register(any(), any(), any()) }
    }

    @Test
    fun `submit_register with captcha token passes it through`() = runTest {
        coEvery { repository.register(any(), any(), any()) } returns
            Result.success(RegisterSuccess(listOf("ASTER-AAAA-BBBB-CCCC")))

        vm.submit_register("test@astermail.org", "password12345!", "password12345!", "tok123")
        advanceUntilIdle()

        coVerify { repository.register("test@astermail.org", "password12345!", "tok123") }
    }

    @Test
    fun `consume_recovery_codes clears the codes`() = runTest {
        val codes = listOf("ASTER-AAAA-BBBB-CCCC", "ASTER-DDDD-EEEE-FFFF")
        coEvery { repository.register(any(), any(), any()) } returns
            Result.success(RegisterSuccess(codes))

        vm.submit_register("test@astermail.org", "password12345!", "password12345!")
        advanceUntilIdle()
        assertEquals(codes, vm.recovery_codes.value)

        vm.consume_recovery_codes()

        assertNull(vm.recovery_codes.value)
    }

    @Test
    fun `missing recovery codes are reported instead of skipped`() = runTest {
        coEvery { repository.sync_recovery_codes() } returns null

        assertEquals(false, vm.restore_recovery_codes())
        assertEquals(true, vm.recovery_codes_load_failed.value)
        assertNull(vm.recovery_codes.value)
    }

    @Test
    fun `an empty recovery code list is reported as a failed load`() = runTest {
        coEvery { repository.sync_recovery_codes() } returns emptyList()

        assertEquals(false, vm.restore_recovery_codes())
        assertEquals(true, vm.recovery_codes_load_failed.value)
        assertNull(vm.recovery_codes.value)
    }

    @Test
    fun `a recovery code load that throws or times out is reported`() = runTest {
        coEvery { repository.sync_recovery_codes() } throws java.io.IOException("offline")
        assertEquals(false, vm.restore_recovery_codes())
        assertEquals(true, vm.recovery_codes_load_failed.value)

        coEvery { repository.sync_recovery_codes() } coAnswers {
            kotlinx.coroutines.withTimeout(1_000L) { kotlinx.coroutines.awaitCancellation() }
        }
        assertEquals(false, vm.restore_recovery_codes())
        assertEquals(true, vm.recovery_codes_load_failed.value)
    }

    @Test
    fun `a later recovery code load clears the failure and shows the codes`() = runTest {
        val codes = listOf("AAAA-BBBB", "CCCC-DDDD")
        coEvery { repository.sync_recovery_codes() } returns null
        vm.restore_recovery_codes()
        coEvery { repository.sync_recovery_codes() } returns codes

        assertEquals(true, vm.restore_recovery_codes())
        assertEquals(false, vm.recovery_codes_load_failed.value)
        assertEquals(codes, vm.recovery_codes.value)
    }

    @Test
    fun `reset_state returns to idle`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns Result.success(LoginOutcome.Success)

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()
        assertEquals(AuthUiState.Success, vm.ui_state.value)

        vm.reset_state()

        assertEquals(AuthUiState.Idle, vm.ui_state.value)
    }

    @Test
    fun `reset_state from error returns to idle`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.UnauthorizedError)

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()
        assertTrue(vm.ui_state.value is AuthUiState.Error)

        vm.reset_state()

        assertEquals(AuthUiState.Idle, vm.ui_state.value)
    }

    @Test
    fun `is_signed_in reflects repository state`() {
        assertEquals(false, vm.is_signed_in.value)
        fake_signed_in.value = true
        assertEquals(true, vm.is_signed_in.value)
    }

    @Test
    fun `submit_login unknown error shows generic message not raw detail`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.UnknownError("custom detail"))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Something went wrong. Please try again.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `submit_login empty validation messages gives fallback`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } returns
            Result.failure(ApiError.ValidationError(emptyList()))

        vm.submit_login("user@astermail.org", "pass")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Invalid request", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login timeout maps to the timeout message`() = runTest {
        coEvery { repository.login(any(), any(), any(), any()) } coAnswers {
            kotlinx.coroutines.delay(60_000L)
            Result.success(LoginOutcome.Success)
        }

        vm.submit_login("user@astermail.org", "password123!")
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals(
            "Connection timed out. Please try again.",
            (state as AuthUiState.Error).message,
        )
    }

    @Test
    fun `cancel_totp clears the challenge buffers when idle`() {
        val challenge = fake_totp_challenge()

        assertTrue(vm.cancel_totp(challenge))

        assertTrue(challenge.password_bytes.all { it == 0.toByte() })
        assertTrue(challenge.password_hash_bytes.all { it == 0.toByte() })
        assertEquals(AuthUiState.Idle, vm.ui_state.value)
    }

    @Test
    fun `cancel_totp refuses to wipe buffers while a verification is in flight`() = runTest {
        val challenge = fake_totp_challenge()
        coEvery { repository.verify_totp(any(), any(), any()) } coAnswers {
            kotlinx.coroutines.delay(5_000L)
            Result.success(Unit)
        }

        vm.submit_totp("123456", challenge)

        assertEquals(AuthUiState.Loading, vm.ui_state.value)
        assertEquals(false, vm.cancel_totp(challenge))
        assertTrue(challenge.password_bytes.any { it != 0.toByte() })
        assertTrue(challenge.password_hash_bytes.any { it != 0.toByte() })
        assertEquals(AuthUiState.Loading, vm.ui_state.value)

        advanceUntilIdle()
    }

    @Test
    fun `save_recovery_email maps step up required to a localized message`() = runTest {
        coEvery { repository.save_recovery_email(any()) } returns Result.failure(
            org.astermail.android.api.recovery_email.RecoveryEmailError(
                code = org.astermail.android.api.recovery_email.RecoveryEmailApiImpl.STEP_UP_REQUIRED,
                user_message = "Invalid request",
            ),
        )

        vm.save_recovery_email("backup@example.com") {}
        advanceUntilIdle()

        assertEquals("confirm your password first", vm.recovery_email_error.value)
        assertEquals(false, vm.is_saving_recovery_email.value)
    }

    @Test
    fun `save_recovery_email maps totp required to a localized message`() = runTest {
        coEvery { repository.save_recovery_email(any()) } returns Result.failure(
            org.astermail.android.api.recovery_email.RecoveryEmailError(
                code = org.astermail.android.api.recovery_email.RecoveryEmailApiImpl.TOTP_REQUIRED,
            ),
        )

        vm.save_recovery_email("backup@example.com") {}
        advanceUntilIdle()

        assertEquals("enter your authentication code", vm.recovery_email_error.value)
    }

    @Test
    fun `save_recovery_email asks for an outside address when an aster one is refused`() = runTest {
        coEvery { repository.save_recovery_email(any()) } returns Result.failure(
            org.astermail.android.api.recovery_email.RecoveryEmailError(
                code = org.astermail.android.api.recovery_email.RecoveryEmailApiImpl.INVALID_INPUT,
                user_message = "Invalid request",
            ),
        )

        vm.save_recovery_email("Jane@Aster.me ") {}
        advanceUntilIdle()
        assertEquals("use an email outside Aster", vm.recovery_email_error.value)

        vm.save_recovery_email("jane@example.com") {}
        advanceUntilIdle()
        assertEquals("enter a valid email", vm.recovery_email_error.value)
    }

    @Test
    fun `save_recovery_email maps the in use code to a localized message`() = runTest {
        coEvery { repository.save_recovery_email(any()) } returns Result.failure(
            ApiError.UnknownError(
                org.astermail.android.api.recovery_email.RecoveryEmailApiImpl.RECOVERY_EMAIL_IN_USE,
            ),
        )

        vm.save_recovery_email("backup@example.com") {}
        advanceUntilIdle()

        assertEquals("that email is already in use", vm.recovery_email_error.value)
    }

    @Test
    fun `save_recovery_email maps the cooldown code to a localized message`() = runTest {
        coEvery { repository.save_recovery_email(any()) } returns Result.failure(
            ApiError.UnknownError(
                org.astermail.android.api.recovery_email.RecoveryEmailApiImpl.RECOVERY_EMAIL_COOLDOWN,
            ),
        )

        vm.save_recovery_email("backup@example.com") {}
        advanceUntilIdle()

        assertEquals("wait before requesting another email", vm.recovery_email_error.value)
    }

    @Test
    fun `save_recovery_email never renders raw server text`() = runTest {
        coEvery { repository.save_recovery_email(any()) } returns Result.failure(
            org.astermail.android.api.recovery_email.RecoveryEmailError(
                code = "some_unmapped_code",
                user_message = "raw backend detail",
            ),
        )

        vm.save_recovery_email("backup@example.com") {}
        advanceUntilIdle()

        assertEquals("Something went wrong. Please try again.", vm.recovery_email_error.value)
    }

    @Test
    fun `submit_login asks for a new captcha token before trying the other domain`() = runTest {
        val sent = mutableListOf<String?>()
        coEvery { repository.login("robin@astermail.org", any(), any(), any(), any(), any()) } coAnswers {
            sent += thirdArg<String?>()
            Result.failure(ApiError.InvalidCredentials)
        }
        coEvery { repository.login("robin@aster.cx", any(), any(), any(), any(), any()) } coAnswers {
            sent += thirdArg<String?>()
            Result.success(LoginOutcome.Success)
        }

        vm.submit_login(
            "robin@astermail.org",
            "pass",
            "captcha_first",
            other_addresses = listOf("robin@aster.cx"),
            fresh_captcha = { "captcha_second" },
        )
        advanceUntilIdle()

        assertEquals(AuthUiState.Success, vm.ui_state.value)
        assertEquals(listOf<String?>("captcha_first", "captcha_second"), sent)
    }

    @Test
    fun `submit_login never sends a spent captcha token to the other domain`() = runTest {
        val sent = mutableListOf<String?>()
        coEvery { repository.login(any(), any(), any(), any(), any(), any()) } coAnswers {
            sent += thirdArg<String?>()
            Result.failure(ApiError.InvalidCredentials)
        }

        vm.submit_login(
            "robin@astermail.org",
            "pass",
            "captcha_first",
            other_addresses = listOf("robin@aster.cx"),
            fresh_captcha = { null },
        )
        advanceUntilIdle()

        assertEquals(listOf<String?>("captcha_first"), sent)
        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Invalid username or password", (state as AuthUiState.Error).message)
    }

    @Test
    fun `submit_login shows the captcha when a later domain asks for one`() = runTest {
        coEvery { repository.login("robin@astermail.org", any(), any(), any(), any(), any()) } returns
            Result.failure(ApiError.InvalidCredentials)
        coEvery { repository.login("robin@aster.cx", any(), any(), any(), any(), any()) } returns
            Result.failure(ApiError.ForbiddenError("captcha", "CAPTCHA_FAILED"))

        vm.submit_login(
            "robin@astermail.org",
            "pass",
            other_addresses = listOf("robin@aster.cx", "robin@aster.me"),
        )
        advanceUntilIdle()

        assertTrue(vm.login_captcha_required.value)
        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertEquals("Invalid username or password", (state as AuthUiState.Error).message)
        coVerify(exactly = 0) { repository.login("robin@aster.me", any(), any(), any(), any(), any()) }
    }

    @Test
    fun `submit_login sends one group for every address in a press`() = runTest {
        val sent = mutableListOf<Pair<String, String?>>()
        coEvery { repository.login(any(), any(), any(), any(), any(), any()) } coAnswers {
            sent += firstArg<String>() to arg<String?>(5)
            Result.failure(ApiError.InvalidCredentials)
        }
        val others = listOf("robin@aster.cx", "robin@aster.me")

        vm.submit_login("robin@astermail.org", "pass", other_addresses = others)
        advanceUntilIdle()
        vm.submit_login("robin@astermail.org", "pass", other_addresses = others)
        advanceUntilIdle()

        assertEquals((listOf("robin@astermail.org") + others).let { it + it }, sent.map { it.first })
        val groups = sent.map { java.util.UUID.fromString(it.second).toString() }
        assertEquals(1, groups.take(3).distinct().size)
        assertEquals(1, groups.drop(3).distinct().size)
        assertEquals(2, groups.distinct().size)
    }

    @Test
    fun `submit_login sends no group for a single address`() = runTest {
        val sent = mutableListOf<String?>()
        coEvery { repository.login(any(), any(), any(), any(), any(), any()) } coAnswers {
            sent += arg<String?>(5)
            Result.failure(ApiError.InvalidCredentials)
        }

        vm.submit_login("robin@aster.me", "pass", other_addresses = listOf("robin@aster.me"))
        advanceUntilIdle()

        assertEquals(listOf<String?>(null), sent)
    }

    @Test
    fun `submit_login stops at a later address when the answer is not about the password`() = runTest {
        listOf(
            ApiError.RateLimited(),
            ApiError.ForbiddenError("blocked"),
            ApiError.NetworkError,
            ApiError.ServerError(500),
        ).forEach { failure ->
            val sent = mutableListOf<String>()
            coEvery { repository.login(any(), any(), any(), any(), any(), any()) } coAnswers {
                sent += firstArg<String>()
                Result.failure(if (sent.size == 1) ApiError.InvalidCredentials else failure)
            }

            vm.submit_login(
                "robin@astermail.org",
                "pass",
                other_addresses = listOf("robin@aster.cx", "robin@aster.me"),
            )
            advanceUntilIdle()

            assertEquals(listOf("robin@astermail.org", "robin@aster.cx"), sent)
            val state = vm.ui_state.value
            assertTrue(state is AuthUiState.Error)
            assertTrue((state as AuthUiState.Error).message != "Invalid username or password")
        }
    }

    @Test
    fun `an expired second factor restarts sign in while another account is signed in`() = runTest {
        fake_signed_in.value = true
        val challenge = fake_totp_challenge()
        coEvery { repository.verify_totp(any(), any(), any(), any()) } returns Result.failure(
            ApiError.ValidationError(
                listOf("expired"),
                code = org.astermail.android.PENDING_LOGIN_EXPIRED_CODE,
            ),
        )

        vm.submit_totp("123456", challenge)
        advanceUntilIdle()

        val state = vm.ui_state.value
        assertTrue(state is AuthUiState.Error)
        assertTrue((state as AuthUiState.Error).restart_login)
        assertTrue(challenge.password_bytes.all { it == 0.toByte() })
    }
}
