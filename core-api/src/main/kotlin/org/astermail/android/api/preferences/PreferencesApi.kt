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

package org.astermail.android.api.preferences

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@Serializable
data class CustomCategoryRule(
    val id: String = "",
    val name: String = "",
    val icon: String = "tag",
    val match_domains: List<String> = emptyList(),
    val match_keywords: List<String> = emptyList(),
    val enabled: Boolean = true,
)

@Serializable
data class UserPreferences(
    val language: String = "",
    val language_explicit: Boolean = false,
    val theme: String = "system",
    val color_theme: String = "default",
    val custom_theme_seed: String = "#3b82f6",
    val theme_sync_enabled_android: Boolean = true,
    val theme_android: String = "",
    val color_theme_android: String = "",
    val custom_theme_seed_android: String = "",
    val custom_theme_overrides: Map<String, String> = emptyMap(),
    val font_choice: String = "default",
    val time_zone: String = "auto",
    val date_format: String = "MM/DD/YYYY",
    val time_format: String = "auto",
    val relative_dates: Boolean = true,
    val show_date_headers: Boolean = false,
    val toast_position: String = "",
    val emoji_skin_tone: String = EMOJI_SKIN_TONE_DEFAULT,
    val calendar_week_starts_on: String = "",
    val calendar_auto_add_invitations: String = "when_responding",
    val compose_from_selected_alias: Boolean = false,
    val push_notifications: Boolean = true,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val notify_new_email: Boolean = true,
    val notify_replies: Boolean = true,
    val notify_mentions: Boolean = true,
    val quiet_hours_enabled: Boolean = false,
    val quiet_hours_start: String = "22:00",
    val quiet_hours_end: String = "07:00",
    val font_size_scale: String = "default",
    val high_contrast: Boolean = false,
    val reduce_transparency: Boolean = false,
    val underline_links: Boolean = false,
    val hide_scrollbars: Boolean = false,
    val hide_recovery_email_reminder: Boolean = false,
    val color_vision: String = "none",
    val dyslexia_font: Boolean = false,
    val text_spacing: Boolean = false,
    val reduce_motion: Boolean = false,
    val compact_mode: Boolean = false,
    val mark_as_read: String = "1_second",
    val auto_advance: String = "Go to next message",
    val default_reply_behavior: String = "reply",
    val reply_include_quoted: Boolean = true,
    val reply_prefix_subject: Boolean = true,
    val block_external_images: Boolean = true,
    val block_tracking_pixels: Boolean = true,
    val block_tracking_links: Boolean = true,
    val block_external_content: Boolean = true,
    val block_remote_fonts: Boolean = true,
    val block_remote_css: Boolean = true,
    val html_rendering_mode: String = "html",
    val auto_save_recent_recipients: Boolean = true,
    val auto_save_drafts: Boolean = true,
    val draft_save_mode: String = DRAFT_SAVE_MODE_MANUAL,
    val signature_mode: String = "auto",
    val signature_in_replies: Boolean = true,
    val signature_in_forwards: Boolean = true,
    val signature_placement: String = "above",
    val show_signature_separator: Boolean = true,
    val undo_send_enabled: Boolean = true,
    val undo_send_seconds: Int = 10,
    val confirm_delete: Boolean = false,
    val confirm_archive: Boolean = false,
    val confirm_spam: Boolean = false,
    val haptic_enabled: Boolean = true,
    val block_trackers: Boolean = true,
    val load_remote_images: String = "never",
    val send_read_receipts: Boolean = false,
    val review_prompt_android_done: Boolean = false,
    val warn_suspicious_links: Boolean = true,
    val strip_exif: Boolean = true,
    val strip_exif_on_compose: Boolean = true,
    val ghost_mode: Boolean = false,
    val dev_mode: Boolean = false,
    val show_raw_headers: Boolean = false,
    val allow_insecure: Boolean = false,
    val verbose_logs: Boolean = false,
    val show_profile_pictures: Boolean = true,
    val show_email_preview: Boolean = true,
    val keyboard_shortcuts_enabled: Boolean = true,
    val low_network_mode: Boolean = false,
    val sidebar_more_collapsed: Boolean = false,
    val sidebar_folders_collapsed: Boolean = false,
    val sidebar_labels_collapsed: Boolean = false,
    val sidebar_aliases_collapsed: Boolean = false,
    val sidebar_categories_collapsed: Boolean = false,
    val sidebar_folders_show_all: Boolean = false,
    val sidebar_aliases_show_all: Boolean = false,
    val sidebar_label_unread_count: Boolean = false,
    val sidebar_section_order: List<String> = SIDEBAR_SECTION_IDS,
    val sidebar_hidden_items: List<String> = emptyList(),
    val swipe_right_action: String = "toggle_read",
    val swipe_left_action: String = "archive",
    val toolbar_actions: String = "",
    val selection_toolbar_actions: String = "",
    val conversation_grouping: Boolean = true,
    val inbox_categories_enabled: Boolean = true,
    val enabled_categories: List<String> = listOf("promotions", "social", "updates"),
    val custom_categories: List<CustomCategoryRule> = emptyList(),
    val conversation_order: String = CONVERSATION_ORDER_ASCENDING,
    val inbox_sort_order: String = "",
    val show_message_size: Boolean = false,
    val show_alias_indicators: Boolean = true,
    val force_dark_emails: Boolean = false,
    val folder_lock_mode: String = "session",
    val purge_locked_folder_on_delete: Boolean = false,
    val spam_filter_enabled: Boolean = true,
    val spam_sensitivity: String = "medium",
    val auto_delete_spam_days: Int = 30,
    val auto_delete_trash_days: Int = 30,
    val auto_discover_keys: Boolean = false,
    val encrypt_emails: Boolean = false,
    val attach_public_key: Boolean = false,
    val require_encryption: Boolean = false,
    val show_encryption_indicators: Boolean = true,
    val publish_to_wkd: Boolean = false,
    val publish_to_keyservers: Boolean = false,
    val storage_format: String = "aster",
    val warn_external_recipients: Boolean = true,
    val show_aster_branding: Boolean = true,
    val translate_incoming: String = "off",
    val translate_languages: List<String> = emptyList(),
    val translate_never_languages: List<String> = emptyList(),
    val muted_folder_tokens: List<String> = emptyList(),
    val kept_unsubscribe_senders: List<String> = emptyList(),
    val trusted_image_domains: List<String> = emptyList(),
    val muted_notification_categories: List<String> = emptyList(),
    val notification_actions_android: List<String> = listOf("archive", "trash", "mark_read"),
    val inbox_page_size: Int = 50,
    val reactions_enabled: Boolean = true,
    val show_reply_buttons: Boolean = true,
    val show_detail_action_bar: Boolean = true,
    val email_font_choice: String = "match_app",
    val mail_list_density: String = "compact",
    val compose_font_size: String = "normal",
    val compose_font_color: String = "",
    val locked_data_banner_dismissed: String = "",
    val external_account_health_banner_dismissed: String = "",
    val account_security_banner_dismissed: Boolean = false,
    val new_domain_announcement_seen: Boolean = false,
    val two_factor_prompt_snoozed_until: Long = 0,
    val learn_from_category_moves: Boolean = true,
    @Serializable(with = LearnedCategorySendersSerializer::class)
    val learned_category_senders: List<LearnedCategorySender> = emptyList(),
    val key_history_limit: Int = 0,
)

