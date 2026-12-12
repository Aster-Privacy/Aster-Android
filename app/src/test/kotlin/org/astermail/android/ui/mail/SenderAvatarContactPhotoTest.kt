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

package org.astermail.android.ui.mail

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.astermail.android.contacts.ContactPhotoDirectory
import org.astermail.android.contacts.ContactPhotoEntry
import org.astermail.android.design.AsterTheme
import org.junit.After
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

internal fun contact_photo_data_uri(color: Int): String {
    val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(color)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = AndroidColor.WHITE }
    canvas.drawCircle(48f, 38f, 18f, paint)
    canvas.drawCircle(48f, 100f, 36f, paint)
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

internal fun register_compose_activity() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val component = ComponentName(app.packageName, ComponentActivity::class.java.name)
    val package_manager = shadowOf(app.packageManager)
    package_manager.addActivityIfNotPresent(component)
    package_manager.addIntentFilterForActivity(
        component,
        IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SenderAvatarContactPhotoTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val contact_name = "Saved Contact"
    private val photo = contact_photo_data_uri(AndroidColor.rgb(0x7C, 0x3A, 0xED))
    private val replaced_photo = contact_photo_data_uri(AndroidColor.rgb(0x0E, 0x9F, 0x6E))

    private fun offer_contact(vararg emails: String, photo_uri: String = photo) {
        ContactPhotoDirectory.offer(listOf(ContactPhotoEntry("contact_1", emails.toList(), photo_uri)))
    }

    @Before
    fun set_up() = ContactPhotoDirectory.clear()

    @After
    fun tear_down() = ContactPhotoDirectory.clear()

    private fun render(email: String, authenticated: Boolean) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                SenderAvatar(
                    email = email,
                    name = contact_name,
                    size = 40.dp,
                    sender_authenticated = authenticated,
                )
            }
        }
    }

    private fun photo_shown(): Boolean =
        compose_rule.onAllNodesWithContentDescription(contact_name).fetchSemanticsNodes().isNotEmpty()

    private fun wait_for_photo() = compose_rule.waitUntil(timeoutMillis = 5_000) { photo_shown() }

    private fun wait_for_no_photo() = compose_rule.waitUntil(timeoutMillis = 5_000) { !photo_shown() }

    @Test
    fun saved_photo_wins_for_an_authenticated_aster_system_sender() {
        offer_contact("Hello@AsterMail.org", "hello@work.example")
        render("hello@astermail.org", authenticated = true)
        wait_for_photo()
    }

    @Test
    fun saved_photo_matches_ignoring_case_and_whitespace() {
        offer_contact("Hello@AsterMail.org")
        render("  HELLO@astermail.ORG ", authenticated = true)
        wait_for_photo()
    }

    @Test
    fun saved_photo_matches_any_of_the_contact_addresses() {
        offer_contact("Hello@AsterMail.org", "hello@work.example")
        render("hello@work.example", authenticated = false)
        wait_for_photo()
    }

    @Test
    fun saved_photo_shows_for_an_outside_sender() {
        offer_contact("friend@example.com")
        render("friend@example.com", authenticated = false)
        wait_for_photo()
    }

    @Test
    fun plus_address_does_not_match_the_base_contact() {
        offer_contact("friend@astermail.org")
        render("friend+news@astermail.org", authenticated = false)
        compose_rule.waitUntil(timeoutMillis = 5_000) {
            compose_rule.onAllNodesWithText("S").fetchSemanticsNodes().isNotEmpty()
        }
        check(!photo_shown())
    }

    @Test
    fun removed_photo_falls_back_without_a_reload() {
        offer_contact("hello@astermail.org")
        render("hello@astermail.org", authenticated = true)
        wait_for_photo()
        compose_rule.runOnIdle { ContactPhotoDirectory.offer(emptyList()) }
        wait_for_no_photo()
    }

    @Test
    fun changed_photo_stays_on_the_contact() {
        offer_contact("hello@astermail.org")
        render("hello@astermail.org", authenticated = true)
        wait_for_photo()
        compose_rule.runOnIdle { offer_contact("hello@astermail.org", photo_uri = replaced_photo) }
        wait_for_photo()
    }
}
