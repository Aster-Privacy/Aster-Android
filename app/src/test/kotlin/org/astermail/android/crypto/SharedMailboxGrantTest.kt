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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMailboxGrantTest {

    private val passphrase = "pass".toCharArray()
    private val member = PgpKeyGenerator.generate("member", "member@astermail.org", passphrase)
    private val other = PgpKeyGenerator.generate("other", "other@astermail.org", passphrase)

    private fun wrap(json: String, to: PgpKeyPairResult = member): String {
        val armored = PgpEncryptor.encrypt_and_sign(
            json,
            listOf(to.armored_public_key),
            other.armored_private_key,
            passphrase,
        )!!
        return Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun open(wrapped: String, id: String = "mb-1") = SharedMailboxGrant.open(
        wrapped_grant = wrapped,
        mailbox_email = "team@astermail.org",
        mailbox_user_id = id,
        own_private_keys = listOf(member.armored_private_key),
        passphrase = passphrase,
    )

    @Test
    fun opens_a_valid_grant() {
        val wrapped = wrap("""{"v":1,"mailbox_user_id":"mb-1","email":"Team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(SharedMailboxGrantResult.Opened("s3cret"), open(wrapped))
    }

    @Test
    fun rejects_a_grant_for_another_mailbox() {
        val wrapped = wrap("""{"v":1,"mailbox_user_id":"mb-9","email":"team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(
            SharedMailboxGrantResult.Failed(SharedMailboxGrantFailure.WRONG_MAILBOX),
            open(wrapped),
        )
    }

    @Test
    fun reports_a_pending_placeholder_grant() {
        val wrapped = wrap("""{"v":1,"mailbox_user_id":"pending","email":"team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(
            SharedMailboxGrantResult.Failed(SharedMailboxGrantFailure.PENDING_SETUP),
            open(wrapped),
        )
    }

    @Test
    fun reports_unreadable_grants() {
        val for_someone_else = wrap(
            """{"v":1,"mailbox_user_id":"mb-1","email":"team@astermail.org","login_secret":"x"}""",
            to = other,
        )
        assertEquals(
            SharedMailboxGrantResult.Failed(SharedMailboxGrantFailure.UNREADABLE),
            open(for_someone_else),
        )
        assertTrue(open("not base64 !!") is SharedMailboxGrantResult.Failed)
    }
}
