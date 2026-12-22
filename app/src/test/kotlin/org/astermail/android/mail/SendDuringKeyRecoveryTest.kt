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

package org.astermail.android.mail

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SendDuringKeyRecoveryTest {

    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val labels_api = mockk<LabelsApi>(relaxed = true)
    private val pending_when_sending = mutableListOf<Boolean>()

    private fun TestScope.repository(recovery_ms: Long): MailRepository {
        every { session_key_store.is_locked() } returns false
        every { session_key_store.key_recovery_pending() } answers { currentTime < recovery_ms }
        coEvery { labels_api.list_labels(any(), any()) } answers {
            pending_when_sending += session_key_store.key_recovery_pending()
            throw IllegalStateException("stop here")
        }
        return MailRepository(
            mail_api = mockk(relaxed = true),
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = labels_api,
            keys_api = mockk(relaxed = true),
            session_key_store = session_key_store,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk(relaxed = true),
            auth_repository = mockk(relaxed = true),
        )
    }

    private suspend fun MailRepository.send() = send_email(
        to = listOf("friend@astermail.org"),
        subject = "Plan",
        body_html = "<p>Hello</p>",
    )

    private suspend fun MailRepository.schedule() = schedule_email(
        subject = "Plan",
        body_html = "<p>Hello</p>",
        to = listOf("friend@astermail.org"),
        scheduled_at = java.time.Instant.now().plusSeconds(3_600).toString(),
    )

    @Test
    fun a_send_waits_for_key_recovery() = runTest {
        repository(recovery_ms = 10_000L).send()
        assertEquals(false, pending_when_sending.first())
    }

    @Test
    fun a_scheduled_send_waits_for_key_recovery() = runTest {
        repository(recovery_ms = 10_000L).schedule()
        assertEquals(false, pending_when_sending.first())
    }

    @Test
    fun a_send_stays_retryable_when_recovery_never_ends() = runTest {
        val failure = repository(recovery_ms = Long.MAX_VALUE).send().exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertFalse(is_permanent_send_failure_cause(failure))
        assertTrue(pending_when_sending.isEmpty())
    }
}
