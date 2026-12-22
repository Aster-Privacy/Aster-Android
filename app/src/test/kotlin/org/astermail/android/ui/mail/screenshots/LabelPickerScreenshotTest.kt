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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.R
import org.astermail.android.api.tags.TagItem
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.mail.register_compose_activity
import org.astermail.android.ui.mail.tag_picker_sheet
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class LabelPickerScreenshotTest(private val dark: Boolean) {

    companion object {
        private const val LONG_NAME = "Quarterly planning documents and meeting notes for the whole team"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun tag(
        token: String,
        name: String,
        color: String,
        icon: String? = null,
        parent: String? = null,
    ) = TagItem(
        id = token,
        tag_token = token,
        encrypted_name = name,
        name_nonce = "",
        encrypted_color = color,
        encrypted_icon = icon,
        parent_token = parent,
    )

    private fun labels(work: String, clients: String, travel: String, receipts: String) = listOf(
        tag("work", work, "#3b82f6", "briefcase"),
        tag("clients", clients, "#22c55e", "users", parent = "work"),
        tag("travel", travel, "#f59e0b"),
        tag("receipts", receipts, "#ef4444", "receipt"),
    )

    private fun show(items: List<TagItem>, applied: Set<String>) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors))
                tag_picker_sheet(
                    title = text(R.string.edit_labels),
                    empty_message = text(R.string.no_labels_yet),
                    items = items,
                    on_close = {},
                    on_pick = {},
                    applied_tokens = applied,
                    on_create = { _, _, _, _ -> },
                )
            }
        }
        compose_rule.waitForIdle()
    }

    private fun save(name: String) {
        val dir = File(System.getProperty("user.dir"), "build/screenshots/label_picker").apply { mkdirs() }
        compose_rule.runOnIdle {
            val global_class = Class.forName("android.view.WindowManagerGlobal")
            val global = global_class.getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST")
            val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
            val get_root = global_class.getMethod("getRootView", String::class.java)
            val views = names.mapNotNull { get_root.invoke(global, it) as? View }
                .filter { it.width > 0 && it.height > 0 }
            val bitmap = Bitmap.createBitmap(
                views.maxOf { it.width },
                views.maxOf { it.height },
                Bitmap.Config.ARGB_8888,
            )
            val canvas = Canvas(bitmap)
            views.forEach { it.draw(canvas) }
            File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test
    fun several_labels_are_checked() {
        show(labels("Work", "Clients", "Travel", "Receipts"), applied = setOf("work", "receipts"))
        save("picker")
        compose_rule.onNodeWithText("Work").assertIsOn()
        compose_rule.onNodeWithText("Travel").assertIsOff()
        compose_rule.onNodeWithText("Receipts").assertIsOn()
    }

    @Test
    fun a_long_name_leaves_room_for_the_check() {
        show(labels(LONG_NAME, LONG_NAME, "Travel", "Receipts"), applied = setOf("work", "clients"))
        save("long_name")
        compose_rule.onNodeWithText("Travel").assertIsOff()
    }

    @Test
    fun no_labels_offers_to_create_one() {
        show(emptyList(), applied = emptySet())
        save("empty")
        compose_rule.onNodeWithText(text(R.string.no_labels_yet)).assertExists()
        compose_rule.onNodeWithText(text(R.string.create_label)).assertExists()
    }

    @Test
    fun creating_a_label_opens_the_dialog() {
        show(labels("Work", "Clients", "Travel", "Receipts"), applied = setOf("work"))
        compose_rule.onNodeWithText(text(R.string.create_label)).performClick()
        compose_rule.waitForIdle()
        save("create")
        compose_rule.onNodeWithText(text(R.string.create)).assertExists()
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h891dp-xhdpi")
    fun right_to_left_mirrors_the_rows() {
        show(labels("العمل", "العملاء", "السفر", "الإيصالات"), applied = setOf("work", "receipts"))
        save("rtl")
        compose_rule.onNodeWithText("العمل").assertIsOn()
        compose_rule.onNodeWithText("السفر").assertIsOff()
    }
}
