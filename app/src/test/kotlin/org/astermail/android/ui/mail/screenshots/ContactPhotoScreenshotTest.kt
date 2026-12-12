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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import org.astermail.android.contacts.ContactPhotoDirectory
import org.astermail.android.contacts.ContactPhotoEntry
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.contact_photo_data_uri
import org.astermail.android.ui.mail.Email
import org.astermail.android.ui.mail.EmailRow
import org.astermail.android.ui.mail.register_compose_activity
import org.astermail.android.ui.mail.SenderAvatar
import org.astermail.android.ui.mail.ThreadMessage
import org.junit.After
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class ContactPhotoScreenshotTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val now = 1_765_500_000_000L

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/contact_photo").apply { mkdirs() }

    private fun window_roots(): List<View> {
        val global_class = Class.forName("android.view.WindowManagerGlobal")
        val global = global_class.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = global_class.getMethod("getViewRootNames").invoke(global) as Array<String>
        val get_root = global_class.getMethod("getRootView", String::class.java)
        return names.mapNotNull { get_root.invoke(global, it) as? View }
    }

    @After
    fun tear_down() = ContactPhotoDirectory.clear()

    @Test
    fun render() {
        ContactPhotoDirectory.clear()
        ContactPhotoDirectory.offer(
            listOf(
                ContactPhotoEntry("hello", listOf("hello@astermail.org"), contact_photo_data_uri(AndroidColor.rgb(0x7C, 0x3A, 0xED))),
                ContactPhotoEntry("friend", listOf("friend@example.com"), contact_photo_data_uri(AndroidColor.rgb(0x0E, 0x9F, 0x6E))),
            ),
        )
        val hello_row = Email(
            id = "row_hello",
            sender_name = "Aster Mail",
            sender_email = "hello@astermail.org",
            subject = "Welcome to Aster Mail",
            preview = "Here are a few tips to get started with your new inbox.",
            received_at = now,
            is_read = false,
            is_starred = false,
            has_attachment = false,
            system_origin = true,
        )
        val friend_row = Email(
            id = "row_friend",
            sender_name = "Jordan Lee",
            sender_email = "friend@example.com",
            subject = "Dinner on Friday",
            preview = "Does seven work for you? I can book the place on Main Street.",
            received_at = now - 3_600_000L,
            is_read = true,
            is_starred = false,
            has_attachment = false,
            is_external = true,
        )
        val other_row = Email(
            id = "row_other",
            sender_name = "Sam Rivera",
            sender_email = "sam@example.org",
            subject = "Project notes",
            preview = "No saved contact photo, so this row keeps the usual avatar.",
            received_at = now - 7_200_000L,
            is_read = true,
            is_starred = false,
            has_attachment = false,
            is_external = true,
        )
        val header = ThreadMessage(
            id = "msg_hello",
            sender_name = "Aster Mail",
            sender_email = "hello@astermail.org",
            to_label = "me",
            timestamp = now,
            body = "Here are a few tips to get started with your new inbox.",
            system_origin = true,
        )
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Column(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary).padding(top = 12.dp)) {
                    EmailRow(email = hello_row, on_click = {}, on_long_click = {}, on_toggle_star = {}, is_first = true, is_last = false)
                    EmailRow(email = friend_row, on_click = {}, on_long_click = {}, on_toggle_star = {}, is_first = false, is_last = false)
                    EmailRow(email = other_row, on_click = {}, on_long_click = {}, on_toggle_star = {}, is_first = false, is_last = true)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        SenderAvatar(
                            email = header.sender_email,
                            name = header.sender_name,
                            sender_authenticated = true,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(text = header.sender_name, color = AsterMaterial.colors.text_primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(text = header.sender_email, color = AsterMaterial.colors.text_secondary, fontSize = 12.sp)
                            Text(text = "to ${header.to_label}", color = AsterMaterial.colors.text_secondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        repeat(30) {
            compose_rule.mainClock.advanceTimeBy(100)
            Thread.sleep(20)
            compose_rule.waitForIdle()
        }
        val roots = compose_rule.runOnIdle { window_roots().filter { it.width > 0 && it.height > 0 } }
        roots.forEachIndexed { index, view ->
            val bitmap = compose_rule.runOnIdle {
                val out = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(out))
                out
            }
            File(out_dir(), "android_inbox_and_header_$index.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
