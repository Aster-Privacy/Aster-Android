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

package org.astermail.android.mail.extraction

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.storage.SecurePrefs
import org.junit.After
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
class ReceiptReviewStorageTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val secure_name = "aster_receipt_review_secure_v1"

    @Before
    fun setup() {
        SecurePrefs.forget_for_test(secure_name)
        SecurePrefs.open_override = { app, name -> app.getSharedPreferences("${name}_test", Context.MODE_PRIVATE) }
    }

    @After
    fun teardown() {
        SecurePrefs.forget_for_test(secure_name)
        SecurePrefs.open_override = null
    }

    @Test
    fun `receipt review data stays out of the plain preferences`() {
        kotlin.concurrent.thread { receipt_review_store_for(context).hide("mail_1") }.join()

        val plain = context.getSharedPreferences(receipt_review_store_key, Context.MODE_PRIVATE)
        val secure = context.getSharedPreferences("${secure_name}_test", Context.MODE_PRIVATE)
        assertNull(plain.getString("store", null))
        assertTrue(secure.getString("store", null).orEmpty().isNotEmpty())
    }

    @Test
    fun `saved review data moves out of the plain preferences`() {
        val plain = context.getSharedPreferences(receipt_review_store_key, Context.MODE_PRIVATE)
        plain.edit().putString("store", "{}").apply()

        kotlin.concurrent.thread { receipt_review_store_for(context).load() }.join()

        assertFalse(plain.contains("store"))
    }
}
