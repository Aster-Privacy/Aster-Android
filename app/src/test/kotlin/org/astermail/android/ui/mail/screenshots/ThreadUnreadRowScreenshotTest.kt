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
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.inbox_row_is_read
import org.astermail.android.ui.mail.Email
import org.astermail.android.ui.mail.ThreadInboxRow
import org.astermail.android.ui.mail.group_by_thread
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class ThreadUnreadRowScreenshotTest(
    private val name: String,
    private val dark: Boolean,
) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(
            arrayOf("inbox_rows_light", false),
            arrayOf("inbox_rows_dark", true),
        )
    }

    @get:Rule(order = 0)
    val register_activity = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val cn = ComponentName(app, ComponentActivity::class.java)
            val spm = Shadows.shadowOf(app.packageManager)
            spm.addActivityIfNotPresent(cn)
            spm.addIntentFilterForActivity(
                cn,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private data class ListRow(
        val id: String,
        val sender: String,
        val subject: String,
        val preview: String,
        val item_type: String,
        val server_is_read: Boolean,
        val thread_message_count: Int,
        val thread_unread_count: Int?,
        val received_at: Long,
    )

    private val rows = listOf(
        ListRow("r1", "Me", "Dinner on Friday", "Sounds good, see you there.", "sent", true, 2, 1, 5_000L),
        ListRow("r2", "Jordan Lee", "Quarterly report", "Here is the final version.", "received", true, 3, 1, 4_000L),
        ListRow("r3", "Garden Club", "Spring meetup", "We meet at the park at noon.", "received", false, 1, 1, 3_000L),
        ListRow("r4", "Sam Park", "Photos from the trip", "I uploaded the rest today.", "received", true, 2, 0, 2_000L),
    )

    private fun to_email(row: ListRow): Email = Email(
        id = row.id,
        sender_name = row.sender,
        sender_email = row.id + "@example.org",
        subject = row.subject,
        preview = row.preview,
        received_at = row.received_at,
        is_read = inbox_row_is_read(
            item_type = row.item_type,
            server_is_read = row.server_is_read,
            meta_is_read = null,
            is_trashed = false,
            thread_unread_count = row.thread_unread_count,
            grouped = true,
        ),
        is_starred = false,
        has_attachment = false,
        thread_id = "t_" + row.id,
        thread_message_count = row.thread_message_count,
    )

    private fun out_dir(): File =
        File(System.getProperty("user.dir"), "build/screenshots/mobile_unread").apply { mkdirs() }

    @Test
    fun render() {
        val threads = group_by_thread(rows.map(::to_email))
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                Column(Modifier.width(411.dp).background(AsterMaterial.colors.bg_primary)) {
                    threads.forEachIndexed { index, thread ->
                        ThreadInboxRow(
                            thread = thread,
                            on_click = {},
                            on_long_click = {},
                            on_toggle_star = {},
                            is_first = index == 0,
                            is_last = index == threads.lastIndex,
                        )
                    }
                }
            }
        }
        compose_rule.waitForIdle()
        val bitmap = compose_rule.onRoot().captureToImage().asAndroidBitmap()
        File(out_dir(), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
