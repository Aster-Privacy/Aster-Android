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

package org.astermail.android.crypto

import java.util.Base64
import org.astermail.android.api.family.SharedMailboxMyGrant
import org.astermail.android.shared_mailbox.is_self_grant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMailboxGrantTest {

    private val passphrase = "pass".toCharArray()
    private val member = PgpKeyGenerator.generate("member", "member@astermail.org", passphrase)
    private val owner = PgpKeyGenerator.generate("owner", "owner@astermail.org", passphrase)
    private val stranger = PgpKeyGenerator.generate("stranger", "stranger@astermail.org", passphrase)

    private val valid_json =
        """{"v":1,"mailbox_user_id":"mb-1","email":"Team@astermail.org","login_secret":"s3cret"}"""

    private fun wrap(
        json: String,
        to: PgpKeyPairResult = member,
        signer: PgpKeyPairResult = owner,
    ): String {
        val armored = PgpEncryptor.encrypt_and_sign(
            json,
            listOf(to.armored_public_key),
            signer.armored_private_key,
            passphrase,
        )!!
        return Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun open(
        wrapped: String,
        id: String = "mb-1",
        granter_public_key: String? = owner.armored_public_key,
        is_self_grant: Boolean = false,
    ) = SharedMailboxGrant.open(
        wrapped_grant = wrapped,
        mailbox_email = "team@astermail.org",
        mailbox_user_id = id,
        own_private_keys = listOf(member.armored_private_key),
        passphrase = passphrase,
        granter_public_key = granter_public_key,
        is_self_grant = is_self_grant,
    )

    private fun failed(reason: SharedMailboxGrantFailure) = SharedMailboxGrantResult.Failed(reason)

    @Test
    fun opens_a_grant_signed_by_the_granter() {
        assertEquals(SharedMailboxGrantResult.Opened("s3cret"), open(wrap(valid_json)))
    }

    @Test
    fun rejects_a_grant_signed_by_someone_other_than_the_granter() {
        val wrapped = wrap(valid_json, signer = stranger)
        assertEquals(failed(SharedMailboxGrantFailure.UNVERIFIED), open(wrapped))
    }

    @Test
    fun rejects_a_grant_when_the_granter_key_is_unavailable() {
        assertEquals(
            failed(SharedMailboxGrantFailure.UNVERIFIED),
            open(wrap(valid_json), granter_public_key = null),
        )
    }

    @Test
    fun rejects_an_unsigned_grant_from_another_member() {
        val armored = PgpEncryptor.encrypt_to_keys(valid_json, listOf(member.armored_public_key))!!
        val wrapped = Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
        assertEquals(failed(SharedMailboxGrantFailure.UNVERIFIED), open(wrapped))
    }

    @Test
    fun accepts_a_self_grant_signed_with_own_keys() {
        val wrapped = wrap(valid_json, signer = member)
        assertEquals(
            SharedMailboxGrantResult.Opened("s3cret"),
            open(wrapped, granter_public_key = member.armored_public_key, is_self_grant = true),
        )
    }

    @Test
    fun accepts_an_unverified_self_grant_only_for_the_same_mailbox() {
        val wrapped = wrap(valid_json, signer = stranger)
        assertEquals(
            SharedMailboxGrantResult.Opened("s3cret"),
            open(wrapped, granter_public_key = null, is_self_grant = true),
        )
        val other_mailbox = wrap(
            """{"v":1,"mailbox_user_id":"mb-1","email":"other@astermail.org","login_secret":"s3cret"}""",
            signer = stranger,
        )
        assertEquals(
            failed(SharedMailboxGrantFailure.WRONG_MAILBOX),
            open(other_mailbox, granter_public_key = null, is_self_grant = true),
        )
    }

    @Test
    fun rejects_a_grant_for_another_mailbox() {
        val wrapped = wrap("""{"v":1,"mailbox_user_id":"mb-9","email":"team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(failed(SharedMailboxGrantFailure.WRONG_MAILBOX), open(wrapped))
    }

    @Test
    fun opens_a_pending_grant_only_for_the_matching_address() {
        val pending = wrap("""{"v":1,"mailbox_user_id":"pending","email":"team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(SharedMailboxGrantResult.Opened("s3cret"), open(pending))
        val pending_elsewhere = wrap(
            """{"v":1,"mailbox_user_id":"pending","email":"other@astermail.org","login_secret":"s3cret"}""",
        )
        assertEquals(failed(SharedMailboxGrantFailure.WRONG_MAILBOX), open(pending_elsewhere))
    }

    @Test
    fun rejects_malformed_payloads() {
        assertEquals(
            failed(SharedMailboxGrantFailure.UNREADABLE),
            open(wrap("""{"v":2,"mailbox_user_id":"mb-1","email":"team@astermail.org","login_secret":"s3cret"}""")),
        )
        assertEquals(
            failed(SharedMailboxGrantFailure.UNREADABLE),
            open(wrap("""{"v":1,"mailbox_user_id":"mb-1","email":"team@astermail.org","login_secret":""}""")),
        )
    }

    @Test
    fun reports_unreadable_grants() {
        val for_someone_else = wrap(valid_json, to = stranger)
        assertEquals(failed(SharedMailboxGrantFailure.UNREADABLE), open(for_someone_else))
        assertTrue(open("not base64 !!") is SharedMailboxGrantResult.Failed)
    }

    @Test
    fun detects_self_grants_by_id_or_address() {
        val grant = SharedMailboxMyGrant(
            wrapped_grant = "x",
            granted_by = "user-1",
            granted_by_username = "owner",
            granted_by_email_domain = "astermail.org",
        )
        assertTrue(is_self_grant(grant, "owner@astermail.org", "user-1", null))
        assertTrue(is_self_grant(grant, "owner@astermail.org", "user-2", "Owner@astermail.org"))
        assertFalse(is_self_grant(grant, "owner@astermail.org", "user-2", "member@astermail.org"))
        assertFalse(is_self_grant(grant.copy(granted_by = ""), "owner@astermail.org", "", null))
    }
}
