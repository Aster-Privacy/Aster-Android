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

package org.astermail.android.translation

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.webkit.WebViewCompat
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.mail.mail_link_requests
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WebviewUpdateLinkTest {
    private val application: Application = ApplicationProvider.getApplicationContext()
    private val webview_package: String =
        runCatching { WebViewCompat.getCurrentWebViewPackage(application) }.getOrNull()?.packageName
            ?: "com.google.android.webview"
    private val started = mutableListOf<String?>()

    private fun context_with(store_app: Boolean): Context = object : ContextWrapper(application) {
        override fun getApplicationContext(): Context = application

        override fun startActivity(intent: Intent) {
            if (!store_app && intent.data?.scheme == "market") throw ActivityNotFoundException()
            started.add(intent.dataString)
        }
    }

    @After
    fun tear_down() {
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    @Test
    fun the_webview_update_shows_its_address_in_lockdown_without_a_store_app() {
        LockdownStore.set_enabled(application, true)
        TranslationRuntime.open_webview_update(context_with(store_app = false))
        assertEquals(emptyList<String?>(), started)
        assertEquals("https://play.google.com/store/apps/details?id=$webview_package", mail_link_requests.current.value?.link)
    }

    @Test
    fun the_webview_update_still_opens_the_store_app_in_lockdown() {
        LockdownStore.set_enabled(application, true)
        TranslationRuntime.open_webview_update(context_with(store_app = true))
        assertEquals(listOf<String?>("market://details?id=$webview_package"), started)
        assertNull(mail_link_requests.current.value)
    }

    @Test
    fun the_webview_update_opens_the_web_page_outside_lockdown_without_a_store_app() {
        TranslationRuntime.open_webview_update(context_with(store_app = false))
        assertEquals(listOf<String?>("https://play.google.com/store/apps/details?id=$webview_package"), started)
        assertNull(mail_link_requests.current.value)
    }
}
