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
package org.astermail.android.accountlink

import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import org.astermail.android.MainActivity
import org.astermail.android.accounts.cached_account_paid
import org.astermail.android.api.BuildConfig as ApiBuildConfig
import org.astermail.android.api.devices.DeviceCodeApi
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore

class AccountLinkProvider : ContentProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface AccountLinkEntryPoint {
        fun account_store(): AccountStore
        fun session_key_store(): SessionKeyStore
        fun session_snapshot_store(): SessionSnapshotStore
        fun device_code_api(): DeviceCodeApi
        fun preferences_cache(): PreferencesCacheStore
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (!caller_shares_signature()) return error_bundle(ERROR_FORBIDDEN)
        val app = context?.applicationContext ?: return error_bundle(ERROR_UNAVAILABLE)
        val entry = EntryPointAccessors.fromApplication(app, AccountLinkEntryPoint::class.java)
        return when (method) {
            METHOD_ACCOUNTS -> list_accounts(app, entry)
            METHOD_LINK -> link_account(
                app,
                entry,
                AccountLinkRequest(
                    code = extras?.getString(EXTRA_CODE).orEmpty(),
                    account_id = extras?.getString(EXTRA_ACCOUNT_ID).orEmpty(),
                    binding_tag = extras?.getString(EXTRA_BINDING_TAG).orEmpty(),
                    caller = callingPackage.orEmpty(),
                    peer_envelope_versions = extras?.getIntArray(EXTRA_ENVELOPE_VERSIONS)?.toList(),
                ),
            )
            else -> error_bundle(ERROR_UNKNOWN_METHOD)
        }
    }

    private fun list_accounts(app: Context, entry: AccountLinkEntryPoint): Bundle {
        val current_id = entry.account_store().get_current_id()
        val locked = entry.session_key_store().is_locked()
        val current_paid = runCatching {
            app.getSharedPreferences(PLAN_PREFS, Context.MODE_PRIVATE).getBoolean(PLAN_PAID_KEY, false)
        }.getOrDefault(false)
        val snapshots = entry.session_snapshot_store()
        val cache = entry.preferences_cache()
        val rows = entry.account_store().get_all().map { account ->
            val is_current = account.id == current_id
            val signed_in = is_current || snapshots.has(account.id)
            val paid = cached_account_paid(cache, account.id) ?: (is_current && current_paid)
            Bundle().apply {
                putString(KEY_ID, account.id)
                putString(KEY_EMAIL, account.email)
                putString(KEY_DISPLAY_NAME, account.display_name)
                putString(KEY_PROFILE_COLOR, account.profile_color)
                putString(KEY_PROFILE_PICTURE, account.profile_picture)
                putString(KEY_API_BASE, ApiBuildConfig.API_BASE_URL)
                putBoolean(KEY_IS_CURRENT, is_current)
                putBoolean(KEY_LOCKED, locked)
                putBoolean(KEY_SIGNED_IN, signed_in)
                putBoolean(KEY_HAS_PAID, paid)
            }
        }
        return Bundle().apply {
            putParcelableArrayList(KEY_ACCOUNTS, ArrayList(rows))
            putInt(KEY_PROTOCOL, PROTOCOL_VERSION)
        }
    }

    private fun link_account(
        app: Context,
        entry: AccountLinkEntryPoint,
        request: AccountLinkRequest,
    ): Bundle {
        if (request.code.isBlank() || request.account_id.isBlank()) return error_bundle(ERROR_BAD_REQUEST)
        if (!entry.account_store().account_exists(request.account_id)) return error_bundle(ERROR_NO_ACCOUNT)
        AccountLinkApprovals.shared.take_result(request)?.let { result ->
            return result.error?.let { error_bundle(it) } ?: linked_bundle()
        }
        if (!AccountLinkApprovals.shared.consume(request)) return confirm_required(app, entry, request)
        val linker = AccountLinker(
            app,
            entry.account_store(),
            entry.session_key_store(),
            entry.session_snapshot_store(),
            entry.device_code_api(),
        )
        return try {
            runBlocking { linker.link(request) }
            linked_bundle()
        } catch (t: Throwable) {
            error_bundle(account_link_error_of(t))
        }
    }

    private fun confirm_required(app: Context, entry: AccountLinkEntryPoint, request: AccountLinkRequest): Bundle {
        val email = entry.account_store().get_all().firstOrNull { it.id == request.account_id }?.email.orEmpty()
        val id = AccountLinkApprovals.shared.open(request, AccountLinkPrompt(caller_label(app, request.caller), email))
        val intent = Intent(app, MainActivity::class.java)
        intent.putExtra(MainActivity.EXTRA_ACCOUNT_LINK_REQUEST, id)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            app,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
        )
        return error_bundle(ERROR_CONFIRM_REQUIRED).apply { putParcelable(KEY_CONFIRM_INTENT, pending) }
    }

    private fun caller_label(app: Context, caller: String): String {
        val pm = app.packageManager
        return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(caller, 0)).toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: caller
    }

    private fun caller_shares_signature(): Boolean {
        val pm = context?.packageManager ?: return false
        val caller = Binder.getCallingUid()
        if (caller == Process.myUid()) return true
        return pm.checkSignatures(caller, Process.myUid()) == PackageManager.SIGNATURE_MATCH
    }

    private fun linked_bundle(): Bundle = Bundle().apply { putBoolean(KEY_OK, true) }

    private fun error_bundle(code: String): Bundle = Bundle().apply {
        putBoolean(KEY_OK, false)
        putString(KEY_ERROR, code)
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = 0

    companion object {
        const val METHOD_ACCOUNTS = "accounts"
        const val METHOD_LINK = "link"
        const val EXTRA_CODE = "code"
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_BINDING_TAG = "binding_tag"
        const val EXTRA_ENVELOPE_VERSIONS = "envelope_versions"
        const val KEY_ACCOUNTS = "accounts"
        const val KEY_ID = "id"
        const val KEY_EMAIL = "email"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_PROFILE_COLOR = "profile_color"
        const val KEY_PROFILE_PICTURE = "profile_picture"
        const val KEY_API_BASE = "api_base"
        const val KEY_IS_CURRENT = "is_current"
        const val KEY_OK = "ok"
        const val KEY_ERROR = "error"
        const val KEY_CONFIRM_INTENT = "confirm_intent"
        const val KEY_LOCKED = "locked"
        const val KEY_HAS_PAID = "has_paid"
        const val KEY_SIGNED_IN = "signed_in"
        const val KEY_PROTOCOL = "protocol"
        const val PROTOCOL_VERSION = 2
        private const val PLAN_PREFS = "aster_plan"
        private const val PLAN_PAID_KEY = "has_paid"
        const val ERROR_FORBIDDEN = "forbidden"
        const val ERROR_UNKNOWN_METHOD = "unknown_method"
        const val ERROR_BAD_REQUEST = "bad_request"
        const val ERROR_NO_ACCOUNT = "no_account"
        const val ERROR_LOCKED = "locked"
        const val ERROR_CONFIRM_REQUIRED = "confirm_required"
        const val ERROR_CODE_NOT_FOUND = "code_not_found"
        const val ERROR_BINDING = "binding_mismatch"
        const val ERROR_PLAN = "plan"
        const val ERROR_SESSION = "session"
        const val ERROR_UNAVAILABLE = "unavailable"
        const val ERROR_OFFLINE = "offline"
        const val ERROR_RATE_LIMITED = "rate_limited"
    }
}
