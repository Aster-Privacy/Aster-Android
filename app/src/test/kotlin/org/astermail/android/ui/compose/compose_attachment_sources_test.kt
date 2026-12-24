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

package org.astermail.android.ui.compose

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import org.astermail.android.share.SharePayload
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class compose_attachment_sources_test {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val info = ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = app.packageName
            }
            shadowOf(app.packageManager).addOrUpdateActivity(info)
        }
    }

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private val picked = Uri.parse("content://files/report.pdf")
    private val pending = PendingImageInserts()
    private val loaded = CompletableDeferred<Boolean>()
    private val events = mutableListOf<String>()
    private lateinit var scope: CoroutineScope
    private lateinit var sources: ComposeAttachmentSources

    private val registry_owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(picked))
            }
        }
    }

    private fun show(share_payload: SharePayload? = null) {
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry_owner) {
                scope = rememberCoroutineScope()
                sources = remember_compose_attachment_sources(scope, pending, share_payload) { uris ->
                    val result = loaded.await()
                    events += "attached ${uris.single()}"
                    result
                }
            }
        }
        rule.waitForIdle()
    }

    private fun tap_send() {
        rule.runOnIdle { pending.then(scope) { events += "send" } }
        rule.waitForIdle()
    }

    private fun finish_loading(result: Boolean) {
        rule.runOnIdle { loaded.complete(result) }
        rule.waitForIdle()
    }

    private fun assert_send_waited() {
        assertEquals(emptyList<String>(), events)
        finish_loading(true)
        assertEquals(listOf("attached $picked", "send"), events)
    }

    @Test
    fun sending_waits_for_a_picked_file() {
        show()
        rule.runOnIdle { sources.file_picker.launch(arrayOf("*/*")) }
        tap_send()
        assert_send_waited()
    }

    @Test
    fun sending_waits_for_a_picked_photo() {
        show()
        rule.runOnIdle { sources.image_picker.launch() }
        tap_send()
        assert_send_waited()
    }

    @Test
    fun sending_waits_for_a_shared_file() {
        show(SharePayload(stream_uris = listOf(picked)))
        tap_send()
        assert_send_waited()
    }

    @Test
    fun sending_stops_when_a_picked_file_cannot_be_added() {
        show()
        rule.runOnIdle { sources.file_picker.launch(arrayOf("*/*")) }
        tap_send()
        finish_loading(false)
        assertEquals(listOf("attached $picked"), events)
    }
}
