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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import dagger.hilt.android.internal.lifecycle.HiltViewModelFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.File
import org.astermail.android.accounts.AccountsViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.StoredAccount
import org.astermail.android.ui.drawer.workspace_switcher_sheet
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class DefaultAccountScreenshotTest(
    private val name: String,
    private val current_id: String,
    private val dark: Boolean,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("1_second_account_open_light", "second", false),
            arrayOf("2_first_account_open_light", "first", false),
            arrayOf("3_second_account_open_dark", "second", true),
        )
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private val first = StoredAccount(id = "first", email = "alex@astermail.org", display_name = "Alex Rivera", added_at = 10L)
    private val second = StoredAccount(id = "second", email = "alex.work@aster.cx", display_name = "Alex Work", added_at = 20L)

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/default_account").apply { mkdirs() }

    private fun window_roots(): List<View> {
        val global_class = Class.forName("android.view.WindowManagerGlobal")
        val global = global_class.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
        val get_root = global_class.getMethod("getRootView", String::class.java)
        return names.mapNotNull { get_root.invoke(global, it) as? View }
    }

    @After
    fun tear_down() {
        unmockkAll()
    }

    @Test
    fun render() {
        val store = AccountStore(null)
        store.add_or_update(first)
        store.add_or_update(second)
        store.set_current(current_id)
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
        val current = if (current_id == "first") first else second
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                AsterTheme(use_dark_theme = dark) {
                    Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) {
                        workspace_switcher_sheet(
                            all_accounts = store.get_all(),
                            current_account_id = current_id,
                            current_email = current.email,
                            current_name = current.display_name.orEmpty(),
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
                            on_logout_all = {},
                            preloaded_paid_ids = emptySet(),
                        )
                    }
                }
            }
        }
        repeat(20) {
            compose_rule.mainClock.advanceTimeBy(100)
            compose_rule.waitForIdle()
        }
        val roots = compose_rule.runOnIdle { window_roots().filter { it.width > 0 && it.height > 0 } }
        roots.forEachIndexed { index, view ->
            val bitmap = compose_rule.runOnIdle {
                val out = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(out))
                out
            }
            File(out_dir(), "${name}_$index.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
