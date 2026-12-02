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

package org.astermail.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInMailRaceTest {

    private val now = 1_700_000_000_000L
    private val system_sender = "no-reply@astermail.org"
    private val mail_item = "fd4c753b-0de6-4fa4-aeec-23f1a0434ae2"
    private val mail_notification = MailPollingWorker.message_notification_id(mail_item.hashCode())

    @Test
    fun sign_in_mail_shown_before_the_alert_is_replaced_by_the_alert() {
        val (tracked, allowed) = NotificationDedupe.track_system_mail_entries(
            emptyMap(), mail_item, mail_notification, system_sender, now,
        )
        assertTrue(allowed)
        val alert_key = NotificationDedupe.event_key(NotificationDedupe.LOGIN_ALERT_EVENT, "session")
        assertFalse(NotificationDedupe.is_seen(tracked, alert_key, now))
        val (remaining, cancelled) = NotificationDedupe.take_system_mail_entries(tracked, now)
        assertEquals(setOf(mail_notification), cancelled)
        assertFalse(remaining.keys.any { NotificationDedupe.system_mail_notification_id(it) != null })
    }

    @Test
    fun a_second_push_for_the_same_session_is_dropped() {
        val key = NotificationDedupe.event_key(NotificationDedupe.LOGIN_ALERT_EVENT, "session")
        val first = NotificationDedupe.record_seen(emptyMap(), key, now)
        assertTrue(NotificationDedupe.is_seen(first, key, now + 1_000L))
    }

    @Test
    fun ordinary_mail_is_never_replaced_by_the_alert() {
        val (tracked, allowed) = NotificationDedupe.track_system_mail_entries(
            emptyMap(), mail_item, mail_notification, "friend@example.org", now,
        )
        assertTrue(allowed)
        val (_, cancelled) = NotificationDedupe.take_system_mail_entries(tracked, now)
        assertTrue(cancelled.isEmpty())
    }

    @Test
    fun login_alert_ids_never_reach_the_foreground_or_guard_ids() {
        val low = LoginAlertNotifier.NOTIFICATION_ID_BASE
        val high = low + LoginAlertNotifier.NOTIFICATION_ID_RANGE - 1
        assertTrue(low > PersistentPushService.FOREGROUND_NOTIFICATION_ID)
        assertTrue(high < LoginAlertNotifier.GUARD_NOTIFICATION_ID)
        repeat(5_000) { i ->
            val id = LoginAlertNotifier.notification_id("session_$i")
            assertTrue(id in low..high)
        }
    }
}
