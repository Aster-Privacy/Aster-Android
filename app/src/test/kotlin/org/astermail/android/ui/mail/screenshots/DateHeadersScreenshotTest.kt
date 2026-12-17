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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import org.astermail.android.R
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.components.AsterCard
import org.astermail.android.ui.mail.AsterTimePreferences
import org.astermail.android.ui.mail.Email
import org.astermail.android.ui.mail.InboxListEntry
import org.astermail.android.ui.mail.MailDateGroupKey
import org.astermail.android.ui.mail.ThreadInboxRow
import org.astermail.android.ui.mail.ThreadRow
import org.astermail.android.ui.mail.inbox_date_layout
import org.astermail.android.ui.mail.inbox_date_view
import org.astermail.android.ui.mail.inbox_row_metrics
import org.astermail.android.ui.mail.mail_date_group_header
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.astermail.android.ui.settings.detail.settings_toggle_row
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class DateHeadersScreenshotTest(private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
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
            AsterTimePreferences.set_account_relative_dates(false)
        }

        override fun after() {
            AsterTimePreferences.set_account_relative_dates(true)
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val now = Instant.parse("2026-12-16T15:00:00Z").toEpochMilli()

    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun thread(
        id: String,
        sender: String,
        subject: String,
        preview: String,
        iso: String,
        unread: Boolean = false,
        pinned: Boolean = false,
    ) = ThreadRow(
        thread_id = id,
        newest = Email(
            id = id,
            sender_name = sender,
            sender_email = "$id@example.org",
            subject = subject,
            preview = preview,
            received_at = at(iso),
            is_read = !unread,
            is_starred = false,
            has_attachment = false,
            thread_id = id,
            is_pinned = pinned,
        ),
        message_count = 1,
        has_unread = unread,
        has_encrypted = false,
        total_trackers = 0,
        has_attachment = false,
        is_starred = false,
        is_pinned = pinned,
        label_colors = emptyList<Color>(),
    )

    private val rows = listOf(
        thread("p1", "Avery Stone", "Lease renewal", "The signed copy is attached.", "2026-11-20T09:00:00Z", pinned = true),
        thread("t1", "Jordan Lee", "Quarterly report", "Here is the final version.", "2026-12-16T11:40:00Z", unread = true),
        thread("t2", "Garden Club", "Spring meetup", "We meet at the park at noon.", "2026-12-16T08:15:00Z"),
        thread("y1", "Sam Park", "Photos from the trip", "I uploaded the rest today.", "2026-12-15T17:30:00Z"),
        thread("w1", "Riley Chen", "Flight details", "Your seat is confirmed for Friday.", "2026-12-10T13:05:00Z"),
        thread("w2", "Book Circle", "Next month's pick", "Vote for the book by Sunday.", "2026-12-08T19:45:00Z"),
        thread("o1", "Morgan Diaz", "Recipe you asked for", "Here is the soup I made last fall.", "2026-10-02T10:00:00Z"),
    )

    private fun out_dir(): File =
        File(System.getProperty("user.dir"), "build/screenshots/date_headers").apply { mkdirs() }

    private fun shoot(name: String, rtl: Boolean = false, content: @Composable () -> Unit) {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = dark) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Column(
                        Modifier
                            .width(411.dp)
                            .background(AsterMaterial.colors.bg_primary)
                            .padding(vertical = 8.dp),
                    ) {
                        content()
                    }
                }
            }
        }
        compose_rule.waitForIdle()
        val bitmap = compose_rule.onRoot().captureToImage().asAndroidBitmap()
        val file = File(out_dir(), "${name}_${if (dark) "dark" else "light"}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun inbox(collapsed: Set<MailDateGroupKey>, prefs: UserPreferences = UserPreferences()) {
        val layout = requireNotNull(inbox_date_layout(rows, now, ZoneOffset.UTC, DayOfWeek.MONDAY, oldest_first = false))
        val view = inbox_date_view(rows, layout, collapsed)
        val metrics = inbox_row_metrics(prefs.mail_list_density, false)
        view.entries.forEach { entry ->
            when (entry) {
                is InboxListEntry.Header -> mail_date_group_header(
                    key = entry.group.key,
                    collapsed = entry.collapsed,
                    show_avatar = prefs.show_profile_pictures != false,
                    avatar_size = metrics.avatar_size,
                    on_toggle = {},
                )
                is InboxListEntry.Row -> ThreadInboxRow(
                    thread = entry.thread,
                    on_click = {},
                    on_long_click = {},
                    on_toggle_star = {},
                    is_pinned = entry.thread.is_pinned,
                    is_first = entry.is_first,
                    is_last = entry.is_last,
                    user_prefs = prefs,
                )
            }
        }
    }

    @Test
    fun setting_off_by_default() = shoot("setting_off_by_default") {
        AsterCard(modifier = Modifier.padding(horizontal = 16.dp)) {
            settings_toggle_row(
                title = stringResource(R.string.relative_dates),
                subtitle = stringResource(R.string.relative_dates_subtitle),
                checked = UserPreferences().relative_dates != false,
                on_change = {},
            )
            settings_row_gap()
            settings_toggle_row(
                title = stringResource(R.string.date_headers),
                subtitle = stringResource(R.string.date_headers_description),
                checked = UserPreferences().show_date_headers,
                on_change = {},
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    @Test
    fun inbox_headers() = shoot("inbox_headers") { inbox(emptySet()) }

    @Test
    fun inbox_collapsed_group() = shoot("inbox_collapsed_group") { inbox(setOf(MailDateGroupKey.yesterday)) }

    @Test
    fun inbox_without_avatars() = shoot("inbox_without_avatars") {
        inbox(setOf(MailDateGroupKey.last_week), UserPreferences(show_profile_pictures = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h891dp-xxhdpi")
    fun inbox_rtl() = shoot("inbox_rtl", rtl = true) { inbox(setOf(MailDateGroupKey.yesterday)) }
}
