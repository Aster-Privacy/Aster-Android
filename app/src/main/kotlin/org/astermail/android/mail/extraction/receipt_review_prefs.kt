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

import android.content.Context
import android.content.SharedPreferences
import org.astermail.android.storage.SecurePrefs

const val receipt_review_secure_prefs_name = "aster_receipt_review_secure_v1"

private const val receipt_review_store_pref_key = "store"
private const val receipt_banner_collapsed_pref_key = "receipt_banner_collapsed"

private fun legacy_receipt_prefs(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences(receipt_review_store_key, Context.MODE_PRIVATE)

internal fun move_receipt_review(legacy: SharedPreferences, secure: SharedPreferences) {
    val stored = legacy.getString(receipt_review_store_pref_key, null) ?: return
    if (!secure.contains(receipt_review_store_pref_key)) {
        secure.edit().putString(receipt_review_store_pref_key, stored).apply()
    }
    legacy.edit().remove(receipt_review_store_pref_key).apply()
}

private class secure_receipt_review_storage(private val context: Context) : receipt_review_storage {
    private fun prefs(): SharedPreferences? =
        SecurePrefs.open_off_main(context, receipt_review_secure_prefs_name)
            ?.also { move_receipt_review(legacy_receipt_prefs(context), it) }

    override fun read(): String? = prefs()?.getString(receipt_review_store_pref_key, null)

    override fun write(value: String) {
        SecurePrefs.edit_off_main(context, receipt_review_secure_prefs_name) {
            it.putString(receipt_review_store_pref_key, value)
        }
    }
}

fun migrate_receipt_review(context: Context) {
    val legacy = legacy_receipt_prefs(context)
    if (!legacy.contains(receipt_review_store_pref_key)) return
    move_receipt_review(legacy, SecurePrefs.open(context, receipt_review_secure_prefs_name))
}

fun receipt_review_store_for(context: Context): receipt_review_store =
    receipt_review_store(secure_receipt_review_storage(context.applicationContext))

fun read_receipt_banner_collapsed(context: Context): Boolean =
    legacy_receipt_prefs(context).getBoolean(receipt_banner_collapsed_pref_key, false)

fun write_receipt_banner_collapsed(context: Context, collapsed: Boolean) {
    legacy_receipt_prefs(context).edit().putBoolean(receipt_banner_collapsed_pref_key, collapsed).apply()
}

fun clear_receipt_review(context: Context) {
    legacy_receipt_prefs(context).edit().clear().apply()
    SecurePrefs.edit_off_main(context, receipt_review_secure_prefs_name) { it.clear() }
}
