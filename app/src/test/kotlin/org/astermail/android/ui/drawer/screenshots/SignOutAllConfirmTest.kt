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

package org.astermail.android.ui.drawer.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.internal.lifecycle.HiltViewModelFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.astermail.android.R
import org.astermail.android.accounts.AccountsViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.StoredAccount
import org.astermail.android.ui.drawer.workspace_switcher_sheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignOutAllConfirmTest {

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
    val rule = createComposeRule()

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private val first = StoredAccount(id = "first", email = "alex@astermail.org", display_name = "Alex Rivera", added_at = 10L)
    private val second = StoredAccount(id = "second", email = "alex.work@aster.me", display_name = "Alex Work", added_at = 20L)
    private var signed_out_all = 0

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun show_sheet() {
        val store = AccountStore(null)
        store.add_or_update(first)
        store.add_or_update(second)
        store.set_current(first.id)
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AccountsViewModel(store, mockk(relaxed = true), mockk(relaxed = true)) as T
        }
        ViewModelProvider(owner.viewModelStore, factory)[AccountsViewModel::class.java]
        mockkStatic(HiltViewModelFactory::class)
        every { HiltViewModelFactory.createInternal(any(), any()) } returns factory
        every { HiltViewModelFactory.createInternal(any(), any(), any(), any()) } returns factory
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                AsterTheme(use_dark_theme = false) {
                    workspace_switcher_sheet(
                        all_accounts = store.get_all(),
                        current_account_id = first.id,
                        current_email = first.email,
                        current_name = first.display_name.orEmpty(),
                        current_picture = null,
                        current_color = null,
                        plan_code = null,
                        storage_used_fraction = 0.2f,
                        storage_used_label = "200 MB of 1 GB used",
                        max_accounts = 3,
                        is_unlimited_accounts = false,
                        can_add = true,
                        can_resubscribe = false,
                        needs_sign_in = { false },
                        on_dismiss = {},
                        on_resubscribe = {},
                        on_switch = {},
                        on_add = {},
                        on_manage_account = {},
                        on_open_storage = {},
                        on_logout = {},
                        on_logout_all = { signed_out_all += 1 },
                        preloaded_paid_ids = emptySet(),
                    )
                }
            }
        }
        settle()
    }

    private fun settle() {
        repeat(20) {
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
        }
    }

    private fun ask() {
        rule.onNodeWithTag("profile_menu_sign_out_all").performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    @Test
    fun `signing out of every account asks first`() {
        show_sheet()
        ask()
        assertEquals(0, signed_out_all)
        rule.onNodeWithText(text(R.string.profile_menu_sign_out_all)).assertExists()

        rule.onNode(hasText(text(R.string.sign_out)) and hasClickAction() and !hasTestTag("profile_menu_sign_out"))
            .performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(1, signed_out_all)
    }

    @Test
    fun `cancel keeps every account signed in`() {
        show_sheet()
        ask()
        rule.onNodeWithText(text(R.string.cancel)).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(0, signed_out_all)
        rule.onNodeWithText(text(R.string.profile_menu_sign_out_all)).assertDoesNotExist()
    }
}