@Serializable
data class SpamSettings(
    val spam_retention_days: Int = 30,
    val spam_sensitivity: String = "medium",
    val spam_filter_enabled: Boolean = true,
    val trash_retention_days: Int = 30,
)

@Serializable
data class EncryptedPreferencesResponse(
    val encrypted_preferences: String? = null,
    val preferences_nonce: String? = null,
    val preferences_version: Int? = null,
)

@Serializable
data class SaveEncryptedPreferencesRequest(
    val encrypted_preferences: String,
    val preferences_nonce: String,
)

data class VersionedEncryptedPreferences(
    val encrypted_preferences: String?,
    val preferences_nonce: String?,
    val preferences_version: Int?,
)

@Serializable
data class SaveVersionedPreferencesRequest(
    val encrypted_preferences: String,
    val preferences_nonce: String,
    val expected_version: Int,
)

enum class PreferencesSaveResult { SAVED, CONFLICT, FAILED }

@Serializable
data class DefaultSenderResponse(
    val sender_id: String? = null,
)

@Serializable
data class SetDefaultSenderRequest(
    val sender_id: String? = null,
)

@Serializable
data class DisplayAddressResponse(
    val display_sender_id: String? = null,
    val entitled: Boolean = false,
)

@Serializable
data class SetDisplayAddressRequest(
    val display_sender_id: String,
)

