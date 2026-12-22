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
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import compose.icons.TablerIcons
import compose.icons.tablericons.Folder
import dagger.hilt.android.internal.lifecycle.HiltViewModelFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.api.billing.BillingApi
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.tags.TagItem
import org.astermail.android.auth.AuthRepository
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.billing.ResubscribeViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.drawer.DrawerContent
import org.astermail.android.ui.drawer.drawer_folder_item
import org.astermail.android.ui.drawer.drawer_label_item
import org.astermail.android.ui.mail.tag_picker_sheet
import org.astermail.android.ui.settings.detail.LabelsScreen
import org.astermail.android.ui.settings.settings_search_screen
import org.astermail.android.ui.upgrade.OfferPreferencesStore
import org.astermail.android.ui.upgrade.SpecialOfferViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h1300dp-xhdpi", application = Application::class)
class LabelUnreadCountScreenshotTest(private val dark: Boolean) {

    companion object {
        private const val TITLE = "Show unread count on labels"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val register_activity = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val cn = ComponentName(app, ComponentActivity::class.java)
            val spm = Shadows.shadowOf(app.packageManager)
            spm.addActivityIfNotPresent(cn)
            spm.addIntentFilterForActivity(
                cn,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun view_model(type: Class<*>): ViewModel {
        val billing_api = mockk<BillingApi>(relaxed = true)
        val context = ApplicationProvider.getApplicationContext<Application>()
        return when (type) {
            PlanLimitsViewModel::class.java -> PlanLimitsViewModel(billing_api)
            ResubscribeViewModel::class.java -> ResubscribeViewModel(billing_api, context)
            SpecialOfferViewModel::class.java -> {
                val auth = mockk<AuthRepository>(relaxed = true)
                every { auth.active_account_id } returns MutableStateFlow<String?>(null)
                SpecialOfferViewModel(billing_api, auth, OfferPreferencesStore(billing_api), context)
            }
            else -> error("No test view model for ${type.name}")
        }
    }

    private fun show(content: @Composable () -> Unit) {
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = view_model(modelClass) as T
        }
        val provider = ViewModelProvider(owner.viewModelStore, factory)
        provider[PlanLimitsViewModel::class.java]
        provider[ResubscribeViewModel::class.java]
        mockkStatic(HiltViewModelFactory::class)
        every { HiltViewModelFactory.createInternal(any(), any()) } returns factory
        every { HiltViewModelFactory.createInternal(any(), any(), any(), any()) } returns factory
        compose_rule.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                AsterTheme(use_dark_theme = dark) {
                    Box(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary)) { content() }
                }
            }
        }
        compose_rule.waitForIdle()
    }

    private fun shoot(name: String, bitmap: Bitmap = compose_rule.onRoot().captureToImage().asAndroidBitmap()) {
        val dir = File(System.getProperty("user.dir"), "build/screenshots/label_unread").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun show_drawer(counts: List<Int>, names: List<String> = listOf("Work", "Clients", "Travel", "Receipts")) {
        show {
            DrawerContent(
                selected_id = "work",
                on_select = {},
                on_close = {},
                inbox_unread = 12,
                user_email = "alex@astermail.org",
                display_email = "alex@astermail.org",
                api_folder_items = listOf(
                    drawer_folder_item(id = "projects", label = "Projects", icon = TablerIcons.Folder, count = 7),
                    drawer_folder_item(id = "family", label = "Family", icon = TablerIcons.Folder, count = 128),
                    drawer_folder_item(id = "archive_2026", label = "Taxes", icon = TablerIcons.Folder),
                ),
                api_label_items = listOf(
                    drawer_label_item(id = "work", label = names[0], color = Color(0xFF3B82F6), icon = "briefcase", count = counts[0], has_next = true),
                    drawer_label_item(id = "clients", label = names[1], color = Color(0xFF22C55E), icon = "users", count = counts[1], depth = 1, trail = listOf(true)),
                    drawer_label_item(id = "travel", label = names[2], color = Color(0xFFF59E0B), count = counts[2], has_next = true),
                    drawer_label_item(id = "receipts", label = names[3], color = Color(0xFFEF4444), icon = "receipt", count = counts[3]),
                ),
            )
        }
    }

    @Test
    fun drawer_with_label_counts() {
        show_drawer(listOf(34, 3, 128, 0))
        shoot("drawer_on")
        compose_rule.onNode(hasText("Work") and hasText("34")).assertExists()
        compose_rule.onNode(hasText("Clients") and hasText("3")).assertExists()
        compose_rule.onNode(hasText("Projects") and hasText("7")).assertExists()
        compose_rule.onAllNodesWithText("0").assertCountEquals(0)
        val label_count = compose_rule.onAllNodesWithText("128", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, label_count.size)
        assertEquals(label_count[0].boundsInRoot.right, label_count[1].boundsInRoot.right, 0.5f)
    }

    @Test
    fun drawer_without_label_counts() {
        show_drawer(listOf(0, 0, 0, 0))
        compose_rule.onNodeWithText("Work").assertExists()
        compose_rule.onNode(hasText("Projects") and hasText("7")).assertExists()
        compose_rule.onAllNodesWithText("0").assertCountEquals(0)
        shoot("drawer_off")
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h1300dp-xhdpi")
    fun drawer_with_label_counts_right_to_left() {
        show_drawer(listOf(34, 3, 128, 0), listOf("العمل", "العملاء", "السفر", "الإيصالات"))
        shoot("drawer_on_rtl")
        val label_count = compose_rule.onAllNodesWithText("128", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, label_count.size)
        assertEquals(label_count[0].boundsInRoot.left, label_count[1].boundsInRoot.left, 0.5f)
        val name = compose_rule.onNodeWithText("السفر", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(label_count[1].boundsInRoot.right <= name.left)
    }

    private fun show_settings(enabled: Boolean): SettingsViewModel {
        val vm = mockk<SettingsViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(
            SettingsUiState(
                preferences = UserPreferences(sidebar_label_unread_count = enabled),
                tags = listOf(
                    TagItem(id = "t1", tag_token = "work", encrypted_name = "Work", name_nonce = "", encrypted_color = "#3b82f6", encrypted_icon = "briefcase", item_count = 41),
                    TagItem(id = "t2", tag_token = "travel", encrypted_name = "Travel", name_nonce = "", encrypted_color = "#f59e0b", item_count = 9),
                ),
                tags_loaded = true,
                labels_loaded_types = setOf("label"),
            ),
        )
        show { LabelsScreen(on_back = {}, vm = vm) }
        return vm
    }

    @Test
    fun settings_row_off_saves_the_new_value() {
        val vm = show_settings(false)
        shoot("settings_off")
        compose_rule.onNodeWithText(TITLE).performClick()
        compose_rule.waitForIdle()
        verify { vm.update_sidebar_state("sidebar_label_unread_count", true) }
    }

    @Test
    fun settings_row_on() {
        show_settings(true)
        shoot("settings_on")
    }

    private fun icon_pixels(window: Bitmap, bounds: Rect, icon_width: Int, icon_height: Int): IntArray {
        val width = with(compose_rule.density) { icon_width.dp.roundToPx() }
        val height = with(compose_rule.density) { icon_height.dp.roundToPx() }
        return IntArray(width * height).also {
            window.copy(Bitmap.Config.ARGB_8888, false).getPixels(
                it,
                0,
                width,
                bounds.left.toInt() - width,
                bounds.center.y.toInt() - height / 2,
                width,
                height,
            )
        }
    }

    private fun differing_pixels(first: IntArray, second: IntArray): Int {
        assertEquals(first.size, second.size)
        return first.indices.count { first[it] != second[it] }
    }

    private fun tag(name: String, icon: String?, order: Int = 0) = TagItem(
        id = name,
        tag_token = name,
        encrypted_name = name,
        name_nonce = "",
        encrypted_color = "#3b82f6",
        encrypted_icon = icon,
        sort_order = order,
    )

    @Test
    fun settings_rows_draw_the_icon_of_each_label() {
        val older = LabelItem(
            id = "l1",
            label_token = "l1",
            encrypted_name = "Older",
            encrypted_color = "#3b82f6",
            encrypted_icon = "receipt",
            folder_type = "label",
        )
        val loaded = SettingsUiState(tags_loaded = true, labels_loaded_types = setOf("label"))
        val state = MutableStateFlow(
            loaded.copy(
                tags = listOf(
                    tag("Work", "briefcase", 0),
                    tag("Receipts", "receipt", 1),
                    tag("Travel", null, 2),
                    tag("Tagged", "tag", 3),
                ),
                labels = listOf(older),
            ),
        )
        val vm = mockk<SettingsViewModel>(relaxed = true)
        every { vm.state } returns state
        show { LabelsScreen(on_back = {}, vm = vm) }
        shoot("settings_icons")

        fun only_row(name: String, tags: List<TagItem>, labels: List<LabelItem> = emptyList()): IntArray {
            compose_rule.runOnIdle { state.value = loaded.copy(tags = tags, labels = labels) }
            compose_rule.waitForIdle()
            val bounds = compose_rule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            return icon_pixels(compose_rule.onRoot().captureToImage().asAndroidBitmap(), bounds, 36, 24)
        }
        val work = only_row("Work", listOf(tag("Work", "briefcase")))
        val receipts = only_row("Receipts", listOf(tag("Receipts", "receipt")))
        val travel = only_row("Travel", listOf(tag("Travel", null)))
        val tagged = only_row("Tagged", listOf(tag("Tagged", "tag")))
        val older_receipts = only_row("Older", emptyList(), listOf(older))
        assertNotEquals(0, differing_pixels(work, receipts))
        assertNotEquals(0, differing_pixels(work, travel))
        assertNotEquals(0, differing_pixels(receipts, travel))
        assertEquals(0, differing_pixels(travel, tagged))
        assertEquals(0, differing_pixels(receipts, older_receipts))
    }

    private fun top_window(): Bitmap = compose_rule.runOnIdle {
        val global_class = Class.forName("android.view.WindowManagerGlobal")
        val global = global_class.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
        val get_root = global_class.getMethod("getRootView", String::class.java)
        val view = names.mapNotNull { get_root.invoke(global, it) as? View }.last { it.width > 0 && it.height > 0 }
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    @Test
    fun label_picker_draws_the_icon_of_each_label() {
        val items = mutableStateOf(
            listOf(
                tag("Work", "briefcase", 0),
                tag("Receipts", "receipt", 1),
                tag("Travel", null, 2),
                tag("Tagged", "tag", 3),
            ),
        )
        show {
            tag_picker_sheet(
                title = "Edit labels",
                empty_message = "",
                items = items.value,
                on_close = {},
                on_pick = {},
            )
        }
        shoot("label_picker", top_window())

        fun only_row(name: String, icon: String?): IntArray {
            compose_rule.runOnIdle { items.value = listOf(tag(name, icon)) }
            compose_rule.waitForIdle()
            val bounds = compose_rule.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
            return icon_pixels(top_window(), bounds, 34, 22)
        }
        val work = only_row("Work", "briefcase")
        val receipts = only_row("Receipts", "receipt")
        val travel = only_row("Travel", null)
        val tagged = only_row("Tagged", "tag")
        assertNotEquals(0, differing_pixels(work, receipts))
        assertNotEquals(0, differing_pixels(work, travel))
        assertNotEquals(0, differing_pixels(receipts, travel))
        assertEquals(0, differing_pixels(travel, tagged))
    }

    @Test
    fun settings_search_lists_the_switch() {
        show { settings_search_screen(on_back = {}, on_open = {}) }
        compose_rule.onNode(hasSetTextAction()).performTextInput("unread count")
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText(TITLE).assertExists()
        shoot("settings_search")
    }
}
