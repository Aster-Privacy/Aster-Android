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

import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class FloatedLayoutRenderTest {

    private val message = """
        <html><head><style>
        body { height: 100% !important; margin: 0 !important; padding: 0 !important; }
        .container-table { width: 600px; }
        .card { display: block; background-color: #FFFFFF; padding: 32px; }
        @media (prefers-color-scheme: dark) { p, h1 { color: #ffffff !important; } }
        </style></head><body>
        <table class="main-container" align="left" bgcolor="#368727" border="0" cellpadding="0" cellspacing="0" width="100%">
        <tr><td>
        <table class="container-table" align="center" cellpadding="0" cellspacing="0" width="600">
        <tr><td class="card">
        <h1>Scheduled payment from your sample account</h1>
        <p id="last_line">You can review activity in your account.</p>
        </td></tr></table>
        </td></tr></table>
        </body></html>
    """.trimIndent()

    private fun document_for(is_dark: Boolean): String = build_email_html(
        body = EmailHtmlSanitizer.sanitize(message),
        is_dark = is_dark,
        fg_hex = "#111827",
        link_hex = "#2563eb",
        forwarded_label = "Forwarded message",
        image_failed_label = "Image could not be loaded",
        force_dark_emails = false,
        dyslexia_font = false,
        translate_mode = "off",
    )

    private fun visible_bottoms(document: String): Pair<Float, Float> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val loaded = CountDownLatch(1)
        val measured = CountDownLatch(1)
        var web_view: WebView? = null
        var result = ""

        instrumentation.runOnMainSync {
            val view = WebView(instrumentation.targetContext)
            web_view = view
            view.settings.javaScriptEnabled = true
            view.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    loaded.countDown()
                }
            }
            view.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 1080, 2000)
            view.loadDataWithBaseURL("https://mail-content.invalid/", document, "text/html", "UTF-8", null)
        }
        assertTrue("the email document never finished loading", loaded.await(30, TimeUnit.SECONDS))

        instrumentation.runOnMainSync {
            web_view?.evaluateJavascript(
                "(function(){function b(i){return document.getElementById(i).getBoundingClientRect().bottom}" +
                    "return b('m')+','+b('last_line')})()",
            ) { value ->
                result = value.trim('"')
                measured.countDown()
            }
        }
        assertTrue("the email document was never measured", measured.await(10, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { web_view?.destroy() }
        val (column, line) = result.split(',').map { it.toFloat() }
        return column to line
    }

    private fun assert_column_holds_last_line(is_dark: Boolean) {
        val (column, line) = visible_bottoms(document_for(is_dark))
        assertTrue("the message column ends at $column, above its last line at $line", column >= line)
    }

    @Test
    fun a_floated_outer_table_stays_visible_on_a_light_theme() {
        assert_column_holds_last_line(is_dark = false)
    }

    @Test
    fun a_floated_outer_table_stays_visible_on_a_dark_theme() {
        assert_column_holds_last_line(is_dark = true)
    }
}
