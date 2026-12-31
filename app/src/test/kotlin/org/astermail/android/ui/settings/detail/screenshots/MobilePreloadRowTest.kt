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

package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterCard
import org.astermail.android.mail.mobile_preload_pref
import org.astermail.android.ui.mail.register_compose_activity
import org.astermail.android.ui.settings.detail.access_toggle_row
import org.astermail.android.ui.settings.detail.mobile_preload_row
import org.astermail.android.ui.settings.detail.section_label
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h1000dp-xhdpi", application = Application::class)
class MobilePreloadRowTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private fun draw(name: String, dark: Boolean, on: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        mobile_preload_pref.load(context)
        assertFalse(mobile_preload_pref.enabled.value)
        if (on) mobile_preload_pref.set(context, true)
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(
                    Modifier.testTag("card").width(411.dp)
                        .background(AsterMaterial.colors.bg_primary).padding(16.dp),
                ) {
                    section_label(stringResource(R.string.network))
                    AsterCard(modifier = Modifier.fillMaxWidth()) {
                        access_toggle_row(
                            title = stringResource(R.string.low_network_mode),
                            subtitle = stringResource(R.string.low_network_mode_subtitle),
                            checked = false,
                            info_title = stringResource(R.string.low_network_mode_info_title),
                            info_description = stringResource(R.string.low_network_mode_info_desc_v2),
                        ) {}
                        settings_row_gap(modifier = Modifier)
                        mobile_preload_row()
                    }
                }
            }
        }
        compose_rule.waitForIdle()
        val image = compose_rule.onNodeWithTag("card").captureToImage().asAndroidBitmap()
        val target = File("build/screenshots/$name.png")
        target.parentFile?.mkdirs()
        target.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `light with the setting off`() = draw("mobile_preload_light", dark = false, on = false)

    @Test
    fun `dark with the setting on`() = draw("mobile_preload_dark", dark = true, on = true)
}
