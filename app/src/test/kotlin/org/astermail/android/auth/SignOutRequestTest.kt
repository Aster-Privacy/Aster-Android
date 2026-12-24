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

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.astermail.android.api.AuthEventBus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SignOutRequestTest {
    private lateinit var server: MockWebServer
    private val paths = CopyOnWriteArrayList<String>()
    private val saved = CopyOnWriteArrayList<SignOutTokens>()
    private var refresh_status = 200
    private var refresh_error_body = "{}"
    private var link_status: (String?) -> Int = { 200 }
    private val refresh_arrived = CountDownLatch(1)
    private var refresh_reply = CountDownLatch(0)
    private var logout_status: (String?) -> Int = { 200 }

    @Before
    fun set_up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                paths += path
                return when {
                    path.endsWith("/auth/refresh") -> {
                        refresh_arrived.countDown()
                        refresh_reply.await(10, TimeUnit.SECONDS)
                        json_response(
                            refresh_status,
                            if (refresh_status == 200) {
                                """{"csrf_token":"csrf-2","access_token":"access-2","refresh_token":"refresh-2"}"""
                            } else {
                                refresh_error_body
                            },
                        )
                    }
                    path.endsWith("/plans/account-limit/link") ->
                        json_response(link_status(request.getHeader("Authorization")), "{}")
                    path.endsWith("/auth/logout") ->
                        json_response(logout_status(request.getHeader("Authorization")), "{}")
                    else -> json_response(200, "{}")
                }
            }
        }
        server.start()
    }

    @After
    fun tear_down() {
        runCatching { server.shutdown() }
    }

    private fun json_response(status: Int, body: String) = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun request(refresh: String? = "refresh-1") = SignOutRequest(
        tokens = SignOutTokens("access-1", refresh, "csrf-1", "one"),
        base_url = server.url("/").toString().trimEnd('/'),
        device_id = null,
        save_tokens = { saved += it },
    )

    private fun send(
        release_slot: Boolean = false,
        refresh: String? = "refresh-1",
        may_release: () -> Boolean = { true },
    ) = runBlocking {
        request(refresh).send(SignOutPlan(release_slot, 10_000L, 10_000L, may_release))
    }

    private suspend fun await_saved(): SignOutTokens = withTimeout(5_000L) {
        while (saved.isEmpty()) delay(10L)
        saved.single()
    }

    private fun links() = paths.count { it.endsWith("/plans/account-limit/link") }

    private fun only_renewed_token_works() {
        logout_status = { if (it == "Bearer access-2") 200 else 401 }
    }

    @Test
    fun an_accepted_sign_out_is_ended() {
        assertEquals(SignOutOutcome.Ended, send())
        assertFalse(paths.any { it.endsWith("/plans/account-limit/link") })
        assertTrue(saved.isEmpty())
    }

    @Test
    fun the_sign_out_carries_the_access_token_once() {
        val sent = CopyOnWriteArrayList<String?>()
        logout_status = {
            sent += it
            200
        }

        assertEquals(SignOutOutcome.Ended, send())

        assertEquals(listOf<String?>("Bearer access-1"), sent.toList())
    }

    @Test
    fun the_account_slot_is_released_when_asked() {
        assertEquals(SignOutOutcome.Ended, send(release_slot = true))
        assertTrue(paths.first().endsWith("/plans/account-limit/link"))
    }

    @Test
    fun an_expired_access_token_is_renewed_and_the_sign_out_sent_again() {
        only_renewed_token_works()

        assertEquals(SignOutOutcome.Ended, send())

        assertEquals(2, paths.count { it.endsWith("/auth/logout") })
        val renewed = saved.single()
        assertEquals("one", renewed.id)
        assertEquals("access-2", renewed.access)
        assertEquals("refresh-2", renewed.refresh)
        assertEquals("csrf-2", renewed.csrf)
    }

    @Test
    fun a_renewal_that_fails_on_the_server_is_tried_again_later() {
        only_renewed_token_works()
        refresh_status = 503
        assertEquals(SignOutOutcome.TryAgain, send())
    }

    @Test
    fun a_revoked_renewal_means_the_session_is_over() {
        only_renewed_token_works()
        refresh_status = 401
        refresh_error_body = """{"error":"revoked","code":"REFRESH_TOKEN_REVOKED"}"""
        assertEquals(SignOutOutcome.Ended, send())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun a_renewal_refused_without_a_final_answer_is_tried_again_later() {
        only_renewed_token_works()
        refresh_status = 401
        for (body in listOf("{}", """{"error":"unauthorized","code":"UNAUTHORIZED"}""")) {
            refresh_error_body = body
            assertEquals(SignOutOutcome.TryAgain, send())
        }
        assertTrue(saved.isEmpty())
    }

    @Test
    fun a_sign_out_refused_after_a_renewal_is_tried_again_later() {
        logout_status = { 401 }
        assertEquals(SignOutOutcome.TryAgain, send())
        assertEquals("refresh-2", saved.single().refresh)
        assertEquals(1, paths.count { it.endsWith("/auth/refresh") })
    }

    @Test
    fun the_held_access_token_is_used_before_any_renewal() {
        link_status = { 503 }
        assertEquals(SignOutOutcome.Ended, send(release_slot = true))
        assertFalse(paths.any { it.endsWith("/auth/refresh") })
    }

    @Test
    fun a_refused_slot_release_renews_before_the_sign_out() {
        val sent = CopyOnWriteArrayList<String?>()
        link_status = { if (it == "Bearer access-2") 200 else 401 }
        logout_status = {
            sent += it
            200
        }
        assertEquals(SignOutOutcome.Ended, send(release_slot = true))
        assertEquals(listOf<String?>("Bearer access-2"), sent.toList())
        assertEquals(2, links())
        assertEquals(1, paths.count { it.endsWith("/auth/refresh") })
    }

    @Test
    fun the_held_access_token_is_still_tried_when_the_renewal_fails() {
        link_status = { 401 }
        refresh_status = 503
        assertEquals(SignOutOutcome.Ended, send(release_slot = true))
        assertEquals(1, paths.count { it.endsWith("/auth/refresh") })
        assertTrue(paths.last().endsWith("/auth/logout"))
    }

    @Test
    fun a_renewed_session_releases_its_slot_before_it_ends() {
        only_renewed_token_works()
        link_status = { if (it == "Bearer access-2") 200 else 401 }
        assertEquals(SignOutOutcome.Ended, send(release_slot = true))
        assertEquals(2, links())
        assertTrue(paths.last().endsWith("/auth/logout"))
    }

    @Test
    fun the_slot_is_kept_when_the_account_signs_in_during_the_try() {
        only_renewed_token_works()
        link_status = { if (it == "Bearer access-2") 200 else 401 }
        var signed_in = false
        val outcome = send(release_slot = true) { !signed_in.also { signed_in = true } }
        assertEquals(SignOutOutcome.Ended, outcome)
        assertEquals(1, links())
    }

    @Test
    fun a_renewal_in_progress_is_saved_when_the_sign_out_is_cancelled() = runBlocking {
        only_renewed_token_works()
        refresh_reply = CountDownLatch(1)
        val sending = launch(Dispatchers.IO) { request().send(SignOutPlan(false, 10_000L, 10_000L)) }
        assertTrue(refresh_arrived.await(5, TimeUnit.SECONDS))
        withTimeout(5_000L) { sending.cancelAndJoin() }
        assertTrue(saved.isEmpty())
        refresh_reply.countDown()
        assertEquals("refresh-2", await_saved().refresh)
    }

    @Test
    fun a_renewal_in_progress_is_saved_when_the_sign_out_runs_out_of_time() = runBlocking {
        only_renewed_token_works()
        refresh_reply = CountDownLatch(1)
        val outcome = request().send(SignOutPlan(false, 4_000L, 4_000L))
        assertEquals(SignOutOutcome.TryAgain, outcome)
        assertTrue(refresh_arrived.await(5, TimeUnit.SECONDS))
        refresh_reply.countDown()
        assertEquals("access-2", await_saved().access)
    }

    @Test
    fun a_refused_old_session_does_not_signal_the_signed_in_account() = runBlocking {
        logout_status = { 401 }
        refresh_status = 401
        val signals = CopyOnWriteArrayList<Unit>()
        var watching = false
        val watcher = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
            AuthEventBus.unauthorized.collect { if (watching) signals += it }
        }
        watching = true
        send()
        watcher.cancel()
        assertTrue(signals.isEmpty())
    }

    @Test
    fun a_refused_access_token_without_a_refresh_token_is_tried_again_later() {
        only_renewed_token_works()
        assertEquals(SignOutOutcome.TryAgain, send(refresh = null))
        assertFalse(paths.any { it.endsWith("/auth/refresh") })
    }

    @Test
    fun a_server_fault_or_no_connection_is_tried_again_later() {
        logout_status = { 503 }
        assertEquals(SignOutOutcome.TryAgain, send())
        val unreachable = server.url("/").toString().trimEnd('/')
        server.shutdown()
        val outcome = runBlocking {
            SignOutRequest(SignOutTokens("access-1", "refresh-1", "csrf-1"), unreachable, null, {})
                .send(SignOutPlan(false, 10_000L, 10_000L))
        }
        assertEquals(SignOutOutcome.TryAgain, outcome)
    }
}
