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

package org.astermail.android.subscriptions

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.mail.MailRepository
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.ui.mail.UnsubscribeInfo
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnsubscribeInfoStorageTest {
    private val account = "me@example.com"
    private val other_account = "other@example.com"
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var sealed: SharedPreferences

    @Before
    fun set_up() {
        sealed = context.getSharedPreferences("sealed_info_for_test", Context.MODE_PRIVATE)
        SecurePrefs.forget_for_test(SEALED_INFO_PREFS_NAME)
        SecurePrefs.open_override = { _, _ -> sealed }
        forget_unsubscribe_info(context, account)
    }

    @After
    fun tear_down() {
        forget_unsubscribe_info(context, account)
        SecurePrefs.open_override = null
        SecurePrefs.forget_for_test(SEALED_INFO_PREFS_NAME)
    }

    private fun plain() = context.getSharedPreferences("aster_unsubscribe_info", Context.MODE_PRIVATE)

    private fun cache(): UnsubscribeInfoCache {
        val senders = mockk<UnsubscribedSendersStore>()
        every { senders.token_for(any()) } returns "token"
        val repository = mockk<MailRepository>()
        every { repository.get_user_email() } returns account
        return UnsubscribeInfoCache(context, senders, repository)
    }

    private fun store_info(email: String) {
        val info = UnsubscribeInfo(
            has_unsubscribe = true,
            unsubscribe_link = "https://shop.example/u",
            method = "link",
        )
        val value = JSONObject()
            .put("primed", true)
            .put("entries", JSONObject().put("token", encode_unsubscribe_info(info)))
        sealed.edit().putString(deleted_subscriptions_account_key(email), value.toString()).commit()
    }

    @Test
    fun forgetting_an_account_leaves_other_accounts_alone() {
        store_info(account)
        store_info(other_account)
        forget_unsubscribe_info(context, account)
        assertFalse(sealed.contains(deleted_subscriptions_account_key(account)))
        assertTrue(sealed.contains(deleted_subscriptions_account_key(other_account)))
    }

    @Test
    fun loading_reads_the_encrypted_values_and_drops_the_old_file() = runTest {
        store_info(account)
        plain().edit().putString("old", "https://shop.example/u").commit()
        val cache = cache()
        cache.load()
        assertEquals("https://shop.example/u", cache.get("news@shop.example")?.unsubscribe_link)
        assertTrue(cache.is_primed())
        assertTrue(plain().all.isEmpty())
    }

    @Test
    fun nothing_is_left_in_memory_after_sign_out() = runTest {
        store_info(account)
        val cache = cache()
        cache.load()
        forget_unsubscribe_info(context, account)
        assertNull(cache.get("news@shop.example"))
        assertFalse(cache.is_primed())
    }
}
