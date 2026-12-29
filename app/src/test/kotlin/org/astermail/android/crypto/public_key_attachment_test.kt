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

package org.astermail.android.crypto

import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.mail.DraftSendOptions
import org.astermail.android.mail.carried_public_key_choice
import org.astermail.android.mail.to_attachment_payload
import org.astermail.android.mail.wants_public_key
import org.astermail.android.mail.with_public_key_attachment
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class public_key_attachment_test {

    private val pair by lazy {
        PgpKeyGenerator.generate("first.last", "first.last@astermail.org", "correct horse battery".toCharArray())
    }

    private fun ring_of(bytes: ByteArray) = PGPPublicKeyRing(
        PGPUtil.getDecoderStream(bytes.inputStream()),
        BcKeyFingerprintCalculator(),
    )

    private fun export(sender: String) = build_public_key_export(pair.armored_private_key, sender)

    @Test
    fun builds_a_public_only_asc_file_named_after_the_key_id() {
        val export = export("first.last@astermail.org")!!
        val armored = String(export.bytes, Charsets.US_ASCII)
        val ring = ring_of(export.bytes)

        assertEquals("OpenPGP_0x%016X.asc".format(ring.publicKey.keyID), export.filename)
        assertTrue(armored.startsWith("-----BEGIN PGP PUBLIC KEY BLOCK-----"))
        assertFalse(armored.contains("PRIVATE KEY"))
        assertTrue(ring.publicKeys.asSequence().count() > 1)
        assertEquals("application/pgp-keys", export.to_attachment_payload().content_type)
        assertEquals(export.bytes.size.toLong(), export.to_attachment_payload().size_bytes)
    }

    @Test
    fun keeps_only_the_user_ids_of_the_sending_address() {
        val other = add_address_to_pgp_key(
            pair.armored_private_key,
            "correct horse battery".toCharArray(),
            "Work",
            "work@astermail.org",
        )!!
        val export = build_public_key_export(other, "work@astermail.org")!!

        assertEquals(listOf("Work <work@astermail.org>"), ring_of(export.bytes).publicKey.userIDs.asSequence().toList())
    }

    @Test
    fun matches_dotted_and_plus_tagged_forms_of_the_address() {
        assertNotNull(export("firstlast@astermail.org"))
        assertNotNull(export("First.Last+news@astermail.org"))
    }

    @Test
    fun returns_nothing_without_a_matching_user_id_or_usable_key() {
        assertNull(export("ghost@aster.cx"))
        assertNull(build_public_key_export(null, "first.last@astermail.org"))
        assertNull(build_public_key_export("not a key", "first.last@astermail.org"))
        assertNull(build_public_key_export(pair.armored_public_key, "first.last@astermail.org"))
    }

    @Test
    fun the_guard_refuses_private_key_material() {
        val private_key = pair.armored_private_key.trim()
        val disguised = private_key.replace("PRIVATE KEY", "PUBLIC KEY")
        val public_key = pair.armored_public_key.trim()

        listOf(private_key, disguised, public_key + "\n" + private_key).forEach {
            assertTrue(runCatching { assert_public_key_only(it) }.isFailure)
        }
        assert_public_key_only(public_key)
    }

    @Test
    fun appends_the_key_once_and_respects_the_attachment_limit() {
        val export = export("first.last@astermail.org")
        val once = with_public_key_attachment(emptyList(), export)

        assertEquals(1, once.size)
        assertEquals(once, with_public_key_attachment(once, export))
        assertEquals(emptyList<ExternalAttachmentPayload>(), with_public_key_attachment(emptyList(), null))
        val full = List(50) { ExternalAttachmentPayload("", "$it.txt", "text/plain", 1) }
        assertEquals(full, with_public_key_attachment(full, export))
    }

    @Test
    fun the_message_choice_overrides_the_default_setting() {
        assertFalse(wants_public_key(null, null))
        assertFalse(wants_public_key(null, false))
        assertTrue(wants_public_key(null, true))
        assertFalse(wants_public_key(false, true))
        assertTrue(wants_public_key(true, false))
        assertEquals(true, carried_public_key_choice(null, true))
        assertEquals(false, carried_public_key_choice(false, false))
        assertNull(carried_public_key_choice(true, false))
    }

    @Test
    fun the_draft_keeps_the_message_choice() {
        val off = DraftSendOptions().with_public_key_choice(false)

        assertEquals("""{"attach_public_key":false}""", off.draft_options)
        assertEquals(false, off.resolved_with(null, null, false).public_key_choice())
        assertEquals(false, off.resolved_with(null, null, true).public_key_choice())
        assertNull(DraftSendOptions().public_key_choice())
        assertNull(DraftSendOptions().with_public_key_choice(null).draft_options)
    }
}
