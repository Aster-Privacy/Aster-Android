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

package org.astermail.android.crypto

import java.io.ByteArrayInputStream
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.jcajce.JcaPGPObjectFactory
import org.bouncycastle.openpgp.operator.jcajce.JcaPGPContentVerifierBuilderProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SentCopySignatureTest {

    private val passphrase = "sent copy passphrase".toCharArray()

    private val own_key by lazy { PgpKeyGenerator.generate("Owner", "owner@astermail.org", passphrase) }

    private val envelope = """{"version":1,"subject":"quote ,\"own_signature\":\" a/b","body_html":"<p>x</p>"}"""

    private fun verifies(signed: String): Boolean {
        val signature_text = JSONObject(signed).getString("own_signature")
        val content = signed.substring(0, signed.lastIndexOf(",\"own_signature\":\"")) + "}"
        val factory = JcaPGPObjectFactory(
            PGPUtil.getDecoderStream(ByteArrayInputStream(signature_text.toByteArray(Charsets.UTF_8))),
        )
        val signature = (factory.nextObject() as PGPSignatureList)[0]
        val secret_key = PgpSigner.select_signing_key(own_key.armored_private_key)!!
        signature.init(
            JcaPGPContentVerifierBuilderProvider().setProvider(BouncyCastleProvider.PROVIDER_NAME),
            secret_key.publicKey,
        )
        signature.update((SentCopySignature.CONTEXT + content).toByteArray(Charsets.UTF_8))
        return content == envelope && signature.verify()
    }

    @Test
    fun appends_a_verifiable_signature_as_the_last_member() {
        val signed = SentCopySignature.signed(envelope, own_key.armored_private_key, passphrase)

        assertTrue(signed.startsWith(envelope.dropLast(1) + ",\"own_signature\":\""))
        assertTrue(signed.endsWith("\"}"))
        assertTrue(verifies(signed))
    }

    @Test
    fun leaves_the_envelope_as_it_was_when_signing_is_not_possible() {
        assertEquals(envelope, SentCopySignature.signed(envelope, own_key.armored_private_key, "wrong".toCharArray()))
        assertEquals(envelope, SentCopySignature.signed(envelope, "not a key", passphrase))
    }

    @Test
    fun never_signs_an_envelope_that_already_carries_a_signature() {
        val signed = """{"version":1,"own_signature":"old"}"""

        assertSame(signed, SentCopySignature.signed(signed, own_key.armored_private_key, passphrase))
    }
}
