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
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.account.PrimaryAddressApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.change_primary_address_dialog
import org.astermail.android.settings.PrimaryAddressStep
import org.astermail.android.settings.PrimaryAddressViewModel
import org.astermail.android.settings.memory_pending_primary_address_storage
import org.astermail.android.settings.pending_primary_address_change
import org.astermail.android.settings.pending_primary_address_store
import org.astermail.android.settings.primary_address_eligibility_cache
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class change_address_dialog_dismiss_test {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val info = ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = app.packageName
            }
            shadowOf(app.packageManager).addOrUpdateActivity(info)
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        primary_address_eligibility_cache.memo.clear()
    }

    @After
    fun teardown() {
        primary_address_eligibility_cache.memo.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun tapping_outside_keeps_the_code_step_open() {
        val key_store = mockk<SessionKeyStore>(relaxed = true)
        every { key_store.get_user_id() } returns "first"
        val store = pending_primary_address_store(memory_pending_primary_address_storage()) { 1_800_000_000_000L }
        store.write(
            "first",
            pending_primary_address_change(
                current_address = "robin@astermail.org",
                local_part = "sam",
                domain = "astermail.org",
                expires_at_ms = 1_800_000_600_000L,
            ),
        )
        val vm = PrimaryAddressViewModel(
            mockk<Context>(relaxed = true),
            mockk<PrimaryAddressApi>(relaxed = true),
            mockk<AuthRepository>(relaxed = true),
            key_store,
            store,
        )
        var dismissed = 0

        compose_rule.setContent {
            AsterTheme {
                change_primary_address_dialog(
                    current_address = "robin@astermail.org",
                    display_name = "Robin",
                    alias_addresses = emptyList(),
                    on_dismiss = { dismissed++ },
                    on_changed = {},
                    vm = vm,
                )
            }
        }
        compose_rule.waitForIdle()
        assertEquals(PrimaryAddressStep.CODE, vm.state.value.step)

        val roots = compose_rule.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex].performTouchInput { click(Offset(2f, 2f)) }
        compose_rule.mainClock.advanceTimeBy(2_000L)
        compose_rule.waitForIdle()

        assertEquals(0, dismissed)
    }
}
