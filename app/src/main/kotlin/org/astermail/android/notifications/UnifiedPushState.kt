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

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.astermail.android.BuildConfig
import org.astermail.android.api.ApiClient
import org.astermail.android.contacts.sync.contact_sync_entry_point
import org.astermail.android.contacts.sync.open_contact_sync_session
import org.astermail.android.storage.TokenStore
import org.unifiedpush.android.connector.UnifiedPush

object UnifiedPushState {

    private const val LEGACY_PREFS_NAME = "aster_unifiedpush"
    private const val PREFS_NAME = "aster_unifiedpush_secure"
    private const val KEY_ENDPOINT = "endpoint_url"
    private const val KEY_REGISTERED_ENDPOINT = "registered_endpoint_url"
    private const val KEY_REGISTERED_P256DH = "registered_p256dh"
    private const val KEY_REGISTERED_AUTH = "registered_auth"
    private const val KEY_PENDING_P256DH = "pending_p256dh"
    private const val KEY_PENDING_AUTH = "pending_auth"
    private const val KEY_LAST_SUBSCRIBED_AT = "last_subscribed_at"
    private const val KEY_LAST_REGISTER_ATTEMPT_AT = "last_register_attempt_at"
    private const val KEY_LAST_SUBSCRIBE_ATTEMPT_AT = "last_subscribe_attempt_at"
    private const val KEY_SUBSCRIBE_REFUSED_ENDPOINT = "subscribe_refused_endpoint"
    private const val KEY_SUBSCRIBE_REFUSED_UNTIL = "subscribe_refused_until"
    private const val KEY_VAPID_PUBLIC_KEY = "vapid_public_key"
    private const val KEY_VAPID_FETCHED_AT = "vapid_fetched_at"
    private const val KEY_DEVICE_ID = "push_device_id"
    private const val KEY_DISTRIBUTOR_CHOICE = "distributor_choice"
    private const val KEY_DISTRIBUTOR_CHOICE_LABEL = "distributor_choice_label"
    private const val KEY_DISTRIBUTOR_FALLBACK_LABEL = "distributor_fallback_label"
    private const val RESUBSCRIBE_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val REGISTER_COOLDOWN_MS = 15L * 60L * 1000L
    private const val SUBSCRIBE_COOLDOWN_MS = 5L * 60L * 1000L
    private const val VAPID_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Serializable
    private data class SubscribeRequest(
        val endpoint: String,
        val p256dh: String,
        val auth: String,
        val user_agent: String?,
        val device_id: String?,
    )

    @Serializable
    private data class UnsubscribeRequest(
        val endpoint: String,
    )

    @Serializable
    private data class VapidKeyResponse(
        val public_key: String? = null,
    )

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ApiClientEntryPoint {
        fun api_client(): ApiClient
    }

    @Volatile
    private var secure_prefs: android.content.SharedPreferences? = null

    private fun push_prefs(context: Context): android.content.SharedPreferences {
        val existing = secure_prefs
        if (existing != null) return existing
        synchronized(this) {
            val current = secure_prefs
            if (current != null) return current
            val app = context.applicationContext
            val opened = org.astermail.android.storage.SecurePrefs.open(app, PREFS_NAME)
            migrate_legacy_prefs(app, opened)
            secure_prefs = opened
            return opened
        }
    }

