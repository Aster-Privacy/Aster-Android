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

import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.api.contacts.ContactItem
import org.astermail.android.api.contacts.ContactPhotoRecord
import org.astermail.android.api.contacts.ImportContactsResponse
import org.astermail.android.api.contacts.ContactsApi
import org.astermail.android.api.contacts.ContactsCountResponse
import org.astermail.android.api.contacts.CreateContactResponse
import org.astermail.android.api.contacts.DeleteContactResponse
import org.astermail.android.api.contacts.ListContactsResponse
import org.astermail.android.api.contacts.SearchContactsResponse
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.ContactEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ContactsRepositoryTest {

    private lateinit var contacts_api: ContactsApi
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var repo: ContactsRepository

    private val test_passphrase = "test-passphrase-for-contacts".toByteArray(Charsets.UTF_8)

    @Before
    fun setup() {
        contacts_api = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        every { session_key_store.get_passphrase() } answers { test_passphrase.copyOf() }
        every { session_key_store.get_storage_kdf_version() } returns null
        every { session_key_store.get_data_kek() } answers { derive_test_key() }
        every { session_key_store.get_decrypt_keks() } returns emptyList()
        every { session_key_store.get_identity_key() } returns null
        repo = ContactsRepository(contacts_api, session_key_store)
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
    }

    private fun derive_test_key(): ByteArray {
        val salt_prefix = "aster-hkdf-salt-v1:"
        val prefix = salt_prefix.toByteArray(Charsets.UTF_8)
        val passphrase = test_passphrase.copyOf()
        val salt_input = ByteArray(prefix.size + passphrase.size)
        System.arraycopy(prefix, 0, salt_input, 0, prefix.size)
        System.arraycopy(passphrase, 0, salt_input, prefix.size, passphrase.size)
        val salt = MessageDigest.getInstance("SHA-256").digest(salt_input)

        val info = "aster-storage-encryption-key-v1".toByteArray(Charsets.UTF_8)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(passphrase)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        mac.update(1.toByte())
        val okm = mac.doFinal()
        return okm.copyOf(32)
    }

    private fun encrypt_contact_json(json: String): Pair<String, String> {
        val key = derive_test_key()
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        val encoded_data = android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP)
        val encoded_nonce = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP)
        return Pair(encoded_data, encoded_nonce)
    }

    @Test
    fun account_records_check_the_contact_id_and_owner() = runTest {
        every { session_key_store.get_user_id() } returns "owner"
        val row = contact_record("aster-field-v2|kind=contact|field=data|record=owner/c1")
        coEvery { contacts_api.get_contact("c1") } returns row
        assertEquals("Alice Smith", repo.fetch_contact("c1").getOrThrow().name)
        coEvery { contacts_api.get_contact("c2") } returns row.copy(id = "c2")
        assertTrue(repo.fetch_contact("c2").isFailure)
        every { session_key_store.get_user_id() } returns "other"
        assertTrue(repo.fetch_contact("c1").isFailure)
    }

    @Test
    fun resealed_contacts_check_the_frame() = runTest {
        every { session_key_store.get_user_id() } returns "owner"
        val aad = "aster-resealed-field-v2:ASTERR02"
        val row = contact_record(aad, "ASTERR02")
        coEvery { contacts_api.get_contact("c1") } returns row
        assertEquals("Alice Smith", repo.fetch_contact("c1").getOrThrow().name)
        coEvery { contacts_api.get_contact("c1") } returns contact_record(aad)
        assertTrue(repo.fetch_contact("c1").isFailure)
        coEvery { contacts_api.get_contact("c1") } returns contact_record("wrong", "ASTERR02")
        assertTrue(repo.fetch_contact("c1").isFailure)
    }

    private fun contact_record(aad: String, prefix: String = ""): ContactItem {
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val text = """{"first_name":"Alice","last_name":"Smith","emails":["a@example.org"]}"""
        val data = org.astermail.android.crypto.AesGcm.encrypt(derive_test_key(), iv, text.toByteArray(), aad.toByteArray())
        val encoder = java.util.Base64.getEncoder()
        return ContactItem(
            id = "c1",
            encrypted_data = encoder.encodeToString(prefix.toByteArray() + data),
            data_nonce = encoder.encodeToString(iv),
        )
    }

    private fun fake_encrypted_contact_item(
        id: String,
        first_name: String = "Alice",
        last_name: String = "Smith",
        email: String = "alice@astermail.org",
    ): ContactItem {
        val json = """{"first_name":"$first_name","last_name":"$last_name","emails":["$email"],"is_favorite":false}"""
        val (encrypted_data, data_nonce) = encrypt_contact_json(json)
        return ContactItem(
            id = id,
            encrypted_data = encrypted_data,
            data_nonce = data_nonce,
        )
    }

    private fun record_decode_threads(): MutableList<String> {
        val threads = Collections.synchronizedList(mutableListOf<String>())
        every { Base64.decode(any<String>(), any()) } answers {
            threads.add(Thread.currentThread().name)
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        return threads
    }

    private fun decrypt_dispatcher() =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, DECRYPT_THREAD) }.asCoroutineDispatcher()

    @Test
    fun `fetch_contacts decrypts on the background dispatcher`() = runTest {
        val items = listOf(
            fake_encrypted_contact_item("c_1", "Alice", "Smith", "alice@astermail.org"),
            fake_encrypted_contact_item("c_2", "Bob", "Jones", "bob@astermail.org"),
        )
        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = items, has_more = false, next_cursor = null)
        val threads = record_decode_threads()

        decrypt_dispatcher().use { dispatcher ->
            repo.default_dispatcher = dispatcher
            val contacts = repo.fetch_contacts().getOrThrow()

            assertEquals(listOf("Alice Smith", "Bob Jones"), contacts.map { it.name })
            assertEquals(listOf("c_1", "c_2"), contacts.map { it.id })
        }
        assertEquals(4, threads.size)
        assertTrue(threads.all { it == DECRYPT_THREAD })
    }

    @Test
    fun `search_contacts decrypts on the background dispatcher`() = runTest {
        val items = listOf(fake_encrypted_contact_item("c_7", "Carol", "White", "carol@astermail.org"))
        coEvery { contacts_api.search_contacts(any(), any(), any()) } returns SearchContactsResponse(items = items)
        val threads = record_decode_threads()

        decrypt_dispatcher().use { dispatcher ->
            repo.default_dispatcher = dispatcher
            val contacts = repo.search_contacts("carol").getOrThrow()

            assertEquals(listOf("Carol White"), contacts.map { it.name })
        }
        assertEquals(2, threads.size)
        assertTrue(threads.all { it == DECRYPT_THREAD })
    }

    @Test
    fun `fetch_contact decrypts on the background dispatcher`() = runTest {
        coEvery { contacts_api.get_contact("c_42") } returns
            fake_encrypted_contact_item("c_42", "Diana", "Prince", "diana@astermail.org")
        val threads = record_decode_threads()

        decrypt_dispatcher().use { dispatcher ->
            repo.default_dispatcher = dispatcher
            val contact = repo.fetch_contact("c_42").getOrThrow()

            assertEquals("Diana Prince", contact.name)
        }
        assertEquals(2, threads.size)
        assertTrue(threads.all { it == DECRYPT_THREAD })
    }

    @Test
    fun `fetch_contacts does not decrypt on the calling thread`() = runTest {
        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = listOf(fake_encrypted_contact_item("c_1")), has_more = false, next_cursor = null)
        val threads = record_decode_threads()
        val caller = Thread.currentThread().name

        val contacts = repo.fetch_contacts().getOrThrow()

        assertEquals(listOf("Alice Smith"), contacts.map { it.name })
        assertEquals(2, threads.size)
        assertFalse(threads.any { it == caller })
    }

    @Test
    fun `fetch_contacts returns decrypted contacts`() = runTest {
        val items = listOf(
            fake_encrypted_contact_item("c_1", "Alice", "Smith", "alice@astermail.org"),
            fake_encrypted_contact_item("c_2", "Bob", "Jones", "bob@astermail.org"),
        )
        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = items, has_more = false, next_cursor = null)

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)

        val contacts = result.getOrThrow()
        assertEquals(2, contacts.size)
        assertEquals("c_1", contacts[0].id)
        assertEquals("Alice Smith", contacts[0].name)
        assertEquals("alice@astermail.org", contacts[0].email)
        assertEquals("c_2", contacts[1].id)
        assertEquals("Bob Jones", contacts[1].name)
    }

    @Test
    fun `fetch_contacts with empty response returns empty list`() = runTest {
        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = emptyList(), has_more = false, next_cursor = null)

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun `fetch_contacts api error propagates`() = runTest {
        coEvery { contacts_api.list_contacts(any(), any()) } throws
            RuntimeException("connection refused")

        val result = repo.fetch_contacts()
        assertTrue(result.isFailure)
        assertEquals("connection refused", result.exceptionOrNull()?.message)
    }

    @Test
    fun `fetch_contacts pages through multiple results`() = runTest {
        val page1_items = listOf(fake_encrypted_contact_item("c_1"))
        val page2_items = listOf(fake_encrypted_contact_item("c_2"))

        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = page1_items, has_more = true, next_cursor = "cursor_1")
        coEvery { contacts_api.list_contacts(limit = 100, cursor = "cursor_1") } returns
            ListContactsResponse(items = page2_items, has_more = false, next_cursor = null)

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().size)
        coVerify(exactly = 2) { contacts_api.list_contacts(any(), any()) }
    }

    @Test
    fun `fetch_contacts keeps earlier pages when a later page fails`() = runTest {
        val page1_items = listOf(fake_encrypted_contact_item("c_1"))

        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = page1_items, has_more = true, next_cursor = "cursor_1")
        coEvery { contacts_api.list_contacts(limit = 100, cursor = "cursor_1") } throws
            RuntimeException("invalid cursor timestamp")

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().size)
        assertEquals("c_1", result.getOrThrow()[0].id)
    }

    @Test
    fun `fetch_contacts stops when the server repeats a cursor`() = runTest {
        coEvery { contacts_api.list_contacts(limit = 100, cursor = any()) } returns
            ListContactsResponse(
                items = listOf(fake_encrypted_contact_item("c_1")),
                has_more = true,
                next_cursor = "cursor_1",
            )

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)
        coVerify(exactly = 2) { contacts_api.list_contacts(any(), any()) }
    }

    @Test
    fun `fetch_contacts skips items with null encrypted_data`() = runTest {
        val valid_item = fake_encrypted_contact_item("c_1")
        val null_item = ContactItem(id = "c_2", encrypted_data = null, data_nonce = null)

        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = listOf(valid_item, null_item), has_more = false, next_cursor = null)

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().size)
        assertEquals("c_1", result.getOrThrow()[0].id)
    }

    @Test
    fun `fetch_contact by id returns decrypted contact`() = runTest {
        val item = fake_encrypted_contact_item("c_42", "Diana", "Prince", "diana@astermail.org")
        coEvery { contacts_api.get_contact("c_42") } returns item

        val result = repo.fetch_contact("c_42")
        assertTrue(result.isSuccess)

        val contact = result.getOrThrow()
        assertEquals("c_42", contact.id)
        assertEquals("Diana Prince", contact.name)
        assertEquals("diana@astermail.org", contact.email)
    }

    @Test
    fun `fetch_contact with undecryptable data fails`() = runTest {
        val item = ContactItem(
            id = "c_bad",
            encrypted_data = "not-valid-base64-ciphertext",
            data_nonce = "not-valid-nonce",
        )
        coEvery { contacts_api.get_contact("c_bad") } returns item

        val result = repo.fetch_contact("c_bad")
        assertTrue(result.isFailure)
    }

    @Test
    fun `fetch_contact with null encrypted_data fails`() = runTest {
        val item = ContactItem(id = "c_null", encrypted_data = null, data_nonce = null)
        coEvery { contacts_api.get_contact("c_null") } returns item

        val result = repo.fetch_contact("c_null")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("decrypt") == true)
    }

    @Test
    fun `get_count returns count from api`() = runTest {
        coEvery { contacts_api.get_contacts_count() } returns ContactsCountResponse(count = 42)

        val result = repo.get_count()
        assertTrue(result.isSuccess)
        assertEquals(42, result.getOrThrow())
    }

    @Test
    fun `get_count propagates api error`() = runTest {
        coEvery { contacts_api.get_contacts_count() } throws RuntimeException("forbidden")

        val result = repo.get_count()
        assertTrue(result.isFailure)
        assertEquals("forbidden", result.exceptionOrNull()?.message)
    }

    @Test
    fun `create_contact calls api with encrypted data`() = runTest {
        coEvery { contacts_api.create_contact(any()) } returns
            CreateContactResponse(id = "c_new", success = true)

        val contact = Contact(
            id = "",
            name = "New Person",
            email = "new@astermail.org",
        )

        val result = repo.create_contact(contact)
        assertTrue(result.isSuccess)
        assertEquals("c_new", result.getOrThrow().id)
        assertTrue(result.getOrThrow().success)

        coVerify { contacts_api.create_contact(match {
            it.encrypted_data.isNotBlank() && it.data_nonce.isNotBlank() && it.contact_token.isNotBlank()
        }) }
    }

    @Test
    fun `create_contact gives same named contacts without an email distinct tokens per phone`() = runTest {
        val requests = mutableListOf<org.astermail.android.api.contacts.CreateContactRequest>()
        coEvery { contacts_api.create_contact(capture(requests)) } returns
            CreateContactResponse(id = "c_new", success = true)

        for (phone in listOf("555 0100", "555 0199")) {
            assertTrue(repo.create_contact(Contact(id = "", name = "John Smith", email = "", phone = phone)).isSuccess)
        }

        assertEquals(2, requests.map { it.contact_token }.distinct().size)
    }

    @Test
    fun `create_contact uses the work phone when it is the only number without an email`() = runTest {
        val requests = mutableListOf<org.astermail.android.api.contacts.CreateContactRequest>()
        coEvery { contacts_api.create_contact(capture(requests)) } returns
            CreateContactResponse(id = "c_new", success = true)

        for (number in listOf("555 0100", "555 0199")) {
            val contact = Contact(id = "", name = "John Smith", email = "", work_phone = number)
            assertTrue(repo.create_contact(contact).isSuccess)
        }

        assertEquals(2, requests.map { it.contact_token }.distinct().size)
    }

    @Test
    fun `update_contact does not restore addresses when every email is cleared`() = runTest {
        val raw = """{"first_name":"Bob","emails":["bob@example.org","bob@example.net"],""" +
            """"email_entries":[{"value":"bob@example.org","type":"other"},{"value":"bob@example.net","type":"other"}]}"""
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_4"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        assertTrue(repo.update_contact("c_4", Contact(id = "c_4", name = "Bob", email = "", raw_json = raw)).isSuccess)

        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        assertEquals(0, json.getJSONArray("emails").length())
        assertTrue(!json.has("email_entries"))
    }

    @Test
    fun `update_contact does not restore a removed work address`() = runTest {
        val raw = """{"first_name":"Bob","emails":["bob@example.org","bob@example.net"],""" +
            """"email_entries":[{"value":"bob@example.org","type":"other"},{"value":"bob@example.net","type":"work"}]}"""
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_5"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        val contact = Contact(id = "c_5", name = "Bob", email = "bob@example.org", raw_json = raw)
        assertTrue(repo.update_contact("c_5", contact).isSuccess)

        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        assertEquals(1, json.getJSONArray("emails").length())
        assertEquals(1, json.getJSONArray("email_entries").length())
    }

    @Test
    fun `update_contact keeps a further work typed address when nothing changed`() = runTest {
        val raw = """{"first_name":"Bob","emails":["bob@example.org","bob@example.net","bob@corp.example"],""" +
            """"email_entries":[{"value":"bob@example.org","type":"other"},{"value":"bob@example.net","type":"other"},""" +
            """{"value":"bob@corp.example","type":"work"}]}"""
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_6"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        val contact = Contact(
            id = "c_6",
            name = "Bob",
            email = "bob@example.org",
            work_email = "bob@example.net",
            raw_json = raw,
        )
        assertTrue(repo.update_contact("c_6", contact).isSuccess)

        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        val emails = json.getJSONArray("emails")
        assertEquals(
            listOf("bob@example.org", "bob@example.net", "bob@corp.example"),
            List(emails.length()) { emails.getString(it) },
        )
    }

    private suspend fun tokens_for(vararg contacts: Contact): List<String> {
        val requests = mutableListOf<org.astermail.android.api.contacts.CreateContactRequest>()
        coEvery { contacts_api.create_contact(capture(requests)) } returns
            CreateContactResponse(id = "c_new", success = true)
        for (contact in contacts) assertTrue(repo.create_contact(contact).isSuccess)
        return requests.map { it.contact_token }
    }

    @Test
    fun `create_contact identifies a contact with only a work number by that number`() = runTest {
        val tokens = tokens_for(
            Contact(id = "", name = "", email = "", work_phone = "555 0101"),
            Contact(id = "", name = "", email = "", work_phone = "555 0102"),
            Contact(id = "", name = "", email = "", phone = "555 0101"),
        )

        assertEquals(2, tokens.distinct().size)
        assertEquals(tokens[0], tokens[2])
    }

    @Test
    fun `create_contact identifies a contact by every email address`() = runTest {
        fun with_third(third: String) = Contact(id = "", name = "John Smith", email = "a@example.com").with_typed_fields(
            emails = listOf("a@example.com", "b@example.com", third).map { ContactEntry(it, ContactEntry.TYPE_HOME) },
            phones = emptyList(),
            addresses = emptyList(),
        )

        val tokens = tokens_for(with_third("c@example.com"), with_third("d@example.com"))

        assertEquals(2, tokens.distinct().size)
    }

    @Test
    fun `create_contact propagates api error`() = runTest {
        coEvery { contacts_api.create_contact(any()) } throws RuntimeException("conflict")

        val contact = Contact(id = "", name = "Test", email = "test@astermail.org")
        val result = repo.create_contact(contact)
        assertTrue(result.isFailure)
        assertEquals("conflict", result.exceptionOrNull()?.message)
    }

    @Test
    fun `create_contact fails without a storage key`() = runTest {
        every { session_key_store.get_passphrase() } returns null
        every { session_key_store.get_data_kek() } returns null
        coEvery { contacts_api.create_contact(any()) } returns
            CreateContactResponse(id = "c_new", success = true)

        val contact = Contact(id = "", name = "Test", email = "test@astermail.org")
        val result = repo.create_contact(contact)
        assertTrue(result.isFailure)
    }

    @Test
    fun `update_contact calls api with encrypted data`() = runTest {
        coEvery { contacts_api.update_contact(eq("c_1"), any()) } returns org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        val contact = Contact(
            id = "c_1",
            name = "Updated Name",
            email = "updated@astermail.org",
        )

        val result = repo.update_contact("c_1", contact)
        assertTrue(result.isSuccess)

        coVerify { contacts_api.update_contact(eq("c_1"), match {
            it.encrypted_data.isNotBlank() && it.data_nonce.isNotBlank()
        }) }
    }

    private fun decrypt_request_json(data: String, nonce: String): org.json.JSONObject {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(derive_test_key(), "AES"),
            GCMParameterSpec(128, java.util.Base64.getDecoder().decode(nonce)),
        )
        val plain = cipher.doFinal(java.util.Base64.getDecoder().decode(data))
        return org.json.JSONObject(String(plain, Charsets.UTF_8))
    }

    @Test
    fun `update_contact keeps typed entries in step with primary email and phone`() = runTest {
        val raw = """{"first_name":"Alice","last_name":"Webster",""" +
            """"emails":["alice@example.com","alice@corp.example"],""" +
            """"email_entries":[{"value":"alice@example.com","type":"other"},{"value":"alice@corp.example","type":"work"}],""" +
            """"phone":"(555) 123-4567",""" +
            """"phone_entries":[{"value":"(555) 123-4567","type":"mobile"},{"value":"(555) 000-1111","type":"work"}]}"""
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_1"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        val contact = Contact(
            id = "c_1",
            name = "Alice Webster",
            email = "alice@work.example",
            work_email = "alice@corp.example",
            phone = "(555) 999-8888",
            work_phone = "(555) 000-1111",
            raw_json = raw,
        )
        assertTrue(repo.update_contact("c_1", contact).isSuccess)

        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        val emails = json.getJSONArray("email_entries")
        assertEquals(2, emails.length())
        assertEquals("alice@work.example", emails.getJSONObject(0).getString("value"))
        assertEquals("other", emails.getJSONObject(0).getString("type"))
        assertEquals("alice@corp.example", emails.getJSONObject(1).getString("value"))
        val phones = json.getJSONArray("phone_entries")
        assertEquals("(555) 999-8888", phones.getJSONObject(0).getString("value"))
        assertEquals("(555) 000-1111", phones.getJSONObject(1).getString("value"))

        val card = org.astermail.android.contacts.sync.contact_card_from_json_object(json)
        assertEquals("alice@work.example", card.emails.first().value)
        assertEquals("(555) 999-8888", card.phones.first().value)
    }

    private fun encrypted_item(id: String, json: String): ContactItem {
        val (data, nonce) = encrypt_contact_json(json)
        return ContactItem(id = id, encrypted_data = data, data_nonce = nonce)
    }

    private suspend fun saved_json(contact: Contact): org.json.JSONObject {
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq(contact.id), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)
        assertTrue(repo.update_contact(contact.id, contact).isSuccess)
        return decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
    }

    @Test
    fun `update_contact keeps pronouns saved by another client`() = runTest {
        coEvery { contacts_api.get_contact("c_pro") } returns
            encrypted_item("c_pro", """{"first_name":"Alice","pronouns":"they/them"}""")
        val contact = repo.fetch_contact("c_pro").getOrThrow()
        assertEquals("they/them", contact.pronouns)
        assertEquals("they/them", saved_json(contact.copy(company = "Acme")).getString("pronouns"))
    }

    @Test
    fun `update_contact changes and clears pronouns`() = runTest {
        val contact = Contact(id = "c_pro", name = "Alice", email = "", raw_json = """{"first_name":"Alice","pronouns":"she/her"}""")
        assertEquals("they/them", saved_json(contact.copy(pronouns = "they/them")).getString("pronouns"))
        assertFalse(saved_json(contact.copy(pronouns = "")).has("pronouns"))
    }

    @Test
    fun `fetch_contact reads missing or malformed pronouns as empty`() = runTest {
        for (raw in listOf("""{"first_name":"Alice"}""", """{"first_name":"Alice","pronouns":null}""", """{"first_name":"Alice","pronouns":7}""")) {
            coEvery { contacts_api.get_contact("c_pro") } returns encrypted_item("c_pro", raw)
            assertEquals("", repo.fetch_contact("c_pro").getOrThrow().pronouns)
        }
    }

    @Test
    fun `pronouns travel only inside the ciphertext`() = runTest {
        val captured = slot<org.astermail.android.api.contacts.CreateContactRequest>()
        coEvery { contacts_api.create_contact(capture(captured)) } returns CreateContactResponse(id = "c_new", success = true)
        assertTrue(repo.create_contact(Contact(id = "", name = "Alice", email = "", pronouns = "they/them")).isSuccess)
        assertFalse(captured.captured.toString().contains("they/them"))
        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        assertEquals("they/them", json.getString("pronouns"))
    }

    @Test
    fun `update_contact removes the primary typed entry when the primary email is cleared`() = runTest {
        val raw = """{"first_name":"Bob","emails":["bob@example.org"],""" +
            """"email_entries":[{"value":"bob@example.org","type":"other"}]}"""
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_2"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        assertTrue(repo.update_contact("c_2", Contact(id = "c_2", name = "Bob", email = "", raw_json = raw)).isSuccess)

        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        assertTrue(!json.has("email_entries"))
        assertEquals(0, json.getJSONArray("emails").length())
    }

    @Test
    fun `update_contact repairs a typed entry that drifted from the primary email`() = runTest {
        val raw = """{"first_name":"Alice","emails":["alice@work.example"],""" +
            """"email_entries":[{"value":"alice@example.com","type":"other"}]}"""
        val captured = slot<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_3"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)

        assertTrue(
            repo.update_contact("c_3", Contact(id = "c_3", name = "Alice", email = "alice@new.example", raw_json = raw))
                .isSuccess,
        )

        val json = decrypt_request_json(captured.captured.encrypted_data, captured.captured.data_nonce)
        val entries = json.getJSONArray("email_entries")
        assertEquals(1, entries.length())
        assertEquals("alice@new.example", entries.getJSONObject(0).getString("value"))
    }

    @Test
    fun `update_contact propagates api error`() = runTest {
        coEvery { contacts_api.update_contact(eq("c_1"), any()) } throws
            RuntimeException("not found")

        val contact = Contact(id = "c_1", name = "Test", email = "test@astermail.org")
        val result = repo.update_contact("c_1", contact)
        assertTrue(result.isFailure)
        assertEquals("not found", result.exceptionOrNull()?.message)
    }

    @Test
    fun `delete_contact success returns response`() = runTest {
        coEvery { contacts_api.delete_contact("c_1") } returns
            DeleteContactResponse(success = true, deleted_count = 1)

        val result = repo.delete_contact("c_1")
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().success)
        assertEquals(1, result.getOrThrow().deleted_count)

        coVerify { contacts_api.delete_contact("c_1") }
    }

    @Test
    fun `delete_contact failure propagates error`() = runTest {
        coEvery { contacts_api.delete_contact("c_1") } throws
            RuntimeException("server error")

        val result = repo.delete_contact("c_1")
        assertTrue(result.isFailure)
        assertEquals("server error", result.exceptionOrNull()?.message)
    }

    @Test
    fun `fetch_contacts decrypts contact with all fields`() = runTest {
        val json = """{
            "first_name": "Alice",
            "last_name": "Smith",
            "emails": ["alice@astermail.org", "alice.work@company.com"],
            "phone": "+1 555 0100",
            "company": "Aster Labs",
            "job_title": "Engineer",
            "birthday": "1990-01-15",
            "address": {"street": "123 Main St", "city": "Portland", "state": "OR", "postal_code": "97201", "country": "USA"},
            "social_links": {"website": "https://alice.dev", "twitter": "@alice", "linkedin": "alice-smith"},
            "notes": "Met at conference",
            "is_favorite": true
        }""".trimIndent()

        val (encrypted_data, data_nonce) = encrypt_contact_json(json)
        val item = ContactItem(id = "c_full", encrypted_data = encrypted_data, data_nonce = data_nonce)

        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = listOf(item), has_more = false, next_cursor = null)

        val result = repo.fetch_contacts()
        assertTrue(result.isSuccess)

        val contact = result.getOrThrow()[0]
        assertEquals("c_full", contact.id)
        assertEquals("Alice Smith", contact.name)
        assertEquals("alice@astermail.org", contact.email)
        assertEquals("alice.work@company.com", contact.work_email)
        assertEquals("+1 555 0100", contact.phone)
        assertEquals("Aster Labs", contact.company)
        assertEquals("Engineer", contact.title)
        assertEquals("1990-01-15", contact.birthday)
        assertEquals("123 Main St", contact.address)
        assertEquals("Portland", contact.city)
        assertEquals("OR", contact.region)
        assertEquals("97201", contact.postal_code)
        assertEquals("USA", contact.country)
        assertEquals("https://alice.dev", contact.website)
        assertEquals("@alice", contact.twitter)
        assertEquals("alice-smith", contact.linkedin)
        assertEquals("Met at conference", contact.notes)
        assertTrue(contact.is_favorite)
    }

    @Test
    fun `fetch_contacts contact with only email in name falls back`() = runTest {
        val json = """{"first_name":"","last_name":"","emails":["only@astermail.org"],"is_favorite":false}"""
        val (encrypted_data, data_nonce) = encrypt_contact_json(json)
        val item = ContactItem(id = "c_email_only", encrypted_data = encrypted_data, data_nonce = data_nonce)

        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns
            ListContactsResponse(items = listOf(item), has_more = false, next_cursor = null)

        val result = repo.fetch_contacts()
        val contact = result.getOrThrow()[0]
        assertEquals("only@astermail.org", contact.name)
        assertEquals("only@astermail.org", contact.email)
    }

    @Test
    fun `import_contacts sends contacts in chunks and sums the results`() = runTest {
        val sizes = mutableListOf<Int>()
        coEvery { contacts_api.import_contacts(any()) } answers {
            val request = firstArg<org.astermail.android.api.contacts.ImportContactsRequest>()
            sizes.add(request.contacts.size)
            ImportContactsResponse(imported = request.contacts.size.toLong() - 1, updated = 1, skipped = 0)
        }
        val contacts = (1..201).map { Contact(id = "", name = "Person $it", email = "p$it@astermail.org") }
        val progress = mutableListOf<Pair<Int, Int>>()

        val summary = repo.import_contacts(contacts) { done, total -> progress.add(done to total) }

        assertEquals(listOf(100, 100, 1), sizes)
        assertEquals(listOf(0 to 201, 100 to 201, 200 to 201, 201 to 201), progress)
        assertEquals(198L, summary.imported)
        assertEquals(3L, summary.updated)
        assertEquals(0, summary.failed)
        assertFalse(summary.limit_reached)
        coVerify(exactly = 3) { contacts_api.import_contacts(match { r ->
            r.contacts.all { it.encrypted_data.isNotBlank() && it.data_nonce.isNotBlank() && it.contact_token.isNotBlank() }
        }) }
    }

    @Test
    fun `import_contacts stops at the contact limit`() = runTest {
        coEvery { contacts_api.import_contacts(any()) } returns
            ImportContactsResponse(imported = 10, updated = 0, skipped = 0, errors = listOf("Contact limit reached at index 10"))
        val contacts = (1..900).map { Contact(id = "", name = "Person $it", email = "p$it@astermail.org") }

        val summary = repo.import_contacts(contacts)

        assertEquals(10L, summary.imported)
        assertTrue(summary.limit_reached)
        coVerify(exactly = 1) { contacts_api.import_contacts(any()) }
    }

    @Test
    fun `import_contacts retries a rate limited chunk`() = runTest {
        var calls = 0
        coEvery { contacts_api.import_contacts(any()) } answers {
            calls += 1
            if (calls == 1) throw ApiError.RateLimited() else ImportContactsResponse(imported = 2)
        }
        val contacts = listOf(
            Contact(id = "", name = "A", email = "a@astermail.org"),
            Contact(id = "", name = "B", email = "b@astermail.org"),
        )

        val summary = repo.import_contacts(contacts)

        assertEquals(2, calls)
        assertEquals(2L, summary.imported)
        assertEquals(0, summary.failed)
    }

    @Test
    fun `import_contacts reports a failed chunk without stopping`() = runTest {
        var calls = 0
        coEvery { contacts_api.import_contacts(any()) } answers {
            calls += 1
            if (calls == 1) throw ApiError.NotFoundError else ImportContactsResponse(imported = 1)
        }
        val contacts = (1..101).map { Contact(id = "", name = "Person $it", email = "p$it@astermail.org") }

        val summary = repo.import_contacts(contacts)

        assertEquals(2, calls)
        assertEquals(1L, summary.imported)
        assertEquals(100, summary.failed)
        assertTrue(summary.last_failure is ApiError.NotFoundError)
    }

    private val relation_raw = """{"first_name":"Relation","last_name":"Android Sync","emails":["r@example.com"],""" +
        """"related_people":[{"value":"Ana Lima","type":"parent","relation":"mother","x_extra":1},""" +
        """{"value":"Rui","type":"other","label":"Godparent"},{"value":"Sam","type":"friend"},{"value":"Zed","type":"Godsibling"}],""" +
        """"social_networks":[{"value":"ada","type":"github"},{"value":"https://ada.dev","type":"other","label":"Blog","x_keep":"y"}]}"""

    private fun relation_item(id: String): ContactItem {
        val (data, nonce) = encrypt_contact_json(relation_raw)
        return ContactItem(id = id, encrypted_data = data, data_nonce = nonce)
    }

    @Test
    fun `fetch_contact decodes relations and social links from the encrypted payload`() = runTest {
        coEvery { contacts_api.get_contact("c_rel") } returns relation_item("c_rel")
        val contact = repo.fetch_contact("c_rel").getOrThrow()
        assertEquals(
            listOf(
                ContactRelation(RelationKind.MOTHER, "Ana Lima"),
                ContactRelation(RelationKind.CUSTOM, "Rui", "Godparent"),
                ContactRelation(RelationKind.FRIEND, "Sam"),
                ContactRelation(RelationKind.CUSTOM, "Zed", "Godsibling"),
            ),
            contact.relations,
        )
        assertEquals(listOf(ContactSocial("github", "ada"), ContactSocial.custom("Blog", "https://ada.dev")), contact.social_networks)
    }

    @Test
    fun `trash and restore keep relations and social links byte identical`() = runTest {
        coEvery { contacts_api.get_contact("c_rel") } returns relation_item("c_rel")
        val captured = mutableListOf<org.astermail.android.api.contacts.UpdateContactRequest>()
        coEvery { contacts_api.update_contact(eq("c_rel"), capture(captured)) } returns
            org.astermail.android.api.contacts.UpdateContactResponse(success = true)
        val original = org.json.JSONObject(relation_raw)
        val contact = repo.fetch_contact("c_rel").getOrThrow()

        assertTrue(repo.trash_contact(contact).isSuccess)
        assertTrue(repo.restore_contact(contact).isSuccess)

        assertEquals(2, captured.size)
        for (request in captured) {
            val json = decrypt_request_json(request.encrypted_data, request.data_nonce)
            assertEquals(original.getJSONArray("related_people").toString(), json.getJSONArray("related_people").toString())
            assertEquals(original.getJSONArray("social_networks").toString(), json.getJSONArray("social_networks").toString())
        }
    }

    @Test
    fun `relations and social links travel only inside the ciphertext`() = runTest {
        val captured = slot<org.astermail.android.api.contacts.CreateContactRequest>()
        coEvery { contacts_api.create_contact(capture(captured)) } returns CreateContactResponse(id = "c_new", success = true)
        val contact = Contact(
            id = "",
            name = "Relation Android Sync",
            email = "sync@example.com",
            relations = listOf(
                ContactRelation(RelationKind.MOTHER, "Ana Lima"),
                ContactRelation(RelationKind.CUSTOM, "Rui", "Godparent"),
                ContactRelation(RelationKind.FRIEND, "Sam"),
            ),
            social_networks = listOf(ContactSocial.custom("Fediverse", "https://social.example/@quiet")),
        )
        assertTrue(repo.create_contact(contact).isSuccess)

        val request = captured.captured
        val outside = listOf(
            request.contact_token,
            request.integrity_hash.orEmpty(),
            request.name_search_token.orEmpty(),
            request.email_search_token.orEmpty(),
            request.company_search_token.orEmpty(),
            request.toString(),
        ).joinToString("|")
        for (secret in listOf("Ana Lima", "Godparent", "Sam", "Fediverse", "social.example", "related_people", "social_networks")) {
            assertFalse(secret, outside.contains(secret))
        }
        val json = decrypt_request_json(request.encrypted_data, request.data_nonce)
        val related = json.getJSONArray("related_people")
        assertEquals(3, related.length())
        assertEquals("parent", related.getJSONObject(0).getString("type"))
        assertEquals("mother", related.getJSONObject(0).getString("relation"))
        assertEquals("Godparent", related.getJSONObject(1).getString("label"))
        assertEquals("Fediverse", json.getJSONArray("social_networks").getJSONObject(0).getString("label"))
    }

    @Test
    fun `a payload encrypted with another key fails without partial relations`() = runTest {
        val key = ByteArray(32) { 7 }
        val nonce = ByteArray(12) { 1 }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val data = java.util.Base64.getEncoder().encodeToString(cipher.doFinal(relation_raw.toByteArray()))
        coEvery { contacts_api.get_contact("c_wrong") } returns ContactItem(
            id = "c_wrong",
            encrypted_data = data,
            data_nonce = java.util.Base64.getEncoder().encodeToString(nonce),
        )
        assertTrue(repo.fetch_contact("c_wrong").isFailure)
    }

    private fun contact_item_sealed_with(id: String, first_name: String, key: ByteArray): ContactItem {
        val json = """{"first_name":"$first_name","last_name":"Smith","emails":["${first_name.lowercase()}@astermail.org"],"is_favorite":false}"""
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        return ContactItem(
            id = id,
            encrypted_data = java.util.Base64.getEncoder().encodeToString(ciphertext),
            data_nonce = java.util.Base64.getEncoder().encodeToString(nonce),
        )
    }

    private fun constant_sealed_report(id: String): Boolean {
        val method = ContactsRepository::class.java.methods.firstOrNull { it.name == "is_constant_sealed" }
        assertTrue("the repository must report which contacts opened under a public key", method != null)
        return method!!.invoke(repo, id) as Boolean
    }

    @Test
    fun `contacts that open under a public constant stay readable and are reported`() = runTest {
        val constant = org.astermail.android.crypto.StorageWriteKey.public_mail_kek_raws().first()
        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns ListContactsResponse(
            items = listOf(
                contact_item_sealed_with("c_const", "Mallory", constant),
                contact_item_sealed_with("c_own", "Alice", derive_test_key()),
            ),
            has_more = false,
            next_cursor = null,
        )

        val contacts = repo.fetch_contacts().getOrThrow()

        assertEquals(listOf("Mallory Smith", "Alice Smith"), contacts.map { it.name })
        assertTrue("a contact under a public constant must be reported", constant_sealed_report("c_const"))
        assertFalse("a contact under the account key must not be reported", constant_sealed_report("c_own"))
    }

    @Test
    fun `contacts that open under a placeholder previous key are reported`() = runTest {
        every { session_key_store.get_previous_keys() } returns listOf("undefined")
        val placeholder = MessageDigest.getInstance("SHA-256")
            .digest("undefinedastermail-envelope-v1".toByteArray(Charsets.UTF_8))
        coEvery { contacts_api.list_contacts(limit = 100, cursor = null) } returns ListContactsResponse(
            items = listOf(contact_item_sealed_with("c_placeholder", "Trent", placeholder)),
            has_more = false,
            next_cursor = null,
        )

        val contacts = repo.fetch_contacts().getOrThrow()

        assertEquals(listOf("Trent Smith"), contacts.map { it.name })
        assertTrue("a contact under a placeholder key must be reported", constant_sealed_report("c_placeholder"))
    }

    private companion object {
        const val DECRYPT_THREAD = "contacts-decrypt-test"
    }

    @Test
    fun `fetch_contact_photo reads a photo stored apart from the details`() = runTest {
        val item = fake_encrypted_contact_item("c_1").copy(has_photo = true)
        val bytes = encrypt_bytes(byteArrayOf(1, 2, 3))
        val meta = encrypt_contact_json("""{"filename":"photo.jpg","content_type":"image/jpeg"}""")
        coEvery { contacts_api.get_contact("c_1") } returns item
        coEvery { contacts_api.get_contact_photo("c_1") } returns ContactPhotoRecord(
            encrypted_data = bytes.first,
            data_nonce = bytes.second,
            encrypted_meta = meta.first,
            meta_nonce = meta.second,
        )

        val result = repo.fetch_contact_photo("c_1")

        assertEquals(ContactPhotoFetch.Found("data:image/jpeg;base64,AQID"), result)
    }

    @Test
    fun `update_contact deletes the stored copy of a removed photo`() = runTest {
        val before = Contact(
            id = "c_1",
            name = "Alice",
            email = "alice@astermail.org",
            raw_json = """{"avatar_url":"data:image/jpeg;base64,AAAA"}""",
        )

        repo.update_contact("c_1", before).getOrThrow()

        coVerify(exactly = 1) { contacts_api.delete_contact_photo("c_1") }
    }

    @Test
    fun `update_contact keeps a stored copy the editor never showed`() = runTest {
        val before = Contact(
            id = "c_1",
            name = "Alice",
            email = "alice@astermail.org",
            raw_json = """{"first_name":"Alice"}""",
            has_photo = true,
        )

        repo.update_contact("c_1", before).getOrThrow()

        coVerify(exactly = 0) { contacts_api.delete_contact_photo(any()) }
    }

    private fun encrypt_bytes(data: ByteArray): Pair<String, String> {
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derive_test_key(), "AES"), GCMParameterSpec(128, nonce))
        val encoder = java.util.Base64.getEncoder()
        return Pair(encoder.encodeToString(cipher.doFinal(data)), encoder.encodeToString(nonce))
    }
}
