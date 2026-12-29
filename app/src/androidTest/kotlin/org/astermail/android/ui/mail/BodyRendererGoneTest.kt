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


package org.astermail.android.ui.mail

import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BodyRendererGoneTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun spare_view(): Any? =
        body_web_view_pool::class.java.getDeclaredField("spare")
            .apply { isAccessible = true }
            .get(body_web_view_pool)

    private fun on_main_value(block: () -> Any?): Any? {
        var value: Any? = null
        instrumentation.runOnMainSync { value = block() }
        return value
    }

    @Test
    fun renderer_loss_with_a_warm_spare_view_keeps_the_app_alive() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var activity: ComponentActivity? = null
            scenario.onActivity {
                activity = it
                body_web_view_pool.warm(it) { true }
            }
            val deadline = System.currentTimeMillis() + 30_000
            while (on_main_value(::spare_view) == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(200)
            }
            assertTrue("no spare view was warmed", on_main_value(::spare_view) != null)

            val gone = CountDownLatch(1)
            instrumentation.runOnMainSync {
                val shown = mail_body_web_view(activity!!)
                shown.webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        gone.countDown()
                        return true
                    }
                }
                activity!!.setContentView(shown)
                shown.loadUrl("chrome://crash")
            }
            assertTrue("the renderer did not stop", gone.await(20, TimeUnit.SECONDS))
            Thread.sleep(2_000)
            instrumentation.waitForIdleSync()

            assertNull("a dead view must not be reused", on_main_value(::spare_view))
        }
    }
}
