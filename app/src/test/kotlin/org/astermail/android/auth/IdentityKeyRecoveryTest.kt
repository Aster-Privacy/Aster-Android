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

package org.astermail.android.auth

import android.app.Application
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import java.security.Security
import org.astermail.android.crypto.VaultBindingFloor
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.crypto.storage_rotation.SessionVaultCodec
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SessionKeyStore
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IdentityKeyRecoveryTest {

    private val phrase = "recovery test phrase"
    private lateinit var store: SessionKeyStore

    @Before
    fun set_up() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
        LockKeyHolder.close()
        VaultBindingFloor.reset()
        store = spyk(SessionKeyStore(null))
        VaultBindingFloor.bind_account_source { store.get_user_id() }
        store.put_user_id("user-a")
        store.put_passphrase(phrase.toByteArray(Charsets.UTF_8))
        val vault = JSONObject()
            .put("identity_key", "identity-a")
            .put("ratchet_identity_key", "ratchet-a")
            .put("ratchet_identity_public", "ratchet-public-a")
            .put("ratchet_signed_prekey", "prekey-a")
            .put("ratchet_signed_prekey_public", "prekey-public-a")
        val sealed = checkNotNull(
            SessionVaultCodec(store) { phrase.toByteArray(Charsets.UTF_8) }.encrypt_at(vault, VaultKdf.DEFAULT_ITERATIONS),
        )
        store.put_encrypted_vault(sealed.encrypted_vault, sealed.vault_nonce)
    }

    @After
    fun tear_down() {
        LockKeyHolder.close()
        VaultBindingFloor.reset()
        VaultBindingFloor.bind_account_source { null }
    }

    private fun build_repository() = AuthRepository(
        auth_api = mockk(relaxed = true),
        recovery_api = mockk(relaxed = true),
        keys_api = mockk(relaxed = true),
        recovery_email_api = mockk(relaxed = true),
        settings_api = mockk(relaxed = true),
        encryption_api = mockk(relaxed = true),
        api_client = mockk(relaxed = true),
        session_refresher = mockk(relaxed = true),
        token_store = mockk(relaxed = true),
        session_key_store = store,
        account_store = mockk(relaxed = true),
        database_provider = mockk(relaxed = true),
        session_snapshot_store = mockk(relaxed = true),
        trusted_device_store = mockk(relaxed = true),
        mail_repository = mockk(relaxed = true),
        theme_store = mockk(relaxed = true),
        ratchet_bootstrap_service = mockk(relaxed = true),
        system_folder_bootstrap = mockk(relaxed = true),
        password_change_sent_mail = mockk(relaxed = true),
        identity_pins = mockk(relaxed = true),
        offer_preferences_store = mockk(relaxed = true),
        login_pins = mockk(relaxed = true),
        external_pgp_key_store = mockk(relaxed = true),
        guard_device_store = mockk(relaxed = true),
        app_lock_store = mockk(relaxed = true),
        family_invites = dagger.Lazy { mockk(relaxed = true) },
        context = RuntimeEnvironment.getApplication(),
    )

    private fun during_recovery(change: () -> Unit) {
        every { store.get_vault_kdf_iterations() } answers {
            change()
            VaultKdf.DEFAULT_ITERATIONS
        }
    }

    @Test
    fun recovery_restores_the_cached_keys() {
        assertTrue(build_repository().try_recover_identity_key())
        assertEquals("identity-a", store.get_identity_key())
        assertTrue(store.has_ratchet_keys())
    }

    @Test
    fun late_recovery_leaves_the_next_account_untouched() {
        during_recovery {
            store.clear()
            store.put_user_id("user-b")
        }
        assertFalse(build_repository().try_recover_identity_key())
        assertNull(store.get_identity_key())
        assertFalse(store.has_ratchet_keys())
    }

    @Test
    fun late_recovery_keeps_keys_from_a_newer_vault() {
        during_recovery {
            store.put_encrypted_vault("newer-vault", "newer-nonce")
            store.put_identity_key("identity-new")
        }
        assertTrue(build_repository().try_recover_identity_key())
        assertEquals("identity-new", store.get_identity_key())
        assertFalse(store.has_ratchet_keys())
    }
}
