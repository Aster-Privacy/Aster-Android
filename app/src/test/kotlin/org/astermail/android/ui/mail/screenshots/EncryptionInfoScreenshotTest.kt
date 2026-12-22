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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogPrimaryButton
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.encryption_badge_label
import org.astermail.android.ui.mail.encryption_info_body
import org.astermail.android.ui.mail.register_compose_activity
import org.astermail.android.ui.mail.thread_is_from_aster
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
@Config(sdk = [35], qualifiers = "w411dp-h480dp-xxhdpi", application = Application::class)
class EncryptionInfoScreenshotTest(private val dark: Boolean) {

    companion object {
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

    private val from_aster_text =
        "This message is from Aster, so Aster knew its contents when sending it. " +
            "It's protected in transit, but not end-to-end encrypted."
    private val transit_text =
        "Messages to this recipient are encrypted in transit using TLS. " +
            "The recipient's server may be able to read them."

    private fun window_roots(): List<View> {
        val global_class = Class.forName("android.view.WindowManagerGlobal")
        val global = global_class.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
        val get_root = global_class.getMethod("getRootView", String::class.java)
        return names.mapNotNull { get_root.invoke(global, it) as? View }
    }

    private fun save(name: String) {
        val dir = File(System.getProperty("user.dir"), "build/screenshots/encryption_info").apply { mkdirs() }
        compose_rule.runOnIdle {
            val view = window_roots().last()
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    private fun show(messages: List<ThreadMessage>) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors))
                AsterDialog(
                    on_dismiss = {},
                    title = encryption_badge_label(false),
                    body = {
                        encryption_info_body(
                            is_encrypted = false,
                            is_from_aster = thread_is_from_aster(messages),
                        )
                    },
                    footer = { AsterDialogPrimaryButton(label = "Done", onClick = {}) },
                )
            }
        }
        compose_rule.waitForIdle()
    }

    private fun message(system_origin: Boolean, is_external: Boolean) = ThreadMessage(
        id = "message",
        sender_name = "Aster Mail",
        sender_email = "updates@astermail.org",
        to_label = "me",
        timestamp = 1_791_300_000_000L,
        body = "Three new features are ready for you.",
        system_origin = system_origin,
        is_external = is_external,
    )

    @Test
    fun a_marked_message_explains_why_it_is_in_transit() {
        show(listOf(message(system_origin = true, is_external = false)))
        save("from_aster")
        compose_rule.onAllNodesWithText(from_aster_text).assertCountEquals(1)
        compose_rule.onAllNodesWithText(transit_text).assertCountEquals(0)
    }

    @Test
    fun an_outside_message_with_the_same_address_keeps_the_usual_text() {
        show(listOf(message(system_origin = true, is_external = true)))
        save("other_message")
        compose_rule.onAllNodesWithText(transit_text).assertCountEquals(1)
        compose_rule.onAllNodesWithText(from_aster_text).assertCountEquals(0)
    }
}
