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

package org.astermail.android.folders

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.labels.LabelsListResponse
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemFolder
import org.astermail.android.api.mail.MailItemLabel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FolderLockRefreshTest {
    private val api = mockk<LabelsApi>()

    private fun label(protected: Boolean) = LabelItem(
        id = "refresh-folder",
        label_token = "refresh-token",
        is_password_protected = protected,
        password_set = protected,
    )

    private fun answer(response: LabelsListResponse) {
        coEvery { api.list_labels(any(), any()) } returns response
    }

    private suspend fun refresh_failure(): Throwable? = try {
        refresh_folder_locks(api)
        null
    } catch (failure: Throwable) {
        failure
    }

    @Before
    fun set_up() = clear_store()

    @After
    fun tear_down() = clear_store()

    private fun clear_store() {
        folder_lock_store.set_folders(listOf(label(protected = false)))
        folder_lock_store.reset()
    }

    @Test
    fun a_locked_folder_is_known_after_the_refresh() = runTest {
        answer(LabelsListResponse(labels = listOf(label(protected = true)), total = 1))
        refresh_folder_locks(api)
        assertTrue("refresh-token" in folder_lock_store.locked_folder_tokens())
        assertTrue("refresh-token" in folder_lock_store.protected_tokens())
    }

    @Test
    fun an_open_folder_is_not_left_out() = runTest {
        answer(LabelsListResponse(labels = listOf(label(protected = false)), total = 1))
        refresh_folder_locks(api)
        assertFalse("refresh-token" in folder_lock_store.locked_folder_tokens())
    }

    @Test
    fun a_missing_or_partial_folder_list_stops_the_work() = runTest {
        coEvery { api.list_labels(any(), any()) } throws java.io.IOException("offline")
        assertTrue(refresh_failure() is folder_list_unavailable_exception)
        answer(LabelsListResponse(labels = listOf(label(protected = true)), total = 900, has_more = true))
        assertTrue(refresh_failure() is folder_list_unavailable_exception)
    }

    @Test
    fun cancellation_is_passed_on() = runTest {
        coEvery { api.list_labels(any(), any()) } throws CancellationException("closed")
        assertTrue(refresh_failure() is CancellationException)
    }

    @Test
    fun a_message_is_matched_by_any_of_its_folders() {
        val tokens = setOf("refresh-token")
        assertTrue(is_mail_item_in_folders(MailItem(id = "m1", folder_token = "refresh-token"), tokens))
        assertTrue(
            is_mail_item_in_folders(
                MailItem(id = "m2", folders = listOf(MailItemFolder(folder_token = "refresh-token"))),
                tokens,
            ),
        )
        assertTrue(
            is_mail_item_in_folders(
                MailItem(id = "m3", labels = listOf(MailItemLabel(folder_token = "refresh-token"))),
                tokens,
            ),
        )
        assertFalse(is_mail_item_in_folders(MailItem(id = "m4", folder_token = "other"), tokens))
        assertFalse(is_mail_item_in_folders(MailItem(id = "m5"), tokens))
        assertFalse(is_mail_item_in_folders(MailItem(id = "m6", folder_token = "refresh-token"), emptySet()))
    }
}
