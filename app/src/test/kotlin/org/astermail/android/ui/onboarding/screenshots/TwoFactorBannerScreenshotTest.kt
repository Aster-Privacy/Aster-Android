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
package org.astermail.android.ui.onboarding.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.onboarding.two_factor_banner
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class TwoFactorBannerScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    @get:Rule
    val compose_rule = createComposeRule()

    private fun out_dir(): File = File(System.getProperty("user.dir"), "build/screenshots/two_factor_banner").apply { mkdirs() }

    @Composable
    private fun skeleton_row(top: Int, bottom: Int) {
        val colors = AsterMaterial.colors
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = AsterSpacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(colors.bg_tertiary))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(top.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.bg_tertiary))
                Box(Modifier.width(bottom.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.bg_secondary))
            }
        }
    }

    private fun shoot(name: String) {
        var root: View? = null
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            root = LocalView.current
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.fillMaxSize().background(AsterMaterial.colors.bg_primary).padding(top = 24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = AsterSpacing.md, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(AsterMaterial.colors.bg_tertiary))
                        Box(Modifier.width(120.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(AsterMaterial.colors.bg_tertiary))
                    }
                    two_factor_banner(
                        on_turn_on = {},
                        on_not_now = {},
                        modifier = Modifier.padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
                    )
                    listOf(110 to 220, 150 to 260, 90 to 200, 130 to 240, 100 to 230, 140 to 210, 120 to 250, 95 to 190).forEach { (a, b) ->
                        skeleton_row(a, b)
                    }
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
        val file = File(out_dir(), "${name}_${if (dark) "dark" else "light"}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun inbox_banner_english() = shoot("01_android_banner")

    @Test
    fun inbox_banner_german() {
        RuntimeEnvironment.setQualifiers("+de")
        shoot("02_android_banner_german")
    }

    @Test
    fun inbox_banner_arabic() {
        RuntimeEnvironment.setQualifiers("+ar-ldrtl")
        shoot("03_android_banner_arabic")
    }
}