const val DISPLAY_ADDRESS_PRIMARY_ID = "primary"

@Serializable
data class ProductUpdatesResponse(
    val subscribed: Boolean = true,
)

@Serializable
data class SetProductUpdatesRequest(
    val subscribed: Boolean,
)

@Serializable
data class SentCopiesSetting(
    val save_sent_copies: Boolean = true,
)

interface PreferencesApi {
    suspend fun get_preferences(): UserPreferences
    suspend fun get_preferences_raw(): String
    suspend fun save_preferences(prefs: UserPreferences): UserPreferences
    suspend fun save_preferences_raw(json_body: String)
    suspend fun get_encrypted_preferences(): EncryptedPreferencesResponse
    suspend fun save_encrypted_preferences(request: SaveEncryptedPreferencesRequest)
    suspend fun get_default_sender(): DefaultSenderResponse
    suspend fun set_default_sender(request: SetDefaultSenderRequest): DefaultSenderResponse
    suspend fun get_display_address(): DisplayAddressResponse
    suspend fun set_display_address(request: SetDisplayAddressRequest): DisplayAddressResponse
    suspend fun get_product_updates(): ProductUpdatesResponse
    suspend fun set_product_updates(request: SetProductUpdatesRequest)
    suspend fun get_sent_copies(): SentCopiesSetting = SentCopiesSetting()
    suspend fun set_sent_copies(request: SentCopiesSetting): SentCopiesSetting = request
    suspend fun get_spam_settings(): SpamSettings
    suspend fun save_spam_settings(request: SpamSettings): Boolean
    suspend fun get_versioned_encrypted_preferences(): VersionedEncryptedPreferences? = null
    suspend fun save_encrypted_preferences_if_version(
        request: SaveVersionedPreferencesRequest,
    ): PreferencesSaveResult = PreferencesSaveResult.FAILED
}

class PreferencesApiImpl(private val client: ApiClient) : PreferencesApi {
    private val base = "/api/settings/v1/preferences"

    override suspend fun get_preferences(): UserPreferences {
        val response = client.http.get("${client.base_url}$base")
        return decode_or_throw(response)
    }

    override suspend fun get_preferences_raw(): String {
        val response = client.http.get("${client.base_url}$base")
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return response.body()
    }

    override suspend fun save_preferences(prefs: UserPreferences): UserPreferences {
        val response = client.http.put("${client.base_url}$base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(prefs)
        }
        return decode_or_throw(response)
    }

