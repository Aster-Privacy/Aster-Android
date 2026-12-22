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
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import java.io.File
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.mail.ExternalContentCounts
import org.astermail.android.ui.mail.external_content_banner
import org.astermail.android.ui.settings.detail.trusted_image_domain_rows
import org.junit.Assert.assertEquals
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
@Config(sdk = [35], qualifiers = "w411dp-h480dp-xxhdpi", application = Application::class)
class TrustedImageDomainScreenshotTest(private val dark: Boolean) {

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

    private fun text(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun save(name: String) {
        val views = compose_rule.onAllNodes(isRoot()).fetchSemanticsNodes()
            .map { (it.root as ViewRootForTest).view.rootView }
        val bitmap = compose_rule.runOnIdle {
            Bitmap.createBitmap(views.first().width, views.first().height, Bitmap.Config.ARGB_8888).also { target ->
                val canvas = Canvas(target)
                views.forEach { view ->
                    val spot = IntArray(2).also(view::getLocationOnScreen)
                    canvas.save()
                    canvas.translate(spot[0].toFloat(), spot[1].toFloat())
                    view.draw(canvas)
                    canvas.restore()
                }
            }
        }
        val dir = File(System.getProperty("user.dir"), "build/screenshots/trusted_image_domains").apply { mkdirs() }
        File(dir, "${name}_${if (dark) "dark" else "light"}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun show(content: @Composable () -> Unit) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Box(Modifier.fillMaxSize().page_surface(AsterMaterial.colors).padding(12.dp)) { content() }
            }
        }
    }

    private fun show_banner(domain: String?, on_trust: (String) -> Unit = {}) {
        show {
            external_content_banner(
                counts = ExternalContentCounts(image_count = 3, tracker_count = 0, font_count = 0, css_count = 0),
                on_allow_once = {},
                on_always_allow = {},
                trust_domain = domain,
                on_trust_domain = on_trust,
            )
        }
        compose_rule.onNodeWithContentDescription(text(R.string.more_options)).performClick()
        compose_rule.waitForIdle()
    }

    @Test
    fun `the menu names the domain and passes it on`() {
        var trusted: String? = null
        show_banner("shop-example.com") { trusted = it }
        save("menu_after")
        compose_rule.onNodeWithText(text(R.string.detail_external_always_allow)).assertExists()
        compose_rule.onNodeWithText(text(R.string.always_load_images_from, "shop-example.com")).performClick()
        compose_rule.runOnIdle { assertEquals("shop-example.com", trusted) }
    }

    @Test
    fun `the menu has no domain choice without a domain`() {
        show_banner(null)
        save("menu_before")
        compose_rule.onNodeWithTag("trust_image_domain").assertDoesNotExist()
    }

    @Test
    fun `settings lists domains and removes one`() {
        var domains by mutableStateOf(listOf("shop-example.com", "news-example.org"))
        show { Column { trusted_image_domain_rows(domains) { domains = domains - it } } }
        save("settings_list")
        compose_rule.onAllNodesWithTag("remove_trusted_image_domain").onFirst().performClick()
        compose_rule.runOnIdle { assertEquals(listOf("news-example.org"), domains) }
        compose_rule.onAllNodesWithTag("remove_trusted_image_domain").onFirst().performClick()
        compose_rule.onNodeWithText(text(R.string.trusted_image_domains_empty)).assertExists()
        save("settings_empty")
    }
}