    private fun migrate_legacy_prefs(
        context: Context,
        target: android.content.SharedPreferences,
    ) {
        val legacy = runCatching {
            context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return
        val entries = runCatching { legacy.all }.getOrNull().orEmpty()
        if (entries.isNotEmpty()) {
            val edit = target.edit()
            for ((key, value) in entries) {
                when (value) {
                    is String -> edit.putString(key, value)
                    is Long -> edit.putLong(key, value)
                    is Int -> edit.putInt(key, value)
                    is Boolean -> edit.putBoolean(key, value)
                    else -> Unit
                }
            }
            edit.commit()
        }
        runCatching { legacy.edit().clear().commit() }
        runCatching { context.deleteSharedPreferences(LEGACY_PREFS_NAME) }
    }

    private data class push_target(val instance: String, val account_id: String?)

    private fun key(instance: String, base: String): String = push_pref_key(instance, base)

    private fun legacy_session(context: Context): Boolean =
        runCatching { TokenStore(context).access_token }.getOrNull() != null

    private fun stored_accounts(context: Context): Pair<List<String>, String?>? = runCatching {
        val store = contact_sync_entry_point(context).account_store()
        store.get_all().map { it.id } to store.get_current_id()
    }.getOrNull()

    private fun account_has_session(context: Context, account_id: String, current_id: String?): Boolean =
        if (account_id == current_id) {
            legacy_session(context)
        } else {
            runCatching { contact_sync_entry_point(context).session_snapshot_store().has(account_id) }
                .getOrDefault(false)
        }

    private fun targets(context: Context): List<push_target> {
        val (ids, current_id) = stored_accounts(context) ?: (emptyList<String>() to null)
        if (ids.isEmpty()) {
            return if (legacy_session(context)) listOf(push_target(LEGACY_PUSH_INSTANCE, null)) else emptyList()
        }
        return ids
            .filter { account_has_session(context, it, current_id) }
            .map { push_target(push_instance_for(it), it) }
    }

    private fun active_target(context: Context): push_target? {
        val (ids, current_id) = stored_accounts(context) ?: (emptyList<String>() to null)
        if (ids.isEmpty() || current_id == null || current_id !in ids) {
            return if (legacy_session(context)) push_target(LEGACY_PUSH_INSTANCE, null) else null
        }
        return push_target(push_instance_for(current_id), current_id)
    }

    fun route_for(context: Context, instance: String): push_route {
        val (ids, current_id) = stored_accounts(context) ?: (emptyList<String>() to null)
        return push_route_for(instance, ids, current_id)
    }

    fun account_label(context: Context, account_id: String): String? = runCatching {
        contact_sync_entry_point(context).account_store().get_all()
            .firstOrNull { it.id == account_id }?.email
    }.getOrNull()

    fun endpoint(context: Context, instance: String = LEGACY_PUSH_INSTANCE): String? =
        push_prefs(context).getString(key(instance, KEY_ENDPOINT), null)

    fun has_pending_registration(context: Context): Boolean {
        if (distributor_missing(context)) return true
        val pending = targets(context).ifEmpty { listOf(push_target(LEGACY_PUSH_INSTANCE, null)) }
        return pending.any { registration_pending(context, it.instance) }
    }

    fun active_registration_pending(context: Context): Boolean {
        if (distributor_missing(context)) return true
        val instance = active_target(context)?.instance ?: LEGACY_PUSH_INSTANCE
        return registration_pending(context, instance)
    }

    fun other_accounts_with_session(context: Context): List<String> {
        val current_id = stored_accounts(context)?.second
        return targets(context).mapNotNull { it.account_id }.filter { it != current_id }
    }

    fun unregistered_other_accounts(context: Context): List<String> {
        val current_id = stored_accounts(context)?.second
        val missing = distributor_missing(context)
        return targets(context)
            .mapNotNull { it.account_id }
            .filter { it != current_id && (missing || registration_pending(context, push_instance_for(it))) }
    }

    private fun registration_pending(context: Context, instance: String): Boolean {
        val prefs = push_prefs(context)
        val endpoint = prefs.getString(key(instance, KEY_ENDPOINT), null)
        val registered = prefs.getString(key(instance, KEY_REGISTERED_ENDPOINT), null)
        return endpoint == null || endpoint != registered
    }

    fun save_endpoint(
        context: Context,
        url: String,
        p256dh: String?,
        auth: String?,
        instance: String = LEGACY_PUSH_INSTANCE,
    ) {
        val edit = push_prefs(context)
            .edit()
            .putString(key(instance, KEY_ENDPOINT), url)
        if (!p256dh.isNullOrBlank() && !auth.isNullOrBlank()) {
            edit.putString(key(instance, KEY_PENDING_P256DH), p256dh)
                .putString(key(instance, KEY_PENDING_AUTH), auth)
        }
        edit.apply()
    }

    fun clear_endpoint(context: Context, instance: String = LEGACY_PUSH_INSTANCE) {
        push_prefs(context)
            .edit()
            .remove(key(instance, KEY_ENDPOINT))
            .remove(key(instance, KEY_PENDING_P256DH))
            .remove(key(instance, KEY_PENDING_AUTH))
            .remove(key(instance, KEY_REGISTERED_ENDPOINT))
            .remove(key(instance, KEY_REGISTERED_P256DH))
            .remove(key(instance, KEY_REGISTERED_AUTH))
            .remove(key(instance, KEY_LAST_SUBSCRIBED_AT))
            .remove(key(instance, KEY_LAST_REGISTER_ATTEMPT_AT))
            .remove(key(instance, KEY_LAST_SUBSCRIBE_ATTEMPT_AT))
            .remove(key(instance, KEY_SUBSCRIBE_REFUSED_ENDPOINT))
            .remove(key(instance, KEY_SUBSCRIBE_REFUSED_UNTIL))
            .apply()
    }

    fun clear_backend_registration(context: Context) {
        val instance = active_target(context)?.instance ?: LEGACY_PUSH_INSTANCE
        push_prefs(context)
            .edit()
            .remove(key(instance, KEY_REGISTERED_ENDPOINT))
            .remove(key(instance, KEY_REGISTERED_P256DH))
            .remove(key(instance, KEY_REGISTERED_AUTH))
            .remove(key(instance, KEY_LAST_SUBSCRIBED_AT))
            .remove(key(instance, KEY_LAST_REGISTER_ATTEMPT_AT))
            .remove(key(instance, KEY_LAST_SUBSCRIBE_ATTEMPT_AT))
            .remove(key(instance, KEY_SUBSCRIBE_REFUSED_ENDPOINT))
            .remove(key(instance, KEY_SUBSCRIBE_REFUSED_UNTIL))
            .apply()
    }

    fun subscription_stale(context: Context): Boolean = targets(context).any { stale_for(context, it.instance) }

    private fun stale_for(context: Context, instance: String): Boolean {
        val prefs = push_prefs(context)
        val endpoint = prefs.getString(key(instance, KEY_REGISTERED_ENDPOINT), null) ?: return false
        val p256dh = prefs.getString(key(instance, KEY_REGISTERED_P256DH), null) ?: return false
        if (endpoint.isBlank() || p256dh.isBlank()) return false
        val last = prefs.getLong(key(instance, KEY_LAST_SUBSCRIBED_AT), 0L)
        return System.currentTimeMillis() - last > RESUBSCRIBE_INTERVAL_MS
    }

    fun remove_account(context: Context, account_id: String) {
        val instance = push_instance_for(account_id)
        runCatching { UnifiedPush.unregister(context, instance) }
        clear_endpoint(context, instance)
    }

    fun sync_registration(context: Context) {
        val active = targets(context)
        if (active.isEmpty()) return
        if (distributor_missing(context)) {
            fall_back_to_built_in(context, active)
            return
        }
        retire_legacy_instance(context, active)
        if (saved_distributor_stale(context)) active.forEach { clear_endpoint(context, it.instance) }
        active.forEach { sync_target(context, it) }
    }

    private fun retire_legacy_instance(context: Context, active: List<push_target>) {
        if (active.any { it.instance == LEGACY_PUSH_INSTANCE }) return
        val prefs = push_prefs(context)
        if (!prefs.contains(KEY_ENDPOINT) && !prefs.contains(KEY_REGISTERED_ENDPOINT)) return
        runCatching { UnifiedPush.unregister(context, LEGACY_PUSH_INSTANCE) }
        clear_endpoint(context, LEGACY_PUSH_INSTANCE)
    }

    private fun sync_target(context: Context, target: push_target) {
        val prefs = push_prefs(context)
        val instance = target.instance
        val endpoint = prefs.getString(key(instance, KEY_ENDPOINT), null)
        val p256dh = prefs.getString(key(instance, KEY_PENDING_P256DH), null)
        val auth = prefs.getString(key(instance, KEY_PENDING_AUTH), null)
        if (endpoint.isNullOrBlank() || p256dh.isNullOrBlank() || auth.isNullOrBlank()) {
            try_register(context, instance)
            return
        }
        register_with_backend(context, endpoint, p256dh, auth, instance)
    }

    fun refresh_backend_subscription(context: Context) {
        val prefs = push_prefs(context)
        targets(context).forEach { target ->
            val instance = target.instance
            if (!stale_for(context, instance)) return@forEach
            val endpoint = prefs.getString(key(instance, KEY_REGISTERED_ENDPOINT), null) ?: return@forEach
            val p256dh = prefs.getString(key(instance, KEY_REGISTERED_P256DH), null) ?: return@forEach
            val auth = prefs.getString(key(instance, KEY_REGISTERED_AUTH), null) ?: return@forEach
            post_subscription(context, target, endpoint, p256dh, auth)
        }
    }

    private fun cooldown_active(context: Context, base_key: String, instance: String, window_ms: Long): Boolean {
        val prefs = push_prefs(context)
        val full_key = key(instance, base_key)
        val last = prefs.getLong(full_key, 0L)
        val now = System.currentTimeMillis()
        if (last != 0L && now - last < window_ms) return true
        prefs.edit().putLong(full_key, now).apply()
        return false
    }

    fun try_register(context: Context, instance: String = LEGACY_PUSH_INSTANCE) {
        scope.launch {
            runCatching {
                val distributors = UnifiedPush.getDistributors(context)
                if (distributors.isEmpty()) return@launch
                if (cooldown_active(context, KEY_LAST_REGISTER_ATTEMPT_AT, instance, REGISTER_COOLDOWN_MS)) {
                    return@launch
                }
                val acked = UnifiedPush.getAckDistributor(context)
                val target = resolve_push_distributor(
                    own_package = context.packageName,
                    choice = if (distributor_choice_supported()) distributor_choice(context) else null,
                    acked = acked,
                    installed = distributors,
                ).target ?: return@launch
                if (acked != target) UnifiedPush.saveDistributor(context, target)
                UnifiedPush.register(context, instance = instance, vapid = get_vapid_public_key(context))
            }
        }
    }

    private fun saved_distributor_stale(context: Context): Boolean = acked_distributor_stale(
        acked = runCatching { UnifiedPush.getAckDistributor(context) }.getOrNull(),
        installed = installed_distributors(context),
    )

    fun distributor_choice_supported(): Boolean = BuildConfig.FLAVOR == "full"

    fun distributor_choice(context: Context): String? =
        push_prefs(context).getString(KEY_DISTRIBUTOR_CHOICE, null)

    fun installed_distributors(context: Context): List<String> =
        runCatching { UnifiedPush.getDistributors(context) }.getOrDefault(emptyList())

    fun current_distributor(context: Context): String = selected_push_distributor(
        own_package = context.packageName,
        choice = distributor_choice(context),
        acked = runCatching { UnifiedPush.getAckDistributor(context) }.getOrNull(),
        installed = installed_distributors(context),
    )

    fun distributor_missing(context: Context): Boolean {
        if (!distributor_choice_supported()) return false
        val choice = distributor_choice(context) ?: return false
        return resolve_push_distributor(
            own_package = context.packageName,
            choice = choice,
            acked = null,
            installed = installed_distributors(context),
        ).missing_choice != null
    }

    fun fallback_notice(context: Context): String? =
        push_prefs(context).getString(KEY_DISTRIBUTOR_FALLBACK_LABEL, null)

    fun dismiss_fallback_notice(context: Context) {
        push_prefs(context).edit().remove(KEY_DISTRIBUTOR_FALLBACK_LABEL).apply()
    }

    fun choose_distributor(context: Context, distributor: String, label: String?) {
        if (!distributor_choice_supported()) return
        val external = distributor != context.packageName
        val instances = targets(context).map { it.instance }.ifEmpty { listOf(LEGACY_PUSH_INSTANCE) }
        val edit = push_prefs(context).edit()
            .remove(KEY_DISTRIBUTOR_FALLBACK_LABEL)
        instances.forEach { drop_pending_endpoint(edit, it) }
        if (external) {
            edit.putString(KEY_DISTRIBUTOR_CHOICE, distributor)
                .putString(KEY_DISTRIBUTOR_CHOICE_LABEL, label?.takeIf { it.isNotBlank() } ?: distributor)
        } else {
            edit.putString(KEY_DISTRIBUTOR_CHOICE, distributor).remove(KEY_DISTRIBUTOR_CHOICE_LABEL)
        }
        edit.commit()
        switch_distributor(context, distributor)
    }

    private fun drop_pending_endpoint(edit: android.content.SharedPreferences.Editor, instance: String) {
        edit.remove(key(instance, KEY_ENDPOINT))
            .remove(key(instance, KEY_PENDING_P256DH))
            .remove(key(instance, KEY_PENDING_AUTH))
            .remove(key(instance, KEY_LAST_REGISTER_ATTEMPT_AT))
            .remove(key(instance, KEY_LAST_SUBSCRIBE_ATTEMPT_AT))
    }

    private fun fall_back_to_built_in(context: Context, active: List<push_target>) {
        val prefs = push_prefs(context)
        val label = prefs.getString(KEY_DISTRIBUTOR_CHOICE_LABEL, null)
            ?: prefs.getString(KEY_DISTRIBUTOR_CHOICE, null)
            ?: return
        val edit = prefs.edit()
            .remove(KEY_DISTRIBUTOR_CHOICE)
            .remove(KEY_DISTRIBUTOR_CHOICE_LABEL)
            .putString(KEY_DISTRIBUTOR_FALLBACK_LABEL, label)
        active.forEach { drop_pending_endpoint(edit, it.instance) }
        edit.commit()
        runCatching { PushDistributorNotifier.notify_fallback(context, label) }
        val installed = installed_distributors(context)
        val target = resolve_push_distributor(context.packageName, null, null, installed).target ?: return
        switch_distributor(context, target)
    }

    private fun switch_distributor(context: Context, distributor: String) {
        scope.launch {
            runCatching {
                val active = targets(context)
                if (active.isEmpty()) return@launch
                if (distributor !in UnifiedPush.getDistributors(context)) return@launch
                UnifiedPush.saveDistributor(context, distributor)
                val vapid = get_vapid_public_key(context)
                active.forEach {
                    push_prefs(context).edit()
                        .putLong(key(it.instance, KEY_LAST_REGISTER_ATTEMPT_AT), System.currentTimeMillis())
                        .apply()
                    UnifiedPush.register(context, instance = it.instance, vapid = vapid)
                }
            }
        }
    }

    fun reregister_with_vapid(context: Context, instance: String = LEGACY_PUSH_INSTANCE) {
        scope.launch {
            runCatching {
                if (targets(context).none { it.instance == instance }) return@launch
                val vapid = get_vapid_public_key(context) ?: return@launch
                UnifiedPush.register(context, instance = instance, vapid = vapid)
            }
        }
    }

    private suspend fun get_vapid_public_key(context: Context): String? {
        val prefs = push_prefs(context)
        val cached = prefs.getString(KEY_VAPID_PUBLIC_KEY, null)
        val fetched_at = prefs.getLong(KEY_VAPID_FETCHED_AT, 0L)
        if (!cached.isNullOrBlank() && System.currentTimeMillis() - fetched_at < VAPID_CACHE_TTL_MS) {
            return cached
        }
        val fetched = runCatching {
            val client = EntryPointAccessors.fromApplication(
                context.applicationContext,
                ApiClientEntryPoint::class.java,
            ).api_client()
            client.http.get("${client.base_url}/api/sync/v1/web-push/vapid-key")
                .body<VapidKeyResponse>()
                .public_key
        }.getOrNull()
        if (fetched.isNullOrBlank()) return cached
        prefs.edit()
            .putString(KEY_VAPID_PUBLIC_KEY, fetched)
            .putLong(KEY_VAPID_FETCHED_AT, System.currentTimeMillis())
            .apply()
        return fetched
    }

    fun unregister(context: Context) {
        targets(context).forEach {
            runCatching { UnifiedPush.unregister(context, it.instance) }
            clear_endpoint(context, it.instance)
        }
    }

    fun register_with_backend(
        context: Context,
        endpoint_url: String,
        p256dh: String,
        auth: String,
        instance: String = LEGACY_PUSH_INSTANCE,
    ) {
        val target = targets(context).firstOrNull { it.instance == instance } ?: return
        val prefs = push_prefs(context)
        val unchanged = prefs.getString(key(instance, KEY_REGISTERED_ENDPOINT), null) == endpoint_url &&
            prefs.getString(key(instance, KEY_REGISTERED_P256DH), null) == p256dh &&
            prefs.getString(key(instance, KEY_REGISTERED_AUTH), null) == auth
        if (unchanged && !stale_for(context, instance)) return
        post_subscription(context, target, endpoint_url, p256dh, auth)
    }

    private fun device_id(context: Context): String {
        val prefs = push_prefs(context)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    private suspend fun with_client(
        context: Context,
        target: push_target,
        block: suspend (ApiClient) -> Unit,
    ) {
        val account_id = target.account_id
        val is_active = account_id == null ||
            runCatching { contact_sync_entry_point(context).account_store().get_current_id() == account_id }
                .getOrDefault(false)
        if (is_active) {
            val client = EntryPointAccessors.fromApplication(
                context.applicationContext,
                ApiClientEntryPoint::class.java,
            ).api_client()
            block(client)
            return
        }
        val session = open_contact_sync_session(context, account_id ?: return) ?: return
        session.use { block(it.client) }
    }

    private fun post_subscription(
        context: Context,
        target: push_target,
        endpoint_url: String,
        p256dh: String,
        auth: String,
    ) {
        val instance = target.instance
        val prefs = push_prefs(context)
        if (subscribe_paused(
                prefs.getString(key(instance, KEY_SUBSCRIBE_REFUSED_ENDPOINT), null),
                prefs.getLong(key(instance, KEY_SUBSCRIBE_REFUSED_UNTIL), 0L),
                endpoint_url,
                System.currentTimeMillis(),
            )
        ) return
        if (cooldown_active(context, KEY_LAST_SUBSCRIBE_ATTEMPT_AT, instance, SUBSCRIBE_COOLDOWN_MS)) return
        val previous_endpoint = prefs.getString(key(instance, KEY_REGISTERED_ENDPOINT), null)
        scope.launch {
            runCatching {
                with_client(context, target) { client ->
                    val request = SubscribeRequest(
                        endpoint = endpoint_url,
                        p256dh = p256dh,
                        auth = auth,
                        user_agent = "Aster-Android",
                        device_id = device_id(context),
                    )
                    val response = client.http.post("${client.base_url}/api/sync/v1/web-push/subscribe") {
                        contentType(ContentType.Application.Json)
                        setBody(request)
                    }
                    if (!response.status.isSuccess()) {
                        val refused_until = subscribe_refused_until(response.status.value, System.currentTimeMillis())
                        prefs.edit()
                            .putLong(key(instance, KEY_LAST_SUBSCRIBE_ATTEMPT_AT), attempt_stamp_after(false, 0L))
                            .putString(key(instance, KEY_SUBSCRIBE_REFUSED_ENDPOINT), endpoint_url)
                            .putLong(key(instance, KEY_SUBSCRIBE_REFUSED_UNTIL), refused_until)
                            .apply()
                    }
                    if (response.status.isSuccess()) {
                        prefs.edit()
                            .putString(key(instance, KEY_REGISTERED_ENDPOINT), endpoint_url)
                            .putString(key(instance, KEY_REGISTERED_P256DH), p256dh)
                            .putString(key(instance, KEY_REGISTERED_AUTH), auth)
                            .putLong(key(instance, KEY_LAST_SUBSCRIBED_AT), System.currentTimeMillis())
                            .remove(key(instance, KEY_SUBSCRIBE_REFUSED_ENDPOINT))
                            .remove(key(instance, KEY_SUBSCRIBE_REFUSED_UNTIL))
                            .apply()
                        if (!previous_endpoint.isNullOrBlank() && previous_endpoint != endpoint_url) {
                            runCatching {
                                client.http.delete("${client.base_url}/api/sync/v1/web-push/subscribe") {
                                    contentType(ContentType.Application.Json)
                                    setBody(UnsubscribeRequest(endpoint = previous_endpoint))
                                }
                            }
                        }
                    }
                }
            }.onFailure {
                prefs.edit()
                    .putLong(key(instance, KEY_LAST_SUBSCRIBE_ATTEMPT_AT), attempt_stamp_after(false, 0L))
                    .apply()
            }
        }
    }
}