    override suspend fun save_preferences_raw(json_body: String) {
        val response = client.http.put("${client.base_url}$base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(io.ktor.http.content.TextContent(json_body, ContentType.Application.Json))
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun get_encrypted_preferences(): EncryptedPreferencesResponse {
        val response = client.http.get("${client.base_url}$base")
        return decode_or_throw(response)
    }

    override suspend fun save_encrypted_preferences(request: SaveEncryptedPreferencesRequest) {
        val response = client.http.put("${client.base_url}$base") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun get_default_sender(): DefaultSenderResponse {
        val response = client.http.get("${client.base_url}$base/default-sender")
        return decode_or_throw(response)
    }

    override suspend fun set_default_sender(request: SetDefaultSenderRequest): DefaultSenderResponse {
        val response = client.http.put("${client.base_url}$base/default-sender") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun get_display_address(): DisplayAddressResponse {
        val response = client.http.get("${client.base_url}$base/display-address")
        return decode_or_throw(response)
    }

    override suspend fun set_display_address(request: SetDisplayAddressRequest): DisplayAddressResponse {
        val response = client.http.put("${client.base_url}$base/display-address") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun get_product_updates(): ProductUpdatesResponse {
        val response = client.http.get("${client.base_url}$base/product-updates")
        return decode_or_throw(response)
    }

    override suspend fun get_sent_copies(): SentCopiesSetting {
        val response = client.http.get("${client.base_url}$base/sent-copies")
        return decode_or_throw(response)
    }

    override suspend fun set_sent_copies(request: SentCopiesSetting): SentCopiesSetting {
        val response = client.http.put("${client.base_url}$base/sent-copies") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun set_product_updates(request: SetProductUpdatesRequest) {
        val response = client.http.put("${client.base_url}$base/product-updates") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun get_spam_settings(): SpamSettings {
        val response = client.http.get("${client.base_url}$base/spam")
        return decode_or_throw(response)
    }

    override suspend fun save_spam_settings(request: SpamSettings): Boolean {
        val response = client.http.put("${client.base_url}$base/spam") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return response.status.value in 200..299
    }

    override suspend fun get_versioned_encrypted_preferences(): VersionedEncryptedPreferences? {
        val response = runCatching { client.http.get("${client.base_url}$base") }.getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        val body = runCatching { response.body<String>() }.getOrNull() ?: return null
        return parse_versioned_preferences(body)
    }

    override suspend fun save_encrypted_preferences_if_version(
        request: SaveVersionedPreferencesRequest,
    ): PreferencesSaveResult {
        val response = runCatching {
            client.http.put("${client.base_url}$base") {
                contentType(ContentType.Application.Json)
                client.get_csrf()?.let { header("X-CSRF-Token", it) }
                setBody(request)
            }
        }.getOrNull() ?: return PreferencesSaveResult.FAILED
        val body = runCatching { response.body<String>() }.getOrDefault("")
        return parse_preferences_save_result(response.status.value, body)
    }

    private suspend inline fun <reified T> decode_or_throw(response: HttpResponse): T {
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return try {
            response.body()
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            throw ApiError.UnknownError(t.message ?: "decode failed")
        }
    }
}

fun parse_versioned_preferences(body: String): VersionedEncryptedPreferences? {
    val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    fun string_field(name: String): String? {
        val value = element[name] as? JsonPrimitive ?: return null
        return if (value.isString) value.content else null
    }
    val version_field = element["preferences_version"] as? JsonPrimitive
    val version = version_field
        ?.takeIf { !it.isString }
        ?.content
        ?.toIntOrNull()
        ?.takeIf { it >= 0 }
    return VersionedEncryptedPreferences(
        encrypted_preferences = string_field("encrypted_preferences"),
        preferences_nonce = string_field("preferences_nonce"),
        preferences_version = version,
    )
}

fun parse_preferences_save_result(status: Int, body: String): PreferencesSaveResult {
    val element = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    val code = (element?.get("code") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (code == "PREFERENCES_VERSION_CONFLICT") return PreferencesSaveResult.CONFLICT
    if (status !in 200..299) return PreferencesSaveResult.FAILED
    val success = element?.get("success") as? JsonPrimitive ?: return PreferencesSaveResult.FAILED
    return if (!success.isString && success.content == "true") {
        PreferencesSaveResult.SAVED
    } else {
        PreferencesSaveResult.FAILED
    }
}
