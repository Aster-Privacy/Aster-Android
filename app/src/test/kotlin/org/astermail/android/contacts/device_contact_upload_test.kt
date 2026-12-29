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

package org.astermail.android.contacts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.ContactEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class device_contact_upload_test {

    private fun person(name: String, email: String = "", deleted_at: String = "", work_email: String = "") =
        Contact(id = "", name = name, email = email, work_email = work_email, deleted_at = deleted_at)

    @Test
    fun repeated_import_adds_nothing_when_every_contact_is_stored() {
        val phone = listOf(person("Ana", "ana@example.com"), person("Ben"), person("Cy", "cy@example.com"))
        val stored = listOf(person("Ana", "ANA@example.com "), person("ben"), person("Cy", "cy@example.com"))
        val plan = plan_contact_import(phone, stored)
        assertTrue(plan.new_contacts.isEmpty())
        assertEquals(0, plan.in_trash)
    }

    @Test
    fun duplicates_inside_one_import_are_added_once() {
        val phone = listOf(
            person("Ana", "ana@example.com"),
            person("Ana Work", "Ana@Example.com"),
            person("Ben"),
            person("BEN"),
        )
        val plan = plan_contact_import(phone, emptyList())
        assertEquals(listOf("Ana", "Ben"), plan.new_contacts.map { it.name })
    }

    @Test
    fun work_email_counts_as_a_match() {
        val phone = listOf(person("Ana", "ana@work.example"))
        val stored = listOf(person("Ana", "ana@example.com", work_email = "ana@work.example"))
        assertTrue(plan_contact_import(phone, stored).new_contacts.isEmpty())
    }

    @Test
    fun trashed_contacts_are_reported_and_not_reimported() {
        val phone = listOf(person("Ana", "ana@example.com"), person("Dee", "dee@example.com"))
        val stored = listOf(person("Ana", "ana@example.com", deleted_at = "2026-11-01T00:00:00Z"))
        val plan = plan_contact_import(phone, stored)
        assertEquals(listOf("Dee"), plan.new_contacts.map { it.name })
        assertEquals(1, plan.in_trash)
    }

    @Test
    fun an_email_match_ignores_a_shared_name() {
        val phone = listOf(person("Ana", "ana.new@example.com"))
        val stored = listOf(person("Ana", "ana@example.com"))
        assertEquals(1, plan_contact_import(phone, stored).new_contacts.size)
    }

    @Test
    fun a_contact_with_only_a_website_or_city_is_imported_beside_its_phone_namesake() {
        val phone_only = person("Sam").copy(phone = "+15550111")
        val with_website = person("Sam").copy(website = "https://example.com")
        val with_city = person("Sam").copy(city = "Lyon")

        assertEquals(2, plan_contact_import(listOf(phone_only, with_website), emptyList()).new_contacts.size)
        assertEquals(2, plan_contact_import(listOf(phone_only, with_city), emptyList()).new_contacts.size)
    }

    private fun stored(id: String, name: String, email: String = "", phone: String = "") =
        Contact(id = id, name = name, email = email, phone = phone)

    @Test
    fun a_new_email_on_a_stored_contact_is_merged() {
        val phone = listOf(
            person("Ana").with_typed_fields(
                emails = listOf(
                    ContactEntry("ana@example.com", ContactEntry.TYPE_HOME),
                    ContactEntry("ana@work.example", ContactEntry.TYPE_WORK),
                ),
                phones = emptyList(),
                addresses = emptyList(),
            ),
        )
        val plan = plan_contact_import(phone, listOf(stored("c1", "Ana", email = "ana@example.com")))
        assertTrue(plan.new_contacts.isEmpty())
        assertEquals(listOf("c1"), plan.updates.map { it.id })
        assertEquals(
            listOf("ana@example.com", "ana@work.example"),
            plan.updates.single().email_entries().map { it.value },
        )
    }

    @Test
    fun a_new_phone_on_a_stored_contact_is_merged() {
        val phone = listOf(
            person("Ben").with_typed_fields(
                emails = emptyList(),
                phones = listOf(
                    ContactEntry("+1 555 0100", ContactEntry.TYPE_MOBILE),
                    ContactEntry("+1 555 0199", ContactEntry.TYPE_WORK),
                ),
                addresses = emptyList(),
            ),
        )
        val plan = plan_contact_import(phone, listOf(stored("c2", "Ben", phone = "+15550100")))
        assertEquals(listOf("+15550100", "+1 555 0199"), plan.updates.single().phone_entries().map { it.value })
    }

    @Test
    fun an_email_added_to_a_name_only_contact_is_merged() {
        val phone = listOf(person("Cy", "cy@example.com"))
        val plan = plan_contact_import(phone, listOf(stored("c3", "Cy")))
        assertTrue(plan.new_contacts.isEmpty())
        assertEquals(listOf("cy@example.com"), plan.updates.single().email_entries().map { it.value })
    }

    private fun with_emails(name: String, vararg emails: String) = person(name).with_typed_fields(
        emails = emails.map { ContactEntry(it, ContactEntry.TYPE_HOME) },
        phones = emptyList(),
        addresses = emptyList(),
    )

    @Test
    fun an_email_removed_in_aster_stays_removed_after_device_sync() {
        val phone = listOf(with_emails("Eve", "eve@example.com", "eve@old.example"))
        val synced_before = device_entry_keys(phone)
        val plan = plan_contact_import(phone, listOf(stored("c5", "Eve", email = "eve@example.com")), synced_before)
        assertTrue(plan.updates.isEmpty())
        assertTrue(plan.new_contacts.isEmpty())
    }

    @Test
    fun a_phone_removed_in_aster_stays_removed_after_device_sync() {
        val phone = listOf(
            person("Fay").with_typed_fields(
                emails = emptyList(),
                phones = listOf(
                    ContactEntry("+1 555 0100", ContactEntry.TYPE_MOBILE),
                    ContactEntry("+1 555 0101", ContactEntry.TYPE_WORK),
                ),
                addresses = emptyList(),
            ),
        )
        val plan = plan_contact_import(phone, listOf(stored("c6", "Fay", phone = "+15550100")), device_entry_keys(phone))
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun only_entries_added_on_the_device_since_the_last_sync_are_merged() {
        val before = listOf(with_emails("Gus", "gus@example.com", "gus@old.example"))
        val after = listOf(with_emails("Gus", "gus@example.com", "gus@old.example", "gus@new.example"))
        val plan = plan_contact_import(after, listOf(stored("c7", "Gus", email = "gus@example.com")), device_entry_keys(before))
        assertEquals(
            listOf("gus@example.com", "gus@new.example"),
            plan.updates.single().email_entries().map { it.value },
        )
    }

    @Test
    fun a_first_device_sync_merges_missing_entries_into_stored_contacts() {
        val phone = listOf(with_emails("Hal", "hal@example.com", "hal@old.example"))
        val plan = plan_contact_import(phone, listOf(stored("c8", "Hal", email = "hal@example.com")), null)
        assertTrue(plan.new_contacts.isEmpty())
        assertEquals(
            listOf("hal@example.com", "hal@old.example"),
            plan.updates.single().email_entries().map { it.value },
        )
    }

    @Test
    fun a_first_device_sync_adds_the_second_phone_with_its_label() {
        val phone = listOf(
            person("Jo", "jo@example.com").with_typed_fields(
                emails = listOf(ContactEntry("jo@example.com", ContactEntry.TYPE_HOME)),
                phones = listOf(
                    ContactEntry("+1 555 0300", ContactEntry.TYPE_WORK),
                    ContactEntry("+1 555 0301", ContactEntry.TYPE_PERSONAL),
                ),
                addresses = emptyList(),
            ),
        )
        val plan = plan_contact_import(
            phone,
            listOf(stored("c9", "Jo", email = "jo@example.com", phone = "+1 555 0300")),
            null,
        )
        val merged = plan.updates.single().phone_entries()
        assertEquals(listOf("+1 555 0300", "+1 555 0301"), merged.map { it.value })
        assertEquals(ContactEntry.TYPE_PERSONAL, merged[1].type)
    }

    @Test
    fun a_first_device_sync_keeps_both_phones_on_a_new_contact() {
        val phone = listOf(
            person("Kit").with_typed_fields(
                emails = emptyList(),
                phones = listOf(
                    ContactEntry("+1 555 0400", ContactEntry.TYPE_WORK),
                    ContactEntry("+1 555 0401", ContactEntry.TYPE_PERSONAL),
                ),
                addresses = emptyList(),
            ),
        )
        val created = plan_contact_import(phone, emptyList(), null).new_contacts.single()
        assertEquals(listOf("+1 555 0400", "+1 555 0401"), created.phone_entries().map { it.value })
    }

    @Test
    fun a_first_device_sync_still_uploads_new_contacts() {
        val phone = listOf(with_emails("Ivy", "ivy@example.com"))
        assertEquals(1, plan_contact_import(phone, emptyList(), null).new_contacts.size)
    }

    @Test
    fun an_unchanged_contact_produces_no_update() {
        val phone = listOf(person("Dee", "dee@example.com"))
        val plan = plan_contact_import(phone, listOf(stored("c4", "Dee", email = "DEE@example.com")))
        assertTrue(plan.updates.isEmpty())
        assertTrue(plan.new_contacts.isEmpty())
    }

    private fun limited_server(cap: Int): Pair<MutableList<Int>, suspend (Int) -> Result<*>> {
        val stored = mutableListOf<Int>()
        val create: suspend (Int) -> Result<*> = { contact ->
            if (stored.size >= cap) {
                Result.failure<Unit>(ApiError.PlanLimitExceeded("plan limit reached", "contacts"))
            } else {
                stored.add(contact)
                Result.success(Unit)
            }
        }
        return stored to create
    }

    @Test
    fun uploads_every_contact_under_the_limit() = runTest {
        val (stored, create) = limited_server(cap = 1000)
        val result = upload_device_contacts((1..460).toList(), create)
        assertEquals(460, result.imported)
        assertEquals(0, result.failed)
        assertFalse(result.limit_reached)
        assertEquals(460, stored.size)
    }

    @Test
    fun stops_at_the_plan_limit_and_reports_it() = runTest {
        val (stored, create) = limited_server(cap = 150)
        var calls = 0
        val counting: suspend (Int) -> Result<*> = { calls++; create(it) }
        val result = upload_device_contacts((1..460).toList(), counting)
        assertEquals(150, result.imported)
        assertEquals(0, result.failed)
        assertTrue(result.limit_reached)
        assertEquals(150, stored.size)
        assertEquals(151, calls)
    }

    @Test
    fun reports_the_limit_when_nothing_fits() = runTest {
        val (_, create) = limited_server(cap = 0)
        val result = upload_device_contacts(listOf(1, 2, 3), create)
        assertEquals(0, result.imported)
        assertTrue(result.limit_reached)
    }

    @Test
    fun counts_other_failures_and_keeps_going() = runTest {
        val boom = IllegalStateException("network")
        val result = upload_device_contacts((1..5).toList(), { n ->
            if (n % 2 == 0) Result.failure<Unit>(boom) else Result.success(Unit)
        })
        assertEquals(3, result.imported)
        assertEquals(2, result.failed)
        assertFalse(result.limit_reached)
        assertSame(boom, result.last_failure)
    }

    @Test
    fun reports_progress_for_each_contact() = runTest {
        val progress = mutableListOf<Int>()
        upload_device_contacts(listOf("a", "b", "c"), { Result.success(Unit) }, on_progress = { progress.add(it) })
        assertEquals(listOf(1, 2, 3), progress)
    }

    @Test
    fun rethrows_cancellation() = runTest {
        try {
            upload_device_contacts(listOf(1, 2), { Result.failure<Unit>(CancellationException("stop")) })
            fail("expected cancellation")
        } catch (_: CancellationException) {
        }
    }

    @Test
    fun a_csv_row_matching_a_stored_contact_adds_every_new_number() {
        val csv = "First Name,E-mail 1 - Value,Phone 1 - Label,Phone 1 - Value,Phone 2 - Label,Phone 2 - Value,Phone 3 - Label,Phone 3 - Value\n" +
            "Ana,ana@example.com,Mobile,+1 555 0101,Home,+1 555 0102,Other,+1 555 0103\n"
        val incoming = parse_csv_contacts(csv)
        val existing = listOf(stored("c1", "Ana", email = "ana@example.com"))

        val plan = plan_contact_import(incoming, existing)

        assertTrue(plan.new_contacts.isEmpty())
        assertEquals(
            listOf("+1 555 0101", "+1 555 0102", "+1 555 0103"),
            plan.updates.single().phone_entries().map { it.value },
        )
    }

    @Test
    fun a_birthday_changed_on_the_device_replaces_the_stored_one() {
        val before = listOf(person("Lea", "lea@example.com").copy(birthday = "1990-05-01"))
        val after = listOf(person("Lea", "lea@example.com").copy(birthday = "1990-06-02"))
        val plan = plan_contact_import(
            after,
            listOf(stored("c10", "Lea", email = "lea@example.com").copy(birthday = "1990-05-01")),
            device_entry_keys(before),
            refresh_details = true,
        )
        assertTrue(plan.new_contacts.isEmpty())
        assertEquals("1990-06-02", plan.updates.single().birthday)
        assertEquals("c10", plan.updates.single().id)
    }

    @Test
    fun a_birthday_added_on_the_device_fills_the_stored_contact() {
        val before = listOf(person("Mia", "mia@example.com"))
        val after = listOf(person("Mia", "mia@example.com").copy(birthday = "--03-09"))
        val plan = plan_contact_import(
            after,
            listOf(stored("c11", "Mia", email = "mia@example.com")),
            device_entry_keys(before),
            refresh_details = true,
        )
        assertEquals("--03-09", plan.updates.single().birthday)
    }

    @Test
    fun a_birthday_edited_in_aster_survives_an_unchanged_device_sync() {
        val phone = listOf(person("Ned", "ned@example.com").copy(birthday = "1990-05-01"))
        val plan = plan_contact_import(
            phone,
            listOf(stored("c12", "Ned", email = "ned@example.com").copy(birthday = "1991-01-01")),
            device_entry_keys(phone),
            refresh_details = true,
        )
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun a_birthday_cleared_on_the_device_keeps_the_stored_one() {
        val before = listOf(person("Oto", "oto@example.com").copy(birthday = "1990-05-01"))
        val after = listOf(person("Oto", "oto@example.com"))
        val plan = plan_contact_import(
            after,
            listOf(stored("c13", "Oto", email = "oto@example.com").copy(birthday = "1990-05-01")),
            device_entry_keys(before),
            refresh_details = true,
        )
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun a_sync_without_a_details_baseline_takes_the_device_birthday_and_fills_blanks_only() {
        val phone = listOf(
            person("Pia", "pia@example.com").copy(birthday = "1990-06-02", company = "Device Co", title = "Lead"),
        )
        val legacy_baseline = device_entry_keys(phone) - DETAILS_BASELINE_MARKER
        val plan = plan_contact_import(
            phone,
            listOf(stored("c14", "Pia", email = "pia@example.com").copy(birthday = "1990-05-01", company = "Aster Co")),
            legacy_baseline,
            refresh_details = true,
        )
        val updated = plan.updates.single()
        assertEquals("1990-06-02", updated.birthday)
        assertEquals("Aster Co", updated.company)
        assertEquals("Lead", updated.title)
    }

    @Test
    fun other_details_changed_on_the_device_are_refreshed() {
        val before = listOf(person("Quin", "quin@example.com").copy(company = "Old Co", notes = "first"))
        val after = listOf(person("Quin", "quin@example.com").copy(company = "New Co", notes = "first"))
        val plan = plan_contact_import(
            after,
            listOf(stored("c15", "Quin", email = "quin@example.com").copy(company = "Old Co", notes = "edited in app")),
            device_entry_keys(before),
            refresh_details = true,
        )
        val updated = plan.updates.single()
        assertEquals("New Co", updated.company)
        assertEquals("edited in app", updated.notes)
    }

    @Test
    fun a_changed_birthday_and_a_new_phone_arrive_in_one_update() {
        val before = listOf(person("Rae", "rae@example.com").copy(birthday = "1990-05-01"))
        val after = listOf(
            person("Rae", "rae@example.com").copy(birthday = "1990-06-02").with_typed_fields(
                emails = listOf(ContactEntry("rae@example.com", ContactEntry.TYPE_HOME)),
                phones = listOf(ContactEntry("+1 555 0500", ContactEntry.TYPE_MOBILE)),
                addresses = emptyList(),
            ),
        )
        val plan = plan_contact_import(
            after,
            listOf(stored("c16", "Rae", email = "rae@example.com").copy(birthday = "1990-05-01")),
            device_entry_keys(before),
            refresh_details = true,
        )
        val updated = plan.updates.single()
        assertEquals("1990-06-02", updated.birthday)
        assertEquals(listOf("+1 555 0500"), updated.phone_entries().map { it.value })
    }

    @Test
    fun a_file_import_leaves_stored_details_alone() {
        val parsed = listOf(person("Sol", "sol@example.com").copy(birthday = "1990-06-02"))
        val plan = plan_contact_import(
            parsed,
            listOf(stored("c17", "Sol", email = "sol@example.com").copy(birthday = "1990-05-01")),
        )
        assertTrue(plan.updates.isEmpty())
    }
    @Test
    fun a_contact_deleted_in_aster_is_not_uploaded_again_after_trash_is_emptied() {
        val deleted = person("Ana", "ana@example.com")
        val phone = listOf(person("Ana", "ana@example.com"), person("Dee", "dee@example.com"))
        val plan = plan_contact_import(
            phone,
            existing = emptyList(),
            tombstones = deletion_tombstone_keys(listOf(deleted)).toSet(),
        )
        assertEquals(listOf("Dee"), plan.new_contacts.map { it.name })
        assertEquals(1, plan.deleted_in_aster)
    }

    @Test
    fun a_name_only_tombstone_blocks_an_emailless_device_copy() {
        val tombstones = deletion_tombstone_keys(listOf(person("Ben"))).toSet()
        val plan = plan_contact_import(listOf(person("ben ")), emptyList(), tombstones = tombstones)
        assertTrue(plan.new_contacts.isEmpty())
    }

    @Test
    fun a_shared_name_with_a_new_email_is_still_imported() {
        val tombstones = deletion_tombstone_keys(listOf(person("Ana", "ana@example.com"))).toSet()
        val plan = plan_contact_import(listOf(person("Ana", "ana.new@example.com")), emptyList(), tombstones = tombstones)
        assertEquals(1, plan.new_contacts.size)
    }

    @Test
    fun a_device_contact_seen_last_sync_and_gone_from_aster_is_not_uploaded() {
        val previous = listOf(person("Ana", "ana@example.com"), person("Ben"))
        val phone = previous + person("Cy", "cy@example.com")
        val plan = plan_contact_import(
            phone,
            existing = emptyList(),
            known_identities = device_identity_keys(previous),
        )
        assertEquals(listOf("Cy"), plan.new_contacts.map { it.name })
        assertEquals(2, plan.deleted_in_aster)
    }

    @Test
    fun first_sync_without_history_imports_everything() {
        val phone = listOf(person("Ana", "ana@example.com"), person("Ben"))
        val plan = plan_contact_import(phone, emptyList(), previously_seen = null)
        assertEquals(2, plan.new_contacts.size)
        assertEquals(0, plan.deleted_in_aster)
    }

    @Test
    fun an_active_match_still_merges_new_details_despite_a_tombstone() {
        val tombstones = deletion_tombstone_keys(listOf(person("Ana", "ana@example.com"))).toSet()
        val phone = listOf(
            person("Ana", "ana@example.com").with_typed_fields(
                emails = listOf(ContactEntry("ana@example.com", ContactEntry.TYPE_HOME)),
                phones = listOf(ContactEntry("+1 555 0100", ContactEntry.TYPE_MOBILE)),
                addresses = emptyList(),
            ),
        )
        val plan = plan_contact_import(
            phone,
            listOf(stored("c1", "Ana", email = "ana@example.com")),
            tombstones = tombstones,
        )
        assertTrue(plan.new_contacts.isEmpty())
        assertEquals(0, plan.deleted_in_aster)
        assertEquals(listOf("+1 555 0100"), plan.updates.single().phone_entries().map { it.value })
    }

    @Test
    fun a_failed_upload_is_retried_on_the_next_sync() = runTest {
        val phone = listOf(person("Ana", "ana@example.com"), person("Ben", "ben@example.com"))
        val result = upload_device_contacts(
            phone,
            create = { contact ->
                if (contact.name == "Ben") Result.failure<Unit>(IllegalStateException("offline")) else Result.success(Unit)
            },
        )
        val reconciled = phone.filterNot { it in result.unsent.toSet() }
        val next = plan_contact_import(phone, emptyList(), known_identities = device_identity_keys(reconciled))
        assertEquals(listOf("Ben"), next.new_contacts.map { it.name })
    }

    @Test
    fun contacts_cut_off_by_the_plan_limit_stay_pending() = runTest {
        val phone = listOf(person("A", "a@example.com"), person("B", "b@example.com"), person("C", "c@example.com"))
        val result = upload_device_contacts(
            phone,
            create = { contact ->
                if (contact.name == "A") Result.success(Unit) else Result.failure<Unit>(ApiError.PlanLimitExceeded("limit", null))
            },
        )
        assertTrue(result.limit_reached)
        assertEquals(listOf("B", "C"), result.unsent.map { (it as Contact).name })
    }

    @Test
    fun tombstones_keep_the_newest_entries_and_drop_restored_ones() {
        val merged = merge_tombstones(listOf("a", "b", "c"), listOf("d", "a"), removed = setOf("b"), cap = 3)
        assertEquals(listOf("c", "d", "a"), merged)
    }

    @Test
    fun `same named contacts without an email are both imported when the phones differ`() {
        val incoming = listOf(
            Contact(id = "", name = "John Smith", email = "", phone = "555 0100"),
            Contact(id = "", name = "John Smith", email = "", phone = "555 0199"),
        )

        assertEquals(2, plan_contact_import(incoming, emptyList()).new_contacts.size)
    }

    @Test
    fun `importing same named contacts again leaves each phone on its own contact`() {
        val stored = listOf(
            Contact(id = "c_1", name = "John Smith", email = "", phone = "555 0100"),
            Contact(id = "c_2", name = "John Smith", email = "", phone = "555 0199"),
        )

        val plan = plan_contact_import(stored.map { it.copy(id = "") }, stored)

        assertTrue(plan.new_contacts.isEmpty())
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun `a phone is kept when a same named entry without one comes first`() {
        val incoming = listOf(
            Contact(id = "", name = "John Smith", email = ""),
            Contact(id = "", name = "John Smith", email = "", phone = "555 0100"),
        )

        assertEquals(listOf("555 0100"), plan_contact_import(incoming, emptyList()).new_contacts.map { it.phone })
    }

    @Test
    fun `a second same named person is not merged into the stored one`() {
        val stored = listOf(Contact(id = "c_1", name = "John Smith", email = "", phone = "555 0100"))
        val incoming = listOf(
            Contact(id = "", name = "John Smith", email = "", phone = "555 0100"),
            Contact(id = "", name = "John Smith", email = "", phone = "555 0199"),
        )

        val plan = plan_contact_import(incoming, stored)

        assertEquals(listOf("555 0199"), plan.new_contacts.map { it.phone })
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun `a same named entry with other details is still imported`() {
        val incoming = listOf(
            Contact(id = "", name = "John Smith", email = "", phone = "555 0100"),
            Contact(id = "", name = "John Smith", email = "", company = "Aster"),
        )

        assertEquals(2, plan_contact_import(incoming, emptyList()).new_contacts.size)
    }

    @Test
    fun `a same named entry without a phone is not imported twice`() {
        val incoming = listOf(
            Contact(id = "", name = "John Smith", email = "", phone = "555 0100"),
            Contact(id = "", name = "John Smith", email = ""),
        )

        assertEquals(1, plan_contact_import(incoming, emptyList()).new_contacts.size)
    }
}
