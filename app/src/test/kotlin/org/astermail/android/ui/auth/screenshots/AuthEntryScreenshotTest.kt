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
package org.astermail.android.ui.auth.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.auth.RegisterUsernameStep
import org.astermail.android.ui.auth.SignInCallbacks
import org.astermail.android.ui.auth.SignInFieldState
import org.astermail.android.ui.auth.onboarding_header
import org.astermail.android.ui.auth.remember_register_flow_state
import org.astermail.android.ui.auth.sign_in_layout
import org.astermail.android.ui.common.page_surface
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class AuthEntryScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) {
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors)) { content() }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        val bitmap = compose_rule.runOnIdle {
            val view = requireNotNull(root).rootView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/auth").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun sign_in() = shoot("sign_in") {
        sign_in_layout(
            fields = SignInFieldState(
                email = "",
                password = "",
                password_visible = false,
                email_domain = "astermail.org",
                error_message = null,
                is_loading = false,
                can_submit = false,
                captcha_required = false,
                captcha_failed = false,
                captcha_pending = false,
                captcha_reset_trigger = 0,
                remember_me = true,
            ),
            callbacks = SignInCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            email_focus = remember { FocusRequester() },
            password_focus = remember { FocusRequester() },
            on_back = {},
        )
    }

    @Test
    fun register() = shoot("register") {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            onboarding_header(show_back = true, on_back = {})
            RegisterUsernameStep(
                state = remember_register_flow_state(),
                domain_options = listOf("astermail.org", "aster.cx"),
                error_message = null,
                on_next = {},
                on_sign_in = {},
            )
        }
    }
}
