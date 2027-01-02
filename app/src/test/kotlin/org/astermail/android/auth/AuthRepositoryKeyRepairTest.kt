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
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.mockk.coEvery
import io.mockk.coVerify
import org.astermail.android.api.recovery.FetchInactiveKeySetResponse
import org.astermail.android.api.recovery.InactiveKeySetInfo
import org.astermail.android.api.recovery.ListInactiveKeySetsResponse
import org.astermail.android.api.recovery.RecoveryApi
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.security.Security
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError
import org.astermail.android.api.TokenProvider
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.UserInfo
import org.astermail.android.api.encryption.EncryptionApi
import org.astermail.android.api.encryption.PgpKeyInfo
import org.astermail.android.api.encryption.RepublishPgpKeyRequest
import org.astermail.android.api.encryption.RepublishPgpKeyResponse
import org.astermail.android.api.keys.BoundWriteSwitches
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.VaultBindingFloor
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.crypto.storage_rotation.SessionVaultCodec
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.mail.ratchet.PublishOwnerChangedException
import org.astermail.android.storage.LOCK_KEY_BYTES
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openpgp.PGPEncryptedDataGenerator
import org.bouncycastle.openpgp.PGPKeyRingGenerator
import org.bouncycastle.openpgp.PGPLiteralData
import org.bouncycastle.openpgp.PGPLiteralDataGenerator
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureSubpacketGenerator
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyEncryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPDataEncryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider
import org.bouncycastle.openpgp.operator.bc.BcPGPKeyPair
import org.bouncycastle.openpgp.operator.bc.BcPublicKeyKeyEncryptionMethodGenerator
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AuthRepositoryKeyRepairTest {

    private val user_id = "user-repair"
    private val account_email = "repair@example.com"
    private val passphrase_text = "repair test passphrase"
    private val day_ms = 24L * 60 * 60 * 1000
    private val wait_ms = 60_000L

    private lateinit var server: MockWebServer
    private lateinit var store: SessionKeyStore
    private lateinit var encryption_api: EncryptionApi
    private lateinit var auth_api: AuthApi
    private val vault_gets = AtomicInteger(0)
    private val vault_puts = AtomicInteger(0)
    private val sent = CopyOnWriteArrayList<RepublishPgpKeyRequest>()
    @Volatile private var vault_encrypted = ""
    @Volatile private var vault_nonce = ""
    @Volatile private var vault_sha = "sha-0"
    @Volatile private var refresh_token = ""
    @Volatile private var served_key: PgpKeyInfo? = null

    @Before
    fun set_up() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
        LockKeyHolder.close()
        VaultBindingFloor.reset()
        VaultBindingFloor.bind_account_source { user_id }
        BoundWriteSwitches.clear()
        server = MockWebServer()
        server.dispatcher = vault_dispatcher()
        server.start()
        store = SessionKeyStore(null)
        store.put_user_id(user_id)
        store.put_passphrase(passphrase_text.toByteArray(Charsets.UTF_8))
        encryption_api = mockk(relaxed = true)
        auth_api = mockk(relaxed = true)
        coEvery { auth_api.me() } returns UserInfo(user_id = user_id, email = account_email, display_name = "Repair")
        coEvery { encryption_api.republish_pgp_key(any()) } answers {
            RepublishPgpKeyResponse(firstArg<RepublishPgpKeyRequest>().fingerprint, true)
        }
    }

    @After
    fun tear_down() {
        LockKeyHolder.close()
        listOf("open_listeners", "close_listeners").forEach { name ->
            val field = LockKeyHolder::class.java.getDeclaredField(name).apply { isAccessible = true }
            (field.get(LockKeyHolder) as CopyOnWriteArrayList<*>).clear()
        }
        StorageRekeyService.install_backup_builder(null)
        VaultBindingFloor.reset()
        VaultBindingFloor.bind_account_source { null }
        BoundWriteSwitches.clear()
        server.shutdown()
    }

    private fun vault_dispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            if (!path.startsWith("/api/crypto/v1/keys/vault")) {
                return MockResponse().setResponseCode(404).setBody("{}")
            }
            return when (request.method) {
                "GET" -> {
                    vault_gets.incrementAndGet()
                    if (vault_puts.get() > 0) after_write?.let { return it() }
                    json_reply(
                        200,
                        JSONObject()
                            .put("encrypted_vault", vault_encrypted)
                            .put("vault_nonce", vault_nonce)
                            .put("vault_sha256", vault_sha),
                    )
                }
                "PUT" -> {
                    val body = JSONObject(request.body.readUtf8())
                    synchronized(this) {
                        if (body.optString("expected_vault_sha256") != vault_sha) {
                            json_reply(409, JSONObject().put("code", "VAULT_CHANGED"))
                        } else {
                            vault_encrypted = body.getString("encrypted_vault")
                            vault_nonce = body.getString("vault_nonce")
                            vault_sha = "sha-${vault_puts.incrementAndGet()}"
                            json_reply(200, JSONObject().put("success", true))
                        }
                    }
                }
                else -> MockResponse().setResponseCode(405).setBody("{}")
            }
        }
    }

    @Volatile private var after_write: (() -> MockResponse)? = null

    private fun restore_old_key_set(
        old_vault: JSONObject = JSONObject(),
    ): Pair<Int, RecoveryApi> = runBlocking {
        val old_passphrase = "older test passphrase"
        val old_key = PgpKeyGenerator.generate("Old", "old@example.com", old_passphrase.toCharArray()).armored_private_key
        val old_codec = SessionVaultCodec(store) { old_passphrase.toByteArray(Charsets.UTF_8) }
        val old = checkNotNull(
            old_codec.encrypt_at(
                old_vault.put("identity_key", old_key).put("data_kek", java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 3 })),
                VaultKdf.DEFAULT_ITERATIONS,
            ),
        )
        seed_vault(JSONObject().put("identity_key", generated_key("Current")))
        store.put_encrypted_vault(vault_encrypted, vault_nonce)
        val recovery_api: RecoveryApi = mockk(relaxed = true)
        coEvery { recovery_api.list_inactive_key_sets() } returns
            ListInactiveKeySetsResponse(inactive_key_sets = listOf(InactiveKeySetInfo(id = "set-1")))
        coEvery { recovery_api.fetch_inactive_key_set(any()) } returns FetchInactiveKeySetResponse(
            encrypted_vault = old.encrypted_vault,
            vault_nonce = old.vault_nonce,
            vault_kdf_iterations = VaultKdf.DEFAULT_ITERATIONS,
        )
        val restored = build_repository(recovery_api).restore_inactive_key_sets(old_passphrase)
        restored.restored to recovery_api
    }

    @Test
    fun a_restored_key_set_is_marked_used_once_the_server_holds_the_keys() {
        val (restored, recovery_api) = restore_old_key_set()

        assertEquals(1, restored)
        coVerify(exactly = 1) { recovery_api.consume_inactive_key_set(any()) }
    }

    @Test
    fun a_restored_key_set_brings_back_an_incomplete_current_set() {
        val (restored, _) = restore_old_key_set(JSONObject().put("ratchet_identity_key", "alone"))

        assertEquals(1, restored)
        val saved = server_vault().getJSONArray("ratchet_previous_keys")
        assertEquals("alone", saved.getJSONObject(0).getString("ratchet_identity_key"))
    }

    @Test
    fun a_restored_key_set_stays_unused_when_the_server_lacks_the_keys() {
        after_write = {
            val sealed = checkNotNull(codec().encrypt_at(JSONObject().put("identity_key", "other"), VaultKdf.DEFAULT_ITERATIONS))
            json_reply(
                200,
                JSONObject()
                    .put("encrypted_vault", sealed.encrypted_vault)
                    .put("vault_nonce", sealed.vault_nonce)
                    .put("vault_sha256", "sha-other"),
            )
        }

        val (restored, recovery_api) = restore_old_key_set()

        assertEquals(0, restored)
        assertEquals(1, vault_puts.get())
        coVerify(exactly = 0) { recovery_api.consume_inactive_key_set(any()) }
    }

    @Test
    fun a_restored_key_set_stays_unused_when_the_vault_cannot_be_read_back() {
        after_write = { MockResponse().setResponseCode(500).setBody("{}") }

        val (restored, recovery_api) = restore_old_key_set()

        assertEquals(0, restored)
        assertEquals(1, vault_puts.get())
        coVerify(exactly = 0) { recovery_api.consume_inactive_key_set(any()) }
    }

    private fun json_reply(code: Int, body: JSONObject): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body.toString())

    private fun codec(): SessionVaultCodec = SessionVaultCodec(store) { passphrase_text.toByteArray(Charsets.UTF_8) }

    private fun seed_vault(vault: JSONObject) {
        val sealed = checkNotNull(codec().encrypt_at(vault, VaultKdf.DEFAULT_ITERATIONS))
        vault_encrypted = sealed.encrypted_vault
        vault_nonce = sealed.vault_nonce
    }

    private fun server_vault(): JSONObject =
        checkNotNull(codec().decrypt_at(vault_encrypted, vault_nonce, VaultKdf.DEFAULT_ITERATIONS))

    private fun build_repository(recovery_api: RecoveryApi = mockk(relaxed = true)): AuthRepository {
        val token_store = mockk<TokenStore>(relaxed = true)
        every { token_store.access_token } returns "access-token"
        every { token_store.refresh_token } answers { refresh_token }
        val tokens = object : TokenProvider {
            override suspend fun load(): BearerTokens? = BearerTokens("access-token", "refresh-token")
            override suspend fun refresh(): BearerTokens? = BearerTokens("access-token", "refresh-token")
            override suspend fun clear() {}
        }
        val api_client = ApiClient(
            base_url = server.url("/").toString().trimEnd('/'),
            token_provider = tokens,
            allow_cleartext_for_test = true,
        )
        return AuthRepository(
            auth_api = auth_api,
            recovery_api = recovery_api,
            keys_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            encryption_api = encryption_api,
            api_client = api_client,
            session_refresher = mockk(relaxed = true),
            token_store = token_store,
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
    }

    private fun unlock() {
        LockKeyHolder.open(ByteArray(LOCK_KEY_BYTES) { 7 })
    }

    private fun passphrase(): CharArray = passphrase_text.toCharArray()

    private fun generated_key(name: String): String =
        PgpKeyGenerator.generate(name, "${name.lowercase()}@example.com", passphrase()).armored_private_key

    @Suppress("DEPRECATION")
    private fun built_key(created: Date, valid_seconds: Long, master_algorithm: Int, sub_algorithm: Int): String {
        val rng = SecureRandom()
        val master_gen = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(rng)) }
        val sub_gen = X25519KeyPairGenerator().apply { init(X25519KeyGenerationParameters(rng)) }
        val master = BcPGPKeyPair(master_algorithm, master_gen.generateKeyPair(), created)
        val sub = BcPGPKeyPair(sub_algorithm, sub_gen.generateKeyPair(), created)
        val master_packets = PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, created)
            setKeyFlags(false, KeyFlags.SIGN_DATA or KeyFlags.CERTIFY_OTHER)
            if (valid_seconds > 0) setKeyExpirationTime(false, valid_seconds)
            setPrimaryUserID(false, true)
        }
        val sub_packets = PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, created)
            setKeyFlags(false, KeyFlags.ENCRYPT_COMMS or KeyFlags.ENCRYPT_STORAGE)
            if (valid_seconds > 0) setKeyExpirationTime(false, valid_seconds)
        }
        val generator = PGPKeyRingGenerator(
            PGPSignature.POSITIVE_CERTIFICATION,
            master,
            "Repair Test <$account_email>",
            BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA1),
            master_packets.generate(),
            null,
            BcPGPContentSignerBuilder(master.publicKey.algorithm, HashAlgorithmTags.SHA512),
            BcPBESecretKeyEncryptorBuilder(
                SymmetricKeyAlgorithmTags.AES_256,
                BcPGPDigestCalculatorProvider().get(HashAlgorithmTags.SHA256),
            ).build(passphrase()),
        )
        generator.addSubKey(sub, sub_packets.generate(), null)
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { generator.generateSecretKeyRing().encode(it) }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun expired_key(): String = built_key(
        Date(System.currentTimeMillis() - 60 * day_ms),
        30 * 24 * 60 * 60L,
        PublicKeyAlgorithmTags.EDDSA_LEGACY,
        PublicKeyAlgorithmTags.ECDH,
    )

    private fun non_standard_key(): String = built_key(
        Date(System.currentTimeMillis() - day_ms),
        0L,
        PublicKeyAlgorithmTags.Ed25519,
        PublicKeyAlgorithmTags.X25519,
    )

    private fun ring_of(armored: String): PGPSecretKeyRing =
        PGPSecretKeyRing(PGPUtil.getDecoderStream(armored.byteInputStream()), BcKeyFingerprintCalculator())

    private fun public_of(armored_private: String): String {
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { armored ->
            PGPPublicKeyRing(ring_of(armored_private).publicKeys.asSequence().toList()).encode(armored)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun fingerprint_of(armored: String): String =
        ring_of(armored).publicKey.fingerprint.joinToString("") { "%02x".format(it) }

    private fun published(armored_private: String, sealable: Boolean? = true): PgpKeyInfo = PgpKeyInfo(
        fingerprint = fingerprint_of(armored_private),
        public_key_armored = public_of(armored_private),
        role = "internal",
        sealable_at_rest = sealable,
    )

    private fun seal_to(armored_private: String, text: String): String {
        val encryption_key = ring_of(armored_private).publicKeys.asSequence().first { !it.isMasterKey && it.isEncryptionKey }
        val generator = PGPEncryptedDataGenerator(
            BcPGPDataEncryptorBuilder(SymmetricKeyAlgorithmTags.AES_256)
                .setWithIntegrityPacket(true)
                .setSecureRandom(SecureRandom()),
        )
        generator.addMethod(BcPublicKeyKeyEncryptionMethodGenerator(encryption_key))
        val bytes = text.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { armored ->
            generator.open(armored, ByteArray(4096)).use { encrypted ->
                PGPLiteralDataGenerator()
                    .open(encrypted, PGPLiteralData.UTF8, "", bytes.size.toLong(), Date())
                    .use { it.write(bytes) }
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun assert_old_mail_still_opens(sealed_mail: String, expected: String) {
        val session_keys = listOfNotNull(store.get_identity_key()) +
            store.get_previous_keys().orEmpty() +
            store.get_legacy_identity_keys().orEmpty()
        val opened = PgpDecryptor.decrypt_with_own_keys_status(sealed_mail, session_keys, passphrase())
        assertEquals(expected, opened?.plaintext)
    }

    private fun sign_in_with(identity_key: String, lookup: () -> PgpKeyInfo): AuthRepository {
        store.put_identity_key(identity_key)
        seed_vault(JSONObject().put("identity_key", identity_key))
        coEvery { encryption_api.get_pgp_key_info() } answers { lookup() }
        val repository = build_repository()
        unlock()
        return repository
    }

    @Test
    fun unsealable_published_key_the_vault_does_not_hold_is_replaced_by_republishing() {
        val identity = generated_key("Identity")
        val other = generated_key("Other")
        val old_mail = seal_to(identity, "republish case")
        val request = slot<RepublishPgpKeyRequest>()
        coEvery { encryption_api.republish_pgp_key(capture(request)) } returns RepublishPgpKeyResponse("", true)

        sign_in_with(identity) { published(other) }

        coVerify(timeout = wait_ms) { encryption_api.republish_pgp_key(any()) }
        coVerify(exactly = 1) { encryption_api.republish_pgp_key(any()) }
        assertTrue(request.captured.fingerprint.equals(fingerprint_of(identity), ignoreCase = true))
        assertTrue(request.captured.public_key_armored.contains("BEGIN PGP PUBLIC KEY"))
        assertEquals(0, vault_puts.get())
        assertEquals(identity, store.get_identity_key())
        assert_old_mail_still_opens(old_mail, "republish case")
    }

    @Test
    fun expired_published_identity_key_is_renewed_in_place_and_keeps_its_fingerprint() {
        val identity = expired_key()
        val old_mail = seal_to(identity, "renew case")
        val request = slot<RepublishPgpKeyRequest>()
        coEvery { encryption_api.republish_pgp_key(capture(request)) } returns RepublishPgpKeyResponse("", true)

        sign_in_with(identity) { published(identity) }

        coVerify(timeout = wait_ms) { encryption_api.republish_pgp_key(any()) }
        coVerify(exactly = 1) { encryption_api.republish_pgp_key(any()) }
        assertEquals(1, vault_puts.get())
        val vault = server_vault()
        val renewed = vault.getString("identity_key")
        assertNotEquals(identity, renewed)
        assertEquals(fingerprint_of(identity), fingerprint_of(renewed))
        assertEquals(identity, vault.getJSONArray("legacy_identity_keys").getString(0))
        assertEquals(IdentityKeyState.PUBLISHABLE, classify_identity_key(renewed, System.currentTimeMillis()))
        assertEquals(renewed, store.get_identity_key())
        assertTrue(store.get_previous_keys().orEmpty().contains(identity))
        assertTrue(request.captured.fingerprint.equals(fingerprint_of(identity), ignoreCase = true))
        assert_old_mail_still_opens(old_mail, "renew case")
    }

    @Test
    fun non_standard_published_identity_key_gets_a_new_key_and_keeps_the_old_one() {
        val identity = non_standard_key()
        assertEquals(IdentityKeyState.KNOWN_BAD, classify_identity_key(identity, System.currentTimeMillis()))
        val old_mail = seal_to(identity, "new key case")
        val request = slot<RepublishPgpKeyRequest>()
        coEvery { encryption_api.republish_pgp_key(capture(request)) } returns RepublishPgpKeyResponse("", true)

        sign_in_with(identity) { published(identity, sealable = false) }

        coVerify(timeout = wait_ms) { encryption_api.republish_pgp_key(any()) }
        coVerify(exactly = 1) { encryption_api.republish_pgp_key(any()) }
        assertEquals(1, vault_puts.get())
        val vault = server_vault()
        assertEquals(identity, vault.getString("identity_key"))
        val new_key = vault.getJSONArray("previous_keys").getString(0)
        assertNotEquals(fingerprint_of(identity), fingerprint_of(new_key))
        assertFalse(armored_pgp_key_is_non_standard(new_key))
        assertTrue(request.captured.fingerprint.equals(fingerprint_of(new_key), ignoreCase = true))
        assertEquals(identity, store.get_identity_key())
        assertTrue(store.get_previous_keys().orEmpty().contains(new_key))
        assert_old_mail_still_opens(old_mail, "new key case")
    }

    @Test
    fun network_error_on_the_lookup_changes_nothing() {
        val identity = expired_key()
        val old_mail = seal_to(identity, "network case")

        sign_in_with(identity) { throw ApiError.NetworkError }

        coVerify(timeout = wait_ms) { auth_api.me() }
        coVerify(exactly = 1) { auth_api.me() }
        coVerify(exactly = 3) { encryption_api.get_pgp_key_info() }
        coVerify(exactly = 0) { encryption_api.republish_pgp_key(any()) }
        assertEquals(0, vault_gets.get())
        assertEquals(0, vault_puts.get())
        assertEquals(identity, store.get_identity_key())
        assert_old_mail_still_opens(old_mail, "network case")
    }

    @Test
    fun missing_published_key_is_published_from_the_identity_key() {
        val identity = generated_key("Identity")
        val old_mail = seal_to(identity, "not found case")
        val request = slot<RepublishPgpKeyRequest>()
        coEvery { encryption_api.republish_pgp_key(capture(request)) } returns RepublishPgpKeyResponse("", true)

        sign_in_with(identity) { throw ApiError.NotFoundError }

        coVerify(timeout = wait_ms) { encryption_api.republish_pgp_key(any()) }
        coVerify(exactly = 1) { encryption_api.republish_pgp_key(any()) }
        assertTrue(request.captured.fingerprint.equals(fingerprint_of(identity), ignoreCase = true))
        assertEquals(0, vault_puts.get())
        assertEquals(identity, store.get_identity_key())
        assert_old_mail_still_opens(old_mail, "not found case")
    }

    @Test
    fun second_unlock_in_the_same_session_makes_no_second_attempt() {
        val identity = generated_key("Identity")
        val other = generated_key("Other")
        val old_mail = seal_to(identity, "second unlock case")

        sign_in_with(identity) { published(other) }
        coVerify(timeout = wait_ms) { encryption_api.republish_pgp_key(any()) }
        coVerify(exactly = 1) { encryption_api.republish_pgp_key(any()) }
        coVerify(timeout = wait_ms) { auth_api.me() }
        coVerify(exactly = 1) { auth_api.me() }

        LockKeyHolder.close()
        unlock()
        Thread.sleep(2_000L)

        coVerify(exactly = 1) { encryption_api.get_pgp_key_info() }
        coVerify(exactly = 1) { encryption_api.republish_pgp_key(any()) }
        coVerify(exactly = 1) { auth_api.me() }
        assertEquals(identity, store.get_identity_key())
        assert_old_mail_still_opens(old_mail, "second unlock case")
    }

    private fun needs_sign_in() = ApiError.ForbiddenError("confirm your password", "STEP_UP_REQUIRED")

    private fun answer_publishes(answer: (RepublishPgpKeyRequest) -> RepublishPgpKeyResponse) {
        coEvery { encryption_api.republish_pgp_key(any()) } answers {
            val request = firstArg<RepublishPgpKeyRequest>()
            sent.add(request)
            answer(request)
        }
    }

    private fun wait_for_publishes(count: Int) {
        coVerify(timeout = wait_ms, exactly = count) { encryption_api.republish_pgp_key(any()) }
        Thread.sleep(1_000L)
        assertEquals(count, sent.size)
    }

    @Test
    fun publish_that_needs_a_proof_is_sent_once_more_with_it_after_unlock() {
        val identity = generated_key("Identity")
        val other = generated_key("Other")
        store.put(ByteArray(32) { 5 })
        answer_publishes { if (it.password_hash == null) throw needs_sign_in() else RepublishPgpKeyResponse("", true) }

        sign_in_with(identity) { published(other) }
        wait_for_publishes(2)

        assertEquals(null, sent[0].password_hash)
        assertFalse(sent[1].password_hash.isNullOrBlank())
        assertEquals(sent[0].fingerprint, sent[1].fingerprint)
        assertEquals(identity, store.get_identity_key())
    }

    private fun prompts() = org.astermail.android.settings.account_proof_prompts

    private fun publish_waiting_for_a_code(): Pair<AuthRepository, org.astermail.android.api.security.ReauthProofRequest> {
        val identity = generated_key("Identity")
        store.put(ByteArray(32) { 5 })
        prompts().clear()
        answer_publishes {
            when {
                it.password_hash == null -> throw needs_sign_in()
                it.totp_code == null -> throw ApiError.ForbiddenError("code", "TOTP_REQUIRED")
                else -> RepublishPgpKeyResponse("", true)
            }
        }
        served_key = published(generated_key("Other"))
        val repository = sign_in_with(identity) { checkNotNull(served_key) }
        wait_for_publishes(2)
        assertEquals(1, prompts().pending.value.size)
        return repository to org.astermail.android.api.security.ReauthProofRequest(
            checkNotNull(sent[1].password_hash),
            "123456",
        )
    }

    private fun answer_prompt(proof: org.astermail.android.api.security.ReauthProofRequest) {
        runBlocking { prompts().serve(user_id, proof) }
        assertTrue(prompts().pending.value.isEmpty())
    }

    @Test
    fun publish_on_an_account_with_two_factor_asks_in_the_app() {
        val (_, proof) = publish_waiting_for_a_code()

        answer_prompt(proof)

        assertEquals(3, sent.size)
        assertEquals("123456", sent[2].totp_code)
        assertEquals(sent[0].fingerprint, sent[2].fingerprint)
    }

    @Test
    fun a_newer_published_key_is_not_overwritten_from_a_waiting_prompt() {
        val (_, proof) = publish_waiting_for_a_code()
        served_key = published(generated_key("Newer"))

        answer_prompt(proof)

        assertEquals(2, sent.size)
    }

    @Test
    fun a_waiting_prompt_never_stores_under_an_old_password() {
        val (_, proof) = publish_waiting_for_a_code()
        store.put_passphrase("a different passphrase".toByteArray(Charsets.UTF_8))
        store.put(ByteArray(32) { 9 })

        val answered = runCatching { runBlocking { prompts().serve(user_id, proof) } }

        assertTrue(answered.exceptionOrNull() is ApiError.InvalidCredentials)
        assertEquals(1, prompts().pending.value.size)
        assertEquals(2, sent.size)
        prompts().clear()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun a_wrong_password_keeps_the_prompt_and_the_right_one_publishes_once() {
        store.put_password_salt(ByteArray(32) { 3 })
        val (repository, _) = publish_waiting_for_a_code()
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        try {
            val context = mockk<android.content.Context> { every { getString(any()) } returns "message" }
            val model = org.astermail.android.settings.AccountProofViewModel(context, repository, mockk(relaxed = true))
            fun answer(password: String) {
                model.confirm(password, "123456") { "" }
                runBlocking { kotlinx.coroutines.withTimeout(30_000L) { model.prompt.first { !it.busy } } }
            }

            answer("not the passphrase")

            org.junit.Assert.assertNotNull(model.prompt.value.error)
            assertEquals(1, prompts().pending.value.size)
            assertEquals(2, sent.size)

            answer(passphrase_text)

            assertTrue(prompts().pending.value.isEmpty())
            assertEquals(3, sent.size)
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun a_waiting_prompt_sends_nothing_under_another_accounts_token() {
        val (_, proof) = publish_waiting_for_a_code()
        val claims = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"user-other"}""".toByteArray())
        refresh_token = "header.$claims.signature"

        answer_prompt(proof)

        assertEquals(2, sent.size)
    }

    @Test
    fun a_waiting_prompt_sends_nothing_after_the_vault_key_changed() {
        val (_, proof) = publish_waiting_for_a_code()
        store.put_identity_key(generated_key("Replaced"))

        answer_prompt(proof)

        assertEquals(2, sent.size)
    }

    @Test
    fun a_rejected_stored_password_asks_in_the_app() {
        val identity = generated_key("Identity")
        val other = generated_key("Other")
        store.put(ByteArray(32) { 5 })
        prompts().clear()
        answer_publishes { if (it.password_hash == null) throw needs_sign_in() else throw ApiError.InvalidCredentials }

        sign_in_with(identity) { published(other) }
        wait_for_publishes(2)

        assertEquals(1, prompts().pending.value.size)
        prompts().clear()
    }

    @Test
    fun signing_out_drops_waiting_prompts() {
        val (repository, _) = publish_waiting_for_a_code()

        runBlocking { repository.logout() }

        assertTrue(prompts().pending.value.isEmpty())
    }

    @Test
    fun refused_proof_is_not_offered_again_on_the_next_unlock() {
        val identity = generated_key("Identity")
        val other = generated_key("Other")
        store.put(ByteArray(32) { 5 })
        answer_publishes { throw if (it.password_hash == null) needs_sign_in() else ApiError.InvalidCredentials }

        sign_in_with(identity) { published(other) }
        wait_for_publishes(2)
        LockKeyHolder.close()
        unlock()
        wait_for_publishes(2)

        assertEquals(identity, store.get_identity_key())
        assertEquals(0, vault_puts.get())
    }

    @Test
    fun new_key_waiting_for_a_proof_is_published_later_instead_of_another_one() {
        val identity = non_standard_key()
        var online = false
        store.put(ByteArray(32) { 5 })
        answer_publishes {
            when {
                it.password_hash == null -> throw needs_sign_in()
                !online -> throw ApiError.NetworkError
                else -> RepublishPgpKeyResponse("", true)
            }
        }

        sign_in_with(identity) { published(identity, sealable = false) }
        wait_for_publishes(2)
        online = true
        LockKeyHolder.close()
        unlock()
        wait_for_publishes(4)

        assertEquals(1, vault_puts.get())
        assertEquals(1, sent.map { it.fingerprint }.distinct().size)
        assertEquals(1, server_vault().getJSONArray("previous_keys").length())
        assertEquals(identity, store.get_identity_key())
    }

    private fun use_account(id: String, identity: String) {
        store.put_user_id(id)
        store.put_identity_key(identity)
        store.put_passphrase(passphrase_text.toByteArray(Charsets.UTF_8))
        store.put(ByteArray(32) { 6 })
    }

    private fun assert_nothing_is_sent_after(looked_up: CountDownLatch) {
        assertTrue(looked_up.await(wait_ms, TimeUnit.MILLISECONDS))
        Thread.sleep(5_000L)
        assertEquals(0, sent.size)
        assertEquals(0, vault_puts.get())
    }

    @Test
    fun account_change_during_the_lookup_sends_no_key_when_none_is_published() {
        val identity = generated_key("Identity")
        val second = generated_key("Second")
        val looked_up = CountDownLatch(1)
        answer_publishes { RepublishPgpKeyResponse("", true) }

        sign_in_with(identity) {
            use_account("user-second", second)
            looked_up.countDown()
            throw ApiError.NotFoundError
        }

        assert_nothing_is_sent_after(looked_up)
        assertEquals(second, store.get_identity_key())
    }

    @Test
    fun account_change_during_the_lookup_sends_no_key_and_no_proof_when_another_is_published() {
        val identity = generated_key("Identity")
        val second = generated_key("Second")
        val looked_up = CountDownLatch(1)
        store.put(ByteArray(32) { 5 })
        answer_publishes { if (it.password_hash == null) throw needs_sign_in() else RepublishPgpKeyResponse("", true) }

        sign_in_with(identity) {
            use_account("user-second", second)
            looked_up.countDown()
            published(second)
        }

        assert_nothing_is_sent_after(looked_up)
        assertEquals(second, store.get_identity_key())
    }

    @Test
    fun account_change_during_the_first_send_offers_no_proof() {
        val identity = generated_key("Identity")
        val other = generated_key("Other")
        val second = generated_key("Second")
        store.put(ByteArray(32) { 5 })
        answer_publishes {
            use_account("user-second", second)
            throw needs_sign_in()
        }

        sign_in_with(identity) { published(other) }
        wait_for_publishes(1)

        assertEquals(null, sent[0].password_hash)
        assertTrue(sent[0].fingerprint.equals(fingerprint_of(identity), ignoreCase = true))
        assertEquals(second, store.get_identity_key())
    }

    @Test
    fun account_change_and_return_during_the_lookup_publishes_on_the_next_unlock_only() {
        val identity = generated_key("Identity")
        val second = generated_key("Second")
        val lookups = AtomicInteger(0)
        val looked_up = CountDownLatch(1)
        answer_publishes { RepublishPgpKeyResponse("", true) }

        sign_in_with(identity) {
            if (lookups.incrementAndGet() == 1) {
                use_account("user-second", second)
                use_account(user_id, identity)
                looked_up.countDown()
            }
            throw ApiError.NotFoundError
        }
        assert_nothing_is_sent_after(looked_up)

        LockKeyHolder.close()
        unlock()
        wait_for_publishes(1)

        assertTrue(sent[0].fingerprint.equals(fingerprint_of(identity), ignoreCase = true))
        assertEquals(identity, store.get_identity_key())
    }

    @Test
    fun account_change_before_the_vault_repair_leaves_the_second_vault_as_it_is() = runBlocking {
        val earlier = "earlier test passphrase"
        val second = PgpKeyGenerator.generate("Second", "second@example.com", earlier.toCharArray()).armored_private_key
        store.put_identity_key(generated_key("Identity"))
        seed_vault(JSONObject().put("identity_key", second))
        store = spyk(store)
        var switch_on_read = false
        every { store.get_passphrase() } answers {
            if (switch_on_read) {
                switch_on_read = false
                store.put_user_id("user-second")
            }
            callOriginal()
        }
        val repository = build_repository()
        switch_on_read = true

        val outcome = runCatching { repository.repair_vault_pgp_keys(earlier) }

        assertTrue(outcome.exceptionOrNull() is PublishOwnerChangedException)
        assertEquals("user-second", store.get_user_id())
        assertEquals(0, vault_gets.get())
        assertEquals(0, vault_puts.get())
    }

    private fun repository_for_profile(identity: String, profile_id: String, on_profile: () -> Unit): AuthRepository {
        store.put_identity_key(identity)
        store.put_user_email("moved@example.com")
        seed_vault(JSONObject().put("identity_key", identity))
        answer_publishes { RepublishPgpKeyResponse("", true) }
        coEvery { encryption_api.get_pgp_key_info() } answers { published(checkNotNull(store.get_identity_key())) }
        coEvery { auth_api.me() } answers {
            on_profile()
            UserInfo(
                user_id = profile_id,
                email = "moved@example.com",
                display_name = "Repair",
                pgp_uid_update_required = true,
            )
        }
        return build_repository()
    }

    @Test
    fun profile_refresh_adds_the_address_for_the_same_account() = runBlocking {
        val identity = generated_key("Identity")
        val repository = repository_for_profile(identity, user_id) {}

        repository.refresh_profile()

        assertEquals(1, sent.size)
        assertEquals(1, vault_puts.get())
        assertNotEquals(identity, store.get_identity_key())
    }

    @Test
    fun profile_refresh_keeps_the_replaced_identity_key_for_older_data() = runBlocking {
        val identity = generated_key("Identity")
        val repository = repository_for_profile(identity, user_id) {}

        repository.refresh_profile()

        assertNotEquals(identity, store.get_identity_key())
        assertTrue(store.get_previous_keys().orEmpty().contains(identity))
    }

    @Test
    fun address_step_keeps_the_replaced_identity_key_for_older_data() = runBlocking {
        val dotted_email = "repair.case@astermail.org"
        val identity = generated_key("Identity")
        store.put_identity_key(identity)
        store.put_user_email(dotted_email)
        seed_vault(JSONObject().put("identity_key", identity))
        answer_publishes { RepublishPgpKeyResponse("", true) }
        coEvery { auth_api.me() } returns UserInfo(user_id = user_id, email = dotted_email, display_name = "Repair")
        coEvery { encryption_api.get_pgp_key_info() } returns published(identity)

        build_repository().refresh_profile()

        assertNotEquals(identity, store.get_identity_key())
        assertTrue(store.get_previous_keys().orEmpty().contains(identity))
    }

    @Test
    fun account_change_during_the_profile_refresh_leaves_the_second_key_as_it_is() = runBlocking {
        val second = generated_key("Second")
        val repository = repository_for_profile(generated_key("Identity"), user_id) {
            use_account("user-second", second)
        }

        repository.refresh_profile()

        assertEquals(0, sent.size)
        assertEquals(0, vault_puts.get())
        assertEquals(second, store.get_identity_key())
    }

    @Test
    fun account_change_during_a_profile_refresh_without_an_id_keeps_the_second_address() = runBlocking {
        val second = generated_key("Second")
        val repository = repository_for_profile(generated_key("Identity"), "") {
            use_account("user-second", second)
            store.put_user_email("second@example.com")
        }

        repository.refresh_profile()

        assertEquals("second@example.com", store.get_user_email())
        assertEquals(0, sent.size)
        assertEquals(0, vault_puts.get())
        assertEquals(second, store.get_identity_key())
    }

    @Test
    fun profile_refresh_without_a_session_account_changes_no_key() = runBlocking {
        store = SessionKeyStore(null)
        store.put_passphrase(passphrase_text.toByteArray(Charsets.UTF_8))
        val identity = generated_key("Identity")
        val repository = repository_for_profile(identity, user_id) {}

        repository.refresh_profile()

        assertEquals(0, sent.size)
        assertEquals(0, vault_puts.get())
        assertEquals(identity, store.get_identity_key())
    }

    @Test
    fun address_step_runs_again_after_an_account_change() = runBlocking {
        val dotted_email = "repair.case@astermail.org"
        val identity = generated_key("Identity")
        val second = generated_key("Second")
        store.put_identity_key(identity)
        store.put_user_email(dotted_email)
        seed_vault(JSONObject().put("identity_key", identity))
        answer_publishes { RepublishPgpKeyResponse("", true) }
        coEvery { auth_api.me() } returns UserInfo(user_id = user_id, email = dotted_email, display_name = "Repair")
        val lookups = AtomicInteger(0)
        coEvery { encryption_api.get_pgp_key_info() } answers {
            if (lookups.incrementAndGet() == 1) {
                use_account("user-second", second)
                published(second)
            } else {
                published(identity)
            }
        }
        val repository = build_repository()

        repository.refresh_profile()
        assertEquals(1, lookups.get())
        assertEquals(0, sent.size)
        use_account(user_id, identity)
        repository.refresh_profile()

        assertTrue(lookups.get() > 1)
        assertEquals(1, sent.size)
        assertEquals(1, vault_puts.get())
        assertNotEquals(identity, store.get_identity_key())
    }

    @Test
    fun publish_step_runs_again_after_an_account_change_during_the_profile_request() {
        val identity = generated_key("Identity")
        val second = generated_key("Second")
        val lookups = AtomicInteger(0)
        val profiles = AtomicInteger(0)
        val changed = CountDownLatch(1)
        val looked_up_again = CountDownLatch(2)
        coEvery { auth_api.me() } answers {
            if (profiles.incrementAndGet() == 1) {
                use_account("user-second", second)
                changed.countDown()
            }
            throw ApiError.NotFoundError
        }

        sign_in_with(identity) {
            lookups.incrementAndGet()
            looked_up_again.countDown()
            published(identity)
        }
        assertTrue(changed.await(wait_ms, TimeUnit.MILLISECONDS))
        Thread.sleep(1_000L)
        assertEquals(1, lookups.get())

        use_account(user_id, identity)
        LockKeyHolder.close()
        unlock()

        assertTrue(looked_up_again.await(wait_ms, TimeUnit.MILLISECONDS))
        assertEquals(0, vault_puts.get())
    }
}
