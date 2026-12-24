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

import android.app.Application
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.astermail.android.api.ApiClient
import org.astermail.android.family.FamilyInvitesController
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignOutRenewedTokenTest {

    private data class SeenRequest(val method: String?, val path: String, val bearers: List<String>)

    private val server = MockWebServer()
    private val seen = CopyOnWriteArrayList<SeenRequest>()
    private val store = SessionKeyStore(null).also { it.put_user_id("user_a") }
    private val token_store = mockk<TokenStore>(relaxed = true)
    private val api_client = mockk<ApiClient>(relaxed = true)

    @Before
    fun set_up() {
        every { token_store.access_token } returns "expired"
        every { token_store.refresh_token } returns "refresh-1"
        every { api_client.get_csrf() } returns "session-A:1799999999.sig"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                val bearers = request.headers.values("Authorization")
                seen.add(SeenRequest(request.method, path, bearers))
                val json = MockResponse().setHeader("Content-Type", "application/json")
                return when {
                    path.endsWith("/auth/refresh") -> json.setBody(
                        """{"csrf_token":"csrf-2","access_token":"renewed","refresh_token":"refresh-2"}""",
                    )
                    "Bearer expired" in bearers -> json.setResponseCode(401)
                        .setHeader("WWW-Authenticate", "Bearer")
                        .setBody("{}")
                    else -> json.setBody("{}")
                }
            }
        }
        server.start()
    }

    @After
    fun tear_down() {
        server.shutdown()
        listOf("open_listeners", "close_listeners").forEach { name ->
            val field = LockKeyHolder::class.java.getDeclaredField(name).apply { isAccessible = true }
            (field.get(LockKeyHolder) as CopyOnWriteArrayList<*>).clear()
        }
        org.astermail.android.crypto.storage_rotation.StorageRekeyService.install_backup_builder(null)
    }

    private fun auth_repository(): AuthRepository {
        return AuthRepository(
            auth_api = mockk(relaxed = true),
            recovery_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            encryption_api = mockk(relaxed = true),
            api_client = api_client,
            session_refresher = mockk(relaxed = true),
            token_store = token_store,
            session_key_store = store,
            account_store = mockk(relaxed = true),
            database_provider = mockk(relaxed = true),
            session_snapshot_store = mockk(relaxed = true),
            trusted_device_store = mockk(relaxed = true),
            mail_repository = mockk(relaxed = true),
            theme_store = mockk(relaxed = true),
            ratchet_bootstrap_service = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            password_change_sent_mail = mockk(relaxed = true),
            identity_pins = mockk(relaxed = true),
            offer_preferences_store = mockk(relaxed = true),
            login_pins = mockk(relaxed = true),
            external_pgp_key_store = mockk(relaxed = true),
            guard_device_store = mockk(relaxed = true),
            app_lock_store = mockk(relaxed = true),
            family_invites = dagger.Lazy { mockk<FamilyInvitesController>(relaxed = true) },
            context = RuntimeEnvironment.getApplication(),
        )
    }

    private fun bearers_for(suffix: String): List<List<String>> =
        seen.filter { it.path.endsWith(suffix) }.map { it.bearers }

    @Test
    fun signing_out_with_an_expired_token_renews_once_and_logs_out_with_the_renewed_token() = runBlocking<Unit> {
        val repository = auth_repository()
        repository.sign_out_base_url = server.url("/").toString().trimEnd('/')
        repository.logout()

        assertEquals(
            listOf(listOf("Bearer expired"), listOf("Bearer renewed")),
            bearers_for("/plans/account-limit/link"),
        )
        assertEquals(1, bearers_for("/auth/refresh").size)
        assertEquals(listOf(listOf("Bearer renewed")), bearers_for("/auth/logout"))
    }
}
