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

package org.astermail.android.ui.compose.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.compose.public_key_chip
import org.astermail.android.ui.compose.public_key_sheet_row
import org.astermail.android.ui.settings.detail.attach_public_key_setting
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class public_key_screenshot_test(
    private val name: String,
    private val locale: String,
    private val dark: Boolean,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("public_key_en_light", "en", false),
            arrayOf("public_key_en_dark", "en", true),
            arrayOf("public_key_de_light", "de", false),
        )
    }

    @get:Rule
    val compose_rule = createComposeRule()

    @Test
    fun render() {
        RuntimeEnvironment.setQualifiers("$locale-w360dp-h640dp-xhdpi")
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                val colors = AsterMaterial.colors
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.bg_primary)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    public_key_sheet_row(available = true, active = true, on_click = {})
                    public_key_sheet_row(available = true, active = false, on_click = {})
                    public_key_sheet_row(available = false, active = false, on_click = {})
                    public_key_chip(name = "OpenPGP_0x1A2B3C4D5E6F7081.asc", size_label = "3.1 KB", on_remove = {})
                    attach_public_key_setting(checked = false, on_change = {})
                    attach_public_key_setting(checked = true, on_change = {})
                }
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
        compose_rule.waitForIdle()
        val bitmap = compose_rule.runOnIdle {
            val main = requireNotNull(root).rootView
            val out = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
            main.draw(Canvas(out))
            out
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/public_key").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
