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

package org.astermail.android.family

import java.io.File
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.astermail.android.R
import org.astermail.android.api.family.FamilyReplacedPlan
import org.astermail.android.di.FamilyInviteModule
import org.astermail.android.storage.FamilyInviteStore
import org.astermail.android.storage.InMemoryPrefs
import org.astermail.android.ui.family.blocked_title
import org.astermail.android.ui.family.can_switch_for
import org.astermail.android.ui.family.invite_date
import org.astermail.android.ui.family.replaced_plan_text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyInviteLinkTest {

    private val base = "https://app.astermail.org/join/family"
    private val value = "invite-link-for-tests"

    @Test
    fun reads_the_emailed_link() {
        assertEquals(value, parse_family_invite("$base?token=$value")?.value)
        assertEquals(value, parse_family_invite("$base/?a=b&token=$value")?.value)
    }

    @Test
    fun refuses_every_other_address() {
        listOf(
            null,
            "",
            base,
            "$base?token=short",
            "$base?token=$value%2F",
            "http://app.astermail.org/join/family?token=$value",
            "https://example.org/join/family?token=$value",
            "https://app.astermail.org.example.org/join/family?token=$value",
            "https://someone@app.astermail.org/join/family?token=$value",
            "https://app.astermail.org:8443/join/family?token=$value",
            "https://app.astermail.org/join/family/more?token=$value",
            "astermail://join/family?token=$value",
            "$base?token=${"a".repeat(600)}",
        ).forEach { assertNull(it, parse_family_invite(it)) }
    }

    @Test
    fun the_link_never_prints_its_value() {
        assertFalse(parse_family_invite("$base?token=$value").toString().contains(value))
    }

    @Test
    fun the_store_keeps_a_link_across_instances_until_it_is_cleared() = runBlocking {
        val prefs = InMemoryPrefs()
        FamilyInviteStore({ 1_000L }) { prefs }.write(value)
        val reopened = FamilyInviteStore({ 2_000L }) { prefs }
        assertEquals(value, reopened.read())
        reopened.clear("another-link-for-tests")
        assertEquals(value, reopened.read())
        reopened.clear(value)
        assertNull(reopened.read())
    }

    @Test
    fun the_store_forgets_an_old_link() = runBlocking {
        val prefs = InMemoryPrefs()
        FamilyInviteStore({ 1_000L }) { prefs }.write(value)
        assertNull(FamilyInviteStore({ 1_001L + FamilyInviteStore.max_age_ms }) { prefs }.read())
    }

    @Test
    fun a_store_that_cannot_open_is_treated_as_empty() = runBlocking {
        val store = FamilyInviteStore({ 1_000L }) { error("closed") }
        assertFalse(store.write(value))
        assertNull(store.read())
    }

    @Test
    fun a_session_that_belongs_to_another_account_counts_as_no_account() {
        assertEquals("one", FamilyInviteModule.signed_in_account("one", "one"))
        assertEquals("one", FamilyInviteModule.signed_in_account("one", null))
        assertNull(FamilyInviteModule.signed_in_account("one", "two"))
        assertNull(FamilyInviteModule.signed_in_account(null, "one"))
    }

    @Test
    fun the_manifest_opens_the_join_link() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:path=\"/join/family\""))
        assertTrue(manifest.contains("android:path=\"/join/family/\""))
    }

    @Test
    fun each_kind_of_billing_has_its_own_warning() {
        val texts = listOf("card", "app_store", "google_play", "prepaid", "lifetime", "other").map {
            replaced_plan_text(FamilyReplacedPlan("Star", it))
        }
        assertEquals(texts.size, texts.toSet().size)
    }

    @Test
    fun blocked_states_have_a_title_and_only_account_problems_offer_a_switch() {
        assertEquals(R.string.family_invite_gone_title, blocked_title(family_invite_states.gone))
        assertEquals(R.string.family_invite_already_member_title, blocked_title(family_invite_states.already_member))
        assertEquals(R.string.family_invite_other_account_title, blocked_title(family_invite_states.other_account))
        assertEquals(R.string.family_invite_cant_join_title, blocked_title(family_invite_states.full))
        assertTrue(can_switch_for(family_invite_states.other_account))
        assertTrue(can_switch_for(family_invite_states.not_eligible))
        assertFalse(can_switch_for(family_invite_states.full))
    }

    @Test
    fun the_end_date_follows_the_language_and_ignores_bad_values() {
        val shown = invite_date("2026-12-31T23:30:00Z", Locale.US, ZoneId.of("UTC"))
        assertEquals("Dec 31, 2026", shown)
        assertNull(invite_date("soon"))
        assertNull(invite_date(null))
    }

    @Test
    fun every_language_has_every_invitation_string() {
        val names = Regex("<string name=\"([^\"]+)\"")
        val folders = File("src/main/res").listFiles().orEmpty()
            .filter { File(it, "strings_settings_search.xml").exists() }
        assertEquals(16, folders.size)
        val expected = names.findAll(File("src/main/res/values/strings_family_invites.xml").readText())
            .map { it.groupValues[1] }.toSet()
        folders.forEach { folder ->
            val found = names.findAll(File(folder, "strings_family_invites.xml").readText())
                .map { it.groupValues[1] }.toSet()
            assertEquals(folder.name, expected, found)
        }
    }
}
