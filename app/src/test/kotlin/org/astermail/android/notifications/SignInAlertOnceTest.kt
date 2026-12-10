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

import org.astermail.android.guard.GUARD_PUSH_TYPE
import org.astermail.android.guard.guard_dedupe_key
import org.astermail.android.guard.parse_guard_push
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SignInAlertOnceTest {

    private val account = "7f3c2a10-1111-4222-8333-944455556666"
    private val session = "1d2b0a6c-0000-4000-8000-000000000001"
    private val request = "84511aa3-8829-4793-bd3c-6206ef7493dd"
    private val item = "fd4c753b-0de6-4fa4-aeec-23f1a0434ae2"
    private val now = 1_700_000_000_000L

    private class device(val now: Long) {
        var entries: Map<String, Long> = emptyMap()
        val alerts = mutableListOf<sign_in_alert_push>()
        var noted = 0

        fun claim(key: String): Boolean {
            if (NotificationDedupe.is_seen(entries, key, now)) return false
            entries = NotificationDedupe.record_seen(entries, key, now)
            return true
        }

        fun receive(payload: JSONObject): PushResult? {
            val push = parse_login_alert_push(payload) ?: sign_in_notice_push(payload) ?: return null
            return handle_sign_in_alert_push(
                push = push,
                claim = ::claim,
                seen = { NotificationDedupe.is_seen(entries, it, now) },
                note = { noted += 1 },
                enqueue = { alerts += it },
            )
        }
    }

    private fun login_alert(guard_request_id: String? = null): JSONObject = JSONObject()
        .put("type", "login_alert")
        .put("session_id", session)
        .put("device", "desktop")
        .put("browser", "Firefox")
        .put("time", "2026-12-09T10:00:00+00:00")
        .apply { if (guard_request_id != null) put("guard_request_id", guard_request_id) }

    private fun notice_mail(guard_request_id: String? = null): JSONObject = JSONObject()
        .put("type", "new_mail")
        .put("item_id", item)
        .put(
            SIGN_IN_NOTICE_FIELD,
            JSONObject().put("session_id", session).apply {
                if (guard_request_id != null) put("guard_request_id", guard_request_id)
            },
        )

    @Test
    fun alert_then_notice_mail_shows_one_notification() {
        val phone = device(now)
        assertEquals(PushResult.Shown, phone.receive(login_alert()))
        assertEquals(PushResult.Ignore, phone.receive(notice_mail()))
        assertEquals(1, phone.alerts.size)
        assertEquals("desktop", phone.alerts.single().device)
    }

    @Test
    fun notice_mail_then_alert_shows_one_notification() {
        val phone = device(now)
        assertEquals(PushResult.Shown, phone.receive(notice_mail()))
        assertEquals(PushResult.Ignore, phone.receive(login_alert()))
        assertEquals(1, phone.alerts.size)
    }

    @Test
    fun repeated_delivery_of_the_alert_shows_one_notification() {
        val phone = device(now)
        phone.receive(login_alert())
        phone.receive(login_alert())
        phone.receive(notice_mail())
        assertEquals(1, phone.alerts.size)
    }

    @Test
    fun sign_in_already_prompted_here_shows_no_second_alert() {
        val phone = device(now)
        val prompt = JSONObject()
            .put("type", GUARD_PUSH_TYPE)
            .put("event", "sign_in_request")
            .put("id", request)
            .put("account_id", account)
        phone.claim(guard_dedupe_key(parse_guard_push(prompt)!!))

        assertEquals(PushResult.Ignore, phone.receive(login_alert(request)))
        assertEquals(PushResult.Ignore, phone.receive(notice_mail(request)))
        assertEquals(0, phone.alerts.size)
        assertEquals(1, phone.noted)
    }

    @Test
    fun guard_sign_in_without_a_prompt_here_still_alerts_once() {
        val phone = device(now)
        assertEquals(PushResult.Shown, phone.receive(login_alert(request)))
        assertEquals(PushResult.Ignore, phone.receive(notice_mail(request)))
        assertEquals(1, phone.alerts.size)
    }

    @Test
    fun prompt_key_matches_the_guard_push_dedupe_key() {
        val prompt = JSONObject()
            .put("type", GUARD_PUSH_TYPE)
            .put("event", "sign_in_request")
            .put("id", request)
            .put("account_id", account)
        assertEquals(guard_dedupe_key(parse_guard_push(prompt)!!), guard_prompt_key(request))
    }

    @Test
    fun malformed_guard_request_id_is_dropped() {
        val push = parse_login_alert_push(login_alert("not-a-uuid"))
        assertNotNull(push)
        assertNull(push!!.guard_request_id)
    }

    @Test
    fun ordinary_mail_is_not_a_sign_in_notice() {
        assertNull(sign_in_notice_push(JSONObject().put("type", "new_mail").put("item_id", item)))
        assertNull(parse_login_alert_push(JSONObject().put("type", "login_alert")))
    }
}
