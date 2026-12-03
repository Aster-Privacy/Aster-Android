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

package org.astermail.android.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.preferences.encode_preferences_preserving_unknown
import org.astermail.android.api.preferences.merge_decrypted_preferences
import org.astermail.android.api.preferences.rebase_preferences_changes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencesMergeTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private fun server_blob_without(key: String): String {
        val full = json.encodeToString(UserPreferences.serializer(), UserPreferences())
        val obj = json.parseToJsonElement(full)
        val filtered = obj.toString()
        return filtered.replace(Regex(",?\"$key\":(true|false)"), "")
    }

    @Test
    fun keeps_last_known_when_stale_client_dropped_the_key() {
        val previous = UserPreferences(show_aster_branding = false)
        val stripped = server_blob_without("show_aster_branding")

        val merged = merge_decrypted_preferences(json, stripped, previous)

        assertFalse(merged.show_aster_branding)
    }

    @Test
    fun defaults_a_missing_key_when_there_is_no_last_known() {
        val stripped = server_blob_without("show_aster_branding")

        val merged = merge_decrypted_preferences(json, stripped, null)

        assertTrue(merged.show_aster_branding)
    }

    @Test
    fun server_value_wins_over_last_known_when_present() {
        val previous = UserPreferences(show_aster_branding = true)
        val present = json.encodeToString(
            UserPreferences.serializer(),
            UserPreferences(show_aster_branding = false),
        )

        val merged = merge_decrypted_preferences(json, present, previous)

        assertFalse(merged.show_aster_branding)
    }

    @Test
    fun dropped_key_does_not_revert_unrelated_present_server_values() {
        val previous = UserPreferences(show_aster_branding = false, undo_send_seconds = 5)
        val present = json.encodeToString(
            UserPreferences.serializer(),
            UserPreferences(undo_send_seconds = 30),
        )
        val stripped = present.replace(Regex(",?\"show_aster_branding\":(true|false)"), "")

        val merged = merge_decrypted_preferences(json, stripped, previous)

        assertFalse(merged.show_aster_branding)
        assertEquals(30, merged.undo_send_seconds)
    }

    @Test
    fun encode_preserves_a_web_only_key_the_app_does_not_model() {
        val server_blob = """{"theme":"dark","undo_send_period":"30 seconds","show_aster_branding":false}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null)

        val encoded = encode_preferences_preserving_unknown(json, prefs, server_blob)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertEquals("30 seconds", obj["undo_send_period"]?.jsonPrimitive?.content)
    }

    @Test
    fun plain_serialization_would_drop_the_web_only_key() {
        val server_blob = """{"undo_send_period":"30 seconds"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null)

        val plain = json.encodeToString(UserPreferences.serializer(), prefs)

        assertFalse(plain.contains("undo_send_period"))
    }

    @Test
    fun encode_lets_the_app_value_win_for_a_shared_key() {
        val server_blob = """{"show_aster_branding":true,"undo_send_period":"30 seconds"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null).copy(show_aster_branding = false)

        val encoded = encode_preferences_preserving_unknown(json, prefs, server_blob)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertEquals("false", obj["show_aster_branding"]?.jsonPrimitive?.content)
        assertEquals("30 seconds", obj["undo_send_period"]?.jsonPrimitive?.content)
    }

    @Test
    fun string_load_remote_images_from_web_does_not_reset_other_settings() {
        val previous = UserPreferences(
            haptic_enabled = false,
            conversation_grouping = false,
            inbox_categories_enabled = false,
            theme = "dark",
        )
        val web_blob = """{"load_remote_images":"never","theme":"dark","haptic_enabled":false,"conversation_grouping":false,"inbox_categories_enabled":false,"block_tracking_pixels":true}"""

        val merged = merge_decrypted_preferences(json, web_blob, previous)

        assertEquals("never", merged.load_remote_images)
        assertFalse(merged.haptic_enabled)
        assertFalse(merged.conversation_grouping)
        assertFalse(merged.inbox_categories_enabled)
        assertEquals("dark", merged.theme)
        assertTrue(merged.block_tracking_pixels)
    }

    @Test
    fun a_wrong_typed_key_keeps_the_base_value_instead_of_resetting() {
        val previous = UserPreferences(undo_send_seconds = 25, conversation_grouping = false)
        val bad_blob = """{"undo_send_seconds":"not a number","conversation_grouping":false}"""

        val merged = merge_decrypted_preferences(json, bad_blob, previous)

        assertEquals(25, merged.undo_send_seconds)
        assertFalse(merged.conversation_grouping)
    }

    @Test
    fun encode_without_an_original_blob_emits_only_known_keys() {
        val prefs = UserPreferences(show_aster_branding = false)

        val encoded = encode_preferences_preserving_unknown(json, prefs, null)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertFalse(obj.containsKey("undo_send_period"))
        assertTrue(obj.containsKey("show_aster_branding"))
    }

    @Test
    fun rebase_keeps_server_values_for_keys_the_user_did_not_change() {
        val server = UserPreferences(theme = "dark", conversation_grouping = false)
        val baseline = UserPreferences()
        val updated = baseline.copy(swipe_right_action = "star")

        val rebased = rebase_preferences_changes(json, server, baseline, updated)

        assertEquals("dark", rebased.theme)
        assertFalse(rebased.conversation_grouping)
        assertEquals("star", rebased.swipe_right_action)
    }

    @Test
    fun rebase_applies_user_change_over_server_value() {
        val server = UserPreferences(theme = "dark")
        val baseline = UserPreferences(theme = "dark")
        val updated = baseline.copy(theme = "light")

        val rebased = rebase_preferences_changes(json, server, baseline, updated)

        assertEquals("light", rebased.theme)
    }

    @Test
    fun rebase_with_defaults_baseline_does_not_clobber_server_with_defaults() {
        val server = UserPreferences(
            theme = "dark",
            haptic_enabled = false,
            load_remote_images = "always",
        )
        val baseline: UserPreferences? = null
        val updated = UserPreferences(show_aster_branding = false)

        val rebased = rebase_preferences_changes(json, server, baseline, updated)

        assertEquals("dark", rebased.theme)
        assertFalse(rebased.haptic_enabled)
        assertEquals("always", rebased.load_remote_images)
        assertFalse(rebased.show_aster_branding)
    }

    @Test
    fun web_written_alias_keys_are_read_into_the_android_fields() {
        val blob = """
            {
              "link_underlines": true,
              "confirm_before_delete": true,
              "confirm_before_archive": true,
              "confirm_before_spam": true,
              "block_remote_images": true,
              "force_dark_mode_emails": true,
              "mark_as_read_delay": "3_seconds",
              "protected_folder_lock_mode": "always"
            }
        """.trimIndent()

        val merged = merge_decrypted_preferences(json, blob, null)

        assertTrue(merged.underline_links)
        assertTrue(merged.confirm_delete)
        assertTrue(merged.confirm_archive)
        assertTrue(merged.confirm_spam)
        assertTrue(merged.block_external_images)
        assertTrue(merged.force_dark_emails)
        assertEquals("3_seconds", merged.mark_as_read)
        assertEquals("always", merged.folder_lock_mode)
    }

    @Test
    fun read_receipt_choice_travels_between_the_web_key_and_the_android_field() {
        val merged = merge_decrypted_preferences(json, """{"show_read_receipts": true}""", null)

        assertTrue(merged.send_read_receipts)

        val encoded = json.parseToJsonElement(
            encode_preferences_preserving_unknown(
                json,
                UserPreferences(send_read_receipts = true),
                "{}",
            ),
        ).jsonObject

        assertTrue(encoded["show_read_receipts"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun read_receipt_choice_prefers_its_own_key_over_the_legacy_web_key() {
        val blob = """
            {"send_read_receipts": true, "show_read_receipts": false}
        """.trimIndent()

        val merged = merge_decrypted_preferences(json, blob, null)

        assertTrue(merged.send_read_receipts)
    }

    @Test
    fun own_key_wins_when_the_alias_agrees_with_it() {
        val blob = """
            {"underline_links": false, "link_underlines": false}
        """.trimIndent()

        val merged = merge_decrypted_preferences(json, blob, UserPreferences(underline_links = true))

        assertFalse(merged.underline_links)
    }

    @Test
    fun encode_mirrors_every_android_key_onto_its_web_alias() {
        val prefs = UserPreferences(
            underline_links = false,
            confirm_delete = true,
            block_external_images = true,
            mark_as_read = "3_seconds",
            folder_lock_mode = "always",
        )

        val encoded = json.parseToJsonElement(
            encode_preferences_preserving_unknown(json, prefs, "{\"web_only\":1}"),
        ).jsonObject

        assertFalse(encoded["link_underlines"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(encoded["confirm_before_delete"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(encoded["block_remote_images"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("3_seconds", encoded["mark_as_read_delay"]!!.jsonPrimitive.content)
        assertEquals("always", encoded["protected_folder_lock_mode"]!!.jsonPrimitive.content)
        assertEquals("1", encoded["web_only"]!!.jsonPrimitive.content)
    }

    private fun blob_with_font_size(value: String): String {
        val full = json.encodeToString(UserPreferences.serializer(), UserPreferences())
        return full.replace(Regex("\"font_size_scale\":\"[^\"]*\""), "\"font_size_scale\":" + value)
    }

    @Test
    fun adopts_a_numeric_font_size_from_the_web_client() {
        val merged = merge_decrypted_preferences(json, blob_with_font_size("19"), null)

        assertEquals("extra_large", merged.font_size_scale)
    }

    @Test
    fun maps_the_web_default_font_size_to_the_default_bucket() {
        val merged = merge_decrypted_preferences(json, blob_with_font_size("15"), null)

        assertEquals("default", merged.font_size_scale)
    }

    @Test
    fun keeps_the_exact_numeric_font_size_when_the_bucket_is_unchanged() {
        val original = blob_with_font_size("13")
        val merged = merge_decrypted_preferences(json, original, null)
        val encoded = encode_preferences_preserving_unknown(json, merged, original)
        val value = json.parseToJsonElement(encoded).jsonObject["font_size_scale"]!!.jsonPrimitive

        assertEquals("13", value.content)
    }

    @Test
    fun writes_the_chosen_bucket_when_the_font_size_changes() {
        val original = blob_with_font_size("13")
        val merged = merge_decrypted_preferences(json, original, null)
        val updated = merged.copy(font_size_scale = "large")
        val encoded = encode_preferences_preserving_unknown(json, updated, original)
        val value = json.parseToJsonElement(encoded).jsonObject["font_size_scale"]!!.jsonPrimitive

        assertEquals("large", value.content)
        assertTrue(value.isString)
    }

    @Test
    fun reads_the_locked_data_banner_dismissal_written_by_the_web_client() {
        val server_blob = """{"theme":"dark","locked_data_banner_dismissed":"set_a,set_b|sent"}"""

        val merged = merge_decrypted_preferences(json, server_blob, null)

        assertEquals("set_a,set_b|sent", merged.locked_data_banner_dismissed)
    }

    @Test
    fun saving_an_unrelated_setting_keeps_the_locked_data_banner_dismissal() {
        val server_blob = """{"theme":"dark","locked_data_banner_dismissed":"set_a|","undo_send_period":"30 seconds"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null).copy(show_aster_branding = false)

        val encoded = encode_preferences_preserving_unknown(json, prefs, server_blob)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertEquals("set_a|", obj["locked_data_banner_dismissed"]?.jsonPrimitive?.content)
        assertEquals("30 seconds", obj["undo_send_period"]?.jsonPrimitive?.content)
    }

    @Test
    fun dismissing_the_banner_writes_the_signature_as_a_string() {
        val server_blob = """{"theme":"dark"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null)
            .copy(locked_data_banner_dismissed = "|sent")

        val encoded = encode_preferences_preserving_unknown(json, prefs, server_blob)
        val value = json.parseToJsonElement(encoded).jsonObject["locked_data_banner_dismissed"]!!.jsonPrimitive

        assertEquals("|sent", value.content)
        assertTrue(value.isString)
        val reread = merge_decrypted_preferences(json, encoded, null)
        assertEquals("|sent", reread.locked_data_banner_dismissed)
    }

    @Test
    fun external_account_health_dismissal_round_trips_and_defaults_to_empty() {
        val server_blob = """{"theme":"dark"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null)
        assertEquals("", prefs.external_account_health_banner_dismissed)

        val encoded = encode_preferences_preserving_unknown(
            json,
            prefs.copy(external_account_health_banner_dismissed = "a:failing|b:needs_reauth"),
            server_blob,
        )
        val reread = merge_decrypted_preferences(json, encoded, null)
        assertEquals("a:failing|b:needs_reauth", reread.external_account_health_banner_dismissed)
    }

    @Test
    fun keeps_the_last_known_dismissal_when_a_stale_client_dropped_the_key() {
        val previous = UserPreferences(locked_data_banner_dismissed = "set_a|sent")

        val merged = merge_decrypted_preferences(json, """{"theme":"dark"}""", previous)

        assertEquals("set_a|sent", merged.locked_data_banner_dismissed)
    }

    @Test
    fun reads_the_account_security_banner_dismissal_written_by_the_web_client() {
        val merged = merge_decrypted_preferences(json, """{"theme":"dark","account_security_banner_dismissed":true}""", null)

        assertTrue(merged.account_security_banner_dismissed)
    }

    @Test
    fun dismissing_the_account_security_banner_round_trips_as_a_boolean() {
        val server_blob = """{"theme":"dark","undo_send_period":"30 seconds"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null)
            .copy(account_security_banner_dismissed = true)

        val encoded = encode_preferences_preserving_unknown(json, prefs, server_blob)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertEquals("true", obj["account_security_banner_dismissed"]?.jsonPrimitive?.content)
        assertEquals("30 seconds", obj["undo_send_period"]?.jsonPrimitive?.content)
        assertTrue(merge_decrypted_preferences(json, encoded, null).account_security_banner_dismissed)
    }

    @Test
    fun keeps_the_account_security_dismissal_when_a_stale_client_dropped_the_key() {
        val previous = UserPreferences(account_security_banner_dismissed = true)

        val merged = merge_decrypted_preferences(json, """{"theme":"dark"}""", previous)

        assertTrue(merged.account_security_banner_dismissed)
    }

    @Test
    fun two_factor_prompt_snooze_defaults_to_zero() {
        val merged = merge_decrypted_preferences(json, """{"theme":"dark"}""", null)

        assertEquals(0L, merged.two_factor_prompt_snoozed_until)
    }

    @Test
    fun reads_the_two_factor_prompt_snooze_written_by_the_web_client() {
        val merged = merge_decrypted_preferences(
            json,
            """{"theme":"dark","two_factor_prompt_snoozed_until":253402300799000}""",
            null,
        )

        assertEquals(253402300799000L, merged.two_factor_prompt_snoozed_until)
    }

    @Test
    fun snoozing_the_two_factor_prompt_round_trips_and_keeps_unknown_keys() {
        val server_blob = """{"theme":"dark","undo_send_period":"30 seconds","future_web_only_key":"keep"}"""
        val prefs = merge_decrypted_preferences(json, server_blob, null)
            .copy(two_factor_prompt_snoozed_until = 1_801_209_600_000L)

        val encoded = encode_preferences_preserving_unknown(json, prefs, server_blob)
        val obj = json.parseToJsonElement(encoded).jsonObject

        assertEquals("1801209600000", obj["two_factor_prompt_snoozed_until"]?.jsonPrimitive?.content)
        assertEquals("keep", obj["future_web_only_key"]?.jsonPrimitive?.content)
        assertEquals("30 seconds", obj["undo_send_period"]?.jsonPrimitive?.content)
        assertEquals(1_801_209_600_000L, merge_decrypted_preferences(json, encoded, null).two_factor_prompt_snoozed_until)
    }

    @Test
    fun keeps_the_two_factor_prompt_snooze_when_a_stale_client_dropped_the_key() {
        val previous = UserPreferences(two_factor_prompt_snoozed_until = 253402300799000L)

        val merged = merge_decrypted_preferences(json, """{"theme":"dark"}""", previous)

        assertEquals(253402300799000L, merged.two_factor_prompt_snoozed_until)
    }
}
