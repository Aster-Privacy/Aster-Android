//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.security.PhishingLevel
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.code_card_value
import org.astermail.android.ui.mail.verification_code_card
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h240dp-xxhdpi", application = Application::class)
class VerificationCodeCardScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = RuntimeEnvironment.getApplication()
            val component = ComponentName(app, ComponentActivity::class.java)
            val package_manager = Shadows.shadowOf(app.packageManager)
            package_manager.addActivityIfNotPresent(component)
            package_manager.addIntentFilterForActivity(
                component,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    @Test
    fun user_number_message() {
        val message = ThreadMessage(
            id = "m1",
            sender_name = "NamesLink",
            sender_email = "security@nameslink.com",
            to_label = "me@aster.cx",
            timestamp = 0L,
            body = "Dear User 87109272,\nYour verification code is: 547279",
            item_type = "received",
            send_status = null,
            is_undecryptable = false,
            is_body_pending = false,
        )
        val code = code_card_value(
            "[NamesLink] Dear User, Please check your code",
            message,
            true,
            false,
            PhishingLevel.safe,
            false,
        )
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors)) {
                    Column(Modifier.padding(top = 24.dp)) {
                        if (code != null) verification_code_card(code, on_copied = {})
                    }
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/verification_code").apply { mkdirs() }
        File(dir, "card_${code ?: "none"}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
