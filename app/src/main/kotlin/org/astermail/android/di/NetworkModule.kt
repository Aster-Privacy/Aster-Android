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

package org.astermail.android.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import org.astermail.android.api.ApiClient
import org.astermail.android.api.BuildConfig
import org.astermail.android.api.TokenProvider
import org.astermail.android.api.account.AccountApi
import org.astermail.android.api.account.AccountApiImpl
import org.astermail.android.api.account.PrimaryAddressApi
import org.astermail.android.api.account.PrimaryAddressApiImpl
import org.astermail.android.api.found_us.FoundUsApi
import org.astermail.android.api.found_us.FoundUsApiImpl
import org.astermail.android.api.aliases.AliasDetailApi
import org.astermail.android.api.aliases.AliasDetailApiImpl
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.AuthApiImpl
import org.astermail.android.api.auth.RefreshOutcome
import org.astermail.android.api.auth.SessionRefresher
import org.astermail.android.api.auth.SessionTokenProvider
import org.astermail.android.api.billing.BillingApi
import org.astermail.android.api.billing.BillingApiImpl
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.ExternalAccountsApiImpl
import org.astermail.android.api.imports.ImportApi
import org.astermail.android.api.imports.ImportApiImpl
import org.astermail.android.api.contacts.ContactsApi
import org.astermail.android.api.contacts.ContactsApiImpl
import org.astermail.android.api.csrf.CsrfApi
import org.astermail.android.api.csrf.CsrfApiImpl
import org.astermail.android.api.autoforward.AutoForwardApi
import org.astermail.android.api.autoforward.AutoForwardApiImpl
import org.astermail.android.api.mail_rules.MailRuleScriptApi
import org.astermail.android.api.mail_rules.MailRuleScriptApiImpl
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.MailRulesApiImpl
import org.astermail.android.api.developer.DeveloperApi
import org.astermail.android.api.developer.DeveloperApiImpl
import org.astermail.android.api.recovery.RecoveryApi
import org.astermail.android.api.recovery.RecoveryApiImpl
import org.astermail.android.api.recovery_email.RecoveryEmailApi
import org.astermail.android.api.recovery_email.RecoveryEmailApiImpl
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.FamilyApiImpl
import org.astermail.android.api.ghost.GhostAliasApi
import org.astermail.android.api.ghost.GhostAliasApiImpl
import org.astermail.android.api.snooze.SnoozeApi
import org.astermail.android.api.snooze.SnoozeApiImpl
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.labels.LabelsApiImpl
import org.astermail.android.api.tags.TagsApi
import org.astermail.android.api.tags.TagsApiImpl
import org.astermail.android.api.templates.TemplatesApi
import org.astermail.android.api.templates.TemplatesApiImpl
import org.astermail.android.api.totp.TotpApi
import org.astermail.android.api.totp.TotpApiImpl
import org.astermail.android.api.vacation.VacationReplyApi
import org.astermail.android.api.vacation.VacationReplyApiImpl
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.KeysApiImpl
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetApiImpl
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailApiImpl
import org.astermail.android.api.domains.BimiApi
import org.astermail.android.api.domains.BimiApiImpl
import org.astermail.android.api.domains.DomainPurchaseApi
import org.astermail.android.api.domains.DomainPurchaseApiImpl
import org.astermail.android.api.preferences.PreferencesApi
import org.astermail.android.api.preferences.PreferencesApiImpl
import org.astermail.android.api.settings.SettingsApi
import org.astermail.android.api.settings.SettingsApiImpl
import org.astermail.android.api.scheduled.ScheduledApi
import org.astermail.android.api.scheduled.ScheduledApiImpl
import org.astermail.android.api.send.SendApi
import org.astermail.android.api.send.SendApiImpl
import org.astermail.android.api.devices.DeviceCodeApi
import org.astermail.android.api.devices.DeviceCodeApiImpl
import org.astermail.android.api.guard.GuardApi
import org.astermail.android.api.guard.GuardApiImpl
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.api.security.SecurityApiImpl
import org.astermail.android.api.signatures.SignaturesApi
import org.astermail.android.api.signatures.SignaturesApiImpl
import org.astermail.android.api.subscriptions.SubscriptionsApi
import org.astermail.android.api.subscriptions.SubscriptionsApiImpl
import org.astermail.android.api.user.UserApi
import org.astermail.android.api.user.UserApiImpl
import org.astermail.android.auth.AccountBoundRefresh
import org.astermail.android.auth.RotatedTokens
import org.astermail.android.auth.SessionRefreshGate
import org.astermail.android.auth.same_account
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.TokenStore

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provide_token_provider(
        token_store: TokenStore,
        session_refresher: dagger.Lazy<SessionRefresher>,
    ): TokenProvider = SessionTokenProvider(
        read_access_token = { token_store.access_token },
        read_refresh_token = { token_store.refresh_token },
        refresh_session = { session_refresher.get().refresh() },
        clear_tokens = { token_store.clear() },
    )

    @Provides
    @Singleton
    fun provide_session_refresher(
        token_store: TokenStore,
        auth_api: dagger.Lazy<AuthApi>,
        api_client: dagger.Lazy<ApiClient>,
        session_snapshot_store: SessionSnapshotStore,
        account_store: AccountStore,
        session_key_store: SessionKeyStore,
    ): SessionRefresher {
        val account_bound = AccountBoundRefresh(
            gate = SessionRefreshGate.mutex,
            read_access_token = { token_store.access_token },
            read_refresh_token = { token_store.refresh_token },
            resolve_owner = { subject ->
                subject?.let { sub -> account_store.get_all().firstOrNull { same_account(it.id, sub) }?.id ?: sub }
                    ?: session_key_store.get_user_id()
            },
            call_refresh = { presented ->
                val response = auth_api.get().refresh(presented)
                RotatedTokens(response.access_token, response.refresh_token)
            },
            read_csrf = { api_client.get().get_csrf() },
            restore_csrf = { csrf -> api_client.get().set_csrf(csrf) },
            save_current = { access, refresh ->
                token_store.save(access, refresh)
                api_client.get().invalidate_bearer_cache()
            },
            save_for_account = { account_id, expected_refresh, access, refresh, csrf ->
                session_snapshot_store.update_tokens(account_id, expected_refresh, access, refresh, csrf)
            },
        )
        return SessionRefresher(
            read_refresh_token = { token_store.refresh_token },
            perform_refresh = { presented -> account_bound.refresh(presented) },
            access_token_valid = {
                org.astermail.android.api.auth.access_token_still_valid(
                    token_store.access_token,
                    System.currentTimeMillis() / 1000L,
                )
            },
        )
    }

    @Provides
    @Singleton
    fun provide_api_client(
        @ApplicationContext context: Context,
        token_provider: TokenProvider,
        token_store: TokenStore,
        session_refresher: dagger.Lazy<SessionRefresher>,
    ): ApiClient {
        lateinit var client: ApiClient
        client = ApiClient(
            base_url = BuildConfig.API_BASE_URL,
            release_name = BuildConfig.VERSION_NAME,
            allow_cleartext_for_test = BuildConfig.API_BASE_URL.startsWith("http://"),
            token_provider = token_provider,
            on_csrf_changed = { token -> token_store.save_csrf(token) },
            initial_csrf = token_store.csrf_token,
            device_id = org.astermail.android.api.DeviceIdStore.get(context),
            csrf_refresher = {
                if (session_refresher.get().refresh() == RefreshOutcome.Success) {
                    client.get_csrf()
                } else {
                    null
                }
            },
        )
        return client
    }

    @Provides
    @Singleton
    fun provide_auth_api(client: ApiClient): AuthApi = AuthApiImpl(client)

    @Provides
    @Singleton
    fun provide_account_api(client: ApiClient): AccountApi = AccountApiImpl(client)

    @Provides
    @Singleton
    fun provide_primary_address_api(client: ApiClient): PrimaryAddressApi =
        PrimaryAddressApiImpl(client)

    @Provides
    @Singleton
    fun provide_found_us_api(client: ApiClient): FoundUsApi =
        FoundUsApiImpl(client)

    @Provides
    @Singleton
    fun provide_user_api(client: ApiClient): UserApi = UserApiImpl(client)

    @Provides
    @Singleton
    fun provide_keys_api(client: ApiClient): KeysApi = KeysApiImpl(client).also { api ->
        org.astermail.android.api.keys.BoundWriteSwitches.bind_refresher { api.get_account_key_capabilities() }
        org.astermail.android.crypto.FieldFormat.write_source = { org.astermail.android.api.keys.BoundWriteSwitches.field() }
    }

    @Provides
    @Singleton
    fun provide_ratchet_api(client: ApiClient): RatchetApi = RatchetApiImpl(client).also { api ->
        org.astermail.android.crypto.sync_format_readiness.install_api(api)
        org.astermail.android.crypto.stored_key_readiness.install { api.fetch_stored_key_readiness() }
    }

    @Provides
    @Singleton
    fun provide_csrf_api(client: ApiClient): CsrfApi = CsrfApiImpl(client)

    @Provides
    @Singleton
    fun provide_mail_api(client: ApiClient): MailApi = MailApiImpl(client)

    @Provides
    @Singleton
    fun provide_settings_api(client: ApiClient): SettingsApi = SettingsApiImpl(client)

    @Provides
    @Singleton
    fun provide_domain_purchase_api(client: ApiClient): DomainPurchaseApi = DomainPurchaseApiImpl(client)

    @Provides
    @Singleton
    fun provide_bimi_api(client: ApiClient): BimiApi = BimiApiImpl(client)

    @Provides
    @Singleton
    fun provide_alias_detail_api(client: ApiClient): AliasDetailApi = AliasDetailApiImpl(client)

    @Provides
    @Singleton
    fun provide_contacts_api(client: ApiClient): ContactsApi = ContactsApiImpl(client)

    @Provides
    @Singleton
    fun provide_labels_api(client: ApiClient): LabelsApi = LabelsApiImpl(client)

    @Provides
    @Singleton
    fun provide_tags_api(client: ApiClient): TagsApi = TagsApiImpl(client)

    @Provides
    @Singleton
    fun provide_preferences_api(client: ApiClient): PreferencesApi = PreferencesApiImpl(client)

    @Provides
    @Singleton
    fun provide_signatures_api(client: ApiClient): SignaturesApi = SignaturesApiImpl(client)

    @Provides
    @Singleton
    fun provide_family_api(client: ApiClient): FamilyApi = FamilyApiImpl(client)

    @Provides
    @Singleton
    fun provide_ghost_alias_api(client: ApiClient): GhostAliasApi = GhostAliasApiImpl(client)

    @Provides
    @Singleton
    fun provide_snooze_api(client: ApiClient): SnoozeApi = SnoozeApiImpl(client)

    @Provides
    @Singleton
    fun provide_auto_forward_api(client: ApiClient): AutoForwardApi = AutoForwardApiImpl(client)

    @Provides
    @Singleton
    fun provide_mail_rules_api(client: ApiClient): MailRulesApi = MailRulesApiImpl(client)

    @Provides
    @Singleton
    fun provide_mail_rule_script_api(client: ApiClient): MailRuleScriptApi = MailRuleScriptApiImpl(client)

    @Provides
    @Singleton
    fun provide_developer_api(client: ApiClient): DeveloperApi = DeveloperApiImpl(client)

    @Provides
    @Singleton
    fun provide_recovery_api(client: ApiClient): RecoveryApi = RecoveryApiImpl(client)

    @Provides
    @Singleton
    fun provide_recovery_email_api(client: ApiClient): RecoveryEmailApi =
        RecoveryEmailApiImpl(client)

    @Provides
    @Singleton
    fun provide_templates_api(client: ApiClient): TemplatesApi = TemplatesApiImpl(client)

    @Provides
    @Singleton
    fun provide_totp_api(client: ApiClient): TotpApi = TotpApiImpl(client)

    @Provides
    @Singleton
    fun provide_vacation_reply_api(client: ApiClient): VacationReplyApi =
        VacationReplyApiImpl(client)

    @Provides
    @Singleton
    fun provide_subscriptions_api(client: ApiClient): SubscriptionsApi =
        SubscriptionsApiImpl(client)

    @Provides
    @Singleton
    fun provide_billing_api(client: ApiClient): BillingApi = BillingApiImpl(client)

    @Provides
    @Singleton
    fun provide_import_api(client: ApiClient): ImportApi = ImportApiImpl(client)

    @Provides
    @Singleton
    fun provide_external_accounts_api(client: ApiClient): ExternalAccountsApi = ExternalAccountsApiImpl(client)

    @Provides
    @Singleton
    fun provide_scheduled_api(client: ApiClient): ScheduledApi = ScheduledApiImpl(client)

    @Provides
    @Singleton
    fun provide_send_api(client: ApiClient): SendApi = SendApiImpl(client)

    @Provides
    @Singleton
    fun provide_security_api(client: ApiClient): SecurityApi = SecurityApiImpl(client)

    @Provides
    @Singleton
    fun provide_device_code_api(client: ApiClient): DeviceCodeApi = DeviceCodeApiImpl(client)

    @Provides
    @Singleton
    fun provide_guard_api(client: ApiClient): GuardApi = GuardApiImpl(client)

    @Provides
    @Singleton
    fun provide_encryption_api(client: ApiClient): org.astermail.android.api.encryption.EncryptionApi =
        org.astermail.android.api.encryption.EncryptionApiImpl(client)
}
