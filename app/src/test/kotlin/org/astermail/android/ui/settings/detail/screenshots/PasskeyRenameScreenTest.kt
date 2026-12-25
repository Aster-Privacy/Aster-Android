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

package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.EntryPoints
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkClass
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.keys.AccountKeyCapabilityFlags
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.security.HardwareKey
import org.astermail.android.api.security.HardwareKeysResponse
import org.astermail.android.api.security.RenameHardwareKeyResponse
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.auth.is_sealed_passkey_name
import org.astermail.android.auth.open_passkey_name
import org.astermail.android.auth.seal_passkey_name
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.LockedDataUiState
import org.astermail.android.mail.LockedDataViewModel
import org.astermail.android.security.AppLockMode
import org.astermail.android.security.AppLockStore
import org.astermail.android.security.AppLockTimeout
import org.astermail.android.security.AppLockViewModel
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.guard.GuardEntryViewModel
import org.astermail.android.ui.guard.guard_entry_ui
import org.astermail.android.ui.settings.detail.SecurityScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h4200dp-xhdpi", application = Application::class)
class PasskeyRenameScreenTest {

    @get:Rule
    val compose_rule = createAndroidComposeRule<ComponentActivity>()

    private val data_key = ByteArray(32) { (it + 1).toByte() }
    private val keys_api = mockk<KeysApi>(relaxed = true)
    private val security_api = mockk<SecurityApi>(relaxed = true)
    private val sent = mutableListOf<Pair<String, String>>()

    @After
    fun release() = unmockkStatic(EntryPoints::class)

    private fun settings_view_model(): SettingsViewModel {
        val auth_repository = mockk<AuthRepository>(relaxed = true)
        every { auth_repository.is_signed_in } returns MutableStateFlow(false)
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        every { session_key_store.get_data_kek() } answers { data_key.copyOf() }
        every { session_key_store.keys_settled() } returns true
        return SettingsViewModel(
            auth_api = mockk(relaxed = true),
            user_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            family_api = mockk(relaxed = true),
            tags_api = mockk(relaxed = true),
            preferences_api = mockk(relaxed = true),
            signatures_api = mockk(relaxed = true),
            ghost_alias_api = mockk(relaxed = true),
            developer_api = mockk(relaxed = true),
            subscriptions_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            security_api = security_api,
            encryption_api = mockk(relaxed = true),
            alias_detail_api = mockk(relaxed = true),
            recovery_api = mockk(relaxed = true),
            mail_rules_api = mockk(relaxed = true),
            keys_api = keys_api,
            auth_repository = auth_repository,
            session_key_store = session_key_store,
            token_store = mockk(relaxed = true),
            account_store = mockk(relaxed = true),
            preferences_cache = mockk(relaxed = true),
            theme_store = mockk(relaxed = true),
            context = compose_rule.activity,
        ).also {
            it.default_dispatcher = Dispatchers.Main
            it.io_dispatcher = Dispatchers.Main
            it.await_session_ready = {}
        }
    }

    private fun app_lock_view_model(): AppLockViewModel {
        val store = mockk<AppLockStore>(relaxed = true)
        every { store.config_version } returns MutableStateFlow(0)
        every { store.is_configured() } returns false
        every { store.unlock_mode() } returns AppLockMode.DEVICE
        every { store.timeout() } returns AppLockTimeout.IMMEDIATELY
        return AppLockViewModel(store)
    }

    private fun flags(sealed_names: Boolean) = AccountKeyCapabilityFlags(
        format_writes = false,
        data_conversion = false,
        sealed_passkey_names = sealed_names,
    )

    private fun show_passkeys() {
        coEvery { security_api.list_hardware_keys() } returns HardwareKeysResponse(
            keys = listOf(HardwareKey(id = "k1", name = seal_passkey_name("Laptop", data_key))),
        )
        coEvery { security_api.rename_hardware_key(any(), any()) } answers {
            sent.add(firstArg<String>() to secondArg<String>())
            RenameHardwareKeyResponse(success = true)
        }
        val guard = mockk<GuardEntryViewModel>(relaxed = true)
        every { guard.state } returns MutableStateFlow(guard_entry_ui(loaded = true))
        val locked_data = mockk<LockedDataViewModel>(relaxed = true)
        every { locked_data.state } returns MutableStateFlow(LockedDataUiState())
        every { locked_data.outcomes } returns emptyFlow()
        mockkStatic(EntryPoints::class)
        every { EntryPoints.get(any(), any<Class<Any>>()) } answers {
            mockkClass(secondArg<Class<Any>>().kotlin, relaxed = true)
        }
        compose_rule.runOnUiThread {
            val settings = settings_view_model()
            val lock = app_lock_view_model()
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
                    SettingsViewModel::class.java -> settings
                    GuardEntryViewModel::class.java -> guard
                    LockedDataViewModel::class.java -> locked_data
                    else -> lock
                } as T
            }
            val provider = ViewModelProvider(compose_rule.activity.viewModelStore, factory)
            provider[SettingsViewModel::class.java]
            provider[GuardEntryViewModel::class.java]
            provider[LockedDataViewModel::class.java]
            provider[AppLockViewModel::class.java]
        }
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent { AsterTheme { SecurityScreen(on_back = {}) } }
        settle()
        press(compose_rule.activity.getString(R.string.expand_folder, text(R.string.passkeys_security_keys)))
        compose_rule.onNodeWithText("Laptop").assertExists()
        compose_rule.onNodeWithContentDescription(text(R.string.hardware_key_remove)).assertExists()
    }

    private fun settle() {
        repeat(4) {
            compose_rule.mainClock.advanceTimeBy(2_000)
            compose_rule.waitForIdle()
        }
    }

    private fun press(description: String) {
        compose_rule.onNodeWithContentDescription(description).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun text(id: Int): String = compose_rule.activity.getString(id)

    private fun assert_rename_hidden() {
        compose_rule.onNodeWithContentDescription(text(R.string.hardware_key_rename)).assertDoesNotExist()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun rename_is_hidden_while_the_flag_is_off() {
        coEvery { keys_api.get_account_key_capabilities() } returns flags(false)
        show_passkeys()
        assert_rename_hidden()
    }

    @Test
    fun rename_is_hidden_when_the_flag_request_fails() {
        coEvery { keys_api.get_account_key_capabilities() } throws ApiError.ServerError(503)
        show_passkeys()
        assert_rename_hidden()
    }

    @Test
    fun rename_is_hidden_until_the_flag_is_known() {
        val answer = CompletableDeferred<AccountKeyCapabilityFlags>()
        coEvery { keys_api.get_account_key_capabilities() } coAnswers { answer.await() }
        show_passkeys()
        assert_rename_hidden()

        answer.complete(flags(true))
        settle()
        compose_rule.onNodeWithContentDescription(text(R.string.hardware_key_rename)).assertExists()
    }

    @Test
    fun rename_is_shown_and_works_while_the_flag_is_on() {
        coEvery { keys_api.get_account_key_capabilities() } returns flags(true)
        show_passkeys()

        press(text(R.string.hardware_key_rename))
        compose_rule.onNode(hasSetTextAction()).performTextReplacement("Kitchen tablet")
        settle()
        compose_rule.onNodeWithText(text(R.string.save)).performSemanticsAction(SemanticsActions.OnClick)
        settle()

        val (key_id, name) = sent.single()
        assertEquals("k1", key_id)
        assertTrue(is_sealed_passkey_name(name))
        assertEquals("Kitchen tablet", open_passkey_name(name, listOf(data_key)))
        compose_rule.onNodeWithText("Kitchen tablet").assertExists()
    }
}
