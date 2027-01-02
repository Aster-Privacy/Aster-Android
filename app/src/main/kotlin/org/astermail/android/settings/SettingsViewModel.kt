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

package org.astermail.android.settings

import org.astermail.android.BuildConfig
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import org.astermail.android.R
import org.astermail.android.localized_api_error
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.crypto.AccountField
import org.astermail.android.crypto.AccountFieldRead
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.PreferenceRecord
import org.astermail.android.mail.DecryptVerdict
import org.astermail.android.mail.capture_decrypt_readiness
import org.astermail.android.mail.classify_decrypt_failure
import org.astermail.android.mail.decrypt_settle_delays_ms
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.security.TwoFactorPromptSignals
import org.astermail.android.security.next_two_factor_snooze
import org.astermail.android.security.parse_account_created_at_ms
import org.astermail.android.api.ApiError
import org.astermail.android.api.UpgradeEventBus
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.UserInfo
import org.astermail.android.api.developer.ApiKeyInfo
import org.astermail.android.api.developer.CreateApiKeyRequest
import org.astermail.android.api.developer.DeveloperApi
import org.astermail.android.api.developer.WebhookInfo
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.FamilySeatUsage
import org.astermail.android.api.family.ReservedAddress
import org.astermail.android.api.family.family_seat_usage
import org.astermail.android.api.aliases.AddPinRequest
import org.astermail.android.api.aliases.AliasRuleActions
import org.astermail.android.api.aliases.AliasRuleCondition
import org.astermail.android.api.aliases.CreateAliasContactRequest
import org.astermail.android.api.aliases.CreateAliasRuleRequest
import org.astermail.android.api.aliases.SENDER_PIN_MODE_OFF
import org.astermail.android.api.aliases.UpdateAliasRuleRequest
import org.astermail.android.api.ghost.CreateGhostAliasRequest
import org.astermail.android.api.ghost.GHOST_ALIAS_DOMAIN
import org.astermail.android.api.ghost.GhostAlias
import org.astermail.android.api.ghost.GhostAliasApi
import org.astermail.android.api.labels.BulkReorderLabelsRequest
import org.astermail.android.api.labels.CreateLabelRequest
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.labels.ReferralHistoryItem
import org.astermail.android.api.labels.ReferralInfoResponse
import org.astermail.android.api.labels.ReorderLabelEntry
import org.astermail.android.api.labels.RemoveFolderPasswordRequest
import org.astermail.android.api.labels.SetFolderPasswordRequest
import org.astermail.android.api.labels.UpdateLabelRequest
import org.astermail.android.api.labels.VerifyFolderPasswordRequest
import org.astermail.android.folders.append_sort_order
import org.astermail.android.folders.apply_folder_orders
import org.astermail.android.folders.folder_children
import org.astermail.android.folders.folder_sibling_group
import org.astermail.android.folders.is_custom_folder
import org.astermail.android.folders.place_folder_among_siblings
import org.astermail.android.folders.previous_folder_orders
import org.astermail.android.folders.resort_after_rename
import org.astermail.android.folders.restore_folder_orders
import org.astermail.android.folders.sort_folder_tree_a_z
import org.astermail.android.api.tags.CreateTagRequest
import org.astermail.android.labels.tag_name_readable
import org.astermail.android.recovery.open_recovery_email
import org.astermail.android.api.tags.TagItem
import org.astermail.android.api.tags.TagsApi
import org.astermail.android.api.tags.UpdateTagRequest
import org.astermail.android.api.preferences.PreferencesApi
import org.astermail.android.api.preferences.PreferencesSaveResult
import org.astermail.android.api.preferences.SaveEncryptedPreferencesRequest
import org.astermail.android.api.preferences.SaveVersionedPreferencesRequest
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.preferences.effective_theme_values
import org.astermail.android.api.preferences.encode_preferences_preserving_unknown
import org.astermail.android.api.preferences.merge_decrypted_preferences
import org.astermail.android.api.preferences.rebase_preferences_changes
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.astermail.android.api.recovery_email.RecoveryEmailApi
import org.astermail.android.api.recovery_email.RecoveryEmailApiImpl
import org.astermail.android.api.recovery_email.RecoveryEmailError
import org.astermail.android.api.recovery_email.SaveRecoveryEmailRequest
import org.astermail.android.api.recovery_email.BackfillServerEncRequest
import org.astermail.android.api.security.AuditEvent
import org.astermail.android.api.security.HardwareKey
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.api.security.SetLoginAlertRequest
import org.astermail.android.api.security.StepUpKeyAssertion
import org.astermail.android.api.security.TrustedDevice
import org.astermail.android.api.settings.AddDomainRequest
import org.astermail.android.api.settings.AliasDirectory
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.DeletedAliasInfo
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.astermail.android.api.settings.DomainAddressWebsitesRow
import org.astermail.android.api.settings.AliasPreferences
import org.astermail.android.api.settings.AliasRun
import org.astermail.android.api.settings.AllowSenderRequest
import org.astermail.android.api.settings.AllowedSenderInfo
import org.astermail.android.api.settings.BlockSenderRequest
import org.astermail.android.api.settings.BulkAddAddressItem
import org.astermail.android.api.settings.BulkAddAddressesRequest
import org.astermail.android.api.settings.BulkCreateAliasItem
import org.astermail.android.api.settings.BulkCreateAliasRequest
import org.astermail.android.api.settings.BlockedSenderInfo
import org.astermail.android.api.settings.BlockedSenderPreferences
import org.astermail.android.api.settings.UpdateBlockedSenderRequest
import org.astermail.android.api.settings.CheckAliasAvailabilityRequest
import org.astermail.android.api.settings.RekeyAliasEntry
import org.astermail.android.api.settings.RekeyAliasesRequest
import org.astermail.android.api.settings.CreateAliasRequest
import org.astermail.android.api.settings.NormalizeAliasRequest
import org.astermail.android.api.settings.CreateDirectoryRequest
import org.astermail.android.api.settings.CreateDomainAddressRequest
import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.api.settings.UpdateDomainAddressRequest
import org.astermail.android.api.settings.DirectoryAvailabilityRequest
import org.astermail.android.api.settings.FeedbackRequest
import org.astermail.android.api.settings.SecurityStatusResponse
import org.astermail.android.api.settings.SessionInfo
import org.astermail.android.api.settings.SettingsApi
import org.astermail.android.api.settings.StorageOverview
import org.astermail.android.api.settings.SubscriptionInfo
import org.astermail.android.api.settings.UpdateAliasPreferencesRequest
import org.astermail.android.api.settings.UpdateAliasRequest
import org.astermail.android.api.settings.UpdateDirectoryRequest
import org.astermail.android.api.settings.UpdateDomainRequest
import org.astermail.android.api.subscriptions.SubscriptionsApi
import org.astermail.android.api.user.Badge
import org.astermail.android.api.user.UserApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.ArchivedBlob
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TextSize
import org.astermail.android.storage.ThemeMode
import org.astermail.android.storage.ThemeStore
import org.astermail.android.storage.TokenStore

data class BlockedSenderView(
    val id: String,
    val sender_token: String,
    val address: String,
    val is_domain: Boolean,
    val created_at: String?,
    val mode: BlockMode = BlockMode.spam,
)

data class AllowedSenderView(
    val id: String,
    val sender_token: String,
    val address: String,
    val is_domain: Boolean,
    val created_at: String?,
)

data class SettingsUiState(
    val user: UserInfo? = null,
    val sessions: List<SessionInfo> = emptyList(),
    val sessions_loading: Boolean = false,
    val sessions_loaded: Boolean = false,
    val sessions_load_failed: Boolean = false,
    val revoking_session_ids: Set<String> = emptySet(),
    val revoking_all_sessions: Boolean = false,
    val sessions_held: org.astermail.android.guard.guard_held_notice? = null,
    val recovery_email_held: org.astermail.android.guard.guard_held_notice? = null,
    val pgp_export_held: org.astermail.android.guard.guard_held_notice? = null,
    val hardware_key_held: org.astermail.android.guard.guard_held_notice? = null,
    val blocked_senders: List<BlockedSenderView> = emptyList(),
    val blocked_senders_loading: Boolean = false,
    val blocked_senders_loaded: Boolean = false,
    val labels_loaded_types: Set<String> = emptySet(),
    val all_labels_fetched: Boolean = false,
    val tags_loaded: Boolean = false,
    val blocked_senders_error: String? = null,
    val blocked_senders_default_mode: BlockMode = BlockMode.default_mode,
    val allowed_senders: List<AllowedSenderView> = emptyList(),
    val allowed_senders_loading: Boolean = false,
    val allowed_senders_loaded: Boolean = false,
    val allowed_senders_error: String? = null,
    val aliases: List<AliasInfo> = emptyList(),
    val max_aliases: Int = 0,
    val short_aliases_allowed: Boolean = false,
    val custom_domain_addresses: List<CustomDomainAddressInfo> = emptyList(),
    val domains: List<CustomDomain> = emptyList(),
    val domains_loading: Boolean = false,
    val domain_dns_records: Map<String, List<org.astermail.android.api.settings.DnsRecord>> = emptyMap(),
    val domain_health: Map<String, org.astermail.android.api.settings.DomainHealth> = emptyMap(),
    val storage: StorageOverview? = null,
    val subscription: SubscriptionInfo? = null,
    val subscription_load_failed: Boolean = false,
    val subscription_loading: Boolean = false,
    val subscription_error: String? = null,
    val subscription_cached: Boolean = false,
    val security_status: SecurityStatusResponse? = null,
    val labels: List<LabelItem> = emptyList(),
    val tags: List<TagItem> = emptyList(),
    val tag_unread_counts: Map<String, Int> = emptyMap(),
    val referral: ReferralInfoResponse? = null,
    val referral_history: List<ReferralHistoryItem> = emptyList(),
    val referral_load_failed: Boolean = false,
    val preferences: UserPreferences? = null,
    val preferences_authoritative: Boolean = false,
    val preferences_cached: Boolean = false,
    val preferences_locked: Boolean = false,
    val reserved_addresses: List<ReservedAddress> = emptyList(),
    val family_seats: FamilySeatUsage? = null,
    val ghost_aliases: List<GhostAlias> = emptyList(),
    val api_keys: List<ApiKeyInfo> = emptyList(),
    val api_key_creating: Boolean = false,
    val webhooks: List<WebhookInfo> = emptyList(),
    val directories: List<AliasDirectory> = emptyList(),
    val directories_loading: Boolean = false,
    val smtp_tokens: List<org.astermail.android.api.settings.SmtpTokenRow> = emptyList(),
    val smtp_tokens_loading: Boolean = false,
    val smtp_tokens_loaded: Boolean = false,
    val smtp_tokens_load_failed: Boolean = false,
    val smtp_token_creating: Boolean = false,
    val smtp_token_created: org.astermail.android.api.settings.CreateSmtpTokenResponse? = null,
    val smtp_token_create_error: String? = null,
    val smtp_token_renaming: Boolean = false,
    val smtp_token_rename_error: String? = null,
    val smtp_token_renamed_id: String? = null,
    val deleted_aliases: List<DecryptedDeletedAlias> = emptyList(),
    val deleted_aliases_loading: Boolean = false,
    val alias_preferences: AliasPreferences? = null,
    val alias_preferences_load_failed: Boolean = false,
    val alias_offered_domains: List<String>? = null,
    val twin_address: org.astermail.android.api.settings.TwinAddressResponse? = null,
    val twin_address_verified: Boolean = false,
    val aliases_loaded: Boolean = false,
    val custom_domain_addresses_loaded: Boolean = false,
    val ghost_aliases_settled: Boolean = false,
    val aliases_settled: Boolean = false,
    val custom_domain_addresses_settled: Boolean = false,
    val sending_blocked_alias_ids: Set<String> = emptySet(),
    val sending_blocked_domain_address_ids: Set<String> = emptySet(),
    val sending_blocked_primary: Boolean = false,
    val sending_blocks_loaded: Boolean = false,
    val sending_block_pending_ids: Set<String> = emptySet(),
    val expanded_alias_ids: Set<String> = emptySet(),
    val collapsed_alias_ids: Set<String> = emptySet(),
    val alias_details: Map<String, AliasDetailState> = emptyMap(),
    val mail_rules: List<org.astermail.android.api.mail_rules.MailRule> = emptyList(),
    val recovery_email_address: String? = null,
    val recovery_email_set: Boolean = false,
    val recovery_email_known: Boolean = false,
    val recovery_email_verified: Boolean = false,
    val recovery_email_needs_server_copy: Boolean = false,
    val allowing_recovery_email_delivery: Boolean = false,
    val recovery_email_step_up_required: Boolean = false,
    val recovery_email_totp_required: Boolean = false,
    val login_alerts_enabled: Boolean? = null,
    val login_alerts_load_failed: Boolean = false,
    val hardware_keys: List<HardwareKey> = emptyList(),
    val hardware_keys_load_failed: Boolean = false,
    val hardware_keys_loaded: Boolean = false,
    val hardware_key_rename_enabled: Boolean = false,
    val is_adding_passkey: Boolean = false,
    val hardware_key_step_up_id: String? = null,
    val hardware_key_step_up: ReauthPrompt = ReauthPrompt(),
    val passkey_reauth: ReauthPrompt? = null,
    val encryption_reauth: ReauthPrompt? = null,
    val trusted_devices: List<TrustedDevice> = emptyList(),
    val trusted_devices_load_failed: Boolean = false,
    val trusted_devices_loaded: Boolean = false,
    val audit_events: List<AuditEvent> = emptyList(),
    val audit_events_load_failed: Boolean = false,
    val audit_events_loaded: Boolean = false,
    val vanguard_enabled: Boolean? = null,
    val vanguard_eligible: Boolean? = null,
    val vanguard_status_load_failed: Boolean = false,
    val security_loading: Boolean = false,
    val pgp_key_info: org.astermail.android.api.encryption.PgpKeyInfo? = null,
    val pgp_key_info_loaded: Boolean = false,
    val external_pgp_key: org.astermail.android.api.encryption.ExternalPgpKeyInfo? = null,
    val external_pgp_key_busy: Boolean = false,
    val recovery_methods: org.astermail.android.api.recovery.RecoveryMethodsResponse? = null,
    val recovery_codes_outdated: Boolean = false,
    val recovery_codes_status: org.astermail.android.api.encryption.RecoveryCodesStatus? = null,
    val recovery_codes_status_load_failed: Boolean = false,
    val recovery_rotation: RecoveryCodesRotation = RecoveryCodesRotation(),
    val encryption_settings: org.astermail.android.api.encryption.EncryptionSettings? = null,
    val spam_settings: org.astermail.android.api.preferences.SpamSettings? = null,
    val encryption_settings_load_failed: Boolean = false,
    val wkd_status: org.astermail.android.api.encryption.WkdStatusResponse? = null,
    val wkd_status_load_failed: Boolean = false,
    val keyserver_status: org.astermail.android.api.encryption.KeyserverStatusResponse? = null,
    val keyserver_publish_address: String? = null,
    val badges: List<Badge> = emptyList(),
    val badge_preferences: org.astermail.android.api.user.BadgePreferences? = null,
    val badges_loaded: Boolean = false,
    val is_loading: Boolean = false,
    val aliases_loading: Boolean = false,
    val error: String? = null,
    val save_status: SaveStatus = SaveStatus.IDLE,
    val action_result: String? = null,
    val muted_categories_override: List<String>? = null,
    val default_sender_id: String? = null,
    val default_sender_loaded: Boolean = false,
    val display_sender_id: String? = null,
    val display_address_entitled: Boolean = false,
    val display_address_loaded: Boolean = false,
    val display_address_saving: Boolean = false,
    val display_address_load_failed: Boolean = false,
    val product_updates: Boolean = true,
    val product_updates_available: Boolean = false,
    val product_updates_settled: Boolean = false,
    val save_sent_copies: Boolean = true,
    val save_sent_copies_available: Boolean = false,
)

enum class SaveStatus { IDLE, SAVING, SAVED, ERROR }

enum class RecoveryRotationPhase { idle, rotating, done, failed }

data class RecoveryCodesRotation(
    val phase: RecoveryRotationPhase = RecoveryRotationPhase.idle,
    val codes: List<String> = emptyList(),
    val error: String? = null,
    val needs_step_up: Boolean = false,
)

data class DecryptedDeletedAlias(
    val id: String,
    val address: String,
    val display_name: String?,
    val deleted_at: String,
)

@kotlinx.serialization.Serializable
data class DecryptedSignature(
    val id: String,
    val name: String,
    val content: String,
    val is_default: Boolean,
    val is_html: Boolean,
    val alias_id: String?,
    val placement: Int?,
    val address_ids: List<String> = listOfNotNull(alias_id),
)

@kotlinx.serialization.Serializable
data class CachedSignatures(
    val multi: Boolean = false,
    val signatures: List<DecryptedSignature> = emptyList(),
)

data class OwnAddressRow(
    val address: String,
    val picture: String?,
    val is_enabled: Boolean,
)

fun own_address_entry_targets(rows: List<OwnAddressRow>): List<String> =
    rows.filter { it.is_enabled }.map { it.address }

fun <T> own_addresses_to_remember(
    rows: List<T>,
    keys_pending: Boolean,
    failed: (T) -> Boolean,
    address: (T) -> String,
): List<String>? {
    if (keys_pending && rows.any(failed)) return null
    return rows.filterNot(failed).map(address).filter { it.substringBefore('@', "").isNotBlank() }
}

private val cached_preferences_json = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private const val SUBSCRIPTION_TTL_MS = 300_000L
private const val TAGS_TTL_MS = 60_000L
private const val SYNC_RELOAD_DEBOUNCE_MS = 300L
private const val PREFERENCES_TTL_MS = 30_000L
private const val DISPLAY_ADDRESS_MAX_AGE_MS = 30_000L

internal fun display_address_reload_due(
    last_load_ms: Long,
    now_ms: Long,
    max_age_ms: Long = DISPLAY_ADDRESS_MAX_AGE_MS,
): Boolean = last_load_ms <= 0L || now_ms - last_load_ms >= max_age_ms
private const val PROFILE_TTL_MS = 60_000L
private const val LIST_TTL_MS = 60_000L
private const val KEY_SETTLE_POLL_MS = 60_000L

private fun <T> keep_settled_rows(
    fresh: List<T>,
    previous: List<T>,
    id_of: (T) -> String,
    failed: (T) -> Boolean,
): List<T> {
    val previous_by_id = previous.filterNot(failed).associateBy(id_of)
    return fresh.mapNotNull { row -> if (!failed(row)) row else previous_by_id[id_of(row)] }
}
private const val MAX_ALIAS_WEBSITES = ALIAS_WEBSITES_MAX_COUNT
private const val IMPORT_BATCH_SIZE = 100
private const val ALIAS_RUN_POLL_MIN_MS = 1200L
private const val ALIAS_RUN_POLL_MAX_MS = 8000L
private const val ALIAS_RUN_POLL_MAX_FAILURES = 5

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val auth_api: AuthApi,
    private val user_api: UserApi,
    private val settings_api: SettingsApi,
    private val labels_api: LabelsApi,
    private val tags_api: TagsApi,
    private val preferences_api: PreferencesApi,
    private val signatures_api: org.astermail.android.api.signatures.SignaturesApi,
    private val family_api: FamilyApi,
    private val ghost_alias_api: GhostAliasApi,
    private val developer_api: DeveloperApi,
    private val subscriptions_api: SubscriptionsApi,
    private val recovery_email_api: RecoveryEmailApi,
    private val security_api: SecurityApi,
    private val encryption_api: org.astermail.android.api.encryption.EncryptionApi,
    private val recovery_api: org.astermail.android.api.recovery.RecoveryApi,
    private val alias_detail_api: org.astermail.android.api.aliases.AliasDetailApi,
    private val mail_rules_api: org.astermail.android.api.mail_rules.MailRulesApi,
    private val keys_api: org.astermail.android.api.keys.KeysApi,
    private val auth_repository: AuthRepository,
    private val session_key_store: SessionKeyStore,
    private val token_store: TokenStore,
    private val preferences_cache: PreferencesCacheStore,
    private val theme_store: ThemeStore,
    val account_store: org.astermail.android.storage.AccountStore,
    @ApplicationContext private val context: Context,
    private val external_pgp_key_store_provider: dagger.Lazy<org.astermail.android.crypto.ExternalPgpKeyStore>? = null,
    private val contacts_repository_provider: dagger.Lazy<org.astermail.android.contacts.ContactsRepository>? = null,
    private val address_directory_provider: dagger.Lazy<org.astermail.android.mail.ratchet.AddressIdentityDirectory>? = null,
) : ViewModel() {

    internal var default_dispatcher: CoroutineDispatcher = Dispatchers.Default
    internal var now_ms: () -> Long = { System.currentTimeMillis() }
    internal var bound_folder_writes_ready: suspend () -> Boolean = {
        org.astermail.android.crypto.stored_key_readiness.is_ready(session_key_store.get_user_id())
    }

    internal var io_dispatcher: CoroutineDispatcher = Dispatchers.IO

    internal var await_session_ready: suspend () -> Unit = {
        await_settings_session(
            signed_in = runCatching { auth_repository.is_signed_in }.getOrNull(),
            session_expired = runCatching { auth_repository.session_expired }.getOrNull(),
        )
        await_settings_network(context)
    }
    internal var settings_load_backoff: List<Long> = settings_load_backoff_ms
    private var hardware_keys_job: kotlinx.coroutines.Job? = null
    private var trusted_devices_job: kotlinx.coroutines.Job? = null
    private var sessions_job: kotlinx.coroutines.Job? = null
    private var audit_log_job: kotlinx.coroutines.Job? = null

    private val _state = MutableStateFlow(SettingsUiState())
    private val alias_run_polls = mutableMapOf<String, kotlinx.coroutines.Job>()
    private var last_subscription_load_ms = 0L
    private var subscription_job: kotlinx.coroutines.Job? = null
    private var last_tags_load_ms = 0L
    private val optimistic_label_tokens = java.util.Collections.newSetFromMap(
        ConcurrentHashMap<String, Boolean>(),
    )
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val _signature_text = MutableStateFlow("")
    val signature_text: StateFlow<String> = _signature_text.asStateFlow()

    private val _signature_loaded = MutableStateFlow(false)
    val signature_loaded: StateFlow<Boolean> = _signature_loaded.asStateFlow()

    private val _signatures = MutableStateFlow<List<DecryptedSignature>>(emptyList())
    val signatures: StateFlow<List<DecryptedSignature>> = _signatures.asStateFlow()

    private val _signature_multi = MutableStateFlow(false)
    val signature_multi: StateFlow<Boolean> = _signature_multi.asStateFlow()

    @Volatile private var default_signature_id: String? = null
    @Volatile private var default_signature_is_html: Boolean = false
    private var load_preferences_job: kotlinx.coroutines.Job? = null
    private var last_preferences_load_ms = 0L
    private var last_default_sender_load_ms = 0L
    private var last_display_address_load_ms = 0L
    private var display_address_generation = 0
    private var last_product_updates_load_ms = 0L
    private var last_sent_copies_load_ms = 0L
    private var sent_copies_generation = 0L
    private var last_profile_load_ms = 0L
    private var last_aliases_load_ms = 0L
    private var alias_key_wait: kotlinx.coroutines.Job? = null
    private var alias_key_wait_attempt = 0
    private var domain_key_wait: kotlinx.coroutines.Job? = null
    private var domain_key_wait_attempt = 0
    private var legacy_routing_heal_done = false
    private var last_mail_rules_load_ms = 0L
    private var last_domain_addresses_load_ms = 0L
    private var last_storage_load_ms = 0L
    private val last_labels_load_ms = ConcurrentHashMap<String, Long>()
    private var save_preferences_job: kotlinx.coroutines.Job? = null
    private var prefs_load_succeeded = false
    private var pending_edit_baseline: UserPreferences? = null
    private var twin_address_job: kotlinx.coroutines.Job? = null
    private var twin_address_generation = 0
    private var account_generation = 0
    private var recovery_rotation_job: kotlinx.coroutines.Job? = null
    private var recovery_outdated_epoch = 0
    private var tags_load_job: kotlinx.coroutines.Job? = null
    private var tags_reload_job: kotlinx.coroutines.Job? = null
    private var labels_reload_job: kotlinx.coroutines.Job? = null
    private var tag_counts_job: kotlinx.coroutines.Job? = null
    private var tags_load_sequence = 0
    private var tags_applied_sequence = 0
    private var tags_mutation_sequence = 0
    private var pending_tag_mutations = 0
    private var tags_reload_deferred = false

    private val account_data_writer = org.astermail.android.crypto.AccountDataWriter(
        session_key_store,
        org.astermail.android.crypto.AccountKeyCapabilities({ keys_api.get_account_key_format_writes() }),
    )
    private var account_uses_encrypted_prefs = false

    init {
        hydrate_cached_preferences()
        hydrate_cached_signatures()
        hydrate_cached_tags()
        hydrate_twin_address()
        hydrate_cached_storage()
        hydrate_cached_subscription()
        load_preferences()
        watch_account_key_readiness()
        watch_identity_key()
        viewModelScope.launch {
            org.astermail.android.billing.SubscriptionEvents.changed.collect { load_subscription(force = true) }
        }
        viewModelScope.launch {
            org.astermail.android.mail.TagCountEvents.changed.collect { refresh_tag_unread_counts() }
        }
        viewModelScope.launch {
            _state.map { label_unread_enabled(it) }.distinctUntilChanged().collect { enabled ->
                if (enabled) refresh_tag_unread_counts() else clear_tag_unread_counts()
            }
        }
    }

    private fun cache_account_key(): String? =
        session_key_store.get_user_id()?.takeIf { it.isNotBlank() }
            ?: account_store.get_current_id()?.takeIf { it.isNotBlank() }

    fun refresh_cached_preferences() {
        hydrate_cached_preferences()
    }

    private fun read_cached_preferences(): UserPreferences? {
        val raw = preferences_cache.read(cache_account_key()) ?: return null
        return runCatching {
            cached_preferences_json.decodeFromString(UserPreferences.serializer(), raw)
        }.getOrNull()
    }

    private fun hydrate_cached_preferences() {
        val cached = read_cached_preferences() ?: return
        _state.value = _state.value.copy(preferences = cached, preferences_cached = true)
        apply_preferences_to_theme_store(cached)
    }

    private fun persist_cached_preferences(prefs: UserPreferences) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(UserPreferences.serializer(), prefs)
        }.getOrNull() ?: return
        preferences_cache.write(key, raw)
    }

    private fun hydrate_cached_storage() {
        if (_state.value.storage != null) return
        val raw = preferences_cache.read_storage(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(StorageOverview.serializer(), raw)
        }.getOrNull() ?: return
        if (cached.total_bytes <= 0L) return
        _state.update { if (it.storage == null) it.copy(storage = cached) else it }
    }

    private fun persist_cached_storage(overview: StorageOverview) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(StorageOverview.serializer(), overview)
        }.getOrNull() ?: return
        preferences_cache.write_storage(key, raw)
    }

    private fun hydrate_cached_subscription() {
        if (_state.value.subscription != null) return
        val raw = preferences_cache.read_subscription(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(SubscriptionInfo.serializer(), raw)
        }.getOrNull() ?: return
        if (cached.effective_plan_name.isNullOrBlank() && cached.status.isNullOrBlank()) return
        _state.update { if (it.subscription == null) it.copy(subscription = cached, subscription_cached = true) else it }
    }

    private fun persist_cached_subscription(sub: SubscriptionInfo) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(SubscriptionInfo.serializer(), sub)
        }.getOrNull() ?: return
        preferences_cache.write_subscription(key, raw)
    }

    fun clear_cached_preferences(account_key: String?) {
        preferences_cache.clear(account_key)
    }

    private fun apply_low_network_preference(prefs: UserPreferences) {
        org.astermail.android.network.low_network_monitor.apply_preference(context, prefs.low_network_mode)
    }

    private fun apply_preferences_to_theme_store(prefs: UserPreferences) {
        apply_low_network_preference(prefs)
        val theme_values = effective_theme_values(prefs)
        val mode = when (theme_values.theme) {
            ThemeMode.light.name -> ThemeMode.light
            ThemeMode.dark.name -> ThemeMode.dark
            else -> ThemeMode.system
        }
        if (theme_store.theme_mode.value != mode) theme_store.set_theme_mode(mode)
        if (theme_store.color_theme.value != theme_values.color_theme) {
            theme_store.set_color_theme(theme_values.color_theme)
        }
        if (theme_store.custom_theme_seed.value != theme_values.custom_theme_seed) {
            theme_store.set_custom_theme_seed(theme_values.custom_theme_seed)
        }
        if (theme_store.custom_theme_overrides.value != prefs.custom_theme_overrides) {
            theme_store.set_custom_theme_overrides(prefs.custom_theme_overrides)
        }
        if (theme_store.font_choice.value != prefs.font_choice) {
            theme_store.set_font_choice(prefs.font_choice)
        }
        val size = when (prefs.font_size_scale) {
            "small" -> TextSize.small
            "large" -> TextSize.large
            "extra_large" -> TextSize.extra_large
            else -> TextSize.default_size
        }
        if (theme_store.text_size.value != size) theme_store.set_text_size(size)
        if (theme_store.high_contrast.value != prefs.high_contrast) {
            theme_store.set_high_contrast(prefs.high_contrast)
        }
        if (theme_store.reduce_transparency.value != prefs.reduce_transparency) {
            theme_store.set_reduce_transparency(prefs.reduce_transparency)
        }
        val effective_reduce_motion = org.astermail.android.api.network.should_reduce_motion(
            reduce_motion = prefs.reduce_motion,
            low_network = org.astermail.android.api.network.low_network_state.active(),
        )
        if (theme_store.reduce_motion.value != effective_reduce_motion) {
            theme_store.set_reduce_motion(effective_reduce_motion)
        }
        if (theme_store.compact_mode.value != prefs.compact_mode) {
            theme_store.set_compact_mode(prefs.compact_mode)
        }
        if (theme_store.text_spacing.value != prefs.text_spacing) {
            theme_store.set_text_spacing(prefs.text_spacing)
        }
        if (theme_store.underline_links.value != prefs.underline_links) {
            theme_store.set_underline_links(prefs.underline_links)
        }
        if (theme_store.hide_scrollbars.value != prefs.hide_scrollbars) {
            theme_store.set_hide_scrollbars(prefs.hide_scrollbars)
        }
        if (theme_store.dyslexia_font.value != prefs.dyslexia_font) {
            theme_store.set_dyslexia_font(prefs.dyslexia_font)
        }
        if (theme_store.haptic_enabled.value != prefs.haptic_enabled) {
            theme_store.set_haptic_enabled(prefs.haptic_enabled)
        }
    }

    fun load_profile(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force &&
            _state.value.user != null &&
            last_profile_load_ms != 0L &&
            now - last_profile_load_ms < PROFILE_TTL_MS
        ) {
            load_default_sender()
            load_display_address()
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(is_loading = true, error = null)
            try {
                val user = auth_api.me()
                last_profile_load_ms = System.currentTimeMillis()
                _state.value = _state.value.copy(user = user, is_loading = false)
                auth_repository.absorb_profile(user)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    error = user_facing_error(t),
                )
            }
        }
        load_default_sender()
        load_display_address()
    }

    fun load_badges() {
        hydrate_cached_badges()
        hydrate_cached_badge_preferences()
        viewModelScope.launch {
            try {
                val result = user_api.fetch_badges()
                _state.value = _state.value.copy(badges = result, badges_loaded = true)
                persist_cached_badges(result)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(badges_loaded = true)
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_badges", t)
            }
        }
        viewModelScope.launch {
            try {
                val prefs = user_api.fetch_badge_preferences()
                _state.value = _state.value.copy(badge_preferences = prefs)
                persist_cached_badge_preferences(prefs)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    badge_preferences = _state.value.badge_preferences
                        ?: org.astermail.android.api.user.BadgePreferences(),
                )
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_badge_preferences", t)
            }
        }
    }

    fun update_badge_preferences(request: org.astermail.android.api.user.UpdateBadgePreferencesRequest) {
        val previous = _state.value.badge_preferences ?: org.astermail.android.api.user.BadgePreferences()
        _state.value = _state.value.copy(
            badge_preferences = previous.copy(
                active_badge_slug = if (request.clear_active_badge == true) {
                    null
                } else {
                    request.active_badge_slug ?: previous.active_badge_slug
                },
                show_badge_profile = request.show_badge_profile ?: previous.show_badge_profile,
                show_badge_signature = request.show_badge_signature ?: previous.show_badge_signature,
                show_badge_ring = request.show_badge_ring ?: previous.show_badge_ring,
            ),
        )
        viewModelScope.launch {
            try {
                val updated = user_api.update_badge_preferences(request)
                _state.value = _state.value.copy(badge_preferences = updated)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    badge_preferences = previous,
                    action_result = user_facing_error(t),
                )
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "update_badge_preferences", t)
            }
        }
    }

    private fun hydrate_cached_badge_preferences() {
        if (_state.value.badge_preferences != null) return
        val raw = preferences_cache.read_badge_preferences(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(
                org.astermail.android.api.user.BadgePreferences.serializer(),
                raw,
            )
        }.getOrNull() ?: return
        _state.value = _state.value.copy(badge_preferences = cached)
    }

    private fun persist_cached_badge_preferences(
        prefs: org.astermail.android.api.user.BadgePreferences,
    ) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(
                org.astermail.android.api.user.BadgePreferences.serializer(),
                prefs,
            )
        }.getOrNull() ?: return
        preferences_cache.write_badge_preferences(key, raw)
    }

    private fun hydrate_cached_badges() {
        if (_state.value.badges.isNotEmpty()) return
        val raw = preferences_cache.read_badges(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(
                    org.astermail.android.api.user.Badge.serializer(),
                ),
                raw,
            )
        }.getOrNull() ?: return
        if (cached.isEmpty()) return
        _state.value = _state.value.copy(badges = cached)
    }

    private fun persist_cached_badges(badges: List<org.astermail.android.api.user.Badge>) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(
                    org.astermail.android.api.user.Badge.serializer(),
                ),
                badges,
            )
        }.getOrNull() ?: return
        preferences_cache.write_badges(key, raw)
    }

    fun load_default_sender(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - last_default_sender_load_ms < PREFERENCES_TTL_MS) return
        last_default_sender_load_ms = now
        viewModelScope.launch {
            try {
                val response = preferences_api.get_default_sender()
                _state.value = _state.value.copy(
                    default_sender_id = response.sender_id,
                    default_sender_loaded = true,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                last_default_sender_load_ms = 0L
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_default_sender", t)
            }
        }
    }

    fun load_product_updates(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - last_product_updates_load_ms < PREFERENCES_TTL_MS) return
        last_product_updates_load_ms = now
        if (!_state.value.product_updates_available) {
            _state.value = _state.value.copy(product_updates_settled = false)
        }
        viewModelScope.launch {
            try {
                val response = preferences_api.get_product_updates()
                _state.value = _state.value.copy(
                    product_updates = response.subscribed,
                    product_updates_available = true,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                last_product_updates_load_ms = 0L
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_product_updates", t)
            } finally {
                _state.value = _state.value.copy(product_updates_settled = true)
            }
        }
    }

    fun set_product_updates(subscribed: Boolean) {
        val previous = _state.value.product_updates
        _state.value = _state.value.copy(product_updates = subscribed)
        viewModelScope.launch {
            try {
                preferences_api.set_product_updates(
                    org.astermail.android.api.preferences.SetProductUpdatesRequest(subscribed = subscribed),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    product_updates = previous,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun load_sent_copies(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - last_sent_copies_load_ms < PREFERENCES_TTL_MS) return
        last_sent_copies_load_ms = now
        val generation = sent_copies_generation
        viewModelScope.launch {
            try {
                val response = preferences_api.get_sent_copies()
                if (generation != sent_copies_generation) return@launch
                _state.value = _state.value.copy(
                    save_sent_copies = response.save_sent_copies,
                    save_sent_copies_available = true,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                last_sent_copies_load_ms = 0L
            }
        }
    }

    fun set_save_sent_copies(enabled: Boolean) {
        val previous = _state.value.save_sent_copies
        sent_copies_generation += 1
        val generation = sent_copies_generation
        _state.value = _state.value.copy(save_sent_copies = enabled)
        viewModelScope.launch {
            try {
                val saved = preferences_api.set_sent_copies(
                    org.astermail.android.api.preferences.SentCopiesSetting(save_sent_copies = enabled),
                )
                if (generation == sent_copies_generation) {
                    _state.value = _state.value.copy(save_sent_copies = saved.save_sent_copies)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (generation == sent_copies_generation) {
                    _state.value = _state.value.copy(
                        save_sent_copies = previous,
                        error = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun refresh_display_address_picker() {
        load_display_address(force = true)
        load_profile(force = true)
        load_aliases(force = true)
        load_custom_domain_addresses(force = true)
        load_domains(prefetch_dns = false)
    }

    fun refresh_display_address_if_stale() {
        if (display_address_reload_due(last_display_address_load_ms, now_ms())) {
            load_display_address(force = true)
        }
    }

    fun load_display_address(force: Boolean = false) {
        val now = now_ms()
        if (!force && now - last_display_address_load_ms < PREFERENCES_TTL_MS) return
        last_display_address_load_ms = now
        val generation = display_address_generation
        if (_state.value.display_address_load_failed) {
            _state.value = _state.value.copy(display_address_load_failed = false)
        }
        viewModelScope.launch {
            try {
                val response = preferences_api.get_display_address()
                if (generation != display_address_generation) return@launch
                _state.value = _state.value.copy(
                    display_sender_id = response.display_sender_id?.takeIf { it.isNotBlank() },
                    display_address_entitled = response.entitled,
                    display_address_loaded = true,
                    display_address_load_failed = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (generation == display_address_generation) {
                    last_display_address_load_ms = 0L
                    if (!_state.value.display_address_loaded) {
                        _state.value = _state.value.copy(display_address_load_failed = true)
                    }
                }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_display_address", t)
            }
        }
    }

    fun set_display_address(display_sender_id: String?) {
        val requested = display_sender_id?.trim()?.takeIf {
            it.isNotEmpty() && it != org.astermail.android.api.preferences.DISPLAY_ADDRESS_PRIMARY_ID
        }
        val previous = _state.value
        display_address_generation += 1
        val generation = display_address_generation
        _state.value = previous.copy(
            display_sender_id = requested,
            display_address_saving = true,
        )
        viewModelScope.launch {
            try {
                val response = preferences_api.set_display_address(
                    org.astermail.android.api.preferences.SetDisplayAddressRequest(
                        display_sender_id = requested ?: org.astermail.android.api.preferences.DISPLAY_ADDRESS_PRIMARY_ID,
                    ),
                )
                if (generation != display_address_generation) return@launch
                last_display_address_load_ms = now_ms()
                _state.value = _state.value.copy(
                    display_sender_id = response.display_sender_id?.takeIf { it.isNotBlank() },
                    display_address_entitled = response.entitled,
                    display_address_loaded = true,
                    display_address_saving = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (generation != display_address_generation) return@launch
                _state.value = _state.value.copy(
                    display_sender_id = previous.display_sender_id,
                    display_address_entitled = previous.display_address_entitled,
                    display_address_loaded = previous.display_address_loaded,
                    display_address_saving = false,
                    action_result = user_facing_error(t),
                )
            }
        }
    }

    fun set_default_sender(sender_id: String?) {
        val previous = _state.value.default_sender_id
        val previously_loaded = _state.value.default_sender_loaded
        _state.value = _state.value.copy(default_sender_id = sender_id, default_sender_loaded = true)
        viewModelScope.launch {
            try {
                preferences_api.set_default_sender(
                    org.astermail.android.api.preferences.SetDefaultSenderRequest(sender_id = sender_id),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    default_sender_id = previous,
                    default_sender_loaded = previously_loaded,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun update_display_name(name: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING)
            try {
                val response = user_api.update_display_name(name)
                _state.value = _state.value.copy(
                    user = response.user,
                    save_status = SaveStatus.SAVED,
                )
                auth_repository.refresh_profile()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    error = user_facing_error(t),
                )
            }
        }
    }

    suspend fun update_profile_picture(data_uri: String?): Boolean {
        val previous_user = _state.value.user
        val previous_account = account_store.get_current()
        apply_profile_picture_locally(data_uri)
        return try {
            val response = user_api.update_profile_picture(data_uri)
            apply_profile_picture_locally(response.profile_picture)
            auth_repository.refresh_profile()
            true
        } catch (t: Throwable) {
            _state.value = _state.value.copy(user = previous_user)
            if (previous_account != null) {
                account_store.add_or_update(previous_account)
                org.astermail.android.mail.AsterProfileResolverHolder.shared?.prime(
                    email = previous_account.email,
                    display_name = null,
                    profile_picture = previous_account.profile_picture,
                    profile_color = previous_account.profile_color,
                )
            }
            if (t is kotlinx.coroutines.CancellationException) throw t
            _state.value = _state.value.copy(action_result = user_facing_error(t))
            false
        }
    }

    private suspend fun apply_profile_picture_locally(picture: String?) {
        _state.value = _state.value.copy(user = _state.value.user?.copy(profile_picture = picture))
        val current = account_store.get_current() ?: return
        account_store.add_or_update(current.copy(profile_picture = picture))
        org.astermail.android.mail.AsterProfileResolverHolder.shared?.prime(
            email = current.email,
            display_name = null,
            profile_picture = picture,
            profile_color = current.profile_color,
        )
    }

    fun load_sessions() {
        if (sessions_job?.isActive == true) return
        _state.update { it.copy(sessions_loading = true, sessions_load_failed = false) }
        sessions_job = viewModelScope.launch {
            load_settings_resource(await_session = await_session_ready, backoff_ms = settings_load_backoff) {
                settings_api.list_sessions()
            }.onSuccess { response ->
                _state.update {
                    it.copy(
                        sessions = response.sessions,
                        sessions_loading = false,
                        sessions_loaded = true,
                        sessions_load_failed = false,
                    )
                }
            }.onFailure { t ->
                _state.update { it.copy(sessions_loading = false, sessions_load_failed = !it.sessions_loaded) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_sessions", t)
            }
        }
    }

    fun revoke_session(session_id: String) {
        if (session_id in _state.value.revoking_session_ids) return
        _state.update { it.copy(revoking_session_ids = it.revoking_session_ids + session_id) }
        viewModelScope.launch {
            try {
                settings_api.revoke_session(session_id)
                _state.update {
                    it.copy(
                        sessions = it.sessions.filter { s -> s.id != session_id },
                        revoking_session_ids = it.revoking_session_ids - session_id,
                        action_result = context.getString(R.string.session_revoked),
                    )
                }
                val refreshed = settings_api.list_sessions()
                _state.update { it.copy(sessions = refreshed.sessions) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                _state.update {
                    it.copy(
                        revoking_session_ids = it.revoking_session_ids - session_id,
                        sessions_held = held ?: it.sessions_held,
                        action_result = if (held != null) {
                            context.getString(R.string.guard_held_toast)
                        } else {
                            localized_api_error(context, t, context.getString(R.string.failed_revoke_session))
                        },
                    )
                }
            } finally {
                _state.update { it.copy(revoking_session_ids = it.revoking_session_ids - session_id) }
                auth_repository.handle_unauthorized_signal(force = true)
            }
        }
    }

    fun logout_others() {
        if (_state.value.revoking_all_sessions) return
        _state.update { it.copy(revoking_all_sessions = true) }
        viewModelScope.launch {
            try {
                settings_api.logout_others()
                _state.update {
                    it.copy(
                        sessions = it.sessions.filter { s -> s.is_current },
                        revoking_all_sessions = false,
                        action_result = context.getString(R.string.all_other_sessions_signed_out),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                _state.update {
                    it.copy(
                        revoking_all_sessions = false,
                        sessions_held = held ?: it.sessions_held,
                        action_result = if (held != null) {
                            context.getString(R.string.guard_held_toast)
                        } else {
                            localized_api_error(context, t, context.getString(R.string.failed_sign_out_other_sessions))
                        },
                    )
                }
            }
        }
    }

    fun clear_guard_held() {
        _state.update {
            it.copy(
                sessions_held = null,
                recovery_email_held = null,
                pgp_export_held = null,
                hardware_key_held = null,
            )
        }
    }

    fun clear_action_result() {
        _state.value = _state.value.copy(action_result = null)
    }

    fun take_action_result(): String {
        val message = _state.value.action_result
        clear_action_result()
        return message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.something_went_wrong)
    }

    fun logout(on_done: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            auth_repository.logout()
            on_done(auth_repository.is_signed_in.value)
        }
    }

    fun logout_all(on_done: () -> Unit = {}) {
        viewModelScope.launch {
            auth_repository.logout_all()
            on_done()
        }
    }

    fun reset_save_status() {
        _state.value = _state.value.copy(save_status = SaveStatus.IDLE)
    }

    fun reset_transient_state() {
        val current = _state.value
        if (current.error == null && current.action_result == null && current.save_status == SaveStatus.IDLE) return
        _state.value = current.copy(error = null, action_result = null, save_status = SaveStatus.IDLE)
    }

    fun reset_for_account_switch() {
        org.astermail.android.folders.folder_lock_store.lock_all()
        load_preferences_job?.cancel()
        save_preferences_job?.cancel()
        twin_address_generation++
        twin_address_job?.cancel()
        twin_address_job = null
        account_generation++
        unreadable_fields.clear()
        recovery_rotation_job = null
        recovery_outdated_epoch++
        tags_load_job?.cancel()
        tags_load_job = null
        alias_key_wait?.cancel()
        alias_key_wait = null
        alias_key_wait_attempt = 0
        domain_key_wait?.cancel()
        domain_key_wait = null
        domain_key_wait_attempt = 0
        tags_reload_job?.cancel()
        tags_reload_job = null
        labels_reload_job?.cancel()
        labels_reload_job = null
        tag_counts_job?.cancel()
        tag_counts_job = null
        pending_tag_mutations = 0
        tags_reload_deferred = false
        prefs_load_succeeded = false
        pending_edit_baseline = null
        account_uses_encrypted_prefs = false
        last_preferences_raw_json = null
        last_synced_preferences = null
        last_subscription_load_ms = 0L
        subscription_job?.cancel()
        subscription_job = null
        last_tags_load_ms = 0L
        last_preferences_load_ms = 0L
        last_default_sender_load_ms = 0L
        last_display_address_load_ms = 0L
        display_address_generation += 1
        last_product_updates_load_ms = 0L
        last_sent_copies_load_ms = 0L
        sent_copies_generation += 1
        last_profile_load_ms = 0L
        last_aliases_load_ms = 0L
        last_mail_rules_load_ms = 0L
        last_domain_addresses_load_ms = 0L
        last_smtp_tokens_load_ms = 0L
        smtp_tokens_job?.cancel()
        smtp_tokens_job = null
        last_storage_load_ms = 0L
        hardware_keys_job?.cancel()
        hardware_keys_job = null
        trusted_devices_job?.cancel()
        trusted_devices_job = null
        sessions_job?.cancel()
        sessions_job = null
        audit_log_job?.cancel()
        audit_log_job = null
        last_labels_load_ms.clear()
        _state.value = SettingsUiState()
        _signatures.value = emptyList()
        _signature_multi.value = false
        _signature_text.value = ""
        _signature_loaded.value = false
        default_signature_id = null
        default_signature_is_html = false
        hydrate_cached_preferences()
        hydrate_cached_tags()
        hydrate_cached_storage()
        hydrate_cached_subscription()
        refresh_tag_unread_counts()
    }

    fun load_blocked_senders() {
        viewModelScope.launch {
            _state.update { it.copy(blocked_senders_loading = true, blocked_senders_error = null) }
            launch { refresh_blocked_sender_preferences() }
            try {
                val response = settings_api.list_blocked_senders()
                val heals = mutableListOf<BlockedSenderHeal>()
                val decrypted = withContext(default_dispatcher) {
                    response.blocked_senders.mapNotNull { item ->
                        val address = decrypt_blocked_sender_address(item) ?: return@mapNotNull null
                        blocked_sender_heal(item.sender_token, item.sender_hash, item.is_domain, address)
                            ?.let { heals.add(it) }
                        val normalized = normalize_block_sender(address)
                        BlockedSenderView(
                            id = item.id,
                            sender_token = item.sender_token,
                            address = normalized?.value ?: address,
                            is_domain = normalized?.is_domain ?: item.is_domain,
                            created_at = item.created_at,
                            mode = BlockMode.from_item(item.mode, item.action),
                        )
                    }
                }
                _state.update {
                    it.copy(
                        blocked_senders = decrypted,
                        blocked_senders_loading = false,
                        blocked_senders_loaded = true,
                    )
                }
                heal_blocked_senders(heals)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update {
                    it.copy(
                        blocked_senders_loading = false,
                        blocked_senders_loaded = true,
                        blocked_senders_error = user_facing_error(t),
                    )
                }
            }
        }
    }

    private val healed_blocked_tokens = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private suspend fun heal_blocked_senders(heals: List<BlockedSenderHeal>) {
        for (heal in heals) {
            if (!healed_blocked_tokens.add(heal.sender_token)) continue
            try {
                settings_api.update_blocked_sender(
                    UpdateBlockedSenderRequest(
                        sender_token = heal.sender_token,
                        sender_hash = heal.sender_hash,
                        is_domain = heal.is_domain,
                    ),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    fun load_blocked_sender_preferences() {
        viewModelScope.launch { refresh_blocked_sender_preferences() }
    }

    private suspend fun refresh_blocked_sender_preferences() {
        try {
            val preferences = settings_api.get_blocked_sender_preferences()
            val mode = BlockMode.from_wire(preferences.default_mode) ?: return
            _state.update { it.copy(blocked_senders_default_mode = mode) }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
        }
    }

    fun set_blocked_sender_default_mode(mode: BlockMode) {
        val previous = _state.value.blocked_senders_default_mode
        if (previous == mode) return
        _state.update { it.copy(blocked_senders_default_mode = mode) }
        viewModelScope.launch {
            try {
                settings_api.set_blocked_sender_preferences(BlockedSenderPreferences(default_mode = mode.wire))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update {
                    it.copy(
                        blocked_senders_default_mode = previous,
                        action_result = localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                    )
                }
            }
        }
    }

    fun set_blocked_sender_mode(sender_token: String, mode: BlockMode) {
        val previous = _state.value.blocked_senders
        if (previous.none { it.sender_token == sender_token && it.mode != mode }) return
        _state.update { s ->
            s.copy(
                blocked_senders = s.blocked_senders.map {
                    if (it.sender_token == sender_token) it.copy(mode = mode) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                settings_api.update_blocked_sender(UpdateBlockedSenderRequest(sender_token = sender_token, mode = mode.wire))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        blocked_senders = previous,
                        action_result = localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                    )
                }
            }
        }
    }

    fun block_sender(address: String, mode: BlockMode? = null, on_result: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val normalized = normalize_block_sender(address)
            if (normalized == null || is_aster_system_sender(normalized.value)) {
                on_result(false)
                return@launch
            }
            val chosen = mode ?: _state.value.blocked_senders_default_mode
            try {
                val request = withContext(default_dispatcher) {
                    build_block_sender_request(normalized, chosen)
                }
                settings_api.block_sender(request)
                _state.update { s ->
                    s.copy(
                        blocked_senders = listOf(
                            BlockedSenderView(
                                id = request.sender_token,
                                sender_token = request.sender_token,
                                address = normalized.value,
                                is_domain = normalized.is_domain,
                                created_at = null,
                                mode = chosen,
                            ),
                        ) + s.blocked_senders.filter { it.address != normalized.value },
                    )
                }
                on_result(true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_block_sender)),
                )
                on_result(false)
            }
        }
    }

    fun unblock_sender(sender_token: String) {
        viewModelScope.launch {
            val previous = _state.value.blocked_senders
            _state.update { s -> s.copy(blocked_senders = s.blocked_senders.filter { it.sender_token != sender_token }) }
            try {
                settings_api.unblock_sender(sender_token)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        blocked_senders = previous,
                        action_result = localized_api_error(context, t, context.getString(R.string.failed_unblock_sender)),
                    )
                }
            }
        }
    }

    private suspend fun blocked_senders_hmac_key(): ByteArray {
        val raw = derive_encryption_key()
        try {
            return blocked_senders_hmac_key_for(raw)
        } finally {
            raw.fill(0)
        }
    }

    private fun blocked_senders_hmac_key_for(raw: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(raw + BLOCKED_SENDERS_HMAC_INFO.toByteArray(Charsets.UTF_8))

    private fun blocked_sender_integrity_matches(item: BlockedSenderInfo): Boolean {
        if (item.integrity_hash.isBlank()) return true
        val keys = storage_lookup_keys()
        try {
            return keys.any { raw ->
                val hmac_key = blocked_senders_hmac_key_for(raw)
                try {
                    blocked_sender_integrity_hash(hmac_key, item.encrypted_sender_data, item.sender_data_nonce) == item.integrity_hash
                } finally {
                    hmac_key.fill(0)
                }
            }
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private fun hmac_b64(key: ByteArray, data: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return android.util.Base64.encodeToString(mac.doFinal(data), android.util.Base64.NO_WRAP)
    }

    private fun blocked_sender_integrity_hash(key: ByteArray, encrypted: String, nonce: String): String =
        hmac_b64(key, "$encrypted:$nonce:$BLOCKED_SENDERS_INTEGRITY_INFO".toByteArray(Charsets.UTF_8))

    private fun decrypt_blocked_sender_address(item: BlockedSenderInfo): String? {
        if (item.encrypted_sender_data.isBlank() || item.sender_data_nonce.isBlank()) return null
        return try {
            if (!blocked_sender_integrity_matches(item)) return null
            val json = decrypt_alias_field(item.encrypted_sender_data, item.sender_data_nonce)
            val parsed = kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject
            parsed["email"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    private suspend fun build_block_sender_request(sender: NormalizedSender, mode: BlockMode): BlockSenderRequest {
        val normalized = sender.value
        val is_domain = sender.is_domain
        val hmac_key = blocked_senders_hmac_key()
        try {
            val sender_token = hmac_b64(hmac_key, block_sender_token_input(sender).toByteArray(Charsets.UTF_8))
            val sender_hash = block_sender_hash(sender)
            val blocked_at = java.time.format.DateTimeFormatter.ISO_INSTANT
                .format(java.time.Instant.now())
            val payload = buildJsonObject {
                put("email", normalized)
                put("blocked_at", blocked_at)
                put("is_domain", is_domain)
                put("_encrypted_at", blocked_at)
            }.toString()
            val key = derive_encryption_key()
            try {
                val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
                val ciphertext = AesGcm.encrypt(key, nonce, payload.toByteArray(Charsets.UTF_8))
                val encrypted_sender_data =
                    android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP)
                val sender_data_nonce =
                    android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP)
                return BlockSenderRequest(
                    sender_token = sender_token,
                    sender_hash = sender_hash,
                    encrypted_sender_data = encrypted_sender_data,
                    sender_data_nonce = sender_data_nonce,
                    integrity_hash = blocked_sender_integrity_hash(
                        hmac_key,
                        encrypted_sender_data,
                        sender_data_nonce,
                    ),
                    is_domain = is_domain,
                    mode = mode.wire,
                )
            } finally {
                key.fill(0)
            }
        } finally {
            hmac_key.fill(0)
        }
    }

    private suspend fun allowed_senders_hmac_key(): ByteArray {
        val raw = derive_encryption_key()
        try {
            return allowed_senders_hmac_key_for(raw)
        } finally {
            raw.fill(0)
        }
    }

    private fun allowed_senders_hmac_key_for(raw: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(raw + ALLOWED_SENDERS_HMAC_INFO.toByteArray(Charsets.UTF_8))

    private fun allowed_sender_integrity_matches(item: AllowedSenderInfo): Boolean {
        if (item.integrity_hash.isBlank()) return true
        val keys = storage_lookup_keys()
        try {
            return keys.any { raw ->
                val hmac_key = allowed_senders_hmac_key_for(raw)
                try {
                    allowed_sender_integrity_hash(hmac_key, item.encrypted_sender_data, item.sender_data_nonce) == item.integrity_hash
                } finally {
                    hmac_key.fill(0)
                }
            }
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private fun allowed_sender_integrity_hash(key: ByteArray, encrypted: String, nonce: String): String =
        hmac_b64(key, "$encrypted:$nonce:$ALLOWED_SENDERS_INTEGRITY_INFO".toByteArray(Charsets.UTF_8))

    private fun decrypt_allowed_sender_address(item: AllowedSenderInfo): String? {
        if (item.encrypted_sender_data.isBlank() || item.sender_data_nonce.isBlank()) return null
        return try {
            if (!allowed_sender_integrity_matches(item)) return null
            val json = decrypt_alias_field(item.encrypted_sender_data, item.sender_data_nonce)
            val parsed = kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject
            parsed["email"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    private suspend fun build_allow_sender_request(normalized: String, is_domain: Boolean): AllowSenderRequest {
        val hmac_key = allowed_senders_hmac_key()
        try {
            val prefix = if (is_domain) "domain:" else "email:"
            val sender_token = hmac_b64(hmac_key, (prefix + normalized).toByteArray(Charsets.UTF_8))
            val sender_hash = MessageDigest.getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val allowed_at = java.time.format.DateTimeFormatter.ISO_INSTANT
                .format(java.time.Instant.now())
            val payload = buildJsonObject {
                put("email", normalized)
                put("allowed_at", allowed_at)
                put("is_domain", is_domain)
                put("_encrypted_at", allowed_at)
            }.toString()
            val key = derive_encryption_key()
            try {
                val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
                val ciphertext = AesGcm.encrypt(key, nonce, payload.toByteArray(Charsets.UTF_8))
                val encrypted_sender_data =
                    android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP)
                val sender_data_nonce =
                    android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP)
                return AllowSenderRequest(
                    sender_token = sender_token,
                    sender_hash = sender_hash,
                    encrypted_sender_data = encrypted_sender_data,
                    sender_data_nonce = sender_data_nonce,
                    integrity_hash = allowed_sender_integrity_hash(
                        hmac_key,
                        encrypted_sender_data,
                        sender_data_nonce,
                    ),
                    is_domain = is_domain,
                )
            } finally {
                key.fill(0)
            }
        } finally {
            hmac_key.fill(0)
        }
    }

    fun load_allowed_senders() {
        viewModelScope.launch {
            _state.update { it.copy(allowed_senders_loading = true, allowed_senders_error = null) }
            try {
                val response = settings_api.list_allowed_senders()
                val decrypted = withContext(default_dispatcher) {
                    response.allowed_senders.mapNotNull { item ->
                        val address = decrypt_allowed_sender_address(item) ?: return@mapNotNull null
                        AllowedSenderView(
                            id = item.id,
                            sender_token = item.sender_token,
                            address = address,
                            is_domain = item.is_domain,
                            created_at = item.created_at,
                        )
                    }
                }
                _state.update {
                    it.copy(
                        allowed_senders = decrypted,
                        allowed_senders_loading = false,
                        allowed_senders_loaded = true,
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update {
                    it.copy(
                        allowed_senders_loading = false,
                        allowed_senders_loaded = true,
                        allowed_senders_error = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun allow_sender(address: String, is_domain: Boolean, on_result: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val normalized = address.trim().lowercase(java.util.Locale.ROOT)
            if (normalized.isEmpty()) {
                on_result(false)
                return@launch
            }
            try {
                val request = withContext(default_dispatcher) {
                    build_allow_sender_request(normalized, is_domain)
                }
                settings_api.allow_sender(request)
                _state.update { s ->
                    s.copy(
                        allowed_senders = listOf(
                            AllowedSenderView(
                                id = request.sender_token,
                                sender_token = request.sender_token,
                                address = normalized,
                                is_domain = is_domain,
                                created_at = null,
                            ),
                        ) + s.allowed_senders.filter { it.sender_token != request.sender_token },
                        action_result = context.getString(R.string.sender_added_to_allowlist),
                    )
                }
                on_result(true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_allow_sender)),
                )
                on_result(false)
            }
        }
    }

    fun remove_allowed_sender(sender_token: String) {
        viewModelScope.launch {
            val previous = _state.value.allowed_senders
            _state.update { s -> s.copy(allowed_senders = s.allowed_senders.filter { it.sender_token != sender_token }) }
            try {
                settings_api.remove_allowed_sender(sender_token)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        allowed_senders = previous,
                        action_result = localized_api_error(context, t, context.getString(R.string.failed_remove_allowed_sender)),
                    )
                }
            }
        }
    }

    fun load_mail_rules(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && last_mail_rules_load_ms != 0L && now - last_mail_rules_load_ms < LIST_TTL_MS) return
        last_mail_rules_load_ms = now
        viewModelScope.launch {
            try {
                val response = mail_rules_api.list()
                _state.update { it.copy(mail_rules = response.rules) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                last_mail_rules_load_ms = 0L
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "load_mail_rules failed", t)
                }
            }
        }
    }

    fun load_aliases(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && last_aliases_load_ms != 0L && now - last_aliases_load_ms < LIST_TTL_MS) return
        last_aliases_load_ms = now
        load_sending_blocks()
        viewModelScope.launch {
            _state.value = _state.value.copy(is_loading = true, aliases_loading = true, error = null)
            try {
                val page_size = 1000
                val max_pages = 50
                val first_page = settings_api.list_aliases(limit = page_size, offset = 0)
                val max_aliases = first_page.max_aliases
                val all_aliases = mutableListOf<AliasInfo>()
                all_aliases.addAll(first_page.aliases)
                if (first_page.has_more && first_page.aliases.isNotEmpty()) {
                    val effective_page_size = first_page.aliases.size
                    val remaining = (first_page.total - effective_page_size).coerceAtLeast(0)
                    val remaining_pages = ((remaining + effective_page_size - 1) / effective_page_size)
                        .toInt()
                        .coerceAtMost(max_pages - 1)
                    val later_pages = coroutineScope {
                        (1..remaining_pages).map { page ->
                            async {
                                settings_api.list_aliases(
                                    limit = effective_page_size,
                                    offset = effective_page_size * page,
                                )
                            }
                        }.awaitAll()
                    }
                    val seen_ids = all_aliases.mapTo(mutableSetOf()) { it.id }
                    later_pages.forEach { response ->
                        response.aliases.forEach { alias ->
                            if (seen_ids.add(alias.id)) all_aliases.add(alias)
                        }
                    }
                }
                val decrypt_all: suspend () -> List<AliasInfo> = {
                    withContext(default_dispatcher) {
                        coroutineScope {
                            all_aliases.chunked(250).map { chunk ->
                                async { chunk.map { decrypt_alias(it) } }
                            }.awaitAll().flatten()
                        }
                    }
                }
                val readiness_before = capture_decrypt_readiness(session_key_store)
                var decrypted = decrypt_all()
                if (decrypted.any { it.decryption_failed || it.display_name_failed } &&
                    auth_repository.try_refresh_vault_keys()
                ) {
                    decrypted = decrypt_all()
                }
                val known_names = _state.value.aliases.associate { it.id to it.encrypted_display_name }
                decrypted = decrypted.map { row ->
                    if (row.display_name_failed) row.copy(encrypted_display_name = known_names[row.id]) else row
                }
                val keys_pending = decrypted.any { it.decryption_failed || it.display_name_failed } &&
                    classify_decrypt_failure(readiness_before, capture_decrypt_readiness(session_key_store)) ==
                    DecryptVerdict.pending
                val shown = if (keys_pending) {
                    keep_settled_rows(decrypted, _state.value.aliases, { it.id }, { it.decryption_failed })
                } else {
                    decrypted
                }
                prime_own_alias_avatars(shown)
                remember_own_addresses(
                    org.astermail.android.mail.OwnAddressAvatarSource.ALIAS,
                    own_addresses_to_remember(decrypted, keys_pending, { it.decryption_failed }, { it.address }),
                    decrypted.none { it.decryption_failed },
                )
                _state.value = _state.value.copy(
                    aliases = shown,
                    aliases_loaded = true,
                    aliases_settled = true,
                    max_aliases = max_aliases,
                    short_aliases_allowed = first_page.short_aliases_allowed,
                    is_loading = false,
                    aliases_loading = false,
                )
                if (keys_pending) {
                    last_aliases_load_ms = 0L
                    if (alias_key_wait?.isActive != true) {
                        alias_key_wait = reload_after_keys_settle(alias_key_wait_attempt++) { load_aliases(force = true) }
                    }
                    return@launch
                }
                alias_key_wait_attempt = 0
                if (heal_legacy_routing_hashes(decrypted)) load_aliases(force = true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                last_aliases_load_ms = 0L
                _state.value = _state.value.copy(
                    is_loading = false,
                    aliases_loading = false,
                    aliases_settled = true,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun load_custom_domain_addresses(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && last_domain_addresses_load_ms != 0L && now - last_domain_addresses_load_ms < LIST_TTL_MS) return
        last_domain_addresses_load_ms = now
        viewModelScope.launch {
            try {
                val response = settings_api.list_all_domain_addresses()
                val readiness_before = capture_decrypt_readiness(session_key_store)
                val decrypt_all: suspend () -> List<CustomDomainAddressInfo> = {
                    withContext(default_dispatcher) {
                        response.addresses.map { addr ->
                            if (addr.encrypted_local_part.isBlank()) return@map addr
                            val local_part = try {
                                decrypt_custom_domain_address_local_part(addr, ::decrypt_alias_field)
                            } catch (t: Throwable) {
                                if (t is kotlinx.coroutines.CancellationException) throw t
                                return@map addr.copy(encrypted_local_part = "", decryption_failed = true)
                            }
                            var display_name_failed = false
                            val display_name = addr.encrypted_display_name
                                ?.takeIf { it.isNotBlank() && !addr.display_name_nonce.isNullOrBlank() }
                                ?.let {
                                    try {
                                        decrypt_alias_field(it, addr.display_name_nonce.orEmpty())
                                    } catch (t: Throwable) {
                                        if (t is kotlinx.coroutines.CancellationException) throw t
                                        display_name_failed = true
                                        null
                                    }
                                }
                            addr.copy(
                                encrypted_local_part = local_part,
                                encrypted_display_name = display_name,
                                display_name_failed = display_name_failed,
                            )
                        }
                    }
                }
                var decrypted = decrypt_all()
                if (decrypted.any { it.decryption_failed || it.display_name_failed } &&
                    auth_repository.try_refresh_vault_keys()
                ) {
                    decrypted = decrypt_all()
                }
                val known_names = _state.value.custom_domain_addresses.associate { it.id to it.encrypted_display_name }
                decrypted = decrypted.map { row ->
                    if (row.display_name_failed) row.copy(encrypted_display_name = known_names[row.id]) else row
                }
                val with_websites = apply_domain_address_websites(
                    addresses = decrypted,
                    rows_by_domain = fetch_domain_address_websites(decrypted),
                    previous = _state.value.custom_domain_addresses,
                    domain_id_of = ::domain_address_domain_id,
                    decrypt = ::decrypt_alias_field,
                )
                val keys_pending = with_websites.any { it.decryption_failed || it.display_name_failed } &&
                    classify_decrypt_failure(readiness_before, capture_decrypt_readiness(session_key_store)) ==
                    DecryptVerdict.pending
                val shown = if (keys_pending) {
                    keep_settled_rows(with_websites, _state.value.custom_domain_addresses, { it.id }, { it.decryption_failed })
                } else {
                    with_websites
                }
                prime_own_domain_address_avatars(shown)
                remember_own_addresses(
                    org.astermail.android.mail.OwnAddressAvatarSource.DOMAIN_ADDRESS,
                    own_addresses_to_remember(with_websites, keys_pending, { it.decryption_failed }, { it.address }),
                    with_websites.none { it.decryption_failed },
                )
                _state.value = _state.value.copy(
                    custom_domain_addresses = shown,
                    custom_domain_addresses_loaded = true,
                    custom_domain_addresses_settled = true,
                )
                if (keys_pending) {
                    last_domain_addresses_load_ms = 0L
                    if (domain_key_wait?.isActive != true) {
                        domain_key_wait = reload_after_keys_settle(domain_key_wait_attempt++) {
                            load_custom_domain_addresses(force = true)
                        }
                    }
                } else {
                    domain_key_wait_attempt = 0
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                last_domain_addresses_load_ms = 0L
                _state.update { it.copy(custom_domain_addresses_settled = true) }
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "load_custom_domain_addresses failed", t)
                }
            }
        }
    }

    fun delete_alias(alias_id: String) {
        viewModelScope.launch {
            try {
                settings_api.delete_alias(alias_id)
                _state.update { s ->
                    s.copy(
                        aliases = s.aliases.filter { it.id != alias_id },
                        action_result = context.getString(R.string.alias_deleted_toast),
                    )
                }
                load_deleted_aliases()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_delete_alias)),
                )
            }
        }
    }

    fun load_deleted_aliases() {
        viewModelScope.launch {
            _state.value = _state.value.copy(deleted_aliases_loading = true)
            try {
                val response = settings_api.list_deleted_aliases()
                var decrypted = withContext(default_dispatcher) { response.aliases.map { decrypt_deleted_alias(it) } }
                if (decrypted.any { it.address.startsWith("@") } && auth_repository.try_refresh_vault_keys()) {
                    decrypted = withContext(default_dispatcher) { response.aliases.map { decrypt_deleted_alias(it) } }
                }
                _state.value = _state.value.copy(
                    deleted_aliases = decrypted,
                    deleted_aliases_loading = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "load_deleted_aliases failed", t)
                }
                _state.value = _state.value.copy(deleted_aliases_loading = false)
            }
        }
    }

    fun restore_deleted_alias(deleted_id: String) {
        viewModelScope.launch {
            try {
                settings_api.restore_deleted_alias(deleted_id)
                _state.update { s -> s.copy(deleted_aliases = s.deleted_aliases.filter { it.id != deleted_id }) }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_restored),
                )
                load_aliases(force = true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_restore_alias)),
                )
                load_deleted_aliases()
            }
        }
    }

    fun purge_deleted_alias(deleted_id: String) {
        viewModelScope.launch {
            try {
                settings_api.purge_deleted_alias(deleted_id)
                _state.update { s -> s.copy(deleted_aliases = s.deleted_aliases.filter { it.id != deleted_id }) }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_purged),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_purge_alias)),
                )
                load_deleted_aliases()
            }
        }
    }

    fun empty_deleted_aliases() {
        viewModelScope.launch {
            try {
                settings_api.empty_deleted_aliases()
                _state.value = _state.value.copy(
                    deleted_aliases = emptyList(),
                    action_result = context.getString(R.string.trash_emptied),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_empty_trash)),
                )
                load_deleted_aliases()
            }
        }
    }

    private fun decrypt_deleted_alias(alias: DeletedAliasInfo): DecryptedDeletedAlias {
        val local_part = try {
            if (alias.is_random) {
                try {
                    String(
                        android.util.Base64.decode(alias.encrypted_local_part, android.util.Base64.DEFAULT),
                        Charsets.UTF_8,
                    )
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    alias.encrypted_local_part
                }
            } else {
                decrypt_alias_field(alias.encrypted_local_part, alias.local_part_nonce)
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            ""
        }
        val enc_name = alias.encrypted_display_name
        val name_nonce = alias.display_name_nonce
        val display_name = if (!enc_name.isNullOrBlank() && !name_nonce.isNullOrBlank()) {
            try {
                decrypt_alias_field(enc_name, name_nonce)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                null
            }
        } else {
            null
        }
        val address = if (local_part.isNotBlank()) "$local_part@${alias.domain}" else "@${alias.domain}"
        return DecryptedDeletedAlias(
            id = alias.id,
            address = address,
            display_name = display_name,
            deleted_at = alias.deleted_at,
        )
    }

    fun create_alias(local_part: String, domain: String, display_name: String? = null) {
        viewModelScope.launch { create_alias_now(local_part, domain, display_name = display_name) }
    }

    fun set_alias_delivery(alias_id: String, folder_token: String?, to_archive: Boolean) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val next_token = if (to_archive) null else folder_token
        _state.update { s ->
            s.copy(
                aliases = s.aliases.map {
                    if (it.id == alias_id) {
                        it.copy(never_inbox = to_archive, delivery_folder_token = next_token)
                    } else it
                },
            )
        }
        viewModelScope.launch {
            try {
                val request = if (next_token != null) {
                    UpdateAliasRequest(delivery_folder_token = next_token)
                } else {
                    UpdateAliasRequest(never_inbox = to_archive)
                }
                settings_api.update_alias(alias_id, request)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        aliases = s.aliases.map {
                            if (it.id == alias_id) {
                                it.copy(
                                    never_inbox = current.never_inbox,
                                    delivery_folder_token = current.delivery_folder_token,
                                )
                            } else it
                        },
                    )
                }
                _state.value = _state.value.copy(
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun set_alias_delivery_label(alias_id: String, label_token: String?) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val next_token = label_token?.takeIf { it.isNotBlank() }
        if (current.delivery_label_token == next_token) return
        _state.update { s ->
            s.copy(
                aliases = s.aliases.map {
                    if (it.id == alias_id) it.copy(delivery_label_token = next_token) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                val updated = settings_api.update_alias_delivery_label(alias_id, next_token)
                if (!updated) throw IllegalStateException("update_alias_delivery_label failed")
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        aliases = s.aliases.map {
                            if (it.id == alias_id) {
                                it.copy(delivery_label_token = current.delivery_label_token)
                            } else it
                        },
                    )
                }
                _state.value = _state.value.copy(
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun run_alias_on_existing(alias_id: String) {
        if (_state.value.alias_details[alias_id]?.apply_busy == true) return
        update_alias_detail(alias_id) { it.copy(apply_busy = true) }
        viewModelScope.launch {
            try {
                val response = settings_api.run_alias_on_existing(alias_id)
                update_alias_detail(alias_id) {
                    it.copy(apply_busy = false, apply_run = response.run ?: it.apply_run)
                }
                start_alias_run_poll(alias_id)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) {
                    it.copy(
                        apply_busy = false,
                        apply_unsupported = it.apply_unsupported || t is ApiError.NotFoundError,
                    )
                }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_apply_existing_failed),
                )
            }
        }
    }

    fun cancel_alias_run(alias_id: String) {
        if (_state.value.alias_details[alias_id]?.apply_busy == true) return
        update_alias_detail(alias_id) { it.copy(apply_busy = true) }
        viewModelScope.launch {
            try {
                val response = settings_api.cancel_alias_run(alias_id)
                update_alias_detail(alias_id) {
                    it.copy(apply_busy = false, apply_run = response.run ?: it.apply_run)
                }
                start_alias_run_poll(alias_id)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(apply_busy = false) }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_apply_existing_cancel_failed),
                )
                refresh_alias_run(alias_id)
            }
        }
    }

    private fun refresh_alias_run(alias_id: String) {
        viewModelScope.launch {
            val next = try {
                settings_api.get_alias_run(alias_id).run
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                null
            }
            if (next != null) update_alias_detail(alias_id) { it.copy(apply_run = next) }
        }
    }

    private fun start_alias_run_poll(alias_id: String) {
        if (!is_alias_run_active(_state.value.alias_details[alias_id]?.apply_run)) return
        if (alias_run_polls[alias_id]?.isActive == true) return
        alias_run_polls[alias_id] = viewModelScope.launch {
            var delay_ms = ALIAS_RUN_POLL_MIN_MS
            var failures = 0
            while (true) {
                delay(delay_ms)
                val next = try {
                    settings_api.get_alias_run(alias_id).run
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    null
                }
                if (next == null) {
                    failures += 1
                    if (failures >= ALIAS_RUN_POLL_MAX_FAILURES) break
                } else {
                    failures = 0
                    val previous = _state.value.alias_details[alias_id]?.apply_run
                    update_alias_detail(alias_id) { it.copy(apply_run = next) }
                    alias_run_finished(previous, next)?.let { announce_alias_run_finished(it) }
                    if (!is_alias_run_active(next)) break
                }
                delay_ms = (delay_ms * 3 / 2).coerceAtMost(ALIAS_RUN_POLL_MAX_MS)
            }
            alias_run_polls.remove(alias_id)
        }
    }

    private fun announce_alias_run_finished(run: AliasRun) {
        val message = when (run.status) {
            "completed" -> context.getString(R.string.alias_apply_existing_done, run.scanned, run.applied)
            "failed" -> context.getString(R.string.alias_apply_existing_error)
            else -> return
        }
        _state.value = _state.value.copy(action_result = message)
    }

    fun toggle_alias(alias_id: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        if (current.removed_for_safety) return
        val new_enabled = !current.is_enabled
        if (new_enabled && !current.is_random && !current.is_retained_primary) {
            val max = _state.value.max_aliases
            val active_count = _state.value.aliases.count {
                it.is_enabled && !it.is_random && !it.is_retained_primary
            }
            if (max > 0 && active_count >= max) {
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_forward_limit_reached),
                )
                return
            }
        }
        _state.update { s ->
            s.copy(aliases = s.aliases.map { if (it.id == alias_id) it.copy(is_enabled = new_enabled) else it })
        }
        viewModelScope.launch {
            try {
                settings_api.update_alias(alias_id, UpdateAliasRequest(is_enabled = new_enabled))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(aliases = s.aliases.map { if (it.id == alias_id) it.copy(is_enabled = current.is_enabled) else it })
                }
                _state.value = _state.value.copy(
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun load_sending_blocks() {
        viewModelScope.launch {
            try {
                apply_sending_blocks(settings_api.get_sending_blocks())
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "load_sending_blocks failed", t)
                }
            }
        }
    }

    private fun apply_sending_blocks(response: org.astermail.android.api.settings.SendingBlocksResponse) {
        _state.update { s ->
            s.copy(
                sending_blocked_alias_ids = response.alias_ids.toSet(),
                sending_blocked_domain_address_ids = response.domain_address_ids.toSet(),
                sending_blocked_primary = response.primary,
                sending_blocks_loaded = true,
            )
        }
    }

    fun set_sending_disabled(kind: String, id: String, disabled: Boolean) {
        if (id in _state.value.sending_block_pending_ids) return
        val is_primary = kind == org.astermail.android.api.settings.sending_block_kind_primary
        val previous_aliases = _state.value.sending_blocked_alias_ids
        val previous_domain = _state.value.sending_blocked_domain_address_ids
        val previous_primary = _state.value.sending_blocked_primary
        _state.update { s ->
            val toggle: (Set<String>) -> Set<String> = { ids -> if (disabled) ids + id else ids - id }
            s.copy(
                sending_blocked_alias_ids = if (kind == org.astermail.android.api.settings.sending_block_kind_alias) {
                    toggle(s.sending_blocked_alias_ids)
                } else {
                    s.sending_blocked_alias_ids
                },
                sending_blocked_domain_address_ids = if (kind == org.astermail.android.api.settings.sending_block_kind_domain_address) {
                    toggle(s.sending_blocked_domain_address_ids)
                } else {
                    s.sending_blocked_domain_address_ids
                },
                sending_blocked_primary = if (is_primary) disabled else s.sending_blocked_primary,
                sending_block_pending_ids = s.sending_block_pending_ids + id,
            )
        }
        viewModelScope.launch {
            try {
                val response = settings_api.update_sending_blocks(
                    org.astermail.android.api.settings.UpdateSendingBlocksRequest(
                        changes = listOf(
                            org.astermail.android.api.settings.SendingBlockChange(
                                kind = kind,
                                id = if (is_primary) null else id,
                                sending_disabled = disabled,
                            ),
                        ),
                    ),
                )
                apply_sending_blocks(response)
                _state.update { s -> s.copy(sending_block_pending_ids = s.sending_block_pending_ids - id) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        sending_blocked_alias_ids = previous_aliases,
                        sending_blocked_domain_address_ids = previous_domain,
                        sending_blocked_primary = previous_primary,
                        sending_block_pending_ids = s.sending_block_pending_ids - id,
                        action_result = context.getString(R.string.alias_sending_update_failed),
                    )
                }
            }
        }
    }

    fun toggle_alias_pin(alias_id: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val new_pinned = !current.is_pinned
        _state.update { s -> s.copy(aliases = apply_alias_pin(s.aliases, alias_id, new_pinned)) }
        viewModelScope.launch {
            try {
                val server_pinned = settings_api.toggle_alias_pin(alias_id)
                if (server_pinned != new_pinned) {
                    _state.update { s -> s.copy(aliases = apply_alias_pin(s.aliases, alias_id, server_pinned)) }
                }
                _state.value = _state.value.copy(
                    action_result = context.getString(
                        if (server_pinned) R.string.alias_pinned_toast else R.string.alias_unpinned_toast,
                    ),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s -> s.copy(aliases = apply_alias_pin(s.aliases, alias_id, current.is_pinned)) }
                _state.value = _state.value.copy(
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun update_alias_note(alias_id: String, note: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val cleaned = note.replace(Regex("[\\x00-\\x08\\x0B-\\x1F\\x7F]"), "").trim()
        _state.update { s ->
            s.copy(aliases = s.aliases.map { if (it.id == alias_id) it.copy(encrypted_note = cleaned.ifBlank { null }) else it })
        }
        viewModelScope.launch {
            try {
                if (cleaned.isBlank()) {
                    settings_api.update_alias_note(alias_id, null, null)
                } else {
                    val (encrypted_note, note_nonce) = encrypt_alias_field(cleaned)
                    settings_api.update_alias_note(alias_id, encrypted_note, note_nonce)
                }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_note_updated),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(aliases = s.aliases.map { if (it.id == alias_id) it.copy(encrypted_note = current.encrypted_note) else it })
                }
                _state.value = _state.value.copy(
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun toggle_alias_expanded(alias_id: String, expanded_by_default: Boolean = false) {
        _state.update { s ->
            if (expanded_by_default) {
                s.copy(
                    collapsed_alias_ids = if (s.collapsed_alias_ids.contains(alias_id)) {
                        s.collapsed_alias_ids - alias_id
                    } else {
                        s.collapsed_alias_ids + alias_id
                    },
                )
            } else {
                s.copy(
                    expanded_alias_ids = if (s.expanded_alias_ids.contains(alias_id)) {
                        s.expanded_alias_ids - alias_id
                    } else {
                        s.expanded_alias_ids + alias_id
                    },
                )
            }
        }
    }

    fun load_alias_detail(alias_id: String, force: Boolean = false) {
        val existing = _state.value.alias_details[alias_id]
        if (!force && existing != null && (existing.loaded || existing.loading)) return
        val keep_visible = existing?.loaded == true
        if (!keep_visible) update_alias_detail(alias_id) { it.copy(loading = true) }
        viewModelScope.launch {
            val stats = fetch_alias_section { alias_detail_api.get_stats(alias_id) }
            val pins = fetch_alias_section { alias_detail_api.list_pins(alias_id) }
            val contacts = fetch_alias_section { alias_detail_api.list_contacts(alias_id) }
            val log = fetch_alias_section { alias_detail_api.get_delivery_log(alias_id) }
            val rules = fetch_alias_section { alias_detail_api.list_rules(alias_id) }
            var apply_unsupported = false
            val apply_run = fetch_alias_section {
                try {
                    settings_api.get_alias_run(alias_id)
                } catch (_: ApiError.NotFoundError) {
                    apply_unsupported = true
                    null
                }
            }
            val decrypted_pins = withContext(default_dispatcher) {
                pins.value?.pins.orEmpty().map { pin ->
                    DecryptedAliasPin(
                        id = pin.id,
                        sender = decrypt_alias_text(pin.encrypted_sender, pin.sender_nonce)
                            ?: context.getString(R.string.alias_sender_unknown),
                        is_blocked = pin.is_blocked,
                        sender_hash = pin.sender_hash,
                    )
                }
            }
            val decrypted_contacts = withContext(default_dispatcher) {
                contacts.value?.contacts.orEmpty().map { contact ->
                    DecryptedAliasContact(
                        id = contact.id,
                        contact = decrypt_alias_text(contact.encrypted_contact, contact.contact_nonce)
                            ?: context.getString(R.string.alias_contact_unknown),
                        is_blocked = contact.is_blocked,
                    )
                }
            }
            val section_failed = listOf(stats, pins, contacts, log, rules, apply_run).any { it.failed }
            if (keep_visible && section_failed) {
                update_alias_detail(alias_id) { it.copy(loading = false) }
                _state.update { it.copy(action_result = context.getString(R.string.failed_to_load)) }
                return@launch
            }
            update_alias_detail(alias_id) {
                it.copy(
                    loading = false,
                    loaded = !section_failed,
                    load_failed = section_failed,
                    stats = stats.value,
                    stats_locked = stats.locked,
                    pin_mode = pins.value?.mode ?: SENDER_PIN_MODE_OFF,
                    pins = decrypted_pins,
                    pins_locked = pins.locked,
                    contacts = decrypted_contacts,
                    contacts_locked = contacts.locked,
                    blocked_events = log.value?.events.orEmpty(),
                    blocked_locked = log.locked,
                    rules = rules.value?.rules.orEmpty(),
                    rules_locked = rules.locked,
                    apply_run = apply_run.value?.run ?: it.apply_run,
                    apply_unsupported = apply_unsupported,
                )
            }
            start_alias_run_poll(alias_id)
        }
    }

    private data class AliasSectionResult<T>(val value: T?, val locked: Boolean, val failed: Boolean = false)

    private suspend fun <T> fetch_alias_section(block: suspend () -> T): AliasSectionResult<T> {
        return try {
            AliasSectionResult(UpgradeEventBus.without_prompts(block), false)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            val locked = is_feature_locked_error(t)
            AliasSectionResult(null, locked, !locked)
        }
    }

    private fun is_feature_locked_error(t: Throwable): Boolean =
        t is ApiError.ForbiddenError || t is ApiError.PlanLimitExceeded

    private fun update_alias_detail(alias_id: String, transform: (AliasDetailState) -> AliasDetailState) {
        _state.update { s ->
            val current = s.alias_details[alias_id] ?: AliasDetailState()
            s.copy(alias_details = s.alias_details + (alias_id to transform(current)))
        }
    }

    private fun decrypt_alias_text(ciphertext: String?, nonce: String?): String? {
        if (ciphertext.isNullOrBlank() || nonce.isNullOrBlank()) return null
        return try {
            decrypt_alias_field(ciphertext, nonce)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    private fun sha256_base64(text: String): String {
        val normalized = text.lowercase(java.util.Locale.ROOT).trim()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
    }

    fun update_alias_display_name(alias_id: String, display_name: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val cleaned = sanitize_alias_text(display_name)
        _state.update { s ->
            s.copy(
                aliases = s.aliases.map {
                    if (it.id == alias_id) it.copy(encrypted_display_name = cleaned.ifBlank { null }) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                if (cleaned.isBlank()) {
                    settings_api.update_alias_display_name(alias_id, null, null)
                } else {
                    val (encrypted, nonce) =
                        update_alias_field_with(session_key_store, cleaned, alias_id, AccountField.DISPLAY_NAME)
                    settings_api.update_alias_display_name(alias_id, encrypted, nonce)
                }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_display_name_updated),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        aliases = s.aliases.map {
                            if (it.id == alias_id) it.copy(encrypted_display_name = current.encrypted_display_name) else it
                        },
                    )
                }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun update_domain_address_display_name(address_id: String, display_name: String) {
        val current = _state.value.custom_domain_addresses.firstOrNull { it.id == address_id } ?: return
        if (current.decryption_failed || current.display_name_failed || !current.websites_loaded) return
        val domain_id = domain_address_domain_id(current) ?: return
        val cleaned = sanitize_alias_text(display_name)
        _state.update { s ->
            s.copy(
                custom_domain_addresses = s.custom_domain_addresses.map {
                    if (it.id == address_id) it.copy(encrypted_display_name = cleaned.ifBlank { null }) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                val (encrypted, nonce) = encrypt_alias_field(cleaned)
                settings_api.update_domain_address(
                    domain_id,
                    address_id,
                    UpdateDomainAddressRequest(encrypted_display_name = encrypted, display_name_nonce = nonce),
                )
                _state.update { s ->
                    s.copy(
                        custom_domain_addresses = s.custom_domain_addresses.map {
                            if (it.id == address_id) it.copy(display_name_nonce = nonce) else it
                        },
                        action_result = context.getString(R.string.alias_display_name_updated),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        custom_domain_addresses = s.custom_domain_addresses.map {
                            if (it.id == address_id) it.copy(encrypted_display_name = current.encrypted_display_name) else it
                        },
                        action_result = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun update_alias_avatar(alias_id: String, data_uri: String?) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        _state.update { s ->
            s.copy(aliases = s.aliases.map { if (it.id == alias_id) it.copy(profile_picture = data_uri) else it })
        }
        viewModelScope.launch {
            try {
                settings_api.update_alias_profile_picture(alias_id, data_uri)
                prime_own_alias_avatars(_state.value.aliases)
                _state.value = _state.value.copy(
                    action_result = context.getString(
                        if (data_uri == null) R.string.alias_avatar_removed else R.string.alias_avatar_updated,
                    ),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        aliases = s.aliases.map {
                            if (it.id == alias_id) it.copy(profile_picture = current.profile_picture) else it
                        },
                        action_result = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun update_domain_address_avatar(address_id: String, domain_name: String, data_uri: String?) {
        val domain_id = resolve_domain_id(domain_name) ?: return
        val current = _state.value.custom_domain_addresses.firstOrNull { it.id == address_id } ?: return
        _state.update { s ->
            s.copy(
                custom_domain_addresses = s.custom_domain_addresses.map {
                    if (it.id == address_id) it.copy(profile_picture = data_uri) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                settings_api.update_domain_address_profile_picture(domain_id, address_id, data_uri)
                prime_own_domain_address_avatars(_state.value.custom_domain_addresses)
                _state.value = _state.value.copy(
                    action_result = context.getString(
                        if (data_uri == null) R.string.alias_avatar_removed else R.string.alias_avatar_updated,
                    ),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        custom_domain_addresses = s.custom_domain_addresses.map {
                            if (it.id == address_id) it.copy(profile_picture = current.profile_picture) else it
                        },
                        action_result = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun update_alias_websites(alias_id: String, websites: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val cleaned = sanitize_alias_text(websites)
        val normalized_list = split_websites_input(cleaned)
        if (cleaned.isNotBlank() && normalized_list.isEmpty()) {
            _state.update { s ->
                s.copy(
                    aliases = s.aliases.map {
                        if (it.id == alias_id) {
                            it.copy(
                                encrypted_websites = current.encrypted_websites,
                                websites = current.websites,
                            )
                        } else {
                            it
                        }
                    },
                    action_result = context.getString(R.string.alias_website_invalid),
                )
            }
            return
        }
        val display_value = normalized_list.joinToString(", ")
        _state.update { s ->
            s.copy(
                aliases = s.aliases.map {
                    if (it.id == alias_id) {
                        it.copy(
                            encrypted_websites = display_value.ifBlank { null },
                            websites = normalized_list,
                        )
                    } else {
                        it
                    }
                },
            )
        }
        viewModelScope.launch {
            try {
                if (normalized_list.isEmpty()) {
                    settings_api.update_alias_websites(alias_id, null, null)
                } else {
                    val (encrypted, nonce) = encrypt_alias_field(serialize_websites_payload(normalized_list))
                    settings_api.update_alias_websites(alias_id, encrypted, nonce)
                }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_websites_updated),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        aliases = s.aliases.map {
                            if (it.id == alias_id) {
                            it.copy(
                                encrypted_websites = current.encrypted_websites,
                                websites = current.websites,
                            )
                        } else {
                            it
                        }
                        },
                    )
                }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    private fun domain_address_domain_id(addr: CustomDomainAddressInfo): String? =
        addr.domain_id.ifBlank { null } ?: resolve_domain_id(addr.domain_name)

    private suspend fun fetch_domain_address_websites(
        addresses: List<CustomDomainAddressInfo>,
    ): Map<String, List<DomainAddressWebsitesRow>> {
        val domain_ids = addresses
            .filter { !it.decryption_failed }
            .mapNotNull { domain_address_domain_id(it) }
            .distinct()
        if (domain_ids.isEmpty()) return emptyMap()
        return coroutineScope {
            domain_ids.map { domain_id ->
                async {
                    try {
                        domain_id to settings_api.list_domain_addresses(domain_id).addresses
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }

    fun update_domain_address_websites(address_id: String, websites: String) {
        val current = _state.value.custom_domain_addresses.firstOrNull { it.id == address_id } ?: return
        if (current.decryption_failed || !current.websites_loaded) return
        val domain_id = domain_address_domain_id(current) ?: return
        val cleaned = sanitize_alias_text(websites)
        val normalized_list = split_websites_input(cleaned)
        if (cleaned.isNotBlank() && normalized_list.isEmpty()) {
            _state.value = _state.value.copy(action_result = context.getString(R.string.alias_website_invalid))
            return
        }
        _state.update { s ->
            s.copy(
                custom_domain_addresses = s.custom_domain_addresses.map {
                    if (it.id == address_id) it.copy(websites = normalized_list) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                val sealed = if (normalized_list.isEmpty()) {
                    null
                } else {
                    encrypt_alias_field(serialize_websites_payload(normalized_list))
                }
                settings_api.update_domain_address_websites(domain_id, address_id, sealed?.first, sealed?.second)
                _state.update { s ->
                    s.copy(
                        custom_domain_addresses = s.custom_domain_addresses.map {
                            if (it.id == address_id) {
                                it.copy(encrypted_websites = sealed?.first, websites_nonce = sealed?.second)
                            } else {
                                it
                            }
                        },
                        action_result = context.getString(R.string.alias_websites_updated),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        custom_domain_addresses = s.custom_domain_addresses.map {
                            if (it.id == address_id) it.copy(websites = current.websites) else it
                        },
                        action_result = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun add_domain_address_website(address_id: String, website: String) {
        val current = _state.value.custom_domain_addresses.firstOrNull { it.id == address_id } ?: return
        if (!current.websites_loaded) return
        val normalized = validate_alias_website_input(sanitize_alias_text(website))
        if (normalized == null) {
            _state.value = _state.value.copy(action_result = context.getString(R.string.alias_website_invalid))
            return
        }
        if (current.websites.contains(normalized)) return
        if (current.websites.size >= MAX_ALIAS_WEBSITES) {
            _state.value = _state.value.copy(action_result = context.getString(R.string.alias_websites_limit_reached))
            return
        }
        update_domain_address_websites(address_id, (current.websites + normalized).joinToString(", "))
    }

    fun remove_domain_address_website(address_id: String, website: String) {
        val current = _state.value.custom_domain_addresses.firstOrNull { it.id == address_id } ?: return
        val remaining = current.websites.filter { it != website }
        if (remaining.size == current.websites.size) return
        update_domain_address_websites(address_id, remaining.joinToString(", "))
    }

    fun add_alias_website(alias_id: String, website: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val normalized = validate_alias_website_input(sanitize_alias_text(website))
        if (normalized == null) {
            _state.value = _state.value.copy(
                action_result = context.getString(R.string.alias_website_invalid),
            )
            return
        }
        if (current.websites.contains(normalized)) return
        if (current.websites.size >= MAX_ALIAS_WEBSITES) {
            _state.value = _state.value.copy(
                action_result = context.getString(R.string.alias_websites_limit_reached),
            )
            return
        }
        update_alias_websites(alias_id, (current.websites + normalized).joinToString(", "))
    }

    fun remove_alias_website(alias_id: String, website: String) {
        val current = _state.value.aliases.firstOrNull { it.id == alias_id } ?: return
        val remaining = current.websites.filter { it != website }
        if (remaining.size == current.websites.size) return
        update_alias_websites(alias_id, remaining.joinToString(", "))
    }

    private fun normalize_website_url(raw: String): String? = normalize_alias_website_url(raw)

    private fun split_websites_input(raw: String): List<String> = split_alias_websites_input(raw)

    private fun serialize_websites_payload(websites: List<String>): String = serialize_alias_websites_payload(websites)

    private fun websites_payload_to_list(raw: String): List<String> = parse_alias_websites_payload(raw)

    private fun is_valid_email(email: String): Boolean {
        val at = email.indexOf('@')
        if (at <= 0 || at == email.length - 1) return false
        val local = email.substring(0, at)
        val domain = email.substring(at + 1)
        if (local.isBlank() || domain.isBlank()) return false
        if (email.any { it.isWhitespace() }) return false
        return domain.contains('.')
    }

    private fun sanitize_alias_text(value: String): String =
        value.replace(Regex("[\\x00-\\x08\\x0B-\\x1F\\x7F]"), "").trim().take(500)

    fun set_alias_pin_mode(alias_id: String, mode: Int) {
        val previous = _state.value.alias_details[alias_id]?.pin_mode ?: SENDER_PIN_MODE_OFF
        if (previous == mode) return
        update_alias_detail(alias_id) { it.copy(pin_mode = mode) }
        viewModelScope.launch {
            try {
                alias_detail_api.set_pin_mode(alias_id, mode)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(pin_mode = previous) }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun add_alias_pin(alias_id: String, sender: String, is_blocked: Boolean = false): Boolean {
        val cleaned = sanitize_alias_text(sender)
        if (!is_valid_email(cleaned)) {
            _state.value = _state.value.copy(
                action_result = context.getString(R.string.alias_pin_invalid_sender),
            )
            return false
        }
        update_alias_detail(alias_id) { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val (encrypted, nonce) = encrypt_alias_field(cleaned)
                alias_detail_api.add_pin(
                    alias_id,
                    AddPinRequest(
                        sender_hash = sha256_base64(cleaned),
                        encrypted_sender = encrypted,
                        sender_nonce = nonce,
                        is_blocked = is_blocked,
                    ),
                )
                reload_alias_pins(alias_id)
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_pin_added),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            } finally {
                update_alias_detail(alias_id) { it.copy(busy = false) }
            }
        }
        return true
    }

    suspend fun load_alias_pick_contacts(): Result<List<org.astermail.android.ui.contacts.Contact>> {
        val repository = contacts_repository_provider?.get()
            ?: return Result.failure(IllegalStateException("contacts unavailable"))
        return try {
            repository.fetch_contacts()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Result.failure(t)
        }
    }

    fun alias_pick_statuses(
        contacts: List<org.astermail.android.ui.contacts.Contact>,
        pins: List<DecryptedAliasPin>,
    ): Map<String, PickEmailStatus> =
        resolve_pick_statuses(contact_pick_addresses(contacts), pins, ::sha256_base64)

    fun add_alias_pins_from_contacts(
        alias_id: String,
        addresses: List<String>,
        on_done: (BulkAddResult) -> Unit,
    ) {
        val cleaned = addresses.map(::sanitize_alias_text).filter(::is_valid_email).distinct().take(MAX_CONTACT_PICK)
        if (cleaned.isEmpty()) {
            _state.value = _state.value.copy(
                action_result = context.getString(R.string.alias_pin_invalid_sender),
            )
            on_done(BulkAddResult(emptyList(), addresses))
            return
        }
        update_alias_detail(alias_id) { it.copy(busy = true) }
        viewModelScope.launch {
            val result = try {
                add_senders_in_batches(cleaned) { address ->
                    val (encrypted, nonce) = encrypt_alias_field(address)
                    alias_detail_api.add_pin(
                        alias_id,
                        AddPinRequest(
                            sender_hash = sha256_base64(address),
                            encrypted_sender = encrypted,
                            sender_nonce = nonce,
                            is_blocked = false,
                        ),
                    )
                    true
                }
            } finally {
                update_alias_detail(alias_id) { it.copy(busy = false) }
            }
            if (result.added.isNotEmpty()) {
                try {
                    reload_alias_pins(alias_id)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                }
            }
            val message = if (result.failed.isEmpty()) {
                context.resources.getQuantityString(
                    R.plurals.alias_sender_pick_added,
                    result.added.size,
                    result.added.size,
                )
            } else {
                context.getString(
                    R.string.alias_sender_pick_partial,
                    result.added.size,
                    cleaned.size,
                )
            }
            _state.value = _state.value.copy(action_result = message)
            on_done(result)
        }
    }

    fun delete_alias_pin(alias_id: String, pin_id: String) {
        val previous = _state.value.alias_details[alias_id]?.pins.orEmpty()
        update_alias_detail(alias_id) { it.copy(pins = it.pins.filterNot { pin -> pin.id == pin_id }) }
        viewModelScope.launch {
            try {
                alias_detail_api.delete_pin(alias_id, pin_id)
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_pin_removed),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(pins = previous) }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    private suspend fun reload_alias_pins(alias_id: String) {
        val result = fetch_alias_section { alias_detail_api.list_pins(alias_id) }
        val decrypted = withContext(default_dispatcher) {
            result.value?.pins.orEmpty().map { pin ->
                DecryptedAliasPin(
                    id = pin.id,
                    sender = decrypt_alias_text(pin.encrypted_sender, pin.sender_nonce)
                        ?: context.getString(R.string.alias_sender_unknown),
                    is_blocked = pin.is_blocked,
                    sender_hash = pin.sender_hash,
                )
            }
        }
        if (result.value != null) {
            update_alias_detail(alias_id) { it.copy(pins = decrypted, pin_mode = result.value.mode) }
        }
    }

    fun add_alias_contact(alias_id: String, contact_email: String): Boolean {
        val cleaned = sanitize_alias_text(contact_email)
        if (!is_valid_email(cleaned)) {
            _state.value = _state.value.copy(
                action_result = context.getString(R.string.alias_contact_invalid_email),
            )
            return false
        }
        update_alias_detail(alias_id) { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val contact_hash = sha256_base64(cleaned)
                var last_error: Throwable? = null
                var created = false
                for (attempt in 0 until 5) {
                    val reverse_local = generate_ghost_local_part()
                    val (encrypted, nonce) = encrypt_alias_field(cleaned)
                    try {
                        alias_detail_api.create_contact(
                            alias_id,
                            CreateAliasContactRequest(
                                alias_id = alias_id,
                                contact_hash = contact_hash,
                                reverse_alias_hash = sha256_base64("$reverse_local@$GHOST_ALIAS_DOMAIN"),
                                encrypted_contact = encrypted,
                                contact_nonce = nonce,
                            ),
                        )
                        created = true
                        break
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        last_error = t
                        val retryable = (t as? ApiError)?.message.orEmpty()
                            .contains(Regex("in use|already|taken|exists|conflict|duplicate", RegexOption.IGNORE_CASE))
                        if (!retryable) break
                    }
                }
                if (created) {
                    reload_alias_contacts(alias_id)
                    _state.value = _state.value.copy(
                        action_result = context.getString(R.string.alias_contact_added),
                    )
                } else {
                    _state.value = _state.value.copy(
                        action_result = last_error?.let { user_facing_error(it) }
                            ?: context.getString(R.string.something_went_wrong),
                    )
                }
            } finally {
                update_alias_detail(alias_id) { it.copy(busy = false) }
            }
        }
        return true
    }

    fun set_alias_contact_blocked(alias_id: String, contact_id: String, is_blocked: Boolean) {
        val previous = _state.value.alias_details[alias_id]?.contacts.orEmpty()
        update_alias_detail(alias_id) { detail ->
            detail.copy(
                contacts = detail.contacts.map {
                    if (it.id == contact_id) it.copy(is_blocked = is_blocked) else it
                },
            )
        }
        viewModelScope.launch {
            try {
                alias_detail_api.set_contact_blocked(alias_id, contact_id, is_blocked)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(contacts = previous) }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun delete_alias_contact(alias_id: String, contact_id: String) {
        val previous = _state.value.alias_details[alias_id]?.contacts.orEmpty()
        update_alias_detail(alias_id) { detail ->
            detail.copy(contacts = detail.contacts.filterNot { it.id == contact_id })
        }
        viewModelScope.launch {
            try {
                alias_detail_api.delete_contact(alias_id, contact_id)
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_contact_removed),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(contacts = previous) }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    private suspend fun reload_alias_contacts(alias_id: String) {
        val result = fetch_alias_section { alias_detail_api.list_contacts(alias_id) }
        if (result.value == null) return
        val decrypted = withContext(default_dispatcher) {
            result.value.contacts.map { contact ->
                DecryptedAliasContact(
                    id = contact.id,
                    contact = decrypt_alias_text(contact.encrypted_contact, contact.contact_nonce)
                        ?: context.getString(R.string.alias_contact_unknown),
                    is_blocked = contact.is_blocked,
                )
            }
        }
        update_alias_detail(alias_id) { it.copy(contacts = decrypted) }
    }

    fun set_alias_rule_enabled(alias_id: String, rule_id: String, is_enabled: Boolean) {
        val previous = _state.value.alias_details[alias_id]?.rules.orEmpty()
        update_alias_detail(alias_id) { detail ->
            detail.copy(
                rules = detail.rules.map { if (it.id == rule_id) it.copy(is_enabled = is_enabled) else it },
            )
        }
        viewModelScope.launch {
            try {
                alias_detail_api.update_rule(alias_id, rule_id, UpdateAliasRuleRequest(is_enabled = is_enabled))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(rules = previous) }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun delete_alias_rule(alias_id: String, rule_id: String) {
        val previous = _state.value.alias_details[alias_id]?.rules.orEmpty()
        update_alias_detail(alias_id) { detail ->
            detail.copy(rules = detail.rules.filterNot { it.id == rule_id })
        }
        viewModelScope.launch {
            try {
                alias_detail_api.delete_rule(alias_id, rule_id)
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_rule_removed),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                update_alias_detail(alias_id) { it.copy(rules = previous) }
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun create_alias_rule(
        alias_id: String,
        field: String,
        operator: String,
        value: String,
        actions: AliasRuleActions,
    ) {
        val cleaned = sanitize_alias_text(value)
        if (field != "all" && cleaned.isBlank()) {
            _state.value = _state.value.copy(
                action_result = context.getString(R.string.alias_rule_value_required),
            )
            return
        }
        update_alias_detail(alias_id) { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                alias_detail_api.create_rule(
                    alias_id,
                    CreateAliasRuleRequest(
                        conditions = listOf(
                            AliasRuleCondition(field = field, operator = operator, value = cleaned),
                        ),
                        actions = actions,
                    ),
                )
                val result = fetch_alias_section { alias_detail_api.list_rules(alias_id) }
                if (result.value != null) {
                    update_alias_detail(alias_id) { it.copy(rules = result.value.rules) }
                }
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.alias_rule_added),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            } finally {
                update_alias_detail(alias_id) { it.copy(busy = false) }
            }
        }
    }

    fun load_domains(prefetch_dns: Boolean = true) {
        viewModelScope.launch {
            _state.value = _state.value.copy(domains_loading = true)
            try {
                val response = settings_api.list_domains()
                _state.value = _state.value.copy(domains = response.domains, domains_loading = false)
                if (prefetch_dns) prefetch_domain_dns_records(response.domains.map { it.id })
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) {
                    _state.value = _state.value.copy(domains_loading = false)
                    throw t
                }
                _state.value = _state.value.copy(
                    domains_loading = false,
                    action_result = user_facing_error(t),
                )
            }
        }
    }

    fun add_domain(domain_name: String) {
        viewModelScope.launch {
            try {
                settings_api.add_domain(AddDomainRequest(domain_name = domain_name))
                load_domains()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = user_facing_error(t),
                )
            }
        }
    }

    fun delete_domain(domain_id: String) {
        viewModelScope.launch {
            try {
                settings_api.delete_domain(domain_id)
                _state.update { s -> s.copy(domains = s.domains.filter { it.id != domain_id }) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = user_facing_error(t),
                )
            }
        }
    }

    fun toggle_domain_catch_all(domain_id: String) {
        val current = _state.value.domains.firstOrNull { it.id == domain_id } ?: return
        val new_val = !current.catch_all_enabled
        _state.update { s ->
            s.copy(domains = s.domains.map { if (it.id == domain_id) it.copy(catch_all_enabled = new_val) else it })
        }
        viewModelScope.launch {
            try {
                val updated = settings_api.update_domain(domain_id, UpdateDomainRequest(catch_all_enabled = new_val))
                _state.update { s ->
                    s.copy(domains = s.domains.map { if (it.id == domain_id) updated else it })
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(domains = s.domains.map { if (it.id == domain_id) current else it })
                }
                _state.value = _state.value.copy(
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                )
            }
        }
    }

    fun prefetch_domain_dns_records(domain_ids: List<String>) {
        if (domain_ids.isEmpty()) return
        viewModelScope.launch {
            val loaded = domain_ids.map { domain_id ->
                async {
                    domain_id to runCatching { settings_api.get_dns_records(domain_id).records }.getOrNull()
                }
            }.awaitAll()
            val records = loaded.mapNotNull { (domain_id, list) -> list?.let { domain_id to it } }
            if (records.isEmpty()) return@launch
            _state.update { it.copy(domain_dns_records = it.domain_dns_records + records) }
        }
    }

    suspend fun get_dns_records_now(domain_id: String): List<org.astermail.android.api.settings.DnsRecord>? {
        return try {
            val records = settings_api.get_dns_records(domain_id).records
            _state.update { it.copy(domain_dns_records = it.domain_dns_records + (domain_id to records)) }
            records
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "get_dns_records_now", t)
            _state.update { it.copy(action_result = localized_api_error(context, t, context.getString(R.string.failed_load_dns_records))) }
            null
        }
    }

    data class DomainVerifyOutcome(
        val verified: Boolean,
        val message: String,
        val rate_limited: Boolean = false,
    )

    suspend fun trigger_domain_verification_now(domain_id: String): DomainVerifyOutcome {
        return try {
            val result = settings_api.trigger_domain_verification(domain_id)
            _state.update { s ->
                s.copy(
                    domains = s.domains.map {
                        if (it.id == domain_id) {
                            it.copy(
                                status = result.status.ifBlank { it.status },
                                txt_verified = result.txt_verified,
                                mx_verified = result.mx_verified,
                                spf_verified = result.spf_verified,
                                dkim_verified = result.dkim_verified,
                                dmarc_configured = result.dmarc_configured,
                            )
                        } else {
                            it
                        }
                    },
                )
            }
            if (result.success) {
                DomainVerifyOutcome(true, context.getString(R.string.domain_verify_success))
            } else {
                DomainVerifyOutcome(false, pending_records_message(result))
            }
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            when {
                t is ApiError.RateLimited -> DomainVerifyOutcome(false, rate_limit_message(t), rate_limited = true)
                is_transport_failure(t) -> {
                    load_domains()
                    DomainVerifyOutcome(false, context.getString(R.string.domain_verify_slow))
                }
                else -> DomainVerifyOutcome(false, user_facing_error(t))
            }
        }
    }

    data class DkimRotateOutcome(
        val manual_record: org.astermail.android.api.settings.DnsRecord?,
    )

    suspend fun rotate_dkim_now(domain_id: String): DkimRotateOutcome? {
        return try {
            val result = settings_api.rotate_dkim(domain_id)
            if (!result.success) {
                _state.update { it.copy(action_result = context.getString(R.string.something_went_wrong)) }
                return null
            }
            load_domains()
            if (result.dns_auto_published) {
                _state.update { it.copy(action_result = context.getString(R.string.domain_dkim_rotated_auto)) }
                DkimRotateOutcome(manual_record = null)
            } else {
                DkimRotateOutcome(manual_record = result.dns_record)
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            _state.update {
                it.copy(action_result = localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
            null
        }
    }

    suspend fun get_domain_health_now(domain_id: String): org.astermail.android.api.settings.DomainHealth? {
        return try {
            val health = settings_api.get_domain_health(domain_id)
            _state.update { it.copy(domain_health = it.domain_health + (domain_id to health)) }
            persist_cached_domain_health(domain_id, health)
            health
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "get_domain_health_now", t)
            null
        }
    }

    private val domain_health_map_serializer = kotlinx.serialization.builtins.MapSerializer(
        kotlinx.serialization.serializer<String>(),
        org.astermail.android.api.settings.DomainHealth.serializer(),
    )

    private fun read_cached_domain_health_map(): Map<String, org.astermail.android.api.settings.DomainHealth> {
        val raw = preferences_cache.read_domain_health(cache_account_key()) ?: return emptyMap()
        return runCatching {
            cached_preferences_json.decodeFromString(domain_health_map_serializer, raw)
        }.getOrNull().orEmpty()
    }

    fun cached_domain_health(domain_id: String): org.astermail.android.api.settings.DomainHealth? =
        _state.value.domain_health[domain_id] ?: read_cached_domain_health_map()[domain_id]

    private fun persist_cached_domain_health(domain_id: String, health: org.astermail.android.api.settings.DomainHealth) {
        val key = cache_account_key() ?: return
        val merged = read_cached_domain_health_map() + (domain_id to health)
        val raw = runCatching {
            cached_preferences_json.encodeToString(domain_health_map_serializer, merged)
        }.getOrNull() ?: return
        preferences_cache.write_domain_health(key, raw)
    }

    sealed interface DkimShortKeyOutcome {
        data class Replaced(val record: org.astermail.android.api.settings.DnsRecord?) : DkimShortKeyOutcome
        object RateLimited : DkimShortKeyOutcome
        object Failed : DkimShortKeyOutcome
    }

    suspend fun shorten_dkim_key_now(domain_id: String): DkimShortKeyOutcome {
        return try {
            val result = settings_api.rotate_dkim(domain_id, org.astermail.android.api.settings.DKIM_KEY_SIZE_COMPACT)
            if (!result.success) {
                _state.update { it.copy(action_result = context.getString(R.string.something_went_wrong)) }
                return DkimShortKeyOutcome.Failed
            }
            val record = result.dns_record
            if (record != null) {
                _state.update { s ->
                    val current = s.domain_dns_records[domain_id] ?: return@update s
                    s.copy(domain_dns_records = s.domain_dns_records + (domain_id to replace_dkim_record(current, record)))
                }
            }
            val done = if (result.dns_auto_published) R.string.dkim_short_key_done_auto else R.string.dkim_short_key_done
            _state.update { it.copy(action_result = context.getString(done)) }
            load_domains()
            get_domain_health_now(domain_id)
            DkimShortKeyOutcome.Replaced(record)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (t is ApiError.RateLimited) {
                _state.update { it.copy(action_result = context.getString(R.string.dkim_short_key_wait)) }
                DkimShortKeyOutcome.RateLimited
            } else {
                _state.update {
                    it.copy(action_result = localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
                }
                DkimShortKeyOutcome.Failed
            }
        }
    }

    private fun is_transport_failure(t: Throwable): Boolean {
        if (t is ApiError) return t is ApiError.NetworkError || t is ApiError.ServerError
        var cause: Throwable? = t
        while (cause != null) {
            if (cause is java.io.IOException) return true
            if (cause::class.java.name.contains("Timeout", ignoreCase = true)) return true
            cause = cause.cause
        }
        return false
    }

    private fun pending_records_message(
        result: org.astermail.android.api.settings.DomainVerificationResult,
    ): String {
        val pending = buildList {
            if (!result.txt_verified) add("TXT")
            if (!result.mx_verified) add("MX")
            if (!result.spf_verified) add("SPF")
            if (!result.dkim_verified) add("DKIM")
        }
        if (pending.isEmpty()) return context.getString(R.string.domain_verify_pending_generic)
        return context.getString(R.string.domain_verify_pending, pending.joinToString(", "))
    }

    private fun rate_limit_message(error: ApiError.RateLimited): String {
        val minutes = minutes_until(error.resets_at)
        return if (minutes != null && minutes > 0) {
            context.resources.getQuantityString(
                R.plurals.domain_verify_rate_limited_minutes,
                minutes,
                minutes,
            )
        } else {
            context.getString(R.string.domain_verify_rate_limited)
        }
    }

    private fun minutes_until(timestamp: String?): Int? {
        if (timestamp.isNullOrBlank()) return null
        val millis = runCatching { java.time.OffsetDateTime.parse(timestamp).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(timestamp).toEpochMilli() }.getOrNull()
            ?: return null
        val remaining = millis - System.currentTimeMillis()
        if (remaining <= 0) return null
        return ((remaining + 59_999) / 60_000).toInt()
    }

    sealed class AliasRestoreResult {
        object Restored : AliasRestoreResult()
        object AddressMismatch : AliasRestoreResult()
        object Unverifiable : AliasRestoreResult()
        data class Failed(val message: String) : AliasRestoreResult()
    }

    fun alias_is_restorable(alias: AliasInfo): Boolean =
        alias.decryption_failed && alias.routing_address_hash.isNotBlank()

    suspend fun restore_orphaned_alias(alias_id: String, claimed_local_part: String): AliasRestoreResult {
        val alias = _state.value.aliases.firstOrNull { it.id == alias_id }
            ?: return AliasRestoreResult.Unverifiable
        if (alias.routing_address_hash.isBlank()) return AliasRestoreResult.Unverifiable
        val local_part = claimed_local_part.trim().lowercase(java.util.Locale.ROOT)
        if (local_part.isBlank()) return AliasRestoreResult.AddressMismatch
        return try {
            withContext(default_dispatcher) {
                val routing_hash = compute_routing_address_hash(local_part, alias.domain)
                if (routing_hash != alias.routing_address_hash) {
                    return@withContext AliasRestoreResult.AddressMismatch
                }
                val address_hash = compute_alias_address_hash(local_part, alias.domain)
                val (ciphertext, nonce) =
                    update_alias_field_with(session_key_store, local_part, alias.id, AccountField.LOCAL_PART)
                val response = settings_api.rekey_aliases(
                    RekeyAliasesRequest(
                        re_encrypted_aliases = listOf(
                            RekeyAliasEntry(
                                id = alias.id,
                                encrypted_local_part = ciphertext,
                                local_part_nonce = nonce,
                                alias_address_hash = address_hash,
                            )
                        )
                    )
                )
                if (!response.success) {
                    AliasRestoreResult.Failed(user_facing_error(IllegalStateException("rekey rejected")))
                } else {
                    AliasRestoreResult.Restored
                }
            }.also { if (it is AliasRestoreResult.Restored) load_aliases(force = true) }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            AliasRestoreResult.Failed(user_facing_error(t))
        }
    }

    sealed class AliasAvailability {
        object Available : AliasAvailability()
        object Taken : AliasAvailability()
        data class CheckFailed(val message: String) : AliasAvailability()
    }

    suspend fun check_alias_availability(local_part: String, domain: String): AliasAvailability {
        return try {
            val addr_hash = compute_alias_address_hash(local_part.lowercase(java.util.Locale.ROOT), domain)
            val routing_hash = compute_routing_address_hash(local_part.lowercase(java.util.Locale.ROOT), domain)
            val response = settings_api.check_alias_availability(
                CheckAliasAvailabilityRequest(
                    alias_address_hash = addr_hash,
                    routing_address_hash = routing_hash,
                    legacy_routing_address_hash = compute_legacy_routing_address_hash(local_part, domain),
                    local_part = claimed_alias_name(local_part, domain),
                )
            )
            if (response.available) AliasAvailability.Available else AliasAvailability.Taken
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("SettingsVM", "check_alias_availability failed for @$domain", t)
            }
            AliasAvailability.CheckFailed(user_facing_error(t))
        }
    }

    fun domain_address_availability(local_part: String, domain_name: String): AliasAvailability {
        val target = "${local_part.trim().lowercase(java.util.Locale.ROOT)}@${domain_name.lowercase(java.util.Locale.ROOT)}"
        val taken = _state.value.custom_domain_addresses.any {
            !it.decryption_failed && it.address.lowercase(java.util.Locale.ROOT) == target
        }
        return if (taken) AliasAvailability.Taken else AliasAvailability.Available
    }

    suspend fun check_directory_availability(key: String, domain: String): Boolean {
        return try {
            val response = settings_api.check_directory_availability(
                DirectoryAvailabilityRequest(
                    directory_hash = compute_directory_address_hash(key, domain),
                    legacy_hash = compute_directory_key_hash(key.lowercase(java.util.Locale.ROOT)),
                    domain = domain.lowercase(java.util.Locale.ROOT),
                )
            )
            response.available
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false
        }
    }

    private var smtp_tokens_job: kotlinx.coroutines.Job? = null
    private var last_smtp_tokens_load_ms = 0L

    fun prefetch_smtp_tokens() {
        val loaded_recently = _state.value.smtp_tokens_loaded &&
            System.currentTimeMillis() - last_smtp_tokens_load_ms in 0 until LIST_TTL_MS
        if (loaded_recently || smtp_tokens_job?.isActive == true) return
        load_smtp_tokens()
    }

    fun load_smtp_tokens(force: Boolean = false) {
        if (smtp_tokens_job?.isActive == true) {
            if (!force) return
            smtp_tokens_job?.cancel()
        }
        val gen = account_generation
        _state.update { it.copy(smtp_tokens_loading = true) }
        smtp_tokens_job = viewModelScope.launch {
            try {
                val response = load_settings_resource(await_session_ready, settings_load_backoff) { settings_api.list_smtp_tokens() }.getOrThrow()
                val decrypted = withContext(default_dispatcher) {
                    response.tokens.map { decrypt_smtp_token(it) }
                }
                if (gen != account_generation) return@launch
                last_smtp_tokens_load_ms = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        smtp_tokens = decrypted,
                        smtp_tokens_loading = false,
                        smtp_tokens_loaded = true,
                        smtp_tokens_load_failed = false,
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                _state.update { it.copy(smtp_tokens_loading = false, smtp_tokens_load_failed = true) }
            }
        }
    }

    fun create_smtp_token(name: String, address: CustomDomainAddressInfo) {
        val label = normalize_smtp_token_label(name)
        if (_state.value.smtp_token_creating) return
        if (label == null) {
            _state.update { it.copy(smtp_token_create_error = context.getString(R.string.smtp_token_name_invalid)) }
            return
        }
        _state.update { it.copy(smtp_token_creating = true, smtp_token_create_error = null) }
        viewModelScope.launch {
            try {
                val (enc_label, label_nonce) = encrypt_alias_field(label)
                val local_part = address.encrypted_local_part
                val address_hash = address.local_part_hash.ifBlank {
                    compute_domain_address_hash(normalize_alias_local_part(local_part), address.domain_name)
                }
                val response = settings_api.create_smtp_token(
                    org.astermail.android.api.settings.CreateSmtpTokenRequest(
                        label_encrypted = enc_label,
                        label_nonce = label_nonce,
                        from_address = "$local_part@${address.domain_name}",
                        from_address_hash = address_hash,
                    )
                )
                _state.value = _state.value.copy(smtp_token_creating = false, smtp_token_created = response)
                load_smtp_tokens(force = true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val message = if (t is ApiError.Conflict) {
                    context.getString(R.string.smtp_token_address_in_use)
                } else {
                    smtp_token_refusal_string_res(t)?.let { context.getString(it) } ?: user_facing_error(t)
                }
                _state.update { it.copy(smtp_token_creating = false, smtp_token_create_error = message) }
            }
        }
    }

    fun clear_smtp_token_create_error() {
        _state.update { it.copy(smtp_token_create_error = null) }
    }

    fun clear_created_smtp_token() {
        _state.value = _state.value.copy(smtp_token_created = null)
    }

    fun revoke_smtp_token(token_id: String) {
        viewModelScope.launch {
            try {
                settings_api.revoke_smtp_token(token_id)
                _state.update { s ->
                    s.copy(
                        smtp_tokens = s.smtp_tokens.filter { it.id != token_id },
                        action_result = context.getString(R.string.smtp_token_revoked_toast),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun rename_smtp_token(token_id: String, name: String) {
        if (_state.value.smtp_token_renaming) return
        val label = normalize_smtp_token_label(name)
        if (label == null) {
            _state.update {
                it.copy(smtp_token_rename_error = context.getString(R.string.smtp_token_name_invalid))
            }
            return
        }
        val gen = account_generation
        _state.update {
            it.copy(smtp_token_renaming = true, smtp_token_rename_error = null, smtp_token_renamed_id = null)
        }
        viewModelScope.launch {
            try {
                val (enc_label, label_nonce) = encrypt_alias_field(label)
                val updated = settings_api.rename_smtp_token(
                    token_id,
                    org.astermail.android.api.settings.RenameSmtpTokenRequest(
                        label_encrypted = enc_label,
                        label_nonce = label_nonce,
                    ),
                )
                if (gen != account_generation) return@launch
                _state.update { s ->
                    s.copy(
                        smtp_tokens = s.smtp_tokens.map { row ->
                            if (row.id != token_id) {
                                row
                            } else {
                                row.copy(
                                    label_encrypted = enc_label,
                                    label_nonce = label_nonce,
                                    smtp_settings = updated.smtp_settings ?: row.smtp_settings,
                                    decrypted_label = label,
                                )
                            }
                        },
                        smtp_token_renaming = false,
                        smtp_token_renamed_id = token_id,
                        action_result = context.getString(R.string.smtp_token_renamed_toast),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                if (smtp_token_is_gone(t)) {
                    _state.update { s ->
                        s.copy(
                            smtp_tokens = s.smtp_tokens.filter { it.id != token_id },
                            smtp_token_renaming = false,
                            smtp_token_rename_error = null,
                            action_result = context.getString(R.string.smtp_token_unavailable),
                        )
                    }
                    load_smtp_tokens(force = true)
                    return@launch
                }
                _state.update {
                    it.copy(smtp_token_renaming = false, smtp_token_rename_error = smtp_token_rename_error_text(t))
                }
            }
        }
    }

    private fun smtp_token_is_gone(t: Throwable): Boolean =
        t is ApiError.NotFoundError && _state.value.smtp_tokens.any { it.smtp_settings != null }

    fun clear_smtp_token_rename() {
        _state.update { it.copy(smtp_token_rename_error = null, smtp_token_renamed_id = null) }
    }

    private fun smtp_token_rename_error_text(t: Throwable): String {
        val unavailable = t is ApiError.NotFoundError || (t is ApiError.ServerError && t.code == 405)
        if (unavailable) return context.getString(R.string.smtp_token_rename_unavailable)
        return org.astermail.android.localized_api_error(
            context,
            t,
            context.getString(R.string.smtp_token_rename_failed),
        )
    }

    fun load_directories() {
        viewModelScope.launch {
            _state.value = _state.value.copy(directories_loading = true)
            try {
                val response = settings_api.list_directories()
                val decrypted = response.directories.map { decrypt_directory(it) }
                _state.value = _state.value.copy(directories = decrypted, directories_loading = false)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(directories_loading = false)
            }
        }
    }

    suspend fun create_directory_now(key: String, domain: String, captcha_token: String? = null): Boolean {
        return try {
            val dir_hash = compute_directory_address_hash(key, domain)
            val (enc_label, label_nonce) = encrypt_alias_field(key.lowercase(java.util.Locale.ROOT))
            settings_api.create_directory(
                CreateDirectoryRequest(
                    directory_hash = dir_hash,
                    legacy_hash = compute_directory_key_hash(key.lowercase(java.util.Locale.ROOT)),
                    encrypted_label = enc_label,
                    label_nonce = label_nonce,
                    domain = domain,
                    auto_create_enabled = true,
                    captcha_token = captcha_token,
                )
            )
            load_directories()
            true
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            _state.value = _state.value.copy(action_result = user_facing_error(t))
            false
        }
    }

    fun toggle_directory_auto_create(directory_id: String) {
        val current = _state.value.directories.firstOrNull { it.id == directory_id } ?: return
        val new_val = !current.auto_create_enabled
        _state.update { s -> s.copy(directories = s.directories.map { if (it.id == directory_id) it.copy(auto_create_enabled = new_val) else it }) }
        viewModelScope.launch {
            try {
                settings_api.update_directory(directory_id, UpdateDirectoryRequest(auto_create_enabled = new_val))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        directories = s.directories.map { if (it.id == directory_id) it.copy(auto_create_enabled = !new_val) else it },
                        action_result = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun delete_directory(directory_id: String) {
        viewModelScope.launch {
            try {
                settings_api.delete_directory(directory_id)
                _state.update { s -> s.copy(directories = s.directories.filter { it.id != directory_id }) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
        }
    }

    fun load_alias_preferences() {
        hydrate_cached_alias_preferences()
        viewModelScope.launch {
            try {
                val prefs = load_settings_resource(await_session_ready, settings_load_backoff) { settings_api.get_alias_preferences() }.getOrThrow()
                _state.value = _state.value.copy(alias_preferences = prefs, alias_preferences_load_failed = false)
                persist_cached_alias_preferences(prefs)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_alias_preferences", t)
                _state.value = _state.value.copy(
                    alias_preferences_load_failed = _state.value.alias_preferences == null,
                )
            }
        }
    }

    fun load_alias_offered_domains() {
        viewModelScope.launch {
            try {
                val limit = load_settings_resource(await_session_ready, settings_load_backoff) { settings_api.get_alias_limit() }.getOrThrow()
                _state.update { it.copy(alias_offered_domains = limit.offered_domains) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_alias_offered_domains", t)
            }
        }
    }

    fun load_twin_address() {
        hydrate_twin_address()
        val key = cache_account_key()
        val gen = twin_address_generation
        twin_address_job?.cancel()
        twin_address_job = viewModelScope.launch {
            try {
                val twin_address = settings_api.get_twin_address()
                if (gen != twin_address_generation || cache_account_key() != key) return@launch
                _state.update { it.copy(twin_address = twin_address, twin_address_verified = true) }
                persist_cached_twin_address(key, twin_address)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_twin_address", t)
                if (gen == twin_address_generation) hydrate_twin_address()
            }
        }
    }

    private fun hydrate_twin_address() {
        val key = cache_account_key()
        if (key == null) {
            _state.update { it.copy(twin_address = null, twin_address_verified = false) }
            return
        }
        val cached = preferences_cache.read_twin_address(key)?.let { raw ->
            runCatching {
                cached_preferences_json.decodeFromString(
                    org.astermail.android.api.settings.TwinAddressResponse.serializer(),
                    raw,
                )
            }.getOrNull()
        }
        if (cached != null) {
            _state.update { it.copy(twin_address = cached, twin_address_verified = true) }
            return
        }
        val seeded = runCatching {
            val current = _state.value
            seed_twin_address(
                account_store.get_current()?.email,
                current.aliases.map { it.address } + current.custom_domain_addresses.map { it.address },
            )
        }.getOrNull()
        _state.update { it.copy(twin_address = seeded, twin_address_verified = false) }
    }

    private fun persist_cached_twin_address(
        key: String?,
        twin_address: org.astermail.android.api.settings.TwinAddressResponse,
    ) {
        if (key == null) return
        val raw = runCatching {
            cached_preferences_json.encodeToString(
                org.astermail.android.api.settings.TwinAddressResponse.serializer(),
                twin_address,
            )
        }.getOrNull() ?: return
        preferences_cache.write_twin_address(key, raw)
    }

    private fun hydrate_cached_alias_preferences() {
        if (_state.value.alias_preferences != null) return
        val raw = preferences_cache.read_alias_preferences(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(AliasPreferences.serializer(), raw)
        }.getOrNull() ?: return
        _state.value = _state.value.copy(alias_preferences = cached)
    }

    private fun persist_cached_alias_preferences(prefs: AliasPreferences) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(AliasPreferences.serializer(), prefs)
        }.getOrNull() ?: return
        preferences_cache.write_alias_preferences(key, raw)
    }

    fun update_alias_preference(update: UpdateAliasPreferencesRequest) {
        val previous = _state.value.alias_preferences
        _state.update { it.copy(alias_preferences = it.alias_preferences?.copy(
            alias_default_domain = update.alias_default_domain ?: it.alias_preferences.alias_default_domain,
            alias_sender_format = update.alias_sender_format ?: it.alias_preferences.alias_sender_format,
            readable_reverse_aliases = update.readable_reverse_aliases ?: it.alias_preferences.readable_reverse_aliases,
            alias_always_expand = update.alias_always_expand ?: it.alias_preferences.alias_always_expand,
            alias_unsubscribe_action = update.alias_unsubscribe_action ?: it.alias_preferences.alias_unsubscribe_action,
            alias_disabled_response = update.alias_disabled_response ?: it.alias_preferences.alias_disabled_response,
            alias_delete_action = update.alias_delete_action ?: it.alias_preferences.alias_delete_action,
        ) ?: AliasPreferences(
            alias_default_domain = update.alias_default_domain,
            alias_sender_format = update.alias_sender_format,
            readable_reverse_aliases = update.readable_reverse_aliases,
            alias_always_expand = update.alias_always_expand,
            alias_unsubscribe_action = update.alias_unsubscribe_action,
            alias_disabled_response = update.alias_disabled_response,
            alias_delete_action = update.alias_delete_action,
        )) }
        _state.value.alias_preferences?.let { persist_cached_alias_preferences(it) }
        viewModelScope.launch {
            try {
                settings_api.update_alias_preferences(update)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(alias_preferences = previous) }
                previous?.let { persist_cached_alias_preferences(it) }
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
        }
    }

    var alias_blocked_by_plan: Boolean = false
        private set

    suspend fun create_alias_now(
        local_part: String,
        domain: String,
        captcha_token: String? = null,
        display_name: String? = null,
        note: String? = null,
    ): Boolean {
        alias_blocked_by_plan = false
        return try {
            val (enc_local, local_nonce) = encrypt_alias_field(local_part.lowercase(java.util.Locale.ROOT))
            val addr_hash = compute_alias_address_hash(local_part.lowercase(java.util.Locale.ROOT), domain)
            val routing_hash = compute_routing_address_hash(local_part.lowercase(java.util.Locale.ROOT), domain)
            val name_pair = display_name?.trim()?.takeIf { it.isNotBlank() }?.let { encrypt_alias_field(it) }
            val note_pair = note
                ?.replace(Regex("[\\x00-\\x08\\x0B-\\x1F\\x7F]"), "")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?.let { encrypt_alias_field(it) }
            settings_api.create_alias(
                CreateAliasRequest(
                    encrypted_local_part = enc_local,
                    local_part_nonce = local_nonce,
                    alias_address_hash = addr_hash,
                    routing_address_hash = routing_hash,
                    legacy_routing_address_hash = compute_legacy_routing_address_hash(local_part, domain),
                    domain = domain,
                    encrypted_display_name = name_pair?.first,
                    display_name_nonce = name_pair?.second,
                    encrypted_note = note_pair?.first,
                    note_nonce = note_pair?.second,
                    captcha_token = captcha_token,
                    local_part = claimed_alias_name(local_part, domain),
                )
            )
            load_aliases(force = true)
            true
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            alias_blocked_by_plan = t is org.astermail.android.api.ApiError.PlanLimitExceeded
            _state.value = _state.value.copy(action_result = user_facing_error(t))
            false
        }
    }

    suspend fun create_aliases_now(addresses: List<String>): Boolean {
        if (addresses.isEmpty()) return true
        return try {
            val items = addresses.map { address ->
                val local_part = address.substringBeforeLast('@').lowercase(java.util.Locale.ROOT)
                val domain = address.substringAfterLast('@')
                val (enc_local, local_nonce) = encrypt_alias_field(local_part)
                BulkCreateAliasItem(
                    encrypted_local_part = enc_local,
                    local_part_nonce = local_nonce,
                    alias_address_hash = compute_alias_address_hash(local_part, domain),
                    routing_address_hash = compute_routing_address_hash(local_part, domain),
                    legacy_routing_address_hash = compute_legacy_routing_address_hash(local_part, domain),
                    domain = domain,
                    local_part = claimed_alias_name(local_part, domain),
                )
            }
            val response = settings_api.bulk_create_aliases(BulkCreateAliasRequest(items))
            load_aliases(force = true)
            response.failed == 0
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false
        }
    }

    suspend fun create_domain_address_now(local_part: String, domain_id: String, domain_name: String, captcha_token: String? = null, display_name: String? = null): Boolean {
        return try {
            alias_blocked_by_plan = false
            val norm = local_part.trim().lowercase(java.util.Locale.ROOT)
            val (enc_local, local_nonce) = encrypt_alias_field(norm)
            val addr_hash = compute_domain_address_hash(norm, domain_name)
            val routing_hash = compute_domain_address_routing_hash(norm, domain_name)
            val name_pair = display_name?.trim()?.takeIf { it.isNotBlank() }?.let { encrypt_alias_field(it) }
            settings_api.create_domain_address(
                domain_id,
                CreateDomainAddressRequest(
                    encrypted_local_part = enc_local,
                    local_part_nonce = local_nonce,
                    local_part_hash = addr_hash,
                    address_routing_hash = routing_hash,
                    encrypted_display_name = name_pair?.first,
                    display_name_nonce = name_pair?.second,
                    captcha_token = captcha_token,
                )
            )
            load_custom_domain_addresses(force = true)
            true
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            alias_blocked_by_plan = t is org.astermail.android.api.ApiError.PlanLimitExceeded
            _state.value = _state.value.copy(action_result = user_facing_error(t))
            false
        }
    }

    suspend fun import_aliases(
        to_create: List<ImportPreviewRow>,
        to_update: List<ImportPreviewRow>,
        on_progress: (Int) -> Unit,
    ): Pair<Int, Int> {
        var created = 0
        var failed = 0
        var processed = 0

        val system_rows = to_create.filter { SYSTEM_ALIAS_DOMAINS.contains(it.domain) }
        val custom_rows = to_create.filterNot { SYSTEM_ALIAS_DOMAINS.contains(it.domain) }

        if (system_rows.isNotEmpty()) {
            val items = system_rows.map { row ->
                val normalized = row.local_part.lowercase(java.util.Locale.ROOT).trim()
                val (enc_local, local_nonce) = encrypt_alias_field(normalized)
                val name_pair = row.display_name?.takeIf { it.isNotBlank() }?.let { encrypt_alias_field(it) }
                BulkCreateAliasItem(
                    encrypted_local_part = enc_local,
                    local_part_nonce = local_nonce,
                    alias_address_hash = compute_alias_address_hash(normalized, row.domain),
                    routing_address_hash = compute_routing_address_hash(normalized, row.domain),
                    legacy_routing_address_hash = compute_legacy_routing_address_hash(normalized, row.domain),
                    domain = row.domain,
                    encrypted_display_name = name_pair?.first,
                    display_name_nonce = name_pair?.second,
                    is_enabled = row.enabled,
                    local_part = claimed_alias_name(normalized, row.domain),
                )
            }
            items.chunked(IMPORT_BATCH_SIZE).forEach { batch ->
                try {
                    val response = settings_api.bulk_create_aliases(BulkCreateAliasRequest(batch))
                    created += response.created
                    failed += response.failed
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    failed += batch.size
                }
                processed += batch.size
                on_progress(processed)
            }
        }

        custom_rows.groupBy { it.domain }.forEach { (domain_name, rows) ->
            val domain_id = resolve_domain_id(domain_name)
            if (domain_id == null) {
                failed += rows.size
                processed += rows.size
                on_progress(processed)
                return@forEach
            }
            val items = rows.map { row ->
                val normalized = row.local_part.lowercase(java.util.Locale.ROOT).trim()
                val (enc_local, local_nonce) = encrypt_alias_field(normalized)
                val name_pair = row.display_name?.takeIf { it.isNotBlank() }?.let { encrypt_alias_field(it) }
                BulkAddAddressItem(
                    encrypted_local_part = enc_local,
                    local_part_nonce = local_nonce,
                    local_part_hash = compute_domain_address_hash(normalized, domain_name),
                    address_routing_hash = compute_domain_address_routing_hash(normalized, domain_name),
                    encrypted_display_name = name_pair?.first,
                    display_name_nonce = name_pair?.second,
                    is_enabled = row.enabled,
                )
            }
            items.chunked(IMPORT_BATCH_SIZE).forEach { batch ->
                try {
                    val response = settings_api.bulk_add_domain_addresses(
                        domain_id,
                        BulkAddAddressesRequest(batch),
                    )
                    created += response.created
                    failed += response.failed
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    failed += batch.size
                }
                processed += batch.size
                on_progress(processed)
            }
        }

        to_update.forEach { row ->
            val existing_id = row.existing_id
            if (existing_id == null) {
                failed += 1
            } else {
                val enabled = row.enabled ?: true
                val existing_domain_id = row.existing_domain_id
                val name_pair = row.display_name
                    ?.takeIf { it.isNotBlank() }
                    ?.let { encrypt_alias_field(it) }

                suspend fun send_update(with_name: Boolean) {
                    if (existing_domain_id != null) {
                        settings_api.update_domain_address(
                            existing_domain_id,
                            existing_id,
                            UpdateDomainAddressRequest(
                                is_enabled = enabled,
                                encrypted_display_name = name_pair?.first?.takeIf { with_name },
                                display_name_nonce = name_pair?.second?.takeIf { with_name },
                            ),
                        )
                    } else {
                        settings_api.update_alias(
                            existing_id,
                            UpdateAliasRequest(
                                is_enabled = enabled,
                                encrypted_display_name = name_pair?.first?.takeIf { with_name },
                                display_name_nonce = name_pair?.second?.takeIf { with_name },
                            ),
                        )
                    }
                }

                try {
                    send_update(with_name = true)
                    created += 1
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    if (name_pair == null) {
                        failed += 1
                    } else {
                        try {
                            send_update(with_name = false)
                            created += 1
                        } catch (t: Throwable) {
                            if (t is kotlinx.coroutines.CancellationException) throw t
                            failed += 1
                        }
                    }
                }
            }
            processed += 1
            on_progress(processed)
        }

        load_aliases(force = true)
        load_custom_domain_addresses(force = true)

        return created to failed
    }

    private fun resolve_domain_id(domain_name: String): String? =
        _state.value.domains.firstOrNull { it.domain_name.equals(domain_name, ignoreCase = true) }?.id

    fun toggle_domain_address(address_id: String, domain_name: String) {
        val domain_id = resolve_domain_id(domain_name) ?: return
        val current = _state.value.custom_domain_addresses.firstOrNull { it.id == address_id } ?: return
        if (current.removed_for_safety) return
        val new_val = !current.is_enabled
        _state.update { s -> s.copy(custom_domain_addresses = s.custom_domain_addresses.map { if (it.id == address_id) it.copy(is_enabled = new_val) else it }) }
        viewModelScope.launch {
            try {
                settings_api.update_domain_address(domain_id, address_id, UpdateDomainAddressRequest(is_enabled = new_val))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s ->
                    s.copy(
                        custom_domain_addresses = s.custom_domain_addresses.map { if (it.id == address_id) it.copy(is_enabled = current.is_enabled) else it },
                        action_result = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun delete_domain_address(address_id: String, domain_name: String) {
        val domain_id = resolve_domain_id(domain_name) ?: return
        val address = _state.value.custom_domain_addresses
            .firstOrNull { it.id == address_id }
            ?.takeUnless { it.decryption_failed || it.encrypted_local_part.isBlank() }
            ?.address
        viewModelScope.launch {
            try {
                settings_api.delete_domain_address(domain_id, address_id, address)
                _state.update { s -> s.copy(custom_domain_addresses = s.custom_domain_addresses.filter { it.id != address_id }) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = user_facing_error(t))
            }
        }
    }

    fun add_domain_now(
        domain_name: String,
        captcha_token: String? = null,
        on_done: (CustomDomain?, String?) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val domain = settings_api.add_domain(AddDomainRequest(domain_name = domain_name, captcha_token = captcha_token))
                _state.update { s -> s.copy(domains = s.domains + domain) }
                on_done(domain, null)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                on_done(null, add_domain_error(t))
            }
        }
    }

    private fun add_domain_error(t: Throwable): String = when (t) {
        is ApiError.Conflict -> context.getString(R.string.domain_add_conflict)
        is ApiError.ValidationError -> if (t.code == "DOMAIN_WWW_PREFIX") {
            context.getString(R.string.domain_add_www_prefix)
        } else {
            t.messages.firstOrNull { it.isNotBlank() }
                ?: context.getString(R.string.domain_add_invalid)
        }
        is ApiError.PlanLimitExceeded -> context.getString(R.string.domain_add_plan_limit)
        is ApiError.RateLimited -> rate_limit_message(t)
        else -> user_facing_error(t)
    }

    fun load_storage(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && _state.value.storage != null && now - last_storage_load_ms < LIST_TTL_MS) return
        last_storage_load_ms = now
        val cold = _state.value.storage == null
        viewModelScope.launch {
            if (cold) _state.value = _state.value.copy(is_loading = true, error = null)
            try {
                val overview = settings_api.get_storage_overview()
                _state.value = _state.value.copy(storage = overview, is_loading = false)
                persist_cached_storage(overview)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (cold) {
                    _state.value = _state.value.copy(
                        is_loading = false,
                        error = user_facing_error(t),
                    )
                }
            }
        }
    }

    fun load_subscription(force: Boolean = true) {
        val now = System.currentTimeMillis()
        val current = _state.value
        if (!force && current.subscription != null && !current.subscription_cached &&
            now - last_subscription_load_ms < SUBSCRIPTION_TTL_MS
        ) return
        if (subscription_job?.isActive == true) return
        last_subscription_load_ms = now
        subscription_job = viewModelScope.launch {
            _state.update { it.copy(subscription_loading = true, subscription_error = null, subscription_load_failed = false) }
            try {
                val sub = load_settings_resource(await_session_ready, settings_load_backoff) { settings_api.get_subscription() }.getOrThrow()
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.i("SettingsVM", "subscription loaded status=${sub.status} plan=${sub.plan_name}")
                }
                _state.update {
                    it.copy(
                        subscription = sub,
                        subscription_loading = false,
                        subscription_error = null,
                        subscription_load_failed = false,
                        subscription_cached = false,
                    )
                }
                persist_cached_subscription(sub)
                org.astermail.android.billing.PaymentFailedNotifier.observe(
                    context,
                    sub.status,
                    sub.payment_failed_at,
                    sub.current_period_end,
                    sub.effective_plan_name,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "load_subscription failed", t)
                }
                last_subscription_load_ms = 0L
                _state.update {
                    it.copy(
                        subscription_loading = false,
                        subscription_error = org.astermail.android.localized_api_error(
                            context,
                            t,
                            context.getString(R.string.subscription_load_failed_body),
                        ),
                        subscription_load_failed = true,
                    )
                }
            }
        }
    }

    fun clear_subscription_error() {
        _state.update { it.copy(subscription_error = null) }
    }

    fun load_security_status() {
        viewModelScope.launch {
            try {
                val status = settings_api.get_security_status()
                _state.update {
                    it.copy(
                        security_status = status.copy(
                            recovery_email_set = it.recovery_email_set,
                            recovery_email_verified = it.recovery_email_verified,
                        ),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_security_status", t)
            }
        }
    }

    fun load_login_alerts() {
        _state.update { it.copy(login_alerts_load_failed = false) }
        viewModelScope.launch {
            try {
                val status = load_settings_resource(await_session_ready, settings_load_backoff) { security_api.get_login_alerts() }.getOrThrow()
                _state.update { it.copy(login_alerts_enabled = status.enabled, login_alerts_load_failed = false) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(login_alerts_load_failed = it.login_alerts_enabled == null) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_login_alerts", t)
            }
        }
    }

    fun set_login_alerts(enabled: Boolean) {
        _state.update { it.copy(login_alerts_enabled = enabled) }
        viewModelScope.launch {
            try {
                security_api.set_login_alerts(SetLoginAlertRequest(enabled = enabled))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(
                    login_alerts_enabled = !enabled,
                    action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                ) }
            }
        }
    }

    fun load_hardware_keys(force: Boolean = false) {
        if (hardware_keys_job?.isActive == true) {
            if (!force) return
            hardware_keys_job?.cancel()
        }
        _state.update { it.copy(hardware_keys_load_failed = false) }
        val gen = account_generation
        hardware_keys_job = viewModelScope.launch {
            while (!apply_hardware_keys(gen)) continue
            if (_state.value.hardware_keys.isNotEmpty()) sealed_passkey_names_enabled()
        }
    }

    private suspend fun apply_hardware_keys(gen: Int): Boolean {
        hardware_key_name_lock.lock()
        hardware_key_name_lock.unlock()
        val ticket = hardware_key_rename_ticket
        var plain_keys = emptyList<HardwareKey>()
        val loaded = load_settings_resource(await_session = await_session_ready, backoff_ms = settings_load_backoff) {
            val stored = security_api.list_hardware_keys().keys
            plain_keys = stored.filter {
                !it.name.isNullOrBlank() && !org.astermail.android.auth.is_sealed_passkey_name(it.name)
            }
            open_hardware_key_names(stored)
        }
        if (loaded.isSuccess && ticket != hardware_key_rename_ticket) return false
        loaded.onSuccess { keys ->
            _state.update { it.copy(hardware_keys = keys, hardware_keys_load_failed = false, hardware_keys_loaded = true) }
            seal_plain_hardware_key_names(plain_keys, gen, ticket)
        }.onFailure { t ->
            _state.update { it.copy(hardware_keys_load_failed = !it.hardware_keys_loaded) }
            if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_hardware_keys", t)
        }
        return true
    }

    suspend fun load_two_factor_prompt_signals(): TwoFactorPromptSignals? = try {
        coroutineScope {
            val user = async { auth_api.me() }
            val totp = async { settings_api.get_totp_status() }
            val keys = async { security_api.list_hardware_keys() }
            TwoFactorPromptSignals(
                created_at_ms = parse_account_created_at_ms(user.await().created_at),
                totp_enabled = totp.await().enabled,
                hardware_key_count = keys.await().keys.size,
            )
        }
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (t: Throwable) {
        if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_two_factor_prompt_signals", t)
        null
    }

    fun snooze_two_factor_prompt(now_ms: Long = System.currentTimeMillis()): Boolean {
        val current = _state.value.preferences ?: return false
        if (!_state.value.preferences_authoritative) return false
        save_preferences(
            current.copy(
                two_factor_prompt_snoozed_until = next_two_factor_snooze(now_ms, current.two_factor_prompt_snoozed_until),
            ),
        )
        return true
    }

    fun start_hardware_key_removal(key_id: String) {
        _state.update { it.copy(hardware_key_step_up_id = key_id, hardware_key_step_up = ReauthPrompt()) }
    }

    fun delete_hardware_key(
        key_id: String,
        password: String,
        totp_code: String?,
        get_credential: suspend (String) -> String,
    ) {
        val prompt = _state.value.hardware_key_step_up
        if (prompt.busy) return
        _state.update { it.copy(hardware_key_step_up = prompt.copy(busy = true, error = null)) }
        viewModelScope.launch {
            var held: org.astermail.android.guard.guard_held_notice? = null
            val outcome = reauthorize(
                context = context,
                prompt = prompt,
                password = password,
                totp_code = totp_code,
                derive_password_hash = { auth_repository.derive_password_hash_b64(it) },
                load_key_options = { security_api.step_up_assertion_options() },
                get_credential = get_credential,
            ) { proof ->
                try {
                    security_api.delete_hardware_key(key_id, proof)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    held = org.astermail.android.guard.guard_held_of(t)
                    throw t
                }
            }
            val held_notice = held
            when (outcome) {
                is Reauthorized.Done -> _state.update { it.copy(
                    hardware_keys = it.hardware_keys.filter { k -> k.id != key_id },
                    hardware_key_step_up_id = null,
                    hardware_key_step_up = ReauthPrompt(),
                ) }
                is Reauthorized.Retry -> if (held_notice != null) {
                    _state.update { it.copy(
                        hardware_key_held = held_notice,
                        hardware_key_step_up_id = null,
                        hardware_key_step_up = ReauthPrompt(),
                    ) }
                } else {
                    _state.update { it.copy(hardware_key_step_up = outcome.prompt) }
                }
            }
        }
    }

    fun start_add_passkey() {
        if (_state.value.is_adding_passkey) return
        _state.update { it.copy(passkey_reauth = ReauthPrompt()) }
    }

    fun dismiss_passkey_reauth() {
        _state.update { it.copy(passkey_reauth = null) }
    }

    fun add_passkey(
        password: String,
        totp_code: String?,
        create_credential: suspend (String) -> String,
        get_credential: suspend (String) -> String,
    ) {
        val prompt = _state.value.passkey_reauth ?: ReauthPrompt()
        if (_state.value.is_adding_passkey || prompt.busy) return
        _state.update { it.copy(passkey_reauth = prompt.copy(busy = true, error = null)) }
        viewModelScope.launch {
            val reauthorized = reauthorize(
                context = context,
                prompt = prompt,
                password = password,
                totp_code = totp_code,
                derive_password_hash = { auth_repository.derive_password_hash_b64(it) },
                load_key_options = { security_api.step_up_assertion_options() },
                get_credential = get_credential,
            ) { proof -> security_api.initiate_passkey_registration(proof) }
            val options = when (reauthorized) {
                is Reauthorized.Retry -> {
                    _state.update { it.copy(passkey_reauth = reauthorized.prompt) }
                    return@launch
                }
                is Reauthorized.Done -> reauthorized.value
            }
            _state.update { it.copy(passkey_reauth = null, is_adding_passkey = true) }
            try {
                val response_json = try {
                    create_credential(org.astermail.android.auth.registration_request_json(options))
                } catch (first: org.astermail.android.auth.PasskeyFailedException) {
                    create_credential(org.astermail.android.auth.registration_request_json(options, compat = true))
                }
                val registration = org.astermail.android.auth.registration_complete_request(
                    response_json = response_json,
                    options = options,
                    sealed_name = sealed_hardware_key_name(
                        context.getString(R.string.passkey_default_name, android.os.Build.MODEL.orEmpty().trim()).trim(),
                    ),
                )
                val completed = security_api.complete_passkey_registration(registration.request)
                val prf_saved = runCatching {
                    save_passkey_prf(completed.key_id, options.rp.id, registration, get_credential)
                }.getOrElse { t ->
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "save_passkey_prf", t)
                    false
                }
                val message = when {
                    completed.other_sessions_revoked -> R.string.passkey_added_sessions_revoked
                    prf_saved -> R.string.passkey_added
                    else -> R.string.passkey_added_second_step_only
                }
                _state.update { it.copy(is_adding_passkey = false, action_result = context.getString(message)) }
                load_hardware_keys(force = true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "add_passkey", t)
                val message = when (t) {
                    is org.astermail.android.auth.PasskeyCancelledException -> null
                    is org.astermail.android.auth.PasskeyAlreadyRegisteredException ->
                        context.getString(R.string.passkey_already_registered)
                    is org.astermail.android.auth.PasskeyUnavailableException ->
                        passkey_message(R.string.passkey_create_unavailable, t)
                    is org.astermail.android.auth.PasskeyFailedException ->
                        passkey_message(R.string.passkey_create_failed, t)
                    else ->
                        if (org.astermail.android.auth.is_passkey_challenge_expired(t)) {
                            context.getString(R.string.error_passkey_timed_out)
                        } else {
                            org.astermail.android.localized_api_error(context, t, context.getString(R.string.passkey_create_failed))
                        }
                }
                _state.update { it.copy(is_adding_passkey = false, action_result = message ?: it.action_result) }
            }
        }
    }

    private fun passkey_message(message_res: Int, cause: Throwable): String {
        val message = context.getString(message_res)
        val code = org.astermail.android.auth.passkey_error_code(cause) ?: return message
        return context.getString(R.string.passkey_error_with_code, message, code)
    }

    private suspend fun save_passkey_prf(
        key_id: String,
        rp_id: String,
        registration: org.astermail.android.auth.PasskeyRegistration,
        get_credential: suspend (String) -> String,
    ): Boolean {
        val passphrase = session_key_store.get_passphrase() ?: return false
        try {
            val prf_output = registration.prf_output ?: if (registration.prf_enabled) {
                org.astermail.android.auth.prf_output_from(
                    get_credential(org.astermail.android.auth.prf_assertion_request_json(rp_id, registration.credential_id)),
                )
            } else {
                null
            }
            prf_output ?: return false
            val (encrypted, nonce) = org.astermail.android.auth.encrypt_passphrase_with_prf(
                prf_output,
                passphrase,
                registration.credential_id,
            )
            prf_output.fill(0)
            security_api.store_passkey_prf(
                key_id,
                org.astermail.android.api.security.StorePasskeyPrfRequest(
                    prf_encrypted_passphrase = encrypted,
                    prf_nonce = nonce,
                ),
            )
            org.astermail.android.auth.SharedPrefsPrfBoundMarkers(context).remember(registration.credential_id)
            return true
        } finally {
            passphrase.fill(0)
        }
    }

    fun dismiss_hardware_key_step_up() {
        _state.update { it.copy(
            hardware_key_step_up_id = null,
            hardware_key_step_up = ReauthPrompt(),
        ) }
    }

    private suspend fun open_hardware_key_names(keys: List<HardwareKey>): List<HardwareKey> {
        if (keys.none { org.astermail.android.auth.is_sealed_passkey_name(it.name) }) return keys
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val name_keys = org.astermail.android.auth.passkey_name_keys(
                session_key_store.get_data_kek(),
                session_key_store.get_decrypt_keks(),
            )
            try {
                keys.map { key ->
                    if (org.astermail.android.auth.is_sealed_passkey_name(key.name)) {
                        key.copy(name = org.astermail.android.auth.open_passkey_name(key.name, name_keys))
                    } else {
                        key
                    }
                }
            } finally {
                name_keys.forEach { it.fill(0) }
            }
        }
    }

    private val hardware_key_name_lock = kotlinx.coroutines.sync.Mutex()
    private var hardware_key_rename_ticket = 0

    private suspend fun sealed_passkey_names_enabled(): Boolean {
        val gen = account_generation
        val enabled = try {
            keys_api.get_account_key_capabilities().sealed_passkey_names
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false
        }
        if (gen == account_generation) _state.update { it.copy(hardware_key_rename_enabled = enabled) }
        return enabled
    }

    private suspend fun sealed_hardware_key_name(name: String): String? {
        if (!sealed_passkey_names_enabled()) return null
        return kotlinx.coroutines.withContext(default_dispatcher) {
            val key = org.astermail.android.crypto.StorageWriteKey.write_key(session_key_store)
                ?: return@withContext null
            try {
                org.astermail.android.auth.seal_passkey_name(name, key)
            } finally {
                key.fill(0)
            }
        }
    }

    private suspend fun seal_plain_hardware_key_names(plain_keys: List<HardwareKey>, gen: Int, ticket: Int) {
        for (key in plain_keys.distinctBy { it.id }) {
            val name = key.name ?: continue
            hardware_key_name_lock.lock()
            try {
                val unchanged = _state.value.hardware_keys.any { it.id == key.id && it.name == name }
                if (!unchanged) continue
                val sealed = sealed_hardware_key_name(name) ?: return
                if (gen != account_generation || ticket != hardware_key_rename_ticket) return
                security_api.rename_hardware_key(key.id, sealed)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "seal_plain_hardware_key_names", t)
            } finally {
                hardware_key_name_lock.unlock()
            }
        }
    }

    fun rename_hardware_key(key_id: String, name: String) {
        val gen = account_generation
        hardware_key_rename_ticket++
        viewModelScope.launch {
            hardware_key_name_lock.lock()
            try {
                val sealed = sealed_hardware_key_name(name.trim())
                if (gen != account_generation) return@launch
                if (sealed == null) {
                    _state.update { it.copy(action_result = context.getString(R.string.something_went_wrong)) }
                    return@launch
                }
                val resp = security_api.rename_hardware_key(key_id, sealed)
                if (resp.success) {
                    _state.update { st ->
                        st.copy(
                            hardware_keys = st.hardware_keys.map { k ->
                                if (k.id == key_id) k.copy(name = name.trim()) else k
                            },
                            action_result = context.getString(R.string.hardware_key_renamed),
                        )
                    }
                } else {
                    _state.value = _state.value.copy(action_result = context.getString(R.string.something_went_wrong))
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            } finally {
                hardware_key_rename_ticket++
                hardware_key_name_lock.unlock()
            }
        }
    }

    fun load_trusted_devices() {
        if (trusted_devices_job?.isActive == true) return
        _state.update { it.copy(trusted_devices_load_failed = false) }
        trusted_devices_job = viewModelScope.launch {
            load_settings_resource(await_session = await_session_ready, backoff_ms = settings_load_backoff) {
                security_api.list_trusted_devices()
            }.onSuccess { response ->
                _state.update { it.copy(trusted_devices = response.devices, trusted_devices_load_failed = false, trusted_devices_loaded = true) }
            }.onFailure { t ->
                _state.update { it.copy(trusted_devices_load_failed = !it.trusted_devices_loaded) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_trusted_devices", t)
            }
        }
    }

    fun revoke_trusted_device(device_id: String) {
        viewModelScope.launch {
            try {
                security_api.revoke_trusted_device(device_id)
                _state.update { it.copy(trusted_devices = it.trusted_devices.filter { d -> d.id != device_id }) }
                auth_repository.handle_unauthorized_signal(force = true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
        }
    }

    fun revoke_all_trusted_devices() {
        viewModelScope.launch {
            try {
                security_api.revoke_all_trusted_devices()
                _state.update { it.copy(trusted_devices = emptyList()) }
                auth_repository.handle_unauthorized_signal(force = true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
        }
    }

    fun load_audit_log() {
        if (audit_log_job?.isActive == true) return
        _state.update { it.copy(audit_events_load_failed = false) }
        audit_log_job = viewModelScope.launch {
            load_settings_resource(await_session = await_session_ready, backoff_ms = settings_load_backoff) {
                security_api.get_audit_log(per_page = 10)
            }.onSuccess { response ->
                _state.update { it.copy(audit_events = response.events, audit_events_load_failed = false, audit_events_loaded = true) }
            }.onFailure { t ->
                _state.update { it.copy(audit_events_load_failed = !it.audit_events_loaded) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_audit_log", t)
            }
        }
    }

    fun load_vanguard_status() {
        _state.update { it.copy(vanguard_status_load_failed = false) }
        viewModelScope.launch {
            try {
                val v = load_settings_resource(await_session_ready, settings_load_backoff) { security_api.get_vanguard_status() }.getOrThrow()
                v.lockdown_enabled?.let { org.astermail.android.security.LockdownStore.set_enabled(context, it) }
                _state.update {
                    it.copy(
                        vanguard_enabled = v.enabled,
                        vanguard_eligible = v.eligible ?: it.vanguard_eligible,
                        vanguard_status_load_failed = false,
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(vanguard_status_load_failed = it.vanguard_enabled == null) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_vanguard_status", t)
            }
        }
    }

    fun enable_vanguard() {
        viewModelScope.launch {
            try {
                val v = security_api.enable_vanguard()
                _state.update { it.copy(vanguard_enabled = v.enabled, vanguard_eligible = v.eligible ?: it.vanguard_eligible) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
        }
    }

    fun disable_vanguard(on_disabled: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val v = security_api.disable_vanguard()
                if (!v.enabled) org.astermail.android.security.LockdownStore.set_enabled(context, false)
                _state.update { it.copy(vanguard_enabled = v.enabled, vanguard_eligible = v.eligible ?: it.vanguard_eligible) }
                if (!v.enabled) on_disabled()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(action_result = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)))
            }
        }
    }

    fun load_pgp_key_info() {
        viewModelScope.launch {
            try {
                val info = encryption_api.get_pgp_key_info()
                    .takeIf { org.astermail.android.auth.pgp_key_role_is_internal(it.role) }
                _state.update { it.copy(pgp_key_info = info, pgp_key_info_loaded = true) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(pgp_key_info_loaded = true) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_pgp_key_info", t)
            }
        }
    }

    fun load_recovery_codes_status() {
        viewModelScope.launch {
            _state.update { it.copy(recovery_codes_status_load_failed = false) }
            try {
                val status = load_settings_resource(await_session_ready, settings_load_backoff) { encryption_api.get_recovery_codes_status() }.getOrThrow()
                _state.update { it.copy(recovery_codes_status = status, recovery_codes_status_load_failed = false) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(recovery_codes_status_load_failed = it.recovery_codes_status == null) }
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_recovery_codes_status", t)
            }
        }
    }

    fun load_spam_settings() {
        viewModelScope.launch {
            val settings = try {
                preferences_api.get_spam_settings()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_spam_settings", t)
                null
            } ?: return@launch
            _state.update { it.copy(spam_settings = settings) }
            mirror_spam_settings_to_preferences(settings)
        }
    }

    private fun mirror_spam_settings_to_preferences(settings: org.astermail.android.api.preferences.SpamSettings) {
        val prefs = _state.value.preferences ?: return
        if (prefs.spam_filter_enabled == settings.spam_filter_enabled &&
            prefs.spam_sensitivity == settings.spam_sensitivity &&
            prefs.auto_delete_spam_days == settings.spam_retention_days &&
            prefs.auto_delete_trash_days == settings.trash_retention_days
        ) {
            return
        }
        if (!prefs_load_succeeded) return
        if (account_uses_encrypted_prefs && !_state.value.preferences_authoritative) return
        save_preferences(
            prefs.copy(
                spam_filter_enabled = settings.spam_filter_enabled,
                spam_sensitivity = settings.spam_sensitivity,
                auto_delete_spam_days = settings.spam_retention_days,
                auto_delete_trash_days = settings.trash_retention_days,
            )
        )
    }

    fun save_spam_settings(settings: org.astermail.android.api.preferences.SpamSettings) {
        val previous = _state.value.spam_settings
        _state.update { it.copy(spam_settings = settings) }
        viewModelScope.launch {
            val saved = try {
                preferences_api.save_spam_settings(settings)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                false
            }
            if (!saved) {
                _state.update {
                    it.copy(
                        spam_settings = previous,
                        action_result = context.getString(R.string.settings_save_failed_banner),
                    )
                }
            }
        }
    }

    fun load_encryption_settings() {
        _state.update { it.copy(encryption_settings_load_failed = false) }
        viewModelScope.launch {
            try {
                val settings = load_settings_resource(await_session_ready, settings_load_backoff) { encryption_api.get_encryption_settings() }.getOrThrow()
                _state.update { it.copy(encryption_settings = settings, encryption_settings_load_failed = false) }
                converge_require_encryption(settings.require_encryption)
                converge_encrypt_by_default(settings.encrypt_by_default == true)
                converge_storage_format(settings.ipfs_storage_enabled)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_encryption_settings", t)
                _state.update { it.copy(encryption_settings_load_failed = it.encryption_settings == null) }
            }
        }
    }

    private suspend fun converge_require_encryption(server_value: Boolean) {
        val local = (_state.value.preferences ?: read_cached_preferences())?.require_encryption
        val effective = org.astermail.android.mail.RequireEncryptionFloor.effective(local, server_value) ?: server_value
        if (effective != server_value) {
            _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(require_encryption = effective)) }
        }
        val prefs = _state.value.preferences ?: return
        val next = org.astermail.android.mail.RequireEncryptionFloor.local_after_server_load(
            prefs.require_encryption,
            server_value,
        )
        if (prefs.require_encryption == next) return
        if (prefs_load_succeeded && (!account_uses_encrypted_prefs || _state.value.preferences_authoritative)) {
            save_preferences(prefs.copy(require_encryption = next))
        }
    }

    private fun raise_shown_require_encryption(prefs: UserPreferences) {
        if (!prefs.require_encryption) return
        _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(require_encryption = true)) }
    }

    private fun converge_encrypt_by_default(server_value: Boolean) {
        val prefs = _state.value.preferences ?: return
        if (prefs.encrypt_emails == server_value) return
        if (!prefs_load_succeeded) return
        if (account_uses_encrypted_prefs && !_state.value.preferences_authoritative) return
        save_preferences(prefs.copy(encrypt_emails = server_value))
    }

    private fun converge_storage_format(server_ipfs_enabled: Boolean) {
        val prefs = _state.value.preferences ?: return
        val server_format = if (server_ipfs_enabled) "ipfs" else "aster"
        if (prefs.storage_format == server_format) return
        if (!prefs_load_succeeded) return
        if (account_uses_encrypted_prefs && !_state.value.preferences_authoritative) return
        save_preferences(prefs.copy(storage_format = server_format))
    }

    fun set_storage_format(format: String) {
        val prefs = _state.value.preferences ?: return
        if (prefs.storage_format == format) return
        if (!_state.value.preferences_authoritative) {
            report_preferences_locked()

            return
        }
        save_preferences(prefs.copy(storage_format = format))
        viewModelScope.launch {
            val saved = try {
                encryption_api.update_encryption_settings(
                    org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest(
                        ipfs_storage_enabled = format == "ipfs",
                    )
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                false
            }
            if (saved) {
                _state.update {
                    it.copy(
                        encryption_settings = it.encryption_settings?.copy(
                            ipfs_storage_enabled = format == "ipfs",
                        ),
                    )
                }
                _storage_format_events.trySend(true)
            } else {
                val current = _state.value.preferences
                if (current != null) {
                    save_preferences(current.copy(storage_format = prefs.storage_format))
                }
                _storage_format_events.trySend(false)
            }
        }
    }

    fun toggle_auto_discover_keys() {
        val current = _state.value.encryption_settings?.auto_discover_keys ?: false
        _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(auto_discover_keys = !current)) }
        viewModelScope.launch {
            var demanded = false
            val request = org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest(auto_discover_keys = !current)
            val saved = try {
                encryption_api.update_encryption_settings(request)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                demanded = reauth_demand_of(t) != null
                false
            }
            if (demanded) {
                ask_password_for_encryption_change(request) {
                    _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(auto_discover_keys = !current)) }
                }
                _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(auto_discover_keys = current)) }
                return@launch
            }
            if (!saved) {
                _state.update {
                    it.copy(
                        encryption_settings = it.encryption_settings?.copy(auto_discover_keys = current),
                        action_result = context.getString(R.string.settings_save_failed_banner),
                    )
                }
            }
        }
    }

    fun toggle_alias_pgp() {
        val current = _state.value.encryption_settings?.alias_pgp_enabled ?: return
        _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(alias_pgp_enabled = !current)) }
        viewModelScope.launch {
            var demanded = false
            val request = org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest(alias_pgp_enabled = !current)
            val saved = try {
                encryption_api.update_encryption_settings(request)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                demanded = reauth_demand_of(t) != null
                false
            }
            if (demanded) {
                ask_password_for_encryption_change(request) {
                    _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(alias_pgp_enabled = !current)) }
                }
                _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(alias_pgp_enabled = current)) }
                return@launch
            }
            if (!saved) {
                _state.update {
                    it.copy(
                        encryption_settings = it.encryption_settings?.copy(alias_pgp_enabled = current),
                        action_result = context.getString(R.string.settings_save_failed_banner),
                    )
                }
            }
        }
    }

    fun toggle_encrypt_by_default() {
        val current = _state.value.encryption_settings?.encrypt_by_default ?: false
        _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(encrypt_by_default = !current)) }
        viewModelScope.launch {
            var demanded = false
            val request = org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest(encrypt_by_default = !current)
            val saved = try {
                encryption_api.update_encryption_settings(request)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                demanded = reauth_demand_of(t) != null
                false
            }
            if (demanded) {
                ask_password_for_encryption_change(request) {
                    _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(encrypt_by_default = !current)) }
                    sync_encrypt_emails_preference(!current)
                }
                _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(encrypt_by_default = current)) }
                return@launch
            }
            if (!saved) {
                _state.update {
                    it.copy(
                        encryption_settings = it.encryption_settings?.copy(encrypt_by_default = current),
                        action_result = context.getString(R.string.settings_save_failed_banner),
                    )
                }
                return@launch
            }
            sync_encrypt_emails_preference(!current)
        }
    }

    fun toggle_require_encryption() {
        val current = _state.value.encryption_settings?.require_encryption ?: false
        val next = !current
        val prefs_writable = _state.value.preferences != null &&
            prefs_load_succeeded &&
            (!account_uses_encrypted_prefs || _state.value.preferences_authoritative)
        if (!next && !prefs_writable) {
            report_preferences_locked()
            return
        }
        _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(require_encryption = next)) }
        viewModelScope.launch {
            var demanded = false
            val request = org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest(require_encryption = next)
            val saved = try {
                encryption_api.update_encryption_settings(request)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                demanded = reauth_demand_of(t) != null
                false
            }
            if (demanded) {
                ask_password_for_encryption_change(request) {
                    _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(require_encryption = next)) }
                    sync_require_encryption_preference(next)
                }
                _state.update { it.copy(encryption_settings = it.encryption_settings?.copy(require_encryption = current)) }
                return@launch
            }
            if (!saved) {
                _state.update {
                    it.copy(
                        encryption_settings = it.encryption_settings?.copy(require_encryption = current),
                        action_result = context.getString(R.string.settings_save_failed_banner),
                    )
                }
                return@launch
            }
            sync_require_encryption_preference(next)
        }
    }

    private fun sync_encrypt_emails_preference(enabled: Boolean) {
        val prefs = _state.value.preferences ?: return
        if (prefs.encrypt_emails != enabled &&
            prefs_load_succeeded &&
            (!account_uses_encrypted_prefs || _state.value.preferences_authoritative)
        ) {
            save_preferences(prefs.copy(encrypt_emails = enabled))
        }
    }

    private fun sync_require_encryption_preference(enabled: Boolean) {
        val prefs = _state.value.preferences ?: return
        if (prefs.require_encryption != enabled &&
            prefs_load_succeeded &&
            (!account_uses_encrypted_prefs || _state.value.preferences_authoritative)
        ) {
            save_preferences(prefs.copy(require_encryption = enabled))
        }
    }

    private var pending_encryption_change:
        Pair<suspend (org.astermail.android.api.security.ReauthProofRequest) -> Unit, () -> Unit>? = null

    private fun ask_password(
        call: suspend (org.astermail.android.api.security.ReauthProofRequest) -> Unit,
        applied: () -> Unit = {},
    ) {
        pending_encryption_change = call to applied
        _state.update { it.copy(encryption_reauth = ReauthPrompt()) }
    }

    private fun ask_password_for_encryption_change(
        request: org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest,
        applied: () -> Unit,
    ) {
        ask_password({ proof ->
            encryption_api.update_encryption_settings(
                request.copy(
                    password_hash = proof.password_hash,
                    totp_code = proof.totp_code,
                    hardware_key_assertion = proof.hardware_key_assertion,
                ),
            )
        }, applied)
    }

    fun dismiss_encryption_reauth() {
        pending_encryption_change = null
        _state.update { it.copy(encryption_reauth = null) }
    }

    fun confirm_encryption_change(
        password: String,
        totp_code: String?,
        get_credential: suspend (String) -> String,
    ) {
        val prompt = _state.value.encryption_reauth ?: return
        val (call, applied) = pending_encryption_change ?: return
        if (prompt.busy) return
        _state.update { it.copy(encryption_reauth = prompt.copy(busy = true, error = null)) }
        viewModelScope.launch {
            val reauthorized = reauthorize(
                context = context,
                prompt = prompt,
                password = password,
                totp_code = totp_code,
                derive_password_hash = { auth_repository.derive_password_hash_b64(it) },
                load_key_options = { security_api.step_up_assertion_options() },
                get_credential = get_credential,
                call = call,
            )
            if (_state.value.encryption_reauth == null) return@launch
            when (reauthorized) {
                is Reauthorized.Retry -> _state.update { it.copy(encryption_reauth = reauthorized.prompt) }
                is Reauthorized.Done -> {
                    dismiss_encryption_reauth()
                    applied()
                }
            }
        }
    }

    fun load_wkd_keyserver_status() {
        _state.update { it.copy(wkd_status_load_failed = false) }
        viewModelScope.launch {
            try {
                val wkd = load_settings_resource(await_session_ready, settings_load_backoff) { encryption_api.get_wkd_status() }.getOrThrow()
                _state.update { it.copy(wkd_status = wkd, wkd_status_load_failed = false) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_wkd_keyserver_status/wkd", t)
                _state.update { it.copy(wkd_status_load_failed = it.wkd_status == null) }
            }
            try {
                val ks = encryption_api.get_keyserver_status()
                _state.update { it.copy(keyserver_status = ks) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_wkd_keyserver_status/keyserver", t)
            }
        }
    }

    fun load_external_pgp_key() {
        val store = external_pgp_key_store_provider?.get() ?: return
        viewModelScope.launch {
            try {
                withContext(default_dispatcher) { store.load(force = true) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_external_pgp_key", t)
            }
            _state.update { it.copy(external_pgp_key = store.info.value) }
        }
    }

    fun stop_publishing_external_pgp_key() {
        val store = external_pgp_key_store_provider?.get() ?: return
        if (_state.value.external_pgp_key?.published != true || _state.value.external_pgp_key_busy) return
        _state.update { it.copy(external_pgp_key_busy = true) }
        viewModelScope.launch {
            val stopped = try {
                withContext(default_dispatcher) { store.stop_publishing() }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (reauth_demand_of(t) != null) {
                    _state.update { it.copy(external_pgp_key_busy = false) }
                    ask_password(
                        { proof -> check(withContext(default_dispatcher) { store.stop_publishing(proof) }) },
                        { show_external_pgp_key_stopped(store, true) },
                    )
                    return@launch
                }
                false
            }
            show_external_pgp_key_stopped(store, stopped)
        }
    }

    private fun show_external_pgp_key_stopped(store: org.astermail.android.crypto.ExternalPgpKeyStore, stopped: Boolean) {
        _state.update {
            it.copy(
                external_pgp_key = store.info.value,
                external_pgp_key_busy = false,
                action_result = context.getString(
                    if (stopped) R.string.external_pgp_key_unpublished else R.string.external_pgp_key_unpublish_failed,
                ),
            )
        }
    }

    fun toggle_wkd_publishing() {
        val published = _state.value.wkd_status?.published ?: return
        viewModelScope.launch {
            try {
                val result = if (published) encryption_api.unpublish_from_wkd() else encryption_api.publish_to_wkd()
                show_wkd_published(!published, result.url)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "toggle_wkd_publishing", t)
                if (published && reauth_demand_of(t) != null) {
                    ask_password({ proof ->
                        show_wkd_published(false, encryption_api.unpublish_from_wkd(proof).url)
                    })
                    return@launch
                }
                val message = if (published) R.string.wkd_unpublish_failed else R.string.wkd_publish_failed
                _state.update { it.copy(action_result = context.getString(message)) }
            }
        }
    }

    private fun show_wkd_published(published: Boolean, url: String?) {
        _state.update { it.copy(wkd_status = org.astermail.android.api.encryption.WkdStatusResponse(published = published, url = url)) }
    }

    fun toggle_keyserver_publishing() {
        val current = _state.value.preferences ?: return
        if (current.publish_to_keyservers || _state.value.keyserver_status?.published == true) {
            stop_keyserver_publishing()
            return
        }
        val generation = account_generation
        viewModelScope.launch {
            val address = keyserver_address()
            if (generation != account_generation) return@launch
            if (address == null) {
                _state.update { it.copy(action_result = context.getString(R.string.keyserver_publish_failed)) }
                return@launch
            }
            _state.update { it.copy(keyserver_publish_address = address) }
        }
    }

    private fun stop_keyserver_publishing() {
        val generation = account_generation
        val request = org.astermail.android.api.encryption.UpdateEncryptionSettingsRequest(publish_keys_to_keyserver = false)
        viewModelScope.launch {
            var demanded = false
            val saved = try {
                encryption_api.update_encryption_settings(request)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                demanded = reauth_demand_of(t) != null
                false
            }
            if (generation != account_generation) return@launch
            when {
                saved -> mark_keyserver_publishing_off()
                demanded -> ask_password_for_encryption_change(request) {
                    if (generation == account_generation) mark_keyserver_publishing_off()
                }
                else -> _state.update { it.copy(action_result = context.getString(R.string.settings_save_failed_banner)) }
            }
        }
    }

    private fun mark_keyserver_publishing_off() {
        _state.update { it.copy(keyserver_status = it.keyserver_status?.copy(published = false)) }
        save_keyserver_preference(false)
    }

    private fun save_keyserver_preference(enabled: Boolean) {
        val current = _state.value.preferences ?: return
        save_preferences(current.copy(publish_to_keyservers = enabled))
    }

    private suspend fun keyserver_address(): String? {
        val email = _state.value.user?.email?.takeIf { it.isNotBlank() }
            ?: account_store.get_current()?.email?.takeIf { it.isNotBlank() }
            ?: return null
        val armored_key = export_public_key_now() ?: return null
        val key_addresses = withContext(Dispatchers.Default) {
            org.astermail.android.crypto.pgp_key_user_emails(armored_key)
        }
        return key_addresses.firstOrNull { it.equals(email.trim(), ignoreCase = true) }
            ?: key_addresses.firstOrNull { org.astermail.android.crypto.same_mailbox(it, email) }
    }

    fun dismiss_keyserver_publishing() {
        _state.update { it.copy(keyserver_publish_address = null) }
    }

    fun confirm_keyserver_publishing() {
        val address = _state.value.keyserver_publish_address ?: return
        val generation = account_generation
        _state.update { it.copy(keyserver_publish_address = null) }
        viewModelScope.launch {
            val published = try {
                encryption_api.publish_to_keyserver(listOf(address)).success
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "publish_to_keyserver", t)
                false
            }
            if (generation != account_generation) return@launch
            if (!published) {
                _state.update { it.copy(action_result = context.getString(R.string.keyserver_publish_failed)) }
                return@launch
            }
            save_keyserver_preference(true)
            try {
                val ks = encryption_api.get_keyserver_status()
                if (generation != account_generation) return@launch
                _state.update { it.copy(keyserver_status = ks) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "keyserver status refresh", t)
            }
        }
    }

    suspend fun export_public_key_now(): String? {
        _state.value.pgp_key_info?.public_key_armored?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            val result = encryption_api.export_public_key()
            result.public_key_armored.ifBlank { result.public_key }.ifBlank { null }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    suspend fun export_private_key_now(password: String): String? {
        _state.update { it.copy(pgp_export_held = null) }
        return try {
            val hash = auth_repository.derive_password_hash_b64(password) ?: return null
            val result = encryption_api.export_private_key(
                org.astermail.android.api.encryption.ExportKeyRequest(
                    include_private = true,
                    password_hash = hash,
                    format = "armored",
                )
            )
            withContext(Dispatchers.Default) {
                auth_repository.exportable_private_key(
                    fingerprint = result.fingerprint,
                    password = password,
                    encrypted_blob_b64 = result.encrypted_private_key_blob,
                    nonce_b64 = result.private_key_nonce,
                )
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            org.astermail.android.guard.guard_held_of(t)?.let { held ->
                _state.update { it.copy(pgp_export_held = held) }
            }
            null
        }
    }

    private fun step_up_key(get_credential: suspend (String) -> String): suspend () -> StepUpKeyAssertion =
        { collect_step_up_assertion({ security_api.step_up_assertion_options() }, get_credential) }

    suspend fun verify_recovery_step_up(
        password: String,
        totp_code: String?,
        get_credential: suspend (String) -> String,
    ): Result<org.astermail.android.api.recovery.VerifyCodesStepUpResponse> {
        return try {
            val hash = auth_repository.derive_password_hash_b64(password)
                ?: return Result.failure(
                    org.astermail.android.api.ApiError.UnknownError(
                        context.getString(R.string.session_unavailable_sign_in_again),
                    ),
                )
            val response = verify_codes_with_reauth(
                recovery_api = recovery_api,
                password_hash = hash,
                totp_code = totp_code,
                key_assertion = step_up_key(get_credential),
            )
            Result.success(response)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Result.failure(t)
        }
    }

    suspend fun recovery_codes_status_now(): org.astermail.android.api.recovery.CodesStatusResponse? {
        return try {
            recovery_api.codes_status()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    fun start_recovery_codes_rotation(step_up_token: String) {
        if (recovery_rotation_job?.isActive == true) {
            _state.update {
                it.copy(recovery_rotation = RecoveryCodesRotation(phase = RecoveryRotationPhase.rotating))
            }
            return
        }
        val gen = account_generation
        _state.update {
            it.copy(recovery_rotation = RecoveryCodesRotation(phase = RecoveryRotationPhase.rotating))
        }
        recovery_rotation_job = viewModelScope.launch {
            val work = async {
                val previous_codes = get_recovery_codes()
                attempt_recovery_rotation(step_up_token, previous_codes)
            }
            val in_time = kotlinx.coroutines.withTimeoutOrNull(RECOVERY_ROTATION_TIMEOUT_MS) { work.await() }
            if (in_time == null && gen == account_generation) {
                _state.update {
                    it.copy(
                        recovery_rotation = RecoveryCodesRotation(
                            phase = RecoveryRotationPhase.failed,
                            error = context.getString(R.string.error_timeout),
                        ),
                    )
                }
            }
            val result = in_time ?: work.await()
            if (gen != account_generation) return@launch
            finish_recovery_rotation(result)
        }
    }

    fun acknowledge_recovery_rotation() {
        _state.update {
            if (it.recovery_rotation.phase == RecoveryRotationPhase.rotating) {
                it
            } else {
                it.copy(recovery_rotation = RecoveryCodesRotation())
            }
        }
    }

    private suspend fun attempt_recovery_rotation(
        step_up_token: String,
        previous_codes: List<String>?,
    ): Result<List<String>> {
        val failure = try {
            return Result.success(
                withContext(default_dispatcher) { auth_repository.rotate_recovery_codes(step_up_token) },
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            t
        }
        if (failure is org.astermail.android.auth.RecoveryBackupBindingUnavailableException || is_step_up_rejection(failure)) {
            return Result.failure(failure)
        }
        val committed = reconcile_rotated_codes(previous_codes) ?: return Result.failure(failure)
        return Result.success(committed)
    }

    private suspend fun reconcile_rotated_codes(previous_codes: List<String>?): List<String>? {
        if (previous_codes.isNullOrEmpty()) return null
        val current = try {
            withContext(default_dispatcher) { auth_repository.sync_recovery_codes() }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
        if (current.isNullOrEmpty() || current == previous_codes) return null
        if (org.astermail.android.auth.has_outdated_recovery_codes(current)) return null
        return current
    }

    private fun finish_recovery_rotation(result: Result<List<String>>) {
        result
            .onSuccess { codes ->
                recovery_outdated_epoch++
                _state.update {
                    it.copy(
                        recovery_codes_outdated = org.astermail.android.auth.has_outdated_recovery_codes(codes),
                        recovery_rotation = RecoveryCodesRotation(
                            phase = RecoveryRotationPhase.done,
                            codes = codes,
                        ),
                    )
                }
                refresh_recovery_methods()
                load_recovery_codes_status()
            }
            .onFailure { t ->
                val needs_step_up = is_step_up_rejection(t)
                _state.update {
                    it.copy(
                        recovery_rotation = RecoveryCodesRotation(
                            phase = RecoveryRotationPhase.failed,
                            error = if (needs_step_up) {
                                context.getString(R.string.recovery_step_up_description)
                            } else {
                                user_facing_error(t)
                            },
                            needs_step_up = needs_step_up,
                        ),
                    )
                }
            }
    }

    private fun is_step_up_rejection(t: Throwable): Boolean {
        val code = when (t) {
            is org.astermail.android.api.ApiError.StepUpRequired -> return true
            is org.astermail.android.api.ApiError.ForbiddenError -> t.code
            is org.astermail.android.api.ApiError.ValidationError -> t.code
            is org.astermail.android.api.ApiError.Conflict -> t.code
            else -> null
        }
        return code == "STEP_UP_REQUIRED"
    }

    fun error_text(t: Throwable): String = user_facing_error(t)

    fun refresh_recovery_methods() {
        viewModelScope.launch {
            try {
                val methods = recovery_api.methods()
                _state.update { it.copy(recovery_methods = methods) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "refresh_recovery_methods", t)
                }
            }
        }
    }

    fun refresh_recovery_codes_outdated() {
        val gen = account_generation
        val epoch = recovery_outdated_epoch
        viewModelScope.launch {
            val codes = try {
                auth_repository.sync_recovery_codes()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                get_recovery_codes()
            }
            val outdated = org.astermail.android.auth.has_outdated_recovery_codes(codes) || try {
                auth_repository.recovery_backup_needs_renewal()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                false
            }
            if (gen != account_generation || epoch != recovery_outdated_epoch) return@launch
            _state.update { it.copy(recovery_codes_outdated = outdated) }
        }
    }

    fun refresh_recovery_email_presence() {
        val gen = account_generation
        viewModelScope.launch {
            try {
                val response = recovery_email_api.get_state()
                if (gen != account_generation) return@launch
                val is_set = response.exists
                    ?: (!response.encrypted_email.isNullOrBlank() && !response.email_nonce.isNullOrBlank())
                _state.update {
                    it.copy(
                        recovery_email_set = is_set,
                        recovery_email_known = true,
                        recovery_email_verified = response.verified,
                        security_status = it.security_status?.copy(
                            recovery_email_set = is_set,
                            recovery_email_verified = response.verified,
                        ),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "refresh_recovery_email_presence", t)
                }
            }
        }
    }

    fun load_recovery_email() {
        viewModelScope.launch {
            _state.value = _state.value.copy(is_loading = true, error = null)
            try {
                val response = recovery_email_api.get_state()
                val identity_key = session_key_store.get_identity_key()
                val enc = response.encrypted_email
                val nonce = response.email_nonce
                val address = if (!enc.isNullOrBlank() && !nonce.isNullOrBlank() && !identity_key.isNullOrBlank()) {
                    withContext(default_dispatcher) { open_recovery_email_noting(enc, nonce, identity_key) }
                } else {
                    null
                }
                val is_set = response.exists ?: (!enc.isNullOrBlank() && !nonce.isNullOrBlank())
                _state.value = _state.value.copy(
                    recovery_email_address = address,
                    recovery_email_set = is_set,
                    recovery_email_known = true,
                    recovery_email_verified = response.verified,
                    recovery_email_needs_server_copy =
                        org.astermail.android.recovery.is_valid_recovery_email(address) &&
                            response.verified && !response.has_server_enc,
                    recovery_email_step_up_required =
                        response.step_up_required ?: response.verified,
                    security_status = _state.value.security_status?.copy(
                        recovery_email_set = is_set,
                        recovery_email_verified = response.verified,
                    ),
                    is_loading = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    error = user_facing_error(t),
                )
            }
        }
    }

    private fun open_recovery_email_noting(enc: String, nonce: String, identity_key: String): String? {
        val constants_retired = session_key_store.public_constants_retired()
        val identity_keys = org.astermail.android.mail.readable_identity_keys(
            listOf(identity_key) + session_key_store.get_previous_keys().orEmpty(),
            constants_retired,
        )
        val decrypt_keks = session_key_store.get_decrypt_keks()
        open_recovery_email(
            enc,
            nonce,
            identity_keys,
            StorageWriteKey.real_decrypt_keks(decrypt_keks),
        )?.let { return it }
        if (constants_retired) return null
        val opened = open_recovery_email(
            enc,
            nonce,
            identity_keys,
            StorageWriteKey.with_public_fallback(decrypt_keks, constants_retired),
        )
        if (opened != null) session_key_store.note_public_constant_use()
        return opened
    }

    private suspend fun guard_recovery_email_overwrite(identity_key: String) {
        val current = recovery_email_api.get_state()
        val enc = current.encrypted_email
        val nonce = current.email_nonce
        if (enc.isNullOrBlank() || nonce.isNullOrBlank() || !is_sealed_preferences_blob(enc, nonce)) return
        val readable = withContext(default_dispatcher) { open_recovery_email_noting(enc, nonce, identity_key) }
        if (readable != null) return
        if (!release_overwrite(archive_kind_recovery_email, enc, nonce)) {
            throw IllegalStateException("recovery email not readable")
        }
    }

    fun save_recovery_email(
        email: String,
        password: String?,
        totp_code: String?,
        get_credential: suspend (String) -> String,
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING, error = null)
            val normalized = email.trim().lowercase(java.util.Locale.ROOT)
            try {
                val password_hash = password?.takeIf { it.isNotBlank() }?.let {
                    auth_repository.derive_password_hash_b64(it)
                        ?: throw IllegalStateException(
                            context.getString(R.string.something_went_wrong),
                        )
                }
                val identity_key = session_key_store.get_identity_key()
                    ?: throw IllegalStateException("no identity key")
                guard_recovery_email_overwrite(identity_key)
                val encrypted = encrypt_recovery_email(normalized, identity_key)
                val email_hash = hash_recovery_email(normalized)
                save_recovery_email_with_reauth(
                    recovery_email_api = recovery_email_api,
                    request = SaveRecoveryEmailRequest(
                        encrypted_email = encrypted.ciphertext_b64,
                        email_nonce = encrypted.nonce_b64,
                        email_hash = email_hash,
                        plaintext_email = normalized,
                        password_hash = password_hash,
                        totp_code = totp_code?.ifBlank { null },
                    ),
                    key_assertion = step_up_key(get_credential),
                )
                _state.value = _state.value.copy(
                    recovery_email_address = normalized,
                    recovery_email_set = true,
                    recovery_email_known = true,
                    recovery_email_verified = false,
                    recovery_email_step_up_required = false,
                    recovery_email_totp_required = false,
                    security_status = _state.value.security_status?.copy(
                        recovery_email_set = true,
                        recovery_email_verified = false,
                    ),
                    save_status = SaveStatus.SAVED,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                if (held != null) {
                    _state.value = _state.value.copy(
                        save_status = SaveStatus.IDLE,
                        recovery_email_held = held,
                        recovery_email_step_up_required = false,
                        error = null,
                    )
                    return@launch
                }
                val code = (t as? RecoveryEmailError)?.code
                val needs_step_up = code == RecoveryEmailApiImpl.STEP_UP_REQUIRED
                val needs_totp = code == RecoveryEmailApiImpl.TOTP_REQUIRED
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    recovery_email_step_up_required =
                        needs_step_up || needs_totp || _state.value.recovery_email_step_up_required,
                    recovery_email_totp_required =
                        needs_totp || _state.value.recovery_email_totp_required,
                    error = if (needs_step_up || is_key_check_cancelled(t)) null else recovery_email_error_message(t),
                )
            }
        }
    }

    fun allow_recovery_email_delivery() {
        val current = _state.value
        val address = current.recovery_email_address
            ?.takeIf { org.astermail.android.recovery.is_valid_recovery_email(it) } ?: return
        if (!current.recovery_email_needs_server_copy || current.allowing_recovery_email_delivery) return
        _state.update { it.copy(allowing_recovery_email_delivery = true) }
        viewModelScope.launch {
            try {
                recovery_email_api.backfill_server_enc(
                    BackfillServerEncRequest(
                        plaintext_email = org.astermail.android.recovery.normalize_recovery_email(address),
                        email_hash = hash_recovery_email(address),
                    ),
                )
                _state.update {
                    it.copy(
                        allowing_recovery_email_delivery = false,
                        recovery_email_needs_server_copy = false,
                        action_result = context.getString(R.string.recovery_email_delivery_allowed),
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update {
                    it.copy(
                        allowing_recovery_email_delivery = false,
                        action_result = context.getString(R.string.recovery_email_delivery_failed),
                    )
                }
            }
        }
    }

    fun resend_recovery_verification() {
        viewModelScope.launch {
            val email = _state.value.recovery_email_address?.takeIf { it.isNotBlank() }
            try {
                recovery_email_api.resend(email)
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.recovery_email_resent),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = recovery_email_error_message(t),
                )
            }
        }
    }

    fun remove_recovery_email(
        password: String,
        totp_code: String?,
        get_credential: suspend (String) -> String,
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING, error = null)
            try {
                val password_hash = auth_repository.derive_password_hash_b64(password)
                    ?: throw IllegalStateException(context.getString(R.string.something_went_wrong))
                remove_recovery_email_with_reauth(
                    recovery_email_api = recovery_email_api,
                    password_hash = password_hash,
                    totp_code = totp_code,
                    key_assertion = step_up_key(get_credential),
                )
                _state.value = _state.value.copy(
                    recovery_email_address = null,
                    recovery_email_set = false,
                    recovery_email_known = true,
                    recovery_email_verified = false,
                    recovery_email_step_up_required = false,
                    recovery_email_totp_required = false,
                    security_status = _state.value.security_status?.copy(
                        recovery_email_set = false,
                        recovery_email_verified = false,
                    ),
                    save_status = SaveStatus.SAVED,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val held = org.astermail.android.guard.guard_held_of(t)
                _state.value = if (held != null) {
                    _state.value.copy(
                        save_status = SaveStatus.IDLE,
                        recovery_email_held = held,
                        recovery_email_step_up_required = false,
                        error = null,
                    )
                } else {
                    _state.value.copy(
                        save_status = SaveStatus.ERROR,
                        recovery_email_totp_required =
                            (t as? RecoveryEmailError)?.code == RecoveryEmailApiImpl.TOTP_REQUIRED ||
                                _state.value.recovery_email_totp_required,
                        error = if (is_key_check_cancelled(t)) null else recovery_email_error_message(t),
                    )
                }
            }
        }
    }

    private fun recovery_email_error_message(t: Throwable): String {
        key_check_error_text(context, t)?.let { return it }
        (t as? RecoveryEmailError)?.let { error ->
            return when (error.code) {
                RecoveryEmailApiImpl.STEP_UP_REQUIRED ->
                    error.user_message ?: context.getString(R.string.recovery_step_up_description)
                RecoveryEmailApiImpl.TOTP_REQUIRED ->
                    error.user_message ?: context.getString(R.string.totp_code_required_error)
                else -> error.user_message ?: user_facing_error(t)
            }
        }
        val detail = (t as? ApiError.UnknownError)?.detail
        return when (detail) {
            RecoveryEmailApiImpl.RECOVERY_EMAIL_IN_USE ->
                context.getString(R.string.recovery_email_already_in_use)
            RecoveryEmailApiImpl.RECOVERY_EMAIL_COOLDOWN ->
                context.getString(R.string.recovery_email_resend_cooldown)
            else -> user_facing_error(t)
        }
    }

    private fun derive_recovery_email_key(identity_key: String): ByteArray =
        org.astermail.android.recovery.derive_recovery_email_key(identity_key)

    private fun encrypt_recovery_email(email: String, identity_key: String): EncryptedField {
        val encrypted = org.astermail.android.recovery.encrypt_recovery_email(email, identity_key)
        return EncryptedField(
            ciphertext_b64 = encrypted.ciphertext_b64,
            nonce_b64 = encrypted.nonce_b64,
        )
    }

    private fun hash_recovery_email(email: String): String =
        org.astermail.android.recovery.hash_recovery_email(email)

    suspend fun send_feedback(category: String, message: String) {
        settings_api.send_feedback(FeedbackRequest(category = category, message = message))
    }

    suspend fun get_recovery_codes(): List<String>? = withContext(io_dispatcher) {
        session_key_store.get_recovery_codes()
    }

    private fun user_facing_error(t: Throwable): String =
        org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong))

    fun load_labels(folder_type: String? = null, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val labels_key = folder_type ?: "all"
        if (!force && last_labels_load_ms[labels_key]?.let { now - it < LIST_TTL_MS } == true) return
        val gen = account_generation
        viewModelScope.launch {
            try {
                fetch_labels(folder_type, silent = false)
            } finally {
                if (gen == account_generation) {
                    _state.update { it.copy(labels_loaded_types = it.labels_loaded_types + labels_key) }
                }
            }
        }
    }

    fun reload_labels_from_sync() {
        labels_reload_job?.cancel()
        labels_reload_job = viewModelScope.launch {
            delay(SYNC_RELOAD_DEBOUNCE_MS)
            fetch_labels(folder_type = null, silent = true)
        }
    }

    private suspend fun fetch_labels(folder_type: String?, silent: Boolean) {
        val gen = account_generation
        val account = org.astermail.android.notifications.MailPollingWorker.current_account_tag(context)
        val labels_key = folder_type ?: "all"
        if (!silent) _state.value = _state.value.copy(is_loading = true, error = null)
        try {
            val response = labels_api.list_labels(include_counts = true, folder_type = folder_type)
            if (gen != account_generation) return
            last_labels_load_ms[labels_key] = System.currentTimeMillis()
            var decrypted = withContext(default_dispatcher) { response.labels.map { decrypt_label(it) } }
            val any_decryption_failed = response.labels.indices.any { i ->
                !response.labels[i].encrypted_name.isNullOrBlank() &&
                    decrypted[i].encrypted_name.isNullOrBlank()
            }
            if (any_decryption_failed && auth_repository.try_refresh_vault_keys()) {
                decrypted = withContext(default_dispatcher) { response.labels.map { decrypt_label(it) } }
            }
            if (gen != account_generation) return
            val still_all_failed = response.labels.any { !it.encrypted_name.isNullOrBlank() } &&
                decrypted.all { it.encrypted_name.isNullOrBlank() }
            if (org.astermail.android.BuildConfig.DEBUG) {
                val decrypt_failed = response.labels.indices.count { i ->
                    !response.labels[i].encrypted_name.isNullOrBlank() &&
                        decrypted[i].encrypted_name.isNullOrBlank()
                }
                android.util.Log.i(
                    "SettingsVM",
                    "load_labels received=${response.labels.size} decrypt_failed=$decrypt_failed " +
                        "all_failed=$still_all_failed identity_key=${session_key_store.get_identity_key() != null}",
                )
            }
            if (still_all_failed) {
                val had_readable_labels = _state.value.labels.any { !it.encrypted_name.isNullOrBlank() }
                val current = _state.value
                val is_loading_after = if (silent) current.is_loading else false
                _state.value = if (had_readable_labels) {
                    current.copy(is_loading = is_loading_after)
                } else {
                    current.copy(labels = decrypted, is_loading = is_loading_after)
                }
                return
            }
            val server_tokens = decrypted.map { it.label_token }.toSet()
            val surviving = _state.value.labels.filter {
                it.label_token in optimistic_label_tokens && it.label_token !in server_tokens
            }
            val preserved = if (folder_type != null) {
                _state.value.labels.filter { existing ->
                    existing.label_token !in optimistic_label_tokens &&
                        existing.folder_type != folder_type &&
                        !(folder_type == "folder" && existing.folder_type == "custom")
                }
            } else emptyList()
            optimistic_label_tokens.removeAll(server_tokens)
            val current = _state.value
            _state.value = current.copy(
                labels = decrypted + surviving + preserved,
                all_labels_fetched = current.all_labels_fetched || folder_type == null,
                is_loading = if (silent) current.is_loading else false,
            )
            if (folder_type == "label") return
            if (account != org.astermail.android.notifications.MailPollingWorker.current_account_tag(context)) return
            org.astermail.android.folders.folder_lock_store.set_folders(_state.value.labels)
            org.astermail.android.notifications.MailPollingWorker.set_protected_folder_tokens(
                context,
                account,
                _state.value.labels.filter { org.astermail.android.folders.is_folder_protected(it) }
                    .map { it.label_token },
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (org.astermail.android.BuildConfig.DEBUG) android.util.Log.w("SettingsVM", "load_labels failed", t)
            if (silent || gen != account_generation) return
            _state.value = _state.value.copy(
                is_loading = false,
                error = user_facing_error(t),
            )
        }
    }

    fun create_label(request: CreateLabelRequest) {
        viewModelScope.launch {
            try {
                val response = labels_api.create_label(request)
                if (response.success) {
                    load_labels(force = true)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = user_facing_error(t),
                )
            }
        }
    }

    fun delete_label(
        label_id: String,
        password: String? = null,
        totp_code: String? = null,
        purge_contents: Boolean = false,
        on_result: ((Boolean) -> Unit)? = null,
        on_outcome: ((org.astermail.android.folders.protected_delete_outcome) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            try {
                val request = if (password.isNullOrBlank() && !purge_contents) {
                    null
                } else {
                    val password_hash = password?.takeIf { it.isNotBlank() }?.let {
                        auth_repository.derive_password_hash_b64(it)
                            ?: throw IllegalStateException(context.getString(R.string.something_went_wrong))
                    }
                    org.astermail.android.api.labels.DeleteLabelRequest(
                        password_hash = password_hash,
                        totp_code = totp_code?.trim()?.ifBlank { null },
                        purge_contents = purge_contents,
                    )
                }
                labels_api.delete_label(label_id, request)
                org.astermail.android.folders.folder_lock_store.lock(label_id)
                if (purge_contents) org.astermail.android.folders.folder_lock_store.contents_purged_listener?.invoke()
                _state.value = _state.value.copy(
                    labels = _state.value.labels.filter { it.id != label_id },
                    action_result = context.getString(R.string.item_deleted),
                )
                on_result?.invoke(true)
                on_outcome?.invoke(org.astermail.android.folders.protected_delete_outcome.deleted)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val outcome = org.astermail.android.folders.protected_delete_outcome_of(t)
                val handled_inline = on_outcome != null &&
                    outcome != org.astermail.android.folders.protected_delete_outcome.failed
                if (!handled_inline) {
                    _state.value = _state.value.copy(
                        action_result = user_facing_error(t),
                    )
                }
                on_result?.invoke(false)
                on_outcome?.invoke(outcome)
            }
        }
    }

    private suspend fun folder_writes_ready(): Boolean = try {
        bound_folder_writes_ready()
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        false
    }

    private suspend fun known_folder_key_pin(label_id: String): Int? {
        withContext(io_dispatcher) { session_key_store.folder_key_pin_known(label_id) }?.let { return it }
        try {
            auth_repository.restore_key_pins_from_vault()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
        }
        return withContext(io_dispatcher) { session_key_store.folder_key_pin_known(label_id) }
    }

    fun unlock_folder(
        label_id: String,
        password: String,
        on_result: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            var message: Int? = null
            val ok = try {
                val salt = _state.value.labels.firstOrNull { it.id == label_id }?.password_salt
                    ?: labels_api.get_label(label_id).password_salt
                val pin = if (salt.isNullOrBlank()) null else known_folder_key_pin(label_id)
                if (salt.isNullOrBlank()) {
                    false
                } else if (pin == null) {
                    message = R.string.folder_protection_unavailable
                    false
                } else {
                    val keys = withContext(Dispatchers.Default) {
                        org.astermail.android.folders.derive_folder_keys(
                            password,
                            salt,
                            org.astermail.android.folders.folder_pin_allows_legacy_salt(pin),
                        )
                    }
                    val response = try {
                        labels_api.verify_folder_password(
                            label_id,
                            VerifyFolderPasswordRequest(password_hash = keys.password_hash),
                        )
                    } catch (t: Throwable) {
                        keys.encryption_key.fill(0)
                        throw t
                    }
                    val level = try {
                        when {
                            !response.verified -> null
                            org.astermail.android.folders.folder_wrap_below_pin(pin, response.folder_key_version) -> {
                                val proven = org.astermail.android.folders.folder_wrap_proves_password(
                                    folder_id = label_id,
                                    salt_base64 = salt,
                                    folder_key_version = response.folder_key_version,
                                    encrypted_folder_key = response.encrypted_folder_key,
                                    folder_key_nonce = response.folder_key_nonce,
                                    encryption_key = keys.encryption_key,
                                )
                                if (proven) message = R.string.folder_relock_required
                                null
                            }
                            else -> org.astermail.android.folders.accept_folder_unlock(
                                folder_id = label_id,
                                pin = pin,
                                salt_base64 = salt,
                                folder_key_version = response.folder_key_version,
                                encrypted_folder_key = response.encrypted_folder_key,
                                folder_key_nonce = response.folder_key_nonce,
                                encryption_key = keys.encryption_key,
                                bound_writes_ready = folder_writes_ready(),
                            )
                        }
                    } finally {
                        keys.encryption_key.fill(0)
                    }
                    if (level != null) {
                        if (level > pin) auth_repository.record_folder_key_pin(label_id, level)
                        org.astermail.android.folders.folder_lock_store.mark_unlocked(
                            folder_id = label_id,
                            unlock_token = response.unlock_token,
                            unlock_expires_at = response.unlock_expires_at,
                            encrypted_folder_key = response.encrypted_folder_key,
                            folder_key_nonce = response.folder_key_nonce,
                        )
                        _state.value = _state.value.copy(
                            action_result = context.getString(R.string.folder_unlocked),
                        )
                    }
                    level != null
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                false
            }
            message?.let { _state.value = _state.value.copy(action_result = context.getString(it)) }
            on_result(ok)
        }
    }

    fun lock_folder(label_id: String) {
        org.astermail.android.folders.folder_lock_store.lock(label_id)
        _state.value = _state.value.copy(
            action_result = context.getString(R.string.folder_locked),
        )
    }

    fun lock_all_folders() {
        val locked = org.astermail.android.folders.folder_lock_store.lock_unlocked_folders()
        if (locked == 0) return
        _state.value = _state.value.copy(
            action_result = context.getString(
                if (locked == 1) R.string.folder_locked else R.string.folders_locked,
            ),
        )
    }

    fun toggle_folder_notifications(label_token: String) {
        if (label_token.isBlank()) return
        if (!prefs_load_succeeded) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            return
        }
        val base = _state.value.preferences ?: UserPreferences()
        val muted = base.muted_folder_tokens
        val is_muting = label_token !in muted
        val next = if (is_muting) muted + label_token else muted - label_token
        org.astermail.android.notifications.MailPollingWorker.set_muted_folder_tokens(context, next)
        save_preferences(base.copy(muted_folder_tokens = next))
        _state.value = _state.value.copy(
            action_result = context.getString(
                if (is_muting) R.string.folder_notifications_muted else R.string.folder_notifications_unmuted,
            ),
        )
    }

    fun toggle_category_notifications(category_id: String) {
        if (category_id.isBlank() || category_id == "primary") return
        if (!prefs_load_succeeded) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            return
        }
        val base = _state.value.preferences ?: UserPreferences()
        val muted = _state.value.muted_categories_override ?: base.muted_notification_categories
        val is_muting = category_id !in muted
        val next = if (is_muting) muted + category_id else muted - category_id
        _state.update { it.copy(muted_categories_override = next) }
        org.astermail.android.notifications.MailPollingWorker
            .set_muted_notification_categories(context, next)
        save_preferences(base.copy(muted_notification_categories = next))
        val job = save_preferences_job
        viewModelScope.launch {
            job?.join()
            _state.update {
                if (it.muted_categories_override == next) it.copy(muted_categories_override = null) else it
            }
        }
    }

    fun load_tags(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force) {
            if (last_tags_load_ms > 0L && now - last_tags_load_ms < TAGS_TTL_MS) return
            if (tags_load_job?.isActive == true) return
        }
        val gen = account_generation
        tags_load_job = viewModelScope.launch {
            try {
                fetch_tags(silent = false)
            } finally {
                if (gen == account_generation) _state.update { it.copy(tags_loaded = true) }
            }
        }
    }

    fun reload_tags_from_sync() {
        tags_reload_job?.cancel()
        tags_reload_job = viewModelScope.launch {
            delay(SYNC_RELOAD_DEBOUNCE_MS)
            fetch_tags(silent = true)
        }
    }

    private fun label_unread_enabled(state: SettingsUiState): Boolean =
        state.preferences?.sidebar_label_unread_count == true

    private fun clear_tag_unread_counts() {
        tag_counts_job?.cancel()
        tag_counts_job = null
        _state.update { if (it.tag_unread_counts.isEmpty()) it else it.copy(tag_unread_counts = emptyMap()) }
    }

    fun refresh_tag_unread_counts() {
        if (!label_unread_enabled(_state.value)) return
        tag_counts_job?.cancel()
        val gen = account_generation
        tag_counts_job = viewModelScope.launch {
            delay(SYNC_RELOAD_DEBOUNCE_MS)
            val account_key = cache_account_key()
            try {
                val counts = org.astermail.android.labels.unread_counts_by_tag(tags_api.get_tag_counts().counts)
                if (gen != account_generation || account_key != cache_account_key()) return@launch
                _state.update { if (label_unread_enabled(it)) it.copy(tag_unread_counts = counts) else it }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private suspend fun fetch_tags(silent: Boolean) {
        refresh_tag_unread_counts()
        val gen = account_generation
        val account_key = cache_account_key()
        val sequence = ++tags_load_sequence
        val mutation = tags_mutation_sequence
        try {
            val response = tags_api.list_tags(include_counts = true)
            var decrypted = withContext(default_dispatcher) { response.tags.map { decrypt_tag(it) } }
            val all_decryption_failed = response.tags.any { it.encrypted_name.isNotBlank() } &&
                decrypted.all { it.encrypted_name.isBlank() }
            if (all_decryption_failed && auth_repository.try_refresh_vault_keys()) {
                decrypted = withContext(default_dispatcher) { response.tags.map { decrypt_tag(it) } }
            }
            if (gen != account_generation || account_key != cache_account_key()) return
            if (sequence < tags_applied_sequence) return
            if (pending_tag_mutations > 0) {
                tags_reload_deferred = true
                return
            }
            if (mutation != tags_mutation_sequence) {
                reload_tags_from_sync()
                return
            }
            tags_applied_sequence = sequence
            last_tags_load_ms = System.currentTimeMillis()
            val merged = org.astermail.android.labels.merge_tag_snapshot(_state.value.tags, decrypted)
            _state.value = _state.value.copy(tags = merged)
            persist_cached_tags(merged)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (silent || gen != account_generation) return
            _state.value = _state.value.copy(
                error = user_facing_error(t),
            )
        }
    }

    private fun begin_tag_mutation(): Int {
        tags_mutation_sequence++
        pending_tag_mutations++
        return account_generation
    }

    private fun end_tag_mutation(gen: Int) {
        if (gen != account_generation) return
        tags_mutation_sequence++
        pending_tag_mutations = (pending_tag_mutations - 1).coerceAtLeast(0)
        if (pending_tag_mutations == 0 && tags_reload_deferred) {
            tags_reload_deferred = false
            reload_tags_from_sync()
        }
    }

    fun create_tag(
        name: String,
        color: String? = null,
        icon: String? = null,
        on_created: ((String) -> Unit)? = null,
        parent_token: String? = null,
    ) {
        viewModelScope.launch {
            try {
                val identity_key = session_key_store.get_identity_key()
                if (identity_key == null) {
                    _state.value = _state.value.copy(
                        action_result = context.getString(R.string.failed_create_tag),
                    )

                    return@launch
                }
                val name_field = encrypt_field_with_version(name, identity_key, TAG_VERSION_CURRENT)
                val color_field = color?.let { encrypt_field_with_version(it, identity_key, TAG_VERSION_CURRENT) }
                val icon_field = icon?.let { encrypt_field_with_version(it, identity_key, TAG_VERSION_CURRENT) }
                val tag_token = generate_token_b64()
                tags_api.create_tag(
                    CreateTagRequest(
                        tag_token = tag_token,
                        encrypted_name = name_field.ciphertext_b64,
                        name_nonce = name_field.nonce_b64,
                        encrypted_color = color_field?.ciphertext_b64,
                        color_nonce = color_field?.nonce_b64,
                        encrypted_icon = icon_field?.ciphertext_b64,
                        icon_nonce = icon_field?.nonce_b64,
                        parent_token = parent_token?.takeIf { it.isNotBlank() },
                    ),
                )
                load_tags()
                on_created?.invoke(tag_token)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_create_tag)),
                )
            }
        }
    }

    fun create_folder(
        name: String,
        color: String? = null,
        sort_order: Int? = null,
        parent_token: String? = null,
        on_created: ((String) -> Unit)? = null,
        on_failed: (() -> Unit)? = null,
    ) {
        viewModelScope.launch {
            try {
                val identity_key = session_key_store.get_identity_key() ?: run {
                    _state.value = _state.value.copy(action_result = context.getString(R.string.failed_create_folder))
                    on_failed?.invoke()
                    return@launch
                }
                val token = generate_token_b64()
                val siblings = folder_children(_state.value.labels, parent_token)
                val placement = if (sort_order == null) {
                    place_folder_among_siblings(
                        siblings,
                        LabelItem(id = token, label_token = token, encrypted_name = name, folder_type = "folder"),
                    )
                } else {
                    emptyList()
                }
                val resolved_order = sort_order
                    ?: placement.firstOrNull { it.id == token }?.sort_order
                    ?: append_sort_order(siblings)
                val sibling_entries = placement.filter { it.id != token }
                val name_field = encrypt_field_with_version(name, identity_key, FOLDER_VERSION_CURRENT)
                val color_field = color?.let { encrypt_field_with_version(it, identity_key, FOLDER_VERSION_CURRENT) }
                val created = labels_api.create_label(
                    CreateLabelRequest(
                        label_token = token,
                        encrypted_name = name_field.ciphertext_b64,
                        name_nonce = name_field.nonce_b64,
                        encrypted_color = color_field?.ciphertext_b64,
                        color_nonce = color_field?.nonce_b64,
                        folder_type = "folder",
                        sort_order = resolved_order,
                        parent_token = parent_token,
                    ),
                )
                val optimistic = LabelItem(
                    id = created.id?.takeIf { it.isNotBlank() } ?: token,
                    label_token = token,
                    encrypted_name = name,
                    encrypted_color = color,
                    folder_type = "folder",
                    sort_order = resolved_order,
                    parent_token = parent_token,
                    item_count = 0,
                )
                optimistic_label_tokens.add(token)
                _state.value = _state.value.copy(
                    labels = apply_folder_orders(_state.value.labels, sibling_entries) + optimistic,
                    action_result = context.getString(R.string.folder_created),
                )
                on_created?.invoke(token)
                if (sibling_entries.isNotEmpty()) {
                    try {
                        labels_api.bulk_reorder_labels(BulkReorderLabelsRequest(labels = sibling_entries))
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_create_folder)),
                )
                on_failed?.invoke()
            }
        }
    }

    fun rename_folder(label_id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            if (!release_field_overwrite(archive_kind_label, label_id, "name")) {
                report_locked_write()
                return@launch
            }
            val previous = _state.value.labels
            val old_name = previous.firstOrNull { it.id == label_id }?.encrypted_name
            val order_entries = if (old_name?.trim() != trimmed) {
                resort_after_rename(previous, label_id, trimmed)
            } else {
                emptyList()
            }
            val previous_orders = previous_folder_orders(previous, order_entries)
            _state.value = _state.value.copy(
                labels = apply_folder_orders(previous, order_entries)
                    .map { if (it.id == label_id) it.copy(encrypted_name = trimmed, decryption_failed = false) else it },
            )
            try {
                val identity_key = session_key_store.get_identity_key() ?: throw IllegalStateException("no identity key")
                val name_field = encrypt_field_with_version(trimmed, identity_key, FOLDER_VERSION_CURRENT)
                labels_api.update_label(
                    label_id,
                    UpdateLabelRequest(
                        encrypted_name = name_field.ciphertext_b64,
                        name_nonce = name_field.nonce_b64,
                    ),
                )
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.item_renamed),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = restore_folder_orders(_state.value.labels, previous_orders)
                        .map { if (it.id == label_id) it.copy(encrypted_name = old_name) else it },
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_folder)),
                )
                return@launch
            }
            if (order_entries.isEmpty()) return@launch
            try {
                labels_api.bulk_reorder_labels(BulkReorderLabelsRequest(labels = order_entries))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = restore_folder_orders(_state.value.labels, previous_orders),
                )
            }
        }
    }

    fun sort_folders_a_z() {
        viewModelScope.launch {
            val current = _state.value.labels
            val entries = sort_folder_tree_a_z(current)
            if (entries.isEmpty()) return@launch
            val previous_orders = previous_folder_orders(current, entries)
            _state.value = _state.value.copy(
                labels = apply_folder_orders(current, entries),
            )
            try {
                labels_api.bulk_reorder_labels(BulkReorderLabelsRequest(labels = entries))
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.folders_sorted_a_to_z),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = restore_folder_orders(_state.value.labels, previous_orders),
                    action_result = context.getString(R.string.something_went_wrong),
                )
            }
        }
    }

    fun recolor_folder(label_id: String, color: String) {
        viewModelScope.launch {
            if (!release_field_overwrite(archive_kind_label, label_id, "color", color.isBlank())) {
                report_locked_write()
                return@launch
            }
            val previous = _state.value.labels
            _state.value = _state.value.copy(
                labels = previous.map { if (it.id == label_id) it.copy(encrypted_color = color) else it },
            )
            try {
                val identity_key = session_key_store.get_identity_key() ?: throw IllegalStateException("no identity key")
                val color_field = encrypt_field_with_version(color, identity_key, FOLDER_VERSION_CURRENT)
                labels_api.update_label(
                    label_id,
                    UpdateLabelRequest(
                        encrypted_color = color_field.ciphertext_b64,
                        color_nonce = color_field.nonce_b64,
                    ),
                )
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.item_color_updated),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = previous,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_folder)),
                )
            }
        }
    }

    fun set_folder_parent(label_id: String, parent_token: String?) {
        viewModelScope.launch {
            val previous = _state.value.labels
            val moving = previous.firstOrNull { it.id == label_id }
            val old_parent = moving?.parent_token
            val order_entries = if (moving != null && is_custom_folder(moving)) {
                place_folder_among_siblings(folder_children(previous, parent_token), moving)
            } else {
                emptyList()
            }
            val previous_orders = previous_folder_orders(previous, order_entries)
            _state.value = _state.value.copy(
                labels = apply_folder_orders(previous, order_entries)
                    .map { if (it.id == label_id) it.copy(parent_token = parent_token) else it },
            )
            try {
                labels_api.update_label(
                    label_id,
                    UpdateLabelRequest(parent_token = parent_token.orEmpty()),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = restore_folder_orders(_state.value.labels, previous_orders)
                        .map { if (it.id == label_id) it.copy(parent_token = old_parent) else it },
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_folder)),
                )
                return@launch
            }
            if (order_entries.isNotEmpty()) {
                try {
                    labels_api.bulk_reorder_labels(BulkReorderLabelsRequest(labels = order_entries))
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                }
            }
            load_labels(force = true)
        }
    }

    fun set_folder_lock(label_id: String, password: String, on_result: (Boolean) -> Unit) {
        viewModelScope.launch {
            var pins_unreadable = false
            var unconfirmed = false
            val ok = try {
                val pin = known_folder_key_pin(label_id)
                if (pin == null) {
                    pins_unreadable = true
                    false
                } else {
                    val ready = folder_writes_ready()
                    val bound = org.astermail.android.folders.folder_writes_bound(pin, ready)
                    val material = withContext(Dispatchers.Default) {
                        org.astermail.android.folders.prepare_folder_password(password, label_id, bound)
                    }
                    labels_api.set_folder_password(
                        label_id,
                        SetFolderPasswordRequest(
                            password_hash = material.password_hash,
                            password_salt = material.password_salt,
                            encrypted_folder_key = material.encrypted_folder_key,
                            folder_key_nonce = material.folder_key_nonce,
                            folder_key_version = material.folder_key_version,
                        ),
                    )
                    auth_repository.record_folder_key_pin(
                        label_id,
                        org.astermail.android.folders.folder_pin_level_for_write(ready, pin),
                    )
                    val opened = org.astermail.android.folders.open_folder_unlock_session(label_id) {
                        val response = labels_api.verify_folder_password(
                            label_id,
                            VerifyFolderPasswordRequest(password_hash = material.password_hash),
                        )
                        val same_wrap = org.astermail.android.folders.folder_wrap_matches(
                            material.encrypted_folder_key,
                            material.folder_key_nonce,
                            response.encrypted_folder_key,
                            response.folder_key_nonce,
                        )
                        if (same_wrap) response else response.copy(verified = false)
                    }
                    unconfirmed = !opened
                    true
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                false
            }
            if (ok) {
                load_labels(force = true)
                _state.value = _state.value.copy(
                    action_result = context.getString(
                        if (unconfirmed) R.string.folder_lock_set_unconfirmed else R.string.folder_lock_set,
                    ),
                )
            } else {
                _state.value = _state.value.copy(
                    action_result = context.getString(
                        if (pins_unreadable) R.string.folder_protection_unavailable else R.string.failed_update_folder,
                    ),
                )
            }
            on_result(ok)
        }
    }

    fun remove_folder_lock(
        label_id: String,
        password: String,
        on_result: (ok: Boolean, wrong_password: Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            var pins_unreadable = false
            var wrong_password = false
            val ok = try {
                val salt = _state.value.labels.firstOrNull { it.id == label_id }?.password_salt
                    ?: labels_api.get_label(label_id).password_salt
                val pin = if (salt.isNullOrBlank()) null else known_folder_key_pin(label_id)
                if (salt.isNullOrBlank()) {
                    false
                } else if (pin == null) {
                    pins_unreadable = true
                    false
                } else {
                    val keys = withContext(default_dispatcher) {
                        org.astermail.android.folders.derive_folder_keys(
                            password,
                            salt,
                            org.astermail.android.folders.folder_pin_allows_legacy_salt(pin),
                        )
                    }
                    val verified = try {
                        val response = labels_api.verify_folder_password(
                            label_id,
                            VerifyFolderPasswordRequest(password_hash = keys.password_hash),
                        )
                        wrong_password = !response.verified
                        response.verified && if (
                            org.astermail.android.folders.folder_wrap_below_pin(pin, response.folder_key_version)
                        ) {
                            org.astermail.android.folders.folder_wrap_proves_password(
                                folder_id = label_id,
                                salt_base64 = salt,
                                folder_key_version = response.folder_key_version,
                                encrypted_folder_key = response.encrypted_folder_key,
                                folder_key_nonce = response.folder_key_nonce,
                                encryption_key = keys.encryption_key,
                            )
                        } else {
                            org.astermail.android.folders.accept_folder_unlock(
                                folder_id = label_id,
                                pin = pin,
                                salt_base64 = salt,
                                folder_key_version = response.folder_key_version,
                                encrypted_folder_key = response.encrypted_folder_key,
                                folder_key_nonce = response.folder_key_nonce,
                                encryption_key = keys.encryption_key,
                                bound_writes_ready = folder_writes_ready(),
                            )
                            true
                        }
                    } finally {
                        keys.encryption_key.fill(0)
                    }
                    if (verified) {
                        labels_api.remove_folder_password(
                            label_id,
                            RemoveFolderPasswordRequest(password_hash = keys.password_hash),
                        )
                    }
                    verified
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                false
            }
            if (ok) {
                org.astermail.android.folders.folder_lock_store.mark_unlocked(label_id)
                load_labels(force = true)
                _state.value = _state.value.copy(
                    action_result = context.getString(R.string.folder_lock_removed),
                )
            } else if (!wrong_password) {
                _state.value = _state.value.copy(
                    action_result = context.getString(
                        if (pins_unreadable) R.string.folder_protection_unavailable else R.string.failed_update_folder,
                    ),
                )
            }
            on_result(ok, wrong_password)
        }
    }

    fun move_folder(label_id: String, direction: Int) {
        viewModelScope.launch {
            val siblings = folder_sibling_group(_state.value.labels, label_id)
            val index = siblings.indexOfFirst { it.id == label_id }
            val target = index + direction
            if (index < 0 || target < 0 || target > siblings.lastIndex) return@launch
            val reordered = siblings.toMutableList().apply {
                add(target, removeAt(index))
            }
            val new_orders = reordered.mapIndexed { i, label -> label.id to i }.toMap()
            val previous_labels = _state.value.labels
            _state.value = _state.value.copy(
                labels = previous_labels.map { label ->
                    new_orders[label.id]?.let { label.copy(sort_order = it) } ?: label
                },
            )
            val changed = reordered.mapIndexedNotNull { i, label ->
                if (label.sort_order != i) ReorderLabelEntry(id = label.id, sort_order = i) else null
            }
            if (changed.isEmpty()) return@launch
            try {
                labels_api.bulk_reorder_labels(BulkReorderLabelsRequest(labels = changed))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(labels = previous_labels)
            }
        }
    }

    fun delete_tag(tag_id: String) {
        viewModelScope.launch {
            val gen = begin_tag_mutation()
            var deleted = false
            try {
                tags_api.delete_tag(tag_id)
                if (gen != account_generation) return@launch
                _state.value = _state.value.copy(
                    tags = org.astermail.android.labels.remove_tag_reparenting_children(_state.value.tags, tag_id),
                )
                persist_cached_tags(_state.value.tags)
                deleted = true
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_delete_tag)),
                )
            } finally {
                end_tag_mutation(gen)
            }
            if (deleted) reload_tags_from_sync()
        }
    }

    fun rename_tag(tag_id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val target = _state.value.tags.firstOrNull { it.id == tag_id } ?: return
        if (!tag_name_readable(target) &&
            !unreadable_fields.containsKey(field_key(archive_kind_tag, tag_id, "name"))
        ) {
            return
        }
        viewModelScope.launch {
            if (!release_field_overwrite(archive_kind_tag, tag_id, "name")) {
                report_locked_write()
                return@launch
            }
            val gen = begin_tag_mutation()
            val previous = _state.value.tags
            _state.value = _state.value.copy(
                tags = previous.map { if (it.id == tag_id) it.copy(encrypted_name = trimmed, decryption_failed = false) else it },
            )
            try {
                val identity_key = session_key_store.get_identity_key() ?: throw IllegalStateException("no identity key")
                val name_field = encrypt_field_with_version(trimmed, identity_key, TAG_VERSION_CURRENT)
                tags_api.update_tag(
                    tag_id,
                    UpdateTagRequest(
                        encrypted_name = name_field.ciphertext_b64,
                        name_nonce = name_field.nonce_b64,
                    ),
                )
                if (gen == account_generation) persist_cached_tags(_state.value.tags)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                _state.value = _state.value.copy(
                    tags = previous,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_label)),
                )
            } finally {
                end_tag_mutation(gen)
            }
        }
    }

    fun recolor_tag(tag_id: String, color: String) {
        viewModelScope.launch {
            if (!release_field_overwrite(archive_kind_tag, tag_id, "color", color.isBlank())) {
                report_locked_write()
                return@launch
            }
            val gen = begin_tag_mutation()
            val previous = _state.value.tags
            _state.value = _state.value.copy(
                tags = previous.map { if (it.id == tag_id) it.copy(encrypted_color = color) else it },
            )
            try {
                val identity_key = session_key_store.get_identity_key() ?: throw IllegalStateException("no identity key")
                val color_field = encrypt_field_with_version(color, identity_key, TAG_VERSION_CURRENT)
                tags_api.update_tag(
                    tag_id,
                    UpdateTagRequest(
                        encrypted_color = color_field.ciphertext_b64,
                        color_nonce = color_field.nonce_b64,
                    ),
                )
                if (gen == account_generation) persist_cached_tags(_state.value.tags)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                _state.value = _state.value.copy(
                    tags = previous,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_label)),
                )
            } finally {
                end_tag_mutation(gen)
            }
        }
    }

    fun set_tag_icon(tag_id: String, icon: String?) {
        viewModelScope.launch {
            if (!release_field_overwrite(archive_kind_tag, tag_id, "icon", icon.isNullOrBlank())) {
                report_locked_write()
                return@launch
            }
            val gen = begin_tag_mutation()
            val previous = _state.value.tags
            _state.value = _state.value.copy(
                tags = previous.map { if (it.id == tag_id) it.copy(encrypted_icon = icon) else it },
            )
            try {
                val identity_key = session_key_store.get_identity_key() ?: throw IllegalStateException("no identity key")
                val icon_field = encrypt_field_with_version(icon.orEmpty(), identity_key, TAG_VERSION_CURRENT)
                tags_api.update_tag(
                    tag_id,
                    UpdateTagRequest(
                        encrypted_icon = icon_field.ciphertext_b64,
                        icon_nonce = icon_field.nonce_b64,
                    ),
                )
                if (gen == account_generation) persist_cached_tags(_state.value.tags)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                _state.value = _state.value.copy(
                    tags = previous,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_label)),
                )
            } finally {
                end_tag_mutation(gen)
            }
        }
    }

    fun set_tag_parent(tag_id: String, parent_token: String?) {
        viewModelScope.launch {
            val previous = _state.value.tags
            val moving = previous.firstOrNull { it.id == tag_id } ?: return@launch
            val gen = begin_tag_mutation()
            val target_parent = parent_token?.takeIf { it.isNotBlank() }
            val siblings = org.astermail.android.labels.place_tag_among_siblings(
                org.astermail.android.labels.tag_tree_index(previous).children(target_parent),
                moving,
            )
            val order_entries = org.astermail.android.labels.tag_reorder_entries(siblings)
            val positions = siblings.withIndex().associate { (position, tag) -> tag.id to position }
            _state.value = _state.value.copy(
                tags = previous.map { tag ->
                    val placed = positions[tag.id]?.let { tag.copy(sort_order = it) } ?: tag
                    if (tag.id == tag_id) placed.copy(parent_token = target_parent) else placed
                },
            )
            var moved = false
            try {
                try {
                    tags_api.update_tag(tag_id, UpdateTagRequest(parent_token = target_parent.orEmpty()))
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    if (gen != account_generation) return@launch
                    _state.value = _state.value.copy(
                        tags = previous,
                        action_result = localized_api_error(
                            context,
                            t,
                            context.getString(R.string.failed_update_label),
                        ),
                    )
                    return@launch
                }
                if (order_entries.isNotEmpty()) {
                    try {
                        tags_api.bulk_reorder_tags(
                            org.astermail.android.api.tags.BulkReorderTagsRequest(tags = order_entries),
                        )
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                    }
                }
                if (gen != account_generation) return@launch
                persist_cached_tags(_state.value.tags)
                moved = true
            } finally {
                end_tag_mutation(gen)
            }
            if (moved) load_tags()
        }
    }

    fun move_tag(tag_id: String, direction: Int) {
        viewModelScope.launch {
            val current = _state.value.tags
            val rows = org.astermail.android.labels.tag_tree_index(current).sibling_group(tag_id)
            val index = rows.indexOfFirst { it.id == tag_id }
            val reordered = org.astermail.android.labels.move_row(rows, index, direction) ?: return@launch
            val changed = org.astermail.android.labels.tag_reorder_entries(reordered)
            if (changed.isEmpty()) return@launch
            val positions = reordered.withIndex().associate { (position, tag) -> tag.id to position }
            val gen = begin_tag_mutation()
            _state.value = _state.value.copy(
                tags = current.map { tag -> positions[tag.id]?.let { tag.copy(sort_order = it) } ?: tag },
            )
            try {
                tags_api.bulk_reorder_tags(
                    org.astermail.android.api.tags.BulkReorderTagsRequest(tags = changed),
                )
                if (gen == account_generation) persist_cached_tags(_state.value.tags)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (gen != account_generation) return@launch
                _state.value = _state.value.copy(
                    tags = current,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_label)),
                )
            } finally {
                end_tag_mutation(gen)
            }
        }
    }

    fun set_label_icon(label_id: String, icon: String?) {
        viewModelScope.launch {
            if (!release_field_overwrite(archive_kind_label, label_id, "icon", icon.isNullOrBlank())) {
                report_locked_write()
                return@launch
            }
            val previous = _state.value.labels
            _state.value = _state.value.copy(
                labels = previous.map { if (it.id == label_id) it.copy(encrypted_icon = icon) else it },
            )
            try {
                val identity_key = session_key_store.get_identity_key() ?: throw IllegalStateException("no identity key")
                val icon_field = encrypt_field_with_version(icon.orEmpty(), identity_key, FOLDER_VERSION_CURRENT)
                labels_api.update_label(
                    label_id,
                    UpdateLabelRequest(
                        encrypted_icon = icon_field.ciphertext_b64,
                        icon_nonce = icon_field.nonce_b64,
                    ),
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = previous,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_label)),
                )
            }
        }
    }

    fun move_label_row(label_id: String, direction: Int) {
        viewModelScope.launch {
            val all = _state.value.labels
            val rows = org.astermail.android.labels.label_rows(all)
            val index = rows.indexOfFirst { it.id == label_id }
            val reordered = org.astermail.android.labels.move_row(rows, index, direction) ?: return@launch
            val changed = org.astermail.android.labels.label_reorder_entries(reordered)
            if (changed.isEmpty()) return@launch
            val positions = reordered.withIndex().associate { (position, label) -> label.id to position }
            _state.value = _state.value.copy(
                labels = all.map { label -> positions[label.id]?.let { label.copy(sort_order = it) } ?: label },
            )
            try {
                labels_api.bulk_reorder_labels(BulkReorderLabelsRequest(labels = changed))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    labels = all,
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_update_label)),
                )
            }
        }
    }

    fun load_referral_info() {
        hydrate_cached_referral()
        viewModelScope.launch {
            val history_job = async {
                try {
                    kotlinx.coroutines.withTimeout(10_000L) {
                        labels_api.get_referral_history().referrals
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    null
                }
            }
            val info: ReferralInfoResponse? = try {
                kotlinx.coroutines.withTimeout(10_000L) {
                    labels_api.get_referral_info()
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                null
            }
            _state.update {
                it.copy(
                    referral = info ?: it.referral,
                    referral_load_failed = info == null && it.referral == null,
                )
            }
            val history = history_job.await()
            _state.update { it.copy(referral_history = history ?: it.referral_history) }
            if (info != null) persist_cached_referral(info, history ?: _state.value.referral_history)
        }
    }

    @kotlinx.serialization.Serializable
    private data class cached_referral(
        val info: ReferralInfoResponse,
        val history: List<ReferralHistoryItem> = emptyList(),
    )

    private fun hydrate_cached_referral() {
        if (_state.value.referral != null) return
        val raw = preferences_cache.read_referral(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(cached_referral.serializer(), raw)
        }.getOrNull() ?: return
        _state.update {
            if (it.referral == null) it.copy(referral = cached.info, referral_history = cached.history, referral_load_failed = false) else it
        }
    }

    private fun persist_cached_referral(info: ReferralInfoResponse, history: List<ReferralHistoryItem>) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(cached_referral.serializer(), cached_referral(info, history))
        }.getOrNull() ?: return
        preferences_cache.write_referral(key, raw)
    }

    private suspend fun await_identity_key(max_attempts: Int = 12, delay_ms: Long = 200): String? {
        var key = session_key_store.get_identity_key()
        var attempts = 0
        while (key.isNullOrBlank() && attempts < max_attempts) {
            kotlinx.coroutines.delay(delay_ms)
            key = session_key_store.get_identity_key()
            attempts++
        }
        return key
    }

    private fun mirror_synced_preferences(prefs: UserPreferences) {
        raise_shown_require_encryption(prefs)
        val result = runCatching {
            org.astermail.android.notifications.MailPollingWorker
                .set_muted_folder_tokens(context, prefs.muted_folder_tokens)
            org.astermail.android.notifications.MailPollingWorker
                .set_muted_notification_categories(context, prefs.muted_notification_categories)
            org.astermail.android.notifications.MailPollingWorker
                .set_notification_actions(context, prefs.notification_actions_android)
            org.astermail.android.notifications.MailPollingWorker.set_active_category_tabs(
                context,
                org.astermail.android.mail.active_category_tabs(
                    prefs.enabled_categories,
                    org.astermail.android.mail.sanitize_custom_categories(prefs.custom_categories),
                    -1,
                ),
            )
            org.astermail.android.notifications.MailPollingWorker
                .set_notify_new_email(context, prefs.notify_new_email)
            org.astermail.android.notifications.MailPollingWorker
                .set_notify_replies(context, prefs.notify_replies)
            org.astermail.android.notifications.MailPollingWorker
                .set_push_enabled(context, prefs.push_notifications)
            org.astermail.android.notifications.MailPollingWorker
                .set_notification_alerts(context, prefs.sound, prefs.vibrate)
            org.astermail.android.notifications.MailPollingWorker.set_quiet_hours(
                context,
                prefs.quiet_hours_enabled,
                prefs.quiet_hours_start.takeIf { it.isNotBlank() } ?: "22:00",
                prefs.quiet_hours_end.takeIf { it.isNotBlank() } ?: "07:00",
            )
            org.astermail.android.settings.app_language.synced_code_to_store(
                language = prefs.language,
                explicit = prefs.language_explicit,
                stored = org.astermail.android.settings.app_language.stored_code(context),
            )?.let { org.astermail.android.settings.app_language.store_code(context, it) }
        }
        val failure = result.exceptionOrNull() ?: return
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        if (org.astermail.android.BuildConfig.DEBUG) {
            android.util.Log.w("SettingsVM", "mirror_synced_preferences", failure)
        }
    }

    fun load_preferences(force: Boolean = false) {
        if (save_preferences_job?.isActive == true) return
        if (!force && load_preferences_job?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!force &&
            _state.value.preferences != null &&
            last_preferences_load_ms != 0L &&
            now - last_preferences_load_ms < PREFERENCES_TTL_MS
        ) {
            return
        }
        load_preferences_job?.cancel()
        val record = PreferenceRecord(session_key_store)
        load_preferences_job = viewModelScope.launch {
            _state.value = _state.value.copy(is_loading = true, error = null)
            try {
                record.check_session()
                val response = preferences_api.get_encrypted_preferences()
                val enc = response.encrypted_preferences
                val nonce = response.preferences_nonce
                val revision = record.revision(enc, response.preferences_version)
                val has_encrypted = !enc.isNullOrBlank() && !nonce.isNullOrBlank()
                check(revision == null || has_encrypted)
                account_uses_encrypted_prefs = has_encrypted

                if (has_encrypted) {
                    var identity_key = await_identity_key()
                    if (identity_key.isNullOrBlank() && auth_repository.try_refresh_vault_keys()) {
                        identity_key = await_identity_key()
                    }
                    if (identity_key.isNullOrBlank()) {
                        val retry_on_key = keys_still_arriving()
                        _state.value = _state.value.copy(
                            preferences = _state.value.preferences ?: UserPreferences(),
                            preferences_locked = true,
                            is_loading = false,
                            error = if (retry_on_key) null else context.getString(R.string.preferences_locked_retry),
                        )
                        return@launch
                    }
                    var opened_with: String = identity_key
                    var decrypted = withContext(default_dispatcher) {
                        decrypt_preferences_after_key_load(enc, nonce, identity_key, _state.value.preferences, record, revision)
                    }
                    if (decrypted == null && auth_repository.try_refresh_vault_keys()) {
                        val refreshed_key = await_identity_key()
                        if (!refreshed_key.isNullOrBlank()) {
                            opened_with = refreshed_key
                            decrypted = withContext(default_dispatcher) {
                                decrypt_preferences_after_key_load(enc, nonce, refreshed_key, _state.value.preferences, record, revision)
                            }
                        }
                    }
                    record.check_session()
                    if (decrypted != null) {
                        if (revision == null) {
                            decrypted = restore_archived_settings(opened_with, decrypted, enc.orEmpty(), nonce.orEmpty())
                        }
                        record.check_session()
                        prefs_load_succeeded = true
                        pending_edit_baseline = null
                        last_preferences_load_ms = System.currentTimeMillis()
                        last_preferences_load_ms = System.currentTimeMillis()
                        last_synced_preferences = decrypted
                        persist_cached_preferences(decrypted)
                        apply_preferences_to_theme_store(decrypted)
                        mirror_synced_preferences(decrypted)
                        _state.value = _state.value.copy(
                            preferences = decrypted,
                            preferences_authoritative = true,
                            preferences_locked = false,
                            is_loading = false,
                        )
                    } else {
                        val fallback = last_synced_preferences ?: read_cached_preferences()
                        prefs_load_succeeded = fallback != null
                        if (fallback != null) pending_edit_baseline = null
                        last_preferences_load_ms = System.currentTimeMillis()
                        _state.value = _state.value.copy(
                            preferences = fallback ?: UserPreferences(),
                            preferences_authoritative = fallback != null,
                            preferences_locked = fallback == null,
                            is_loading = false,
                            error = if (fallback != null) {
                                null
                            } else {
                                context.getString(R.string.preferences_locked_retry)
                            },
                        )
                    }
                } else {
                    val prefs = load_plaintext_preferences()
                    record.require_legacy()
                    prefs_load_succeeded = true
                    pending_edit_baseline = null
                    last_preferences_load_ms = System.currentTimeMillis()
                    last_synced_preferences = prefs
                    persist_cached_preferences(prefs)
                    apply_preferences_to_theme_store(prefs)
                    mirror_synced_preferences(prefs)
                    _state.value = _state.value.copy(
                        preferences = prefs,
                        preferences_authoritative = true,
                        is_loading = false,
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (!record.current()) return@launch
                _state.value = _state.value.copy(
                    preferences = _state.value.preferences ?: UserPreferences(),
                    is_loading = false,
                    error = user_facing_error(t),
                )
            }
        }
    }

    private fun apply_signature_defaults(decrypted: List<DecryptedSignature>) {
        _signatures.value = decrypted
        val global_default = decrypted.firstOrNull { it.is_default }
        if (global_default == null) {
            default_signature_id = null
            default_signature_is_html = false
            _signature_text.value = ""
        } else {
            default_signature_id = global_default.id
            default_signature_is_html = global_default.is_html
            _signature_text.value = global_default.content
        }
    }

    private fun hydrate_cached_signatures(): Boolean {
        val raw = preferences_cache.read_signatures(cache_account_key()) ?: return false
        val cached = runCatching {
            cached_preferences_json.decodeFromString(CachedSignatures.serializer(), raw)
        }.getOrNull() ?: runCatching {
            CachedSignatures(
                signatures = cached_preferences_json.decodeFromString(
                    kotlinx.serialization.builtins.ListSerializer(DecryptedSignature.serializer()),
                    raw,
                ),
            )
        }.getOrNull() ?: return false
        _signature_multi.value = cached.multi
        apply_signature_defaults(cached.signatures)
        _signature_loaded.value = true
        return true
    }

    private fun hydrate_cached_tags() {
        if (_state.value.tags.isNotEmpty()) return
        val raw = preferences_cache.read_tags(cache_account_key()) ?: return
        val cached = runCatching {
            cached_preferences_json.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(TagItem.serializer()),
                raw,
            )
        }.getOrNull() ?: return
        if (cached.isEmpty()) return
        _state.value = _state.value.copy(tags = cached)
    }

    private fun persist_cached_tags(tags: List<TagItem>) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(TagItem.serializer()),
                tags,
            )
        }.getOrNull() ?: return
        preferences_cache.write_tags(key, raw)
    }

    private fun persist_cached_signatures(decrypted: List<DecryptedSignature>) {
        val key = cache_account_key() ?: return
        val raw = runCatching {
            cached_preferences_json.encodeToString(
                CachedSignatures.serializer(),
                CachedSignatures(_signature_multi.value, decrypted),
            )
        }.getOrNull() ?: return
        preferences_cache.write_signatures(key, raw)
    }

    private fun apply_saved_default_signature(content: String) {
        val target_id = default_signature_id ?: return
        val updated = apply_default_signature_content(
            current = _signatures.value,
            target_id = target_id,
            content = content,
            default_name = context.getString(org.astermail.android.R.string.default_signature_name),
            is_html = default_signature_is_html,
        )
        _signatures.value = updated
        persist_cached_signatures(updated)
    }

    fun ensure_signatures_hydrated(): Boolean {
        if (_signatures.value.isNotEmpty()) return true
        return hydrate_cached_signatures()
    }

    fun load_signature() {
        ensure_signatures_hydrated()
        val known = _signatures.value.associateBy { it.id }
        viewModelScope.launch {
            try {
                val list = signatures_api.list_signatures()
                val decrypted = list.signatures.map { sig ->
                    val name = open_tracked(archive_kind_signature, sig.id, "name", sig.encrypted_name, sig.name_nonce) {
                        runCatching { decrypt_signature_field(sig.encrypted_name, sig.name_nonce) }.getOrNull()
                    } ?: known[sig.id]?.name.orEmpty()
                    val content = open_tracked(
                        archive_kind_signature,
                        sig.id,
                        "content",
                        sig.encrypted_content,
                        sig.content_nonce,
                    ) {
                        runCatching { decrypt_signature_field(sig.encrypted_content, sig.content_nonce) }.getOrNull()
                    } ?: known[sig.id]?.content.orEmpty()
                    DecryptedSignature(
                        id = sig.id,
                        name = name,
                        content = content,
                        is_default = sig.is_default,
                        is_html = sig.is_html,
                        alias_id = sig.alias_id,
                        placement = sig.placement,
                        address_ids = sig.address_ids ?: listOfNotNull(sig.alias_id),
                    )
                }
                _signature_multi.value = list.supports_address_lists
                apply_signature_defaults(decrypted)
                persist_cached_signatures(decrypted)
                _signature_loaded.value = true
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _signature_loaded.value = true
            }
        }
    }

    fun signature_for(key: String?, ghost: Boolean): DecryptedSignature? =
        pick_signature(_signatures.value, key, ghost)

    fun address_has_signature(address_id: String): Boolean =
        _signature_multi.value && _signatures.value.any { it.has_address(address_id) }

    suspend fun fit_signature_for_save(content: String): String? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            fit_signature_content(content, BitmapSignatureImageEncoder)
        }

    private fun report_signature_too_large() {
        _state.value = _state.value.copy(
            save_status = SaveStatus.ERROR,
            error = context.getString(R.string.signature_too_large),
        )
    }

    fun create_signature(
        name: String,
        content: String,
        is_default: Boolean,
        is_html: Boolean,
        alias_id: String?,
        placement: Int?,
        address_ids: List<String>? = null,
        on_result: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            var saved = false
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING)
            try {
                if (!signature_fits(content)) {
                    report_signature_too_large()
                    return@launch
                }
                val name_enc = encrypt_signature_field(name)
                val content_enc = encrypt_signature_field(content)
                signatures_api.create_signature(
                    org.astermail.android.api.signatures.CreateSignatureRequest(
                        encrypted_name = name_enc.ciphertext_b64,
                        name_nonce = name_enc.nonce_b64,
                        encrypted_content = content_enc.ciphertext_b64,
                        content_nonce = content_enc.nonce_b64,
                        is_default = is_default,
                        is_html = is_html,
                        alias_id = alias_id,
                        placement = placement,
                        address_ids = address_ids,
                    ),
                )
                saved = true
                _state.value = _state.value.copy(save_status = SaveStatus.SAVED)
                load_signature()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    error = user_facing_error(t),
                )
            } finally {
                on_result(saved)
            }
        }
    }

    fun update_signature(
        id: String,
        name: String?,
        content: String?,
        is_html: Boolean?,
        alias_id: String?,
        placement: Int?,
        clear_alias: Boolean = false,
        address_ids: List<String>? = null,
        make_default: Boolean = false,
        on_result: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            var saved = false
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING)
            try {
                if (content != null && !signature_fits(content)) {
                    report_signature_too_large()
                    return@launch
                }
                if (!release_signature_overwrite(id, name, content)) {
                    report_signature_locked()
                    return@launch
                }
                val name_enc = name?.let { encrypt_signature_field(it) }
                val content_enc = content?.let { encrypt_signature_field(it) }
                signatures_api.update_signature(
                    id,
                    org.astermail.android.api.signatures.UpdateSignatureRequest(
                        encrypted_name = name_enc?.ciphertext_b64,
                        name_nonce = name_enc?.nonce_b64,
                        encrypted_content = content_enc?.ciphertext_b64,
                        content_nonce = content_enc?.nonce_b64,
                        is_html = is_html,
                        alias_id = org.astermail.android.api.signatures.signature_alias_field(alias_id, clear_alias),
                        placement = org.astermail.android.api.signatures.signature_placement_field(placement, placement == null),
                        address_ids = address_ids,
                        is_default = true.takeIf { make_default && _signature_multi.value },
                    ),
                )
                if (make_default && !_signature_multi.value) {
                    signatures_api.set_default_signature(id)
                }
                saved = true
                _state.value = _state.value.copy(save_status = SaveStatus.SAVED)
                load_signature()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    error = user_facing_error(t),
                )
                if (address_ids != null) load_signature()
            } finally {
                on_result(saved)
            }
        }
    }

    fun delete_signature(id: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING)
            try {
                signatures_api.delete_signature(id)
                _state.value = _state.value.copy(save_status = SaveStatus.SAVED)
                load_signature()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun set_default_signature(id: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING)
            try {
                signatures_api.set_default_signature(id)
                _state.value = _state.value.copy(save_status = SaveStatus.SAVED)
                load_signature()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun save_signature(content: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(save_status = SaveStatus.SAVING)
            try {
                val existing_id = default_signature_id
                if (existing_id != null) {
                    if (!release_signature_overwrite(existing_id, null, content)) {
                        report_signature_locked()
                        return@launch
                    }
                    val enc = encrypt_signature_field(content)
                    signatures_api.update_signature(
                        existing_id,
                        org.astermail.android.api.signatures.UpdateSignatureRequest(
                            encrypted_content = enc.ciphertext_b64,
                            content_nonce = enc.nonce_b64,
                        ),
                    )
                } else {
                    val name_enc = encrypt_signature_field(context.getString(org.astermail.android.R.string.default_signature_name))
                    val content_enc = encrypt_signature_field(content)
                    val created = signatures_api.create_signature(
                        org.astermail.android.api.signatures.CreateSignatureRequest(
                            encrypted_name = name_enc.ciphertext_b64,
                            name_nonce = name_enc.nonce_b64,
                            encrypted_content = content_enc.ciphertext_b64,
                            content_nonce = content_enc.nonce_b64,
                            is_default = true,
                            is_html = false,
                        ),
                    )
                    default_signature_id = created.id
                }
                _signature_text.value = content
                apply_saved_default_signature(content)
                _state.value = _state.value.copy(save_status = SaveStatus.SAVED)
                load_signature()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    save_status = SaveStatus.ERROR,
                    error = user_facing_error(t),
                )
            }
        }
    }

    private fun decrypt_signature_field(
        ciphertext_b64: String,
        nonce_b64: String,
        on_constant: () -> Unit = {},
    ): String {
        if (ciphertext_b64.isBlank() || nonce_b64.isBlank()) return ""
        val ciphertext = android.util.Base64.decode(ciphertext_b64, android.util.Base64.DEFAULT)
        val nonce = android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT)
        val opened = open_with_storage_keys(ciphertext, nonce, on_constant)
            ?: throw IllegalStateException("signature decryption failed")
        return String(opened, Charsets.UTF_8)
    }

    private suspend fun encrypt_signature_field(plaintext: String): EncryptedField {
        val data = plaintext.toByteArray(Charsets.UTF_8)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = derive_encryption_key()
        try {
            val ct = AesGcm.encrypt(key, nonce, data)
            data.fill(0)
            return EncryptedField(
                ciphertext_b64 = android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP),
                nonce_b64 = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP),
            )
        } finally {
            key.fill(0)
        }
    }

    private fun vault_fully_loaded(): Boolean =
        session_key_store.account_keys_ready() && has_data_kek()

    private fun has_data_kek(): Boolean {
        val key = session_key_store.get_data_kek() ?: return false
        key.fill(0)
        return true
    }

    private fun release_overwrite(kind: String, encrypted_b64: String, nonce_b64: String, baseline: String = ""): Boolean {
        if (!vault_fully_loaded()) return false
        return preferences_cache.archive_unreadable(cache_account_key(), kind, "$encrypted_b64.$nonce_b64", baseline = baseline)
    }

    private fun encode_archive_baseline(prefs: UserPreferences): String =
        android.util.Base64.encodeToString(
            prefs_json.encodeToString(UserPreferences.serializer(), prefs).toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP,
        )

    private fun decode_archive_baseline(blob: ArchivedBlob): UserPreferences? {
        val encoded = blob.baseline.ifBlank { blob.target }
        if (encoded.isBlank()) return null
        return runCatching {
            val raw = String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT), Charsets.UTF_8)
            prefs_json.decodeFromString(UserPreferences.serializer(), raw)
        }.getOrNull()
    }

    private suspend fun restore_archived_settings(
        identity_key: String,
        current: UserPreferences,
        loaded_enc: String,
        loaded_nonce: String,
    ): UserPreferences {
        if (!vault_fully_loaded()) return current
        val account = cache_account_key() ?: return current
        restore_opened_field_archives(account, identity_key)
        val opened = withContext(default_dispatcher) {
            preferences_cache.list_archived(account, archive_kind_preferences).mapNotNull { blob ->
                open_archived_preferences(blob.payload, identity_key)?.let { blob to it }
            }
        }
        if (opened.isEmpty()) return current
        if (preferences_constant_sealed) return current
        val newest = opened.maxWith(compareBy<Pair<ArchivedBlob, UserPreferences>>({ it.first.archived_ms }, { it.first.key }))
        val baseline = decode_archive_baseline(newest.first) ?: UserPreferences()
        val restored = rebase_preferences_changes(prefs_json, newest.second, baseline, current)
        try {
            if (restored != current) {
                val server = preferences_api.get_versioned_encrypted_preferences() ?: return current
                val version = server.preferences_version ?: return current
                if (server.encrypted_preferences != loaded_enc || server.preferences_nonce != loaded_nonce) return current
                val payload = encode_preferences_preserving_unknown(prefs_json, restored, last_preferences_raw_json)
                val record = PreferenceRecord(session_key_store)
                val sealed = encrypt_preferences_payload(payload, identity_key, record, null)
                record.require_legacy()
                val result = preferences_api.save_encrypted_preferences_if_version(
                    SaveVersionedPreferencesRequest(
                        encrypted_preferences = sealed.encrypted_preferences,
                        preferences_nonce = sealed.preferences_nonce,
                        expected_version = version,
                    ),
                )
                if (result != PreferencesSaveResult.SAVED) return current
                last_preferences_raw_json = payload
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            return current
        }
        opened.forEach { preferences_cache.drop_archived(it.first.key) }
        return restored
    }

    private fun open_archived_preferences(payload: String, identity_key: String): UserPreferences? {
        val parts = payload.split('.')
        if (parts.size != 2) return null
        return runCatching {
            val ciphertext = android.util.Base64.decode(parts[0], android.util.Base64.DEFAULT)
            val nonce = android.util.Base64.decode(parts[1], android.util.Base64.DEFAULT)
            var opened_under_constant = false
            open_preferences(ciphertext, nonce, identity_key) { opened_under_constant = true }
                ?.takeUnless { opened_under_constant }
                ?.let { plaintext ->
                    merge_decrypted_preferences(prefs_json, String(plaintext, Charsets.UTF_8), null)
                }
        }.getOrNull()
    }

    private fun open_field_payload(kind: String, payload: String, identity_key: String, identity_keys: List<String>): String? {
        val parts = payload.split('.')
        if (parts.size != 2) return null
        var opened_under_constant = false
        val mark_constant = { opened_under_constant = true }
        val secret_keys = identity_keys.filter { org.astermail.android.mail.is_secret_identity_key(it) }
        val opened = runCatching {
            when (kind) {
                archive_kind_tag -> decrypt_tag_field_with_fallback(parts[0], parts[1], secret_keys, mark_constant)
                archive_kind_label -> decrypt_label_field_with_fallback(parts[0], parts[1], secret_keys, mark_constant)
                archive_kind_recovery_email -> open_recovery_email_noting(parts[0], parts[1], identity_key)
                else -> decrypt_signature_field(parts[0], parts[1], mark_constant)
            }
        }.getOrNull()
        return opened.takeUnless { opened_under_constant }
    }

    private suspend fun restore_opened_field_archives(account: String, identity_key: String) {
        val identity_keys = listOf(identity_key) + session_key_store.get_previous_keys().orEmpty()
        for (kind in field_archive_kinds) {
            val opened = withContext(default_dispatcher) {
                preferences_cache.list_archived(account, kind).mapNotNull { blob ->
                    open_field_payload(kind, blob.payload, identity_key, identity_keys)?.let { blob to it }
                }
            }
            if (opened.isEmpty()) continue
            try {
                if (restore_field_kind(kind, opened, identity_key, identity_keys)) reload_field_kind(kind)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private suspend fun current_archive_fields(kind: String): Map<String, Pair<String?, String?>> = when (kind) {
        archive_kind_tag -> tags_api.list_tags(include_counts = false).tags.flatMap { tag ->
            listOf(
                "${tag.id}:name" to (tag.encrypted_name to tag.name_nonce),
                "${tag.id}:color" to (tag.encrypted_color to tag.color_nonce),
                "${tag.id}:icon" to (tag.encrypted_icon to tag.icon_nonce),
            )
        }.toMap()
        archive_kind_label -> labels_api.list_labels(include_counts = false).labels.flatMap { label ->
            listOf(
                "${label.id}:name" to (label.encrypted_name to label.name_nonce),
                "${label.id}:color" to (label.encrypted_color to label.color_nonce),
                "${label.id}:icon" to (label.encrypted_icon to label.icon_nonce),
            )
        }.toMap()
        archive_kind_signature -> signatures_api.list_signatures().signatures.flatMap { sig ->
            listOf(
                "${sig.id}:name" to (sig.encrypted_name to sig.name_nonce),
                "${sig.id}:content" to (sig.encrypted_content to sig.content_nonce),
            )
        }.toMap()
        archive_kind_recovery_email -> recovery_email_api.get_state().let { state ->
            mapOf("" to (state.encrypted_email to state.email_nonce))
        }
        else -> emptyMap()
    }

    private fun archived_field_state(
        kind: String,
        encrypted: String?,
        nonce: String?,
        identity_key: String,
        identity_keys: List<String>,
    ): ArchivedFieldState {
        if (encrypted.isNullOrBlank() || nonce.isNullOrBlank()) return ArchivedFieldState.MISSING
        val opened = open_field_payload(kind, "$encrypted.$nonce", identity_key, identity_keys)
            ?: return ArchivedFieldState.UNREADABLE
        return if (opened.isBlank()) ArchivedFieldState.MISSING else ArchivedFieldState.PRESENT
    }

    private suspend fun restore_field_kind(
        kind: String,
        opened: List<Pair<ArchivedBlob, String>>,
        identity_key: String,
        identity_keys: List<String>,
    ): Boolean {
        val fields = current_archive_fields(kind)
        val states = HashMap<String, ArchivedFieldState>()
        val candidates = mutableListOf<Pair<ArchivedBlob, String>>()
        val newest_first = opened.sortedWith(
            compareByDescending<Pair<ArchivedBlob, String>> { it.first.archived_ms }.thenByDescending { it.first.key },
        )
        for ((blob, value) in newest_first) {
            val current = fields[blob.target] ?: continue
            val state = states.getOrPut(blob.target) {
                withContext(default_dispatcher) {
                    archived_field_state(kind, current.first, current.second, identity_key, identity_keys)
                }
            }
            when (state) {
                ArchivedFieldState.PRESENT -> preferences_cache.drop_archived(blob.key)
                ArchivedFieldState.UNREADABLE -> Unit
                ArchivedFieldState.MISSING -> {
                    if (value.isBlank() || blob.replaced_with_blank) {
                        preferences_cache.drop_archived(blob.key)
                    } else if (kind != archive_kind_recovery_email) {
                        candidates += blob to value
                    }
                }
            }
        }
        if (candidates.isEmpty()) return false
        val written = HashSet<String>()
        for (chunk in candidates.chunked(archive_write_chunk)) {
            val fresh = relist_archive_fields(kind) ?: break
            for ((blob, value) in chunk) {
                when {
                    blob.target in written -> preferences_cache.drop_archived(blob.key)
                    fresh[blob.target] != fields[blob.target] -> Unit
                    write_back_field(kind, blob.target, value, identity_key) -> {
                        preferences_cache.drop_archived(blob.key)
                        written += blob.target
                    }
                }
            }
        }
        return written.isNotEmpty()
    }

    private suspend fun relist_archive_fields(kind: String): Map<String, Pair<String?, String?>>? = try {
        current_archive_fields(kind)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        null
    }

    private suspend fun write_back_field(kind: String, target: String, value: String, identity_key: String): Boolean {
        val split = target.lastIndexOf(':')
        if (split <= 0) return false
        val id = target.substring(0, split)
        val field = target.substring(split + 1)
        return try {
            when (kind) {
                archive_kind_tag -> {
                    val sealed = withContext(default_dispatcher) {
                        encrypt_field_with_version(value, identity_key, TAG_VERSION_CURRENT)
                    }
                    val request = when (field) {
                        "name" -> UpdateTagRequest(encrypted_name = sealed.ciphertext_b64, name_nonce = sealed.nonce_b64)
                        "color" -> UpdateTagRequest(encrypted_color = sealed.ciphertext_b64, color_nonce = sealed.nonce_b64)
                        "icon" -> UpdateTagRequest(encrypted_icon = sealed.ciphertext_b64, icon_nonce = sealed.nonce_b64)
                        else -> return false
                    }
                    tags_api.update_tag(id, request)
                }
                archive_kind_label -> {
                    val sealed = withContext(default_dispatcher) {
                        encrypt_field_with_version(value, identity_key, FOLDER_VERSION_CURRENT)
                    }
                    val request = when (field) {
                        "name" -> UpdateLabelRequest(encrypted_name = sealed.ciphertext_b64, name_nonce = sealed.nonce_b64)
                        "color" -> UpdateLabelRequest(encrypted_color = sealed.ciphertext_b64, color_nonce = sealed.nonce_b64)
                        "icon" -> UpdateLabelRequest(encrypted_icon = sealed.ciphertext_b64, icon_nonce = sealed.nonce_b64)
                        else -> return false
                    }
                    labels_api.update_label(id, request)
                }
                archive_kind_signature -> {
                    val sealed = encrypt_signature_field(value)
                    val request = when (field) {
                        "name" -> org.astermail.android.api.signatures.UpdateSignatureRequest(encrypted_name = sealed.ciphertext_b64, name_nonce = sealed.nonce_b64)
                        "content" -> org.astermail.android.api.signatures.UpdateSignatureRequest(encrypted_content = sealed.ciphertext_b64, content_nonce = sealed.nonce_b64)
                        else -> return false
                    }
                    signatures_api.update_signature(id, request)
                }
                else -> return false
            }
            true
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false
        }
    }

    private fun reload_field_kind(kind: String) {
        when (kind) {
            archive_kind_tag -> load_tags()
            archive_kind_label -> load_labels(force = true)
            archive_kind_signature -> load_signature()
        }
    }

    private fun owned_address_keys_settled(): Boolean =
        runCatching { session_key_store.keys_settled() }.getOrDefault(true)

    private fun reload_after_keys_settle(attempt: Int, reload: () -> Unit): kotlinx.coroutines.Job? {
        val backoff = decrypt_settle_delays_ms.getOrNull(attempt) ?: return null
        val events = runCatching {
            kotlinx.coroutines.flow.combine(
                session_key_store.identity_key_events(),
                session_key_store.account_keys_ready_events(),
                session_key_store.key_material_events(),
            ) { identity, account, material -> identity + account + material }
        }.getOrNull() ?: return null
        return viewModelScope.launch {
            delay(backoff)
            while (!owned_address_keys_settled()) {
                try {
                    kotlinx.coroutines.withTimeoutOrNull(KEY_SETTLE_POLL_MS) {
                        events.first { owned_address_keys_settled() }
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    delay(KEY_SETTLE_POLL_MS)
                }
            }
            reload()
        }
    }

    private fun keys_still_arriving(): Boolean =
        runCatching {
            session_key_store.is_locked() ||
                session_key_store.account_key_load_pending() ||
                session_key_store.key_recovery_pending()
        }.getOrDefault(false)

    private fun watch_identity_key() {
        val events = runCatching { session_key_store.identity_key_events() }.getOrNull() ?: return
        var seen = runCatching { events.value }.getOrNull() ?: return
        viewModelScope.launch {
            try {
                events.collect { count ->
                    if (count != seen) {
                        seen = count
                        reload_locked_preferences()
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private fun reload_locked_preferences(): Boolean {
        if (!_state.value.preferences_locked) return false
        if (session_key_store.get_identity_key().isNullOrBlank()) return false
        load_preferences(force = true)
        return true
    }

    private fun watch_account_key_readiness() {
        val events = runCatching { session_key_store.account_keys_ready_events() }.getOrNull() ?: return
        var seen = runCatching { events.value }.getOrNull() ?: return
        viewModelScope.launch {
            try {
                events.collect { count ->
                    if (count != seen) {
                        seen = count
                        restore_after_key_load()
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private fun restore_after_key_load() {
        val running = load_preferences_job
        if (running?.isActive == true) {
            viewModelScope.launch {
                running.join()
                restore_after_key_load()
            }
            return
        }
        if (reload_locked_preferences()) return
        if (!prefs_load_succeeded || !account_uses_encrypted_prefs) return
        val account = cache_account_key() ?: return
        val pending = (listOf(archive_kind_preferences) + field_archive_kinds - archive_kind_recovery_email).any { kind ->
            preferences_cache.list_archived(account, kind).isNotEmpty()
        }
        if (pending) load_preferences(force = true)
    }

    private val unreadable_fields = ConcurrentHashMap<String, String>()

    private fun field_key(kind: String, id: String, field: String): String =
        "${cache_account_key().orEmpty()}$field_key_separator$kind:$id:$field"

    private fun open_tracked(
        kind: String,
        id: String,
        field: String,
        encrypted_b64: String,
        nonce_b64: String,
        open: () -> String?,
    ): String? {
        val opened = open()
        if (opened != null) {
            unreadable_fields.remove(field_key(kind, id, field))
        } else if (is_sealed_preferences_blob(encrypted_b64, nonce_b64)) {
            unreadable_fields[field_key(kind, id, field)] = "$encrypted_b64.$nonce_b64"
        }
        return opened
    }

    private fun track_skipped_field(
        kind: String,
        id: String,
        field: String,
        encrypted_b64: String?,
        nonce_b64: String?,
        open: (Pair<String, String>) -> String?,
    ) {
        if (encrypted_b64.isNullOrBlank() || nonce_b64.isNullOrBlank()) return
        try {
            open_tracked(kind, id, field, encrypted_b64, nonce_b64) { open(encrypted_b64 to nonce_b64) }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
        }
    }

    private fun release_field_overwrite(
        kind: String,
        id: String,
        field: String,
        replaced_with_blank: Boolean = false,
    ): Boolean {
        val key = field_key(kind, id, field)
        val payload = unreadable_fields[key] ?: return true
        if (!vault_fully_loaded()) return false
        val account = cache_account_key() ?: return false
        if (
            !preferences_cache.archive_unreadable(
                account,
                kind,
                payload,
                "$id:$field",
                replaced_with_blank = replaced_with_blank,
            )
        ) {
            return false
        }
        unreadable_fields.remove(key, payload)
        return true
    }

    private fun release_signature_overwrite(id: String, name: String?, content: String?): Boolean {
        if (name != null && !release_field_overwrite(archive_kind_signature, id, "name", name.isBlank())) return false
        if (content != null && !release_field_overwrite(archive_kind_signature, id, "content", content.isBlank())) return false
        return true
    }

    private fun report_signature_locked() {
        _state.value = _state.value.copy(
            save_status = SaveStatus.ERROR,
            error = context.getString(R.string.encrypted_edit_locked_retry),
        )
    }

    private fun report_locked_write() {
        _state.value = _state.value.copy(
            action_result = context.getString(R.string.encrypted_edit_locked_retry),
        )
    }

    fun report_preferences_locked() {
        _state.value = _state.value.copy(
            save_status = SaveStatus.ERROR,
            error = context.getString(R.string.preferences_locked_retry),
        )
    }

    private val _preference_save_failures = Channel<String>(Channel.BUFFERED)
    val preference_save_failures: Flow<String> = _preference_save_failures.receiveAsFlow()

    private val _storage_format_events = Channel<Boolean>(Channel.BUFFERED)
    val storage_format_events: Flow<Boolean> = _storage_format_events.receiveAsFlow()

    private fun report_preference_save_failure(message: String) {
        _preference_save_failures.trySend(message)
    }

    fun apply_learned_category_edit(edit: org.astermail.android.mail.LearnedCategoryEdit) {
        if (edit.is_empty()) return
        val base = _state.value.preferences
        if (!prefs_load_succeeded || base == null) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            report_preference_save_failure(context.getString(R.string.preferences_locked_retry))
            return
        }
        val next = org.astermail.android.mail.apply_learned_category_edit(base.learned_category_senders, edit)
        if (next == base.learned_category_senders) return
        save_preferences(base.copy(learned_category_senders = next))
    }

    fun keep_unsubscribe_sender(email: String) {
        val base = _state.value.preferences
        if (base == null) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            report_preference_save_failure(context.getString(R.string.preferences_locked_retry))
            return
        }
        if (org.astermail.android.ui.mail.is_sender_kept(base.kept_unsubscribe_senders, email)) return
        save_preferences(
            base.copy(
                kept_unsubscribe_senders = org.astermail.android.ui.mail.add_kept_sender(
                    base.kept_unsubscribe_senders,
                    email,
                ),
            ),
        )
    }

    fun set_learn_from_category_moves(enabled: Boolean) {
        if (!prefs_load_succeeded) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            return
        }
        val base = _state.value.preferences ?: UserPreferences()
        if (base.learn_from_category_moves == enabled) return
        save_preferences(base.copy(learn_from_category_moves = enabled))
    }

    fun forget_learned_category_senders() {
        if (!prefs_load_succeeded) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            return
        }
        val base = _state.value.preferences ?: UserPreferences()
        if (base.learned_category_senders.isEmpty()) return
        save_preferences(base.copy(learned_category_senders = emptyList()))
    }

    fun save_preferences(prefs: UserPreferences) {
        val load_confirmed = prefs_load_succeeded
        if (!load_confirmed && !account_uses_encrypted_prefs) {
            _state.value = _state.value.copy(
                save_status = SaveStatus.ERROR,
                error = context.getString(R.string.preferences_locked_retry),
            )
            report_preference_save_failure(context.getString(R.string.preferences_locked_retry))
            return
        }
        load_preferences_job?.cancel()
        save_preferences_job?.cancel()
        val baseline = last_synced_preferences
        val edit_reference = baseline ?: (pending_edit_baseline ?: _state.value.preferences).also {
            pending_edit_baseline = it
        }
        failed_preferences_save = null
        _state.value = _state.value.copy(preferences = prefs, save_status = SaveStatus.SAVING)
        if (load_confirmed) {
            persist_cached_preferences(prefs)
            apply_low_network_preference(prefs)
        }
        val record = PreferenceRecord(session_key_store)
        save_preferences_job = viewModelScope.launch {
            try {
                val identity_key = await_identity_key()
                record.check_session()
                if (!identity_key.isNullOrBlank()) {
                    var sealing_key: String = identity_key
                    var to_save = prefs
                    val fresh = preferences_api.get_encrypted_preferences()
                    val fresh_enc = fresh.encrypted_preferences
                    val fresh_nonce = fresh.preferences_nonce
                    val revision = record.revision(fresh_enc, fresh.preferences_version)
                    check(revision == null || !fresh_nonce.isNullOrBlank())
                    if (!load_confirmed && (fresh_enc.isNullOrBlank() || fresh_nonce.isNullOrBlank())) {
                        refuse_unconfirmed_preferences_save(prefs)
                        return@launch
                    }
                    if (!fresh_enc.isNullOrBlank() && !fresh_nonce.isNullOrBlank()) {
                        var server_prefs = decrypt_preferences_after_key_load(fresh_enc, fresh_nonce, identity_key, baseline, record, revision)
                        if (server_prefs == null && auth_repository.try_refresh_vault_keys()) {
                            val refreshed_key = await_identity_key()
                            record.check_session()
                            if (!refreshed_key.isNullOrBlank()) {
                                sealing_key = refreshed_key
                                server_prefs = decrypt_preferences_after_key_load(fresh_enc, fresh_nonce, refreshed_key, baseline, record, revision)
                            }
                        }
                        check(revision == null || server_prefs != null)
                        if (server_prefs != null && preferences_constant_sealed) {
                            to_save = rebase_preferences_changes(prefs_json, UserPreferences(), edit_reference ?: server_prefs, prefs)
                        } else if (server_prefs != null) {
                            to_save = rebase_preferences_changes(prefs_json, server_prefs, edit_reference, prefs)
                        } else if (!load_confirmed) {
                            refuse_unconfirmed_preferences_save(prefs)
                            return@launch
                        } else if (is_sealed_preferences_blob(fresh_enc, fresh_nonce)) {
                            val archived_baseline = encode_archive_baseline(edit_reference ?: UserPreferences())
                            if (!release_overwrite(archive_kind_preferences, fresh_enc, fresh_nonce, archived_baseline)) {
                                throw IllegalStateException("preferences not readable")
                            }
                        }
                    }
                    val unknown_source = if (preferences_constant_sealed) null else last_preferences_raw_json
                    val payload = encode_preferences_preserving_unknown(prefs_json, to_save, unknown_source)
                    val sealed = encrypt_preferences_payload(payload, sealing_key, record, revision)
                    val expected = fresh.preferences_version
                    if (revision == null) record.require_legacy() else record.check_session()
                    if (expected == null) {
                        preferences_api.save_encrypted_preferences(sealed)
                    } else {
                        val result = preferences_api.save_encrypted_preferences_if_version(
                            SaveVersionedPreferencesRequest(sealed.encrypted_preferences, sealed.preferences_nonce, expected),
                        )
                        check(result == PreferencesSaveResult.SAVED)
                        if (revision != null) {
                            record.accept(java.util.Base64.getDecoder().decode(sealed.encrypted_preferences), revision + 1)
                        }
                    }
                    record.check_session()
                    preferences_constant_sealed = false
                    last_preferences_raw_json = payload
                    last_synced_preferences = to_save
                    prefs_load_succeeded = true
                    pending_edit_baseline = null
                    persist_cached_preferences(to_save)
                    apply_low_network_preference(to_save)
                    mirror_synced_preferences(to_save)
                    _state.value = _state.value.copy(
                        preferences = to_save,
                        preferences_authoritative = true,
                        preferences_locked = false,
                        save_status = SaveStatus.SAVED,
                    )
                } else if (account_uses_encrypted_prefs) {
                    failed_preferences_save = prefs
                    if (baseline != null) {
                        persist_cached_preferences(baseline)
                        mirror_synced_preferences(baseline)
                    }
                    _state.value = _state.value.copy(
                        preferences = baseline ?: _state.value.preferences,
                        save_status = SaveStatus.ERROR,
                        error = context.getString(R.string.preferences_locked_retry),
                    )
                    report_preference_save_failure(context.getString(R.string.preferences_locked_retry))
                    return@launch
                } else {
                    val raw = last_preferences_raw_json ?: refetch_preferences_raw()
                    record.require_legacy()
                    if (raw != null) {
                        val payload = encode_preferences_preserving_unknown(prefs_json, prefs, raw)
                        preferences_api.save_preferences_raw(payload)
                        last_preferences_raw_json = payload
                    } else {
                        preferences_api.save_preferences(prefs)
                    }
                    record.check_session()
                    last_synced_preferences = prefs
                    pending_edit_baseline = null
                    persist_cached_preferences(prefs)
                    mirror_synced_preferences(prefs)
                    _state.value = _state.value.copy(
                        preferences_authoritative = true,
                        save_status = SaveStatus.SAVED,
                    )
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (!record.current()) return@launch
                failed_preferences_save = prefs
                if (baseline != null) {
                    persist_cached_preferences(baseline)
                    mirror_synced_preferences(baseline)
                }
                val message = user_facing_error(t)
                _state.value = _state.value.copy(
                    preferences = baseline ?: _state.value.preferences,
                    save_status = SaveStatus.ERROR,
                    error = message,
                )
                report_preference_save_failure(message)
            }
        }
    }

    private fun refuse_unconfirmed_preferences_save(pending: UserPreferences) {
        failed_preferences_save = pending
        _state.value = _state.value.copy(
            save_status = SaveStatus.ERROR,
            preferences_locked = true,
            error = context.getString(R.string.preferences_locked_retry),
        )
        report_preference_save_failure(context.getString(R.string.preferences_locked_retry))
    }

    fun retry_preferences_save() {
        val pending = failed_preferences_save ?: _state.value.preferences ?: return
        save_preferences(pending)
    }

    suspend fun password_check_available(): Boolean = session_key_store.get_passphrase() != null

    suspend fun verify_password(password: String): Boolean {
        val entered = password.toByteArray(Charsets.UTF_8)
        val stored = session_key_store.get_passphrase() ?: return false
        val match = constant_time_equals(entered, stored)
        entered.fill(0)
        return match
    }

    private fun constant_time_equals(a: ByteArray, b: ByteArray): Boolean {
        var diff = a.size xor b.size
        val span = maxOf(a.size, b.size)
        for (i in 0 until span) {
            val left = if (i < a.size) a[i].toInt() else 0
            val right = if (i < b.size) b[i].toInt() else 0
            diff = diff or (left xor right)
        }
        return diff == 0
    }

    fun update_sidebar_state(key: String, value: Boolean) {
        val current = _state.value.preferences ?: return
        val updated = when (key) {
            "sidebar_more_collapsed" -> current.copy(sidebar_more_collapsed = value)
            "sidebar_folders_collapsed" -> current.copy(sidebar_folders_collapsed = value)
            "sidebar_labels_collapsed" -> current.copy(sidebar_labels_collapsed = value)
            "sidebar_aliases_collapsed" -> current.copy(sidebar_aliases_collapsed = value)
            "sidebar_categories_collapsed" -> current.copy(sidebar_categories_collapsed = value)
            "sidebar_folders_show_all" -> current.copy(sidebar_folders_show_all = value)
            "sidebar_aliases_show_all" -> current.copy(sidebar_aliases_show_all = value)
            "sidebar_label_unread_count" -> current.copy(sidebar_label_unread_count = value)
            else -> return
        }
        _state.value = _state.value.copy(preferences = updated)
        save_preferences(updated)
    }

    fun move_sidebar_section(id: String, direction: Int) {
        val current = _state.value.preferences ?: return
        val next_order = org.astermail.android.api.preferences.move_sidebar_section(
            current.sidebar_section_order,
            id,
            direction,
        )
        if (next_order == current.sidebar_section_order) return
        val updated = current.copy(sidebar_section_order = next_order)
        _state.value = _state.value.copy(preferences = updated)
        save_preferences(updated)
    }

    fun set_emoji_skin_tone(tone: String) {
        val current = _state.value.preferences ?: return
        val next = org.astermail.android.api.preferences.normalize_emoji_skin_tone(tone)
        if (next == current.emoji_skin_tone) return
        save_preferences(current.copy(emoji_skin_tone = next))
    }

    fun set_sidebar_item_hidden(id: String, hidden: Boolean) {
        val current = _state.value.preferences ?: return
        val next_hidden = org.astermail.android.api.preferences.set_sidebar_item_hidden(
            current.sidebar_hidden_items,
            id,
            hidden,
        )
        if (next_hidden == current.sidebar_hidden_items) return
        val updated = current.copy(sidebar_hidden_items = next_hidden)
        _state.value = _state.value.copy(preferences = updated)
        save_preferences(updated)
    }

    fun reset_sidebar_layout() {
        val current = _state.value.preferences ?: return
        val updated = current.copy(
            sidebar_section_order = org.astermail.android.api.preferences.reset_sidebar_section_order(current.sidebar_section_order),
            sidebar_hidden_items = org.astermail.android.api.preferences.reset_sidebar_hidden_items(current.sidebar_hidden_items),
        )
        if (updated == current) return
        _state.value = _state.value.copy(preferences = updated)
        save_preferences(updated)
    }

    fun load_ghost_aliases() {
        viewModelScope.launch {
            _state.value = _state.value.copy(is_loading = true, error = null)
            try {
                val response = ghost_alias_api.list_ghost_aliases()
                val readiness_before = capture_decrypt_readiness(session_key_store)
                val decrypted = response.aliases.map { with_ghost_alias_hash(decrypt_ghost_alias(it)) }
                val keys_pending = decrypted.any { it.decryption_failed } &&
                    classify_decrypt_failure(readiness_before, capture_decrypt_readiness(session_key_store)) ==
                    DecryptVerdict.pending
                prime_own_ghost_avatars(decrypted)
                remember_own_addresses(
                    org.astermail.android.mail.OwnAddressAvatarSource.GHOST,
                    own_addresses_to_remember(decrypted, keys_pending, { it.decryption_failed }, { it.address }),
                    decrypted.none { it.decryption_failed },
                )
                _state.value = _state.value.copy(
                    ghost_aliases = decrypted,
                    ghost_aliases_settled = true,
                    is_loading = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    ghost_aliases_settled = true,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun create_ghost_alias() {
        viewModelScope.launch {
            create_ghost_alias_now()
        }
    }

    sealed class GhostAliasResult {
        data class Success(val address: String) : GhostAliasResult()
        data class Failure(val message: String) : GhostAliasResult()
    }

    suspend fun create_ghost_alias_now(expires_in_days: Int = 30): GhostAliasResult {
        return try {
            val domain = GHOST_ALIAS_DOMAIN
            val local_part = generate_ghost_local_part()
            val (enc_local, local_nonce) = encrypt_alias_field(local_part)
            val addr_hash = compute_alias_address_hash(local_part, domain)
            val routing_hash = compute_routing_address_hash(local_part, domain)
            val response = ghost_alias_api.create_ghost_alias(
                CreateGhostAliasRequest(
                    encrypted_local_part = enc_local,
                    local_part_nonce = local_nonce,
                    alias_address_hash = addr_hash,
                    routing_address_hash = routing_hash,
                    domain = domain,
                    expires_in_days = expires_in_days,
                )
            )
            val new_alias = GhostAlias(
                id = response.id,
                encrypted_local_part = enc_local,
                local_part_nonce = local_nonce,
                alias_address_hash = addr_hash,
                routing_address_hash = routing_hash,
                domain = domain,
                expires_at = response.expires_at,
                created_at = java.time.Instant.now().toString(),
                decrypted_address = "$local_part@$domain",
            )
            _state.update { s -> s.copy(ghost_aliases = listOf(new_alias) + s.ghost_aliases) }
            GhostAliasResult.Success("$local_part@$domain")
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            val message = when (t) {
                is ApiError.RateLimited, is ApiError.PlanLimitExceeded ->
                    context.getString(R.string.ghost_alias_limit_reached)
                else -> org.astermail.android.localized_api_error(
                    context,
                    t,
                    context.getString(R.string.could_not_create_ghost_alias),
                )
            }
            GhostAliasResult.Failure(message)
        }
    }

    private fun generate_ghost_local_part(): String {
        val rng = java.security.SecureRandom()
        val first = GHOST_FIRST_WORDS[rng.nextInt(GHOST_FIRST_WORDS.size)]
        val second = GHOST_SECOND_WORDS[rng.nextInt(GHOST_SECOND_WORDS.size)]
        val token = (1..GHOST_TOKEN_LENGTH)
            .map { GHOST_TOKEN_ALPHABET[rng.nextInt(GHOST_TOKEN_ALPHABET.length)] }
            .joinToString("")
        return "$first.$second$token"
    }

    fun expire_ghost_alias(alias_id: String) {
        viewModelScope.launch { expire_ghost_alias_now(alias_id) }
    }

    fun extend_ghost_alias(alias_id: String) {
        viewModelScope.launch { extend_ghost_alias_now(alias_id) }
    }

    sealed class GhostExpireOutcome {
        data object Expired : GhostExpireOutcome()
        data class Cooldown(val message: String) : GhostExpireOutcome()
        data class Failed(val message: String) : GhostExpireOutcome()
    }

    suspend fun expire_ghost_alias_now(alias_id: String): GhostExpireOutcome {
        return try {
            ghost_alias_api.expire_ghost_alias(alias_id)
            load_ghost_aliases()
            GhostExpireOutcome.Expired
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            val message = org.astermail.android.localized_api_error(context, t, context.getString(R.string.ghost_action_failed))
            if (t is org.astermail.android.api.ApiError.ForbiddenError && t.code == "FORBIDDEN") {
                GhostExpireOutcome.Cooldown(message)
            } else {
                GhostExpireOutcome.Failed(message)
            }
        }
    }

    suspend fun extend_ghost_alias_now(alias_id: String): String? {
        return try {
            ghost_alias_api.extend_ghost_alias(alias_id)
            load_ghost_aliases()
            null
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            org.astermail.android.localized_api_error(context, t, context.getString(R.string.ghost_action_failed))
        }
    }

    fun load_api_keys() {
        viewModelScope.launch {
            _state.value = _state.value.copy(is_loading = true, error = null)
            try {
                val response = developer_api.list_api_keys()
                val decrypted = response.api_keys.map { key ->
                    val name = if (key.name_encrypted.isNotBlank() && key.name_nonce.isNotBlank()) {
                        try {
                            decrypt_alias_field(key.name_encrypted, key.name_nonce)
                        } catch (t: Throwable) {
                            if (t is kotlinx.coroutines.CancellationException) throw t
                            context.getString(R.string.api_key_default_name)
                        }
                    } else {
                        context.getString(R.string.api_key_default_name)
                    }
                    key.copy(decrypted_name = name)
                }
                _state.value = _state.value.copy(
                    api_keys = decrypted,
                    is_loading = false,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    is_loading = false,
                    error = user_facing_error(t),
                )
            }
        }
    }

    fun create_api_key(name: String) {
        if (_state.value.api_key_creating) return
        _state.update { s -> s.copy(api_key_creating = true) }
        viewModelScope.launch {
            try {
                developer_api.create_api_key(CreateApiKeyRequest(name = name))
                _state.update { s -> s.copy(api_key_creating = false) }
                load_api_keys()
            } catch (t: Throwable) {
                _state.update { s -> s.copy(api_key_creating = false) }
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { s -> s.copy(action_result = user_facing_error(t)) }
            }
        }
    }

    fun revoke_api_key(key_id: String) {
        viewModelScope.launch {
            try {
                developer_api.revoke_api_key(key_id)
                _state.update { s -> s.copy(api_keys = s.api_keys.filter { it.id != key_id }) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.value = _state.value.copy(
                    action_result = localized_api_error(context, t, context.getString(R.string.failed_revoke_api_key)),
                )
            }
        }
    }

    fun load_webhooks() {
        viewModelScope.launch {
            try {
                val response = developer_api.list_webhooks()
                val decrypted = withContext(default_dispatcher) {
                    response.webhooks.map { hook ->
                        val url = if (hook.url_encrypted.isNotBlank() && hook.url_nonce.isNotBlank()) {
                            try {
                                decrypt_alias_field(hook.url_encrypted, hook.url_nonce)
                            } catch (t: Throwable) {
                                if (t is kotlinx.coroutines.CancellationException) throw t
                                ""
                            }
                        } else {
                            ""
                        }
                        hook.copy(decrypted_url = url)
                    }
                }
                _state.value = _state.value.copy(webhooks = decrypted)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    fun get_access_token(): String? = token_store.access_token

    fun refresh_access_token_blocking(failed_access_token: String): String? {
        val stored = token_store.access_token
        if (!stored.isNullOrEmpty() && stored != failed_access_token) return stored
        return try {
            kotlinx.coroutines.runBlocking {
                when (auth_repository.refresh_session()) {
                    org.astermail.android.api.auth.RefreshOutcome.Success ->
                        token_store.access_token?.takeIf { it != failed_access_token }
                    else -> null
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    private fun decrypt_tag(tag: TagItem): TagItem {
        val identity_key = session_key_store.get_identity_key()
            ?: return org.astermail.android.labels.tag_after_decryption(tag) { _, _ -> null }
        val all_keys = buildList {
            add(identity_key)
            session_key_store.get_previous_keys()?.forEach { add(it) }
        }
        val opened = org.astermail.android.labels.tag_after_decryption(tag) { ciphertext, nonce ->
            val field = when {
                ciphertext == tag.encrypted_name && nonce == tag.name_nonce -> "name"
                ciphertext == tag.encrypted_color && nonce == tag.color_nonce -> "color"
                else -> "icon"
            }
            open_tracked(archive_kind_tag, tag.id, field, ciphertext, nonce) {
                decrypt_tag_field_with_fallback(ciphertext, nonce, all_keys)
            }
        }
        if (opened.decryption_failed) {
            track_skipped_field(archive_kind_tag, tag.id, "color", tag.encrypted_color, tag.color_nonce) {
                decrypt_tag_field_with_fallback(it.first, it.second, all_keys)
            }
            track_skipped_field(archive_kind_tag, tag.id, "icon", tag.encrypted_icon, tag.icon_nonce) {
                decrypt_tag_field_with_fallback(it.first, it.second, all_keys)
            }
        }
        return opened
    }

    private fun decrypt_tag_field_with_fallback(
        ciphertext_b64: String,
        nonce_b64: String,
        identity_keys: List<String>,
        on_constant: () -> Unit = {},
    ): String? {
        val ciphertext = android.util.Base64.decode(ciphertext_b64, android.util.Base64.DEFAULT)
        val nonce = android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT)
        for (key in org.astermail.android.mail.readable_identity_keys(identity_keys, session_key_store.public_constants_retired())) {
            try {
                val derived = derive_field_key(key, TAG_VERSION_CURRENT)
                try {
                    val result = aes_gcm_decrypt(ciphertext, derived, nonce)
                    return String(result, Charsets.UTF_8)
                } finally {
                    derived.fill(0)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
        val opened_legacy = StorageWriteKey.open_with_decrypt_keks(
            session_key_store.get_decrypt_keks(),
            session_key_store.public_constants_retired(),
            on_constant = {
                session_key_store.note_public_constant_use()
                on_constant()
            },
        ) { key ->
            runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull()
        }
        if (opened_legacy != null) return String(opened_legacy, Charsets.UTF_8)
        return null
    }

    private fun decrypt_label_field_with_fallback(
        ciphertext_b64: String,
        nonce_b64: String,
        identity_keys: List<String>,
        on_constant: () -> Unit = {},
    ): String? {
        val ciphertext = android.util.Base64.decode(ciphertext_b64, android.util.Base64.DEFAULT)
        val nonce = android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT)
        for (key in org.astermail.android.mail.readable_identity_keys(identity_keys, session_key_store.public_constants_retired())) {
            for (version in FOLDER_VERSIONS) {
                try {
                    val derived = derive_field_key(key, version)
                    try {
                        val result = aes_gcm_decrypt(ciphertext, derived, nonce)
                        return String(result, Charsets.UTF_8)
                    } finally {
                        derived.fill(0)
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                }
            }
        }
        val opened_legacy = StorageWriteKey.open_with_decrypt_keks(
            session_key_store.get_decrypt_keks(),
            session_key_store.public_constants_retired(),
            on_constant = {
                session_key_store.note_public_constant_use()
                on_constant()
            },
        ) { key ->
            runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull()
        }
        if (opened_legacy != null) return String(opened_legacy, Charsets.UTF_8)
        return null
    }

    private fun decrypt_label(label: LabelItem): LabelItem {
        val identity_key = session_key_store.get_identity_key()
            ?: return org.astermail.android.labels.label_after_decryption(label) { _, _ -> null }
        val all_keys = buildList {
            add(identity_key)
            session_key_store.get_previous_keys()?.forEach { add(it) }
        }
        val opened = org.astermail.android.labels.label_after_decryption(label) { ciphertext, nonce ->
            val field = when {
                ciphertext == label.encrypted_name && nonce == label.name_nonce -> "name"
                ciphertext == label.encrypted_color && nonce == label.color_nonce -> "color"
                else -> "icon"
            }
            open_tracked(archive_kind_label, label.id, field, ciphertext, nonce) {
                decrypt_label_field_with_fallback(ciphertext, nonce, all_keys)
            }
        }
        if (opened.decryption_failed) {
            track_skipped_field(archive_kind_label, label.id, "color", label.encrypted_color, label.color_nonce) {
                decrypt_label_field_with_fallback(it.first, it.second, all_keys)
            }
            track_skipped_field(archive_kind_label, label.id, "icon", label.encrypted_icon, label.icon_nonce) {
                decrypt_label_field_with_fallback(it.first, it.second, all_keys)
            }
        }
        return opened
    }

    private fun decrypt_tag_field(
        ciphertext_b64: String,
        nonce_b64: String,
        identity_key: String,
    ): String = decrypt_field_with_versions(ciphertext_b64, nonce_b64, identity_key, TAG_VERSIONS)

    private fun decrypt_field_with_versions(
        ciphertext_b64: String,
        nonce_b64: String,
        identity_key: String,
        versions: List<String>,
    ): String {
        val ciphertext = android.util.Base64.decode(ciphertext_b64, android.util.Base64.DEFAULT)
        val nonce = android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT)
        for (version in versions) {
            try {
                val key = derive_field_key(identity_key, version)
                try {
                    val result = aes_gcm_decrypt(ciphertext, key, nonce)
                    return String(result, Charsets.UTF_8)
                } finally {
                    key.fill(0)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
        throw IllegalStateException("field decryption failed")
    }

    private fun encrypt_field_with_version(
        plaintext: String,
        identity_key: String,
        version: String,
    ): EncryptedField {
        val data = plaintext.toByteArray(Charsets.UTF_8)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = derive_field_key(identity_key, version)
        try {
            val ct = AesGcm.encrypt(key, nonce, data)
            data.fill(0)
            return EncryptedField(
                ciphertext_b64 = android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP),
                nonce_b64 = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP),
            )
        } finally {
            key.fill(0)
        }
    }

    private fun derive_field_key(identity_key: String, version: String): ByteArray {
        val material = (identity_key + version).toByteArray(Charsets.UTF_8)
        val key = MessageDigest.getInstance("SHA-256").digest(material)
        material.fill(0)
        return key
    }

    private fun generate_token_b64(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    private data class EncryptedField(val ciphertext_b64: String, val nonce_b64: String)

    private fun decrypt_directory(dir: AliasDirectory): AliasDirectory {
        val enc = dir.encrypted_label
        val nonce = dir.label_nonce
        if (enc.isNullOrBlank() || nonce.isNullOrBlank()) return dir
        return try {
            val label = decrypt_alias_field(enc, nonce)
            dir.copy(decrypted_label = label)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            dir
        }
    }

    private fun prime_own_alias_avatars(aliases: List<AliasInfo>) {
        prime_own_address_avatars(
            org.astermail.android.mail.OwnAddressAvatarSource.ALIAS,
            aliases
                .filterNot { it.decryption_failed }
                .map { OwnAddressRow(it.address, it.profile_picture, it.is_enabled) },
        )
    }

    private fun prime_own_ghost_avatars(aliases: List<org.astermail.android.api.ghost.GhostAlias>) {
        prime_own_address_avatars(
            org.astermail.android.mail.OwnAddressAvatarSource.GHOST,
            aliases
                .filterNot { it.decryption_failed }
                .map { OwnAddressRow(it.address, null, it.is_enabled) },
        )
    }

    private fun prime_own_domain_address_avatars(addresses: List<CustomDomainAddressInfo>) {
        prime_own_address_avatars(
            org.astermail.android.mail.OwnAddressAvatarSource.DOMAIN_ADDRESS,
            addresses
                .filterNot { it.decryption_failed }
                .map { OwnAddressRow(it.address, it.profile_picture, it.is_enabled) },
        )
    }

    private fun prime_own_address_avatars(
        source: org.astermail.android.mail.OwnAddressAvatarSource,
        addresses: List<OwnAddressRow>,
    ) {
        val account = account_store.get_current()
        val account_picture = account?.profile_picture?.takeIf { it.isNotBlank() }
        val account_color = account?.profile_color?.takeIf { it.isNotBlank() }
        val resolver = org.astermail.android.mail.AsterProfileResolverHolder.shared
        val published = mutableListOf<Pair<String, String?>>()
        val usable = mutableListOf<OwnAddressRow>()
        for (row in addresses) {
            val address = row.address
            val local_part = address.substringBefore('@', "")
            if (local_part.isBlank() || !address.contains('@')) continue
            val resolved_picture = row.picture?.takeIf { it.isNotBlank() } ?: account_picture
            published.add(address to resolved_picture)
            usable.add(row)
            resolver?.prime(
                email = address,
                display_name = null,
                profile_picture = resolved_picture,
                profile_color = account_color,
            )
        }
        org.astermail.android.mail.OwnAddressAvatars.publish(source, published)
        org.astermail.android.security.SenderTrustStore.set_own_addresses(
            "account_email",
            listOfNotNull(account?.email),
        )
        org.astermail.android.security.SenderTrustStore.set_own_addresses(source.name, published.map { it.first })
        publish_own_address_entries(source.name, own_address_entry_targets(usable))
    }

    private fun remember_own_addresses(
        source: org.astermail.android.mail.OwnAddressAvatarSource,
        addresses: List<String>?,
        is_complete: Boolean,
    ) {
        if (addresses == null) return
        val directory = address_directory_provider?.get() ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                directory.remember_own_addresses(source.name, addresses, is_complete)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            }
        }
    }

    private fun publish_own_address_entries(source: String, addresses: List<String>) {
        val directory = address_directory_provider?.get() ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                directory.publish_own_addresses(source, addresses)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
            }
        }
    }

    private fun decrypt_alias(alias: AliasInfo): AliasInfo {
        if (alias.encrypted_local_part.isBlank()) return alias
        val row = AccountFieldRead(session_key_store, alias.id)
        val local_part = try {
            if (alias.is_random) {
                try {
                    val bytes = android.util.Base64.decode(
                        alias.encrypted_local_part, android.util.Base64.DEFAULT,
                    )
                    String(bytes, Charsets.UTF_8)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    alias.encrypted_local_part
                }
            } else {
                decrypt_alias_field(alias.encrypted_local_part, alias.local_part_nonce, row, AccountField.LOCAL_PART)
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            val retained = if (alias.is_retained_primary) {
                alias.retained_local_part.orEmpty()
            } else {
                ""
            }
            return alias.copy(
                encrypted_local_part = retained,
                encrypted_display_name = null,
                encrypted_note = null,
                decryption_failed = retained.isEmpty(),
                display_name_failed = !alias.encrypted_display_name.isNullOrBlank(),
            )
        }
        val enc_name = alias.encrypted_display_name
        val name_nonce = alias.display_name_nonce
        var display_name_failed = false
        val display_name = if (!enc_name.isNullOrBlank() && !name_nonce.isNullOrBlank()) {
            try {
                decrypt_alias_field(enc_name, name_nonce, row, AccountField.DISPLAY_NAME)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                display_name_failed = true
                null
            }
        } else {
            null
        }
        val enc_note = alias.encrypted_note
        val enc_note_nonce = alias.note_nonce
        val note = if (!enc_note.isNullOrBlank() && !enc_note_nonce.isNullOrBlank()) {
            try {
                decrypt_alias_field(enc_note, enc_note_nonce)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                null
            }
        } else {
            null
        }
        val enc_websites = alias.encrypted_websites
        val websites_nonce = alias.websites_nonce
        val website_list = if (!enc_websites.isNullOrBlank() && !websites_nonce.isNullOrBlank()) {
            try {
                websites_payload_to_list(decrypt_alias_field(enc_websites, websites_nonce))
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                emptyList()
            }
        } else {
            emptyList()
        }
        return alias.copy(
            encrypted_local_part = local_part,
            encrypted_display_name = display_name,
            encrypted_note = note,
            encrypted_websites = website_list.joinToString(", ").ifBlank { null },
            websites = website_list,
            display_name_failed = display_name_failed,
        )
    }

    private fun decrypt_alias_field(ciphertext_b64: String, nonce_b64: String): String =
        decrypt_alias_field(ciphertext_b64, nonce_b64, null, null)

    private fun decrypt_alias_field(
        ciphertext_b64: String,
        nonce_b64: String,
        row: AccountFieldRead?,
        field: AccountField?,
    ): String {
        if (nonce_b64.isBlank()) throw IllegalStateException("no nonce")
        val ciphertext = android.util.Base64.decode(ciphertext_b64, android.util.Base64.DEFAULT)
        val nonce = android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT)

        open_with_storage_keys(ciphertext, nonce, row = row, field = field)?.let {
            try {
                return String(it, Charsets.UTF_8)
            } finally {
                it.fill(0)
            }
        }
        if (row != null) check(row.current() && !AccountFieldRead.framed(ciphertext))

        val identity_key = session_key_store.get_identity_key()?.takeIf {
            org.astermail.android.mail.readable_identity_keys(listOf(it), session_key_store.public_constants_retired()).isNotEmpty()
        }
        if (identity_key != null) {
            for (version in ALIAS_VERSIONS) {
                try {
                    val material = (identity_key + version).toByteArray(Charsets.UTF_8)
                    val key = MessageDigest.getInstance("SHA-256").digest(material)
                    return String(aes_gcm_decrypt(ciphertext, key, nonce), Charsets.UTF_8)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                }
            }
        }

        throw IllegalStateException("alias decryption failed")
    }

    private suspend fun encrypt_alias_field(plaintext: String): Pair<String, String> =
        encrypt_alias_field_with(session_key_store, plaintext)

    private fun normalize_alias_local_part(local_part: String): String {
        return local_part.lowercase(java.util.Locale.ROOT).replace(".", "")
    }

    private suspend fun compute_alias_address_hash(local_part: String, domain: String): String =
        compute_alias_address_hash_with(session_key_store, local_part, domain)

    private fun compute_routing_address_hash(local_part: String, domain: String): String =
        compute_routing_address_hash_for(local_part, domain)

    private fun compute_legacy_routing_address_hash(local_part: String, domain: String): String? =
        compute_legacy_routing_address_hash_for(local_part, domain)

    private suspend fun heal_legacy_routing_hashes(aliases: List<AliasInfo>): Boolean {
        if (legacy_routing_heal_done) return false
        legacy_routing_heal_done = true
        var changed = false
        aliases.forEach { alias ->
            if (alias.decryption_failed || alias.orphaned_by_key_rotation || alias.is_retained_primary) return@forEach
            if (alias.routing_address_hash.isBlank() || alias.domain.isBlank()) return@forEach
            val local_part = alias.encrypted_local_part.trim().lowercase(java.util.Locale.ROOT)
            if (local_part.isBlank() || !local_part.contains('.')) return@forEach
            if (alias.routing_address_hash == compute_routing_address_hash(local_part, alias.domain)) return@forEach
            try {
                val response = settings_api.normalize_alias(alias.id, NormalizeAliasRequest(local_part = local_part))
                if (response.status == "normalized" || response.status == "merged") changed = true
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (org.astermail.android.BuildConfig.DEBUG) {
                    android.util.Log.w("SettingsVM", "normalize_alias failed", t)
                }
            }
        }
        return changed
    }

    private suspend fun compute_domain_address_hash(local_part: String, domain: String): String {
        val enc_key = derive_encryption_key()
        try {
            val info = "astermail-domain-address-hmac-v1".toByteArray(Charsets.UTF_8)
            val combined = enc_key + info
            val hmac_key_bytes = MessageDigest.getInstance("SHA-256").digest(combined)
            combined.fill(0)
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(hmac_key_bytes, "HmacSHA256"))
            val sig = mac.doFinal("${local_part.lowercase(java.util.Locale.ROOT)}@${domain.lowercase(java.util.Locale.ROOT)}".toByteArray(Charsets.UTF_8))
            hmac_key_bytes.fill(0)
            return android.util.Base64.encodeToString(sig, android.util.Base64.NO_WRAP)
        } finally {
            enc_key.fill(0)
        }
    }

    private fun compute_domain_address_routing_hash(local_part: String, domain: String): String {
        val data = "${normalize_alias_local_part(local_part)}@${domain.lowercase(java.util.Locale.ROOT)}".toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(data)
        return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    private fun compute_directory_key_hash(key: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.lowercase(java.util.Locale.ROOT).toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    private fun decrypt_smtp_token(
        row: org.astermail.android.api.settings.SmtpTokenRow,
    ): org.astermail.android.api.settings.SmtpTokenRow {
        val enc = row.label_encrypted
        val nonce = row.label_nonce
        if (enc.isNullOrBlank() || nonce.isNullOrBlank()) return row
        return try {
            row.copy(decrypted_label = decrypt_alias_field(enc, nonce))
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            row
        }
    }

    private fun compute_directory_address_hash(key: String, domain: String): String {
        val data = "${key.lowercase(java.util.Locale.ROOT)}@${domain.lowercase(java.util.Locale.ROOT)}".toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(data)
        return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    private suspend fun with_ghost_alias_hash(alias: GhostAlias): GhostAlias {
        if (alias.decryption_failed || alias.alias_address_hash.isNotBlank()) return alias
        val local_part = alias.decrypted_address.substringBeforeLast('@', "")
        if (local_part.isBlank() || alias.domain.isBlank()) return alias
        return try {
            alias.copy(alias_address_hash = compute_alias_address_hash(local_part, alias.domain))
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            alias
        }
    }

    private fun decrypt_ghost_alias(alias: GhostAlias): GhostAlias {
        if (alias.encrypted_local_part.isBlank()) return alias.copy(decryption_failed = true)
        return try {
            val local_part = decrypt_alias_field(alias.encrypted_local_part, alias.local_part_nonce)
            val address = if (alias.domain.isNotBlank()) "$local_part@${alias.domain}" else local_part
            alias.copy(decrypted_address = address)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            alias.copy(decryption_failed = true)
        }
    }

    private fun aes_gcm_decrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        AccountFieldRead.open_stored(key, iv, ciphertext)

    private suspend fun derive_encryption_key(): ByteArray =
        org.astermail.android.crypto.StorageKeyGate.await_write_key(session_key_store)

    private fun storage_read_keys(): List<ByteArray> =
        StorageWriteKey.read_keys(session_key_store)

    private fun storage_lookup_keys(): List<ByteArray> =
        StorageWriteKey.lookup_keys(session_key_store)

    private fun open_with_storage_keys(
        ciphertext: ByteArray,
        nonce: ByteArray,
        on_constant: () -> Unit = {},
        row: AccountFieldRead? = null,
        field: AccountField? = null,
    ): ByteArray? {
        val keys = storage_read_keys()
        try {
            for (key in keys) {
                val opened = runCatching {
                    if (row == null) aes_gcm_decrypt(ciphertext, key, nonce)
                    else row.open(requireNotNull(field), key, nonce, ciphertext)
                }.getOrNull()
                if (opened != null) {
                    StorageWriteKey.note_if_public(session_key_store, key)
                    if (StorageWriteKey.is_public_mail_kek(key)) on_constant()
                    return opened
                }
            }
            return null
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private val prefs_json = kotlinx.serialization.json.Json {
        this.ignoreUnknownKeys = true
        this.encodeDefaults = true
        this.explicitNulls = false
    }

    @Volatile
    private var last_preferences_raw_json: String? = null

    @Volatile
    private var preferences_constant_sealed: Boolean = false

    @Volatile
    private var last_synced_preferences: UserPreferences? = null
    private var failed_preferences_save: UserPreferences? = null

    private fun decrypt_preferences(
        encrypted_b64: String,
        nonce_b64: String,
        identity_key: String,
        previous: UserPreferences?,
        record: PreferenceRecord,
        revision: Int?,
    ): UserPreferences {
        val ciphertext = android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
        val nonce = android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT)
        var opened_under_constant = false
        val plaintext = if (revision != null) {
            record.open(ciphertext, nonce, revision, listOf(identity_key) + session_key_store.get_previous_keys().orEmpty())
        } else {
            record.require_legacy()
            open_preferences(ciphertext, nonce, identity_key) { opened_under_constant = true }
        } ?: throw IllegalStateException("preferences not readable")
        val json_str = try { String(plaintext, Charsets.UTF_8) } finally { plaintext.fill(0) }
        val prefs = merge_decrypted_preferences(prefs_json, json_str, previous)
        if (revision == null) record.require_legacy() else record.accept(ciphertext, revision)
        preferences_constant_sealed = opened_under_constant
        last_preferences_raw_json = json_str
        return prefs
    }

    private suspend fun decrypt_preferences_after_key_load(
        encrypted_b64: String,
        nonce_b64: String,
        identity_key: String,
        previous: UserPreferences?,
        record: PreferenceRecord,
        revision: Int?,
    ): UserPreferences? = account_data_writer.retry_after_key_load {
        try {
            decrypt_preferences(encrypted_b64, nonce_b64, identity_key, previous, record, revision)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    private fun open_preferences(
        ciphertext: ByteArray,
        nonce: ByteArray,
        identity_key: String,
        on_constant: () -> Unit = {},
    ): ByteArray? {
        val sources = (listOf(identity_key) + session_key_store.get_previous_keys().orEmpty()).distinct()
        val (secret_sources, placeholder_sources) =
            sources.partition { org.astermail.android.mail.is_secret_identity_key(it) }
        open_preferences_with_sources(ciphertext, nonce, secret_sources)?.let { return it }
        val constants_retired = session_key_store.public_constants_retired()
        StorageWriteKey.open_with_decrypt_keks(
            session_key_store.get_decrypt_keks(),
            constants_retired,
            on_constant = {
                session_key_store.note_public_constant_use()
                on_constant()
            },
        ) { key ->
            runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull()
        }?.let { return it }
        if (constants_retired) return null
        val opened = open_preferences_with_sources(ciphertext, nonce, placeholder_sources) ?: return null
        session_key_store.note_public_constant_use()
        on_constant()
        return opened
    }

    private fun open_preferences_with_sources(
        ciphertext: ByteArray,
        nonce: ByteArray,
        sources: List<String>,
    ): ByteArray? {
        for (source in sources) {
            val key = MessageDigest.getInstance("SHA-256")
                .digest((source + PREFERENCES_KEY_SUFFIX).toByteArray(Charsets.UTF_8))
            try {
                return aes_gcm_decrypt(ciphertext, key, nonce)
            } catch (_: Throwable) {
            } finally {
                key.fill(0)
            }
        }
        return null
    }

    private suspend fun load_plaintext_preferences(): UserPreferences {
        val raw = try {
            preferences_api.get_preferences_raw()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
        val sanitized = raw?.let { sanitize_plaintext_raw(it) }
        if (sanitized != null) {
            val merged = runCatching {
                merge_decrypted_preferences(prefs_json, sanitized, _state.value.preferences)
            }.getOrNull()
            if (merged != null) {
                last_preferences_raw_json = sanitized
                return merged
            }
        }
        return preferences_api.get_preferences()
    }

    private suspend fun refetch_preferences_raw(): String? {
        val raw = try {
            preferences_api.get_preferences_raw()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        } ?: return null

        return sanitize_plaintext_raw(raw)
    }

    private fun sanitize_plaintext_raw(raw: String): String? {
        val obj = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
        }.getOrNull() ?: return null
        val filtered = kotlinx.serialization.json.buildJsonObject {
            for ((k, v) in obj) {
                if (k != "encrypted_preferences" && k != "preferences_nonce") put(k, v)
            }
        }
        return prefs_json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), filtered)
    }

    private suspend fun encrypt_preferences_payload(
        json_str: String,
        identity_key: String,
        record: PreferenceRecord,
        revision: Int?,
    ): SaveEncryptedPreferencesRequest {
        val plaintext = json_str.toByteArray(Charsets.UTF_8)
        val key = account_data_writer.write_key(org.astermail.android.crypto.AccountDataWriter.PREFERENCES_CONTEXT)
            ?: MessageDigest.getInstance("SHA-256")
                .digest((identity_key + PREFERENCES_KEY_SUFFIX).toByteArray(Charsets.UTF_8))
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val ciphertext = try {
            if (revision == null) AesGcm.encrypt(key, nonce, plaintext)
            else record.next(key, nonce, plaintext, revision)
        } finally {
            key.fill(0)
            plaintext.fill(0)
        }
        return SaveEncryptedPreferencesRequest(
            encrypted_preferences = android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP),
            preferences_nonce = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP),
        )
    }

    fun load_reserved_addresses() {
        viewModelScope.launch {
            _state.update { it.copy(is_loading = true, error = null) }
            try {
                val r = family_api.list_reservations()
                _state.update { it.copy(
                    reserved_addresses = r.reservations,
                    family_seats = family_seat_usage(r),
                    is_loading = false,
                ) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _state.update { it.copy(is_loading = false, error = user_facing_error(t)) }
            }
        }
    }

    private fun without_released_seat(state: SettingsUiState): SettingsUiState {
        val seats = state.family_seats ?: return state
        val breakdown = seats.breakdown?.let {
            it.copy(reserved_addresses = (it.reserved_addresses - 1).coerceAtLeast(0))
        }
        return state.copy(
            family_seats = family_seat_usage(
                seats_used = (seats.seats_used - 1).coerceAtLeast(0),
                max_members = seats.max_members,
                breakdown = breakdown,
            ),
        )
    }

    fun release_reservation(id: String, on_done: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                family_api.release_reservation(id)
                _state.update {
                    without_released_seat(
                        it.copy(reserved_addresses = it.reserved_addresses.filter { r -> r.id != id }),
                    )
                }
                on_done(true)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                on_done(false)
            }
        }
    }

    fun regenerate_reservation_link(id: String, on_done: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val r = family_api.regenerate_claim_link(id)
                _state.update { it.copy(
                    reserved_addresses = it.reserved_addresses.map { a ->
                        if (a.id == id) a.copy(claim_url = r.claim_url) else a
                    },
                ) }
                on_done(r.claim_url)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                on_done(null)
            }
        }
    }

    companion object {
        internal const val RECOVERY_ROTATION_TIMEOUT_MS = 90_000L
        private const val BLOCKED_SENDERS_HMAC_INFO = "blocked-senders-hmac-v1"
        private const val BLOCKED_SENDERS_INTEGRITY_INFO = "blocked-senders-v1"
        private const val ALLOWED_SENDERS_HMAC_INFO = "allowed-senders-hmac-v1"
        private const val ALLOWED_SENDERS_INTEGRITY_INFO = "allowed-senders-v1"
        private const val TAG_VERSION_CURRENT = "astermail-tags-v1"
        private const val FOLDER_VERSION_CURRENT = "astermail-labels-v1"
        private const val PREFERENCES_KEY_SUFFIX = "astermail-preferences-v1"
        private val TAG_VERSIONS = listOf(TAG_VERSION_CURRENT)
        private val FOLDER_VERSIONS = listOf(FOLDER_VERSION_CURRENT, TAG_VERSION_CURRENT)
        private val ALIAS_VERSIONS = listOf("astermail-envelope-v1", "astermail-import-v1")

        private const val GHOST_TOKEN_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
        private const val GHOST_TOKEN_LENGTH = 8
        private val GHOST_FIRST_WORDS = listOf(
            "sage", "ember", "coral", "cedar", "haven", "iris", "jasper", "luna", "moss", "reed",
            "wren", "ash", "briar", "brook", "clover", "dawn", "elm", "fern", "flint", "glen",
            "hazel", "ivy", "jade", "lark", "maple", "nova", "olive", "pearl", "pine", "rain",
            "robin", "rowan", "sky", "thorn", "vale", "willow", "birch", "cliff", "cove", "dune",
            "frost", "gale", "heath", "indigo", "juniper", "kit", "lake", "marsh", "mist", "oak",
            "petal", "quill", "ridge", "river", "rune", "shade", "silver", "slate", "snow", "sparrow",
            "stone", "storm", "summit", "terra", "tide", "vine", "wave", "winter", "zen", "aurora",
            "bay", "blaze", "breeze", "cobalt", "delta", "echo", "flora", "grove", "harbor", "isle",
            "lyric", "onyx",
        )
        private val GHOST_SECOND_WORDS = listOf(
            "ridge", "vale", "frost", "stone", "brook", "field", "wood", "lake", "dale", "ward",
            "hill", "lane", "marsh", "cross", "moon", "star", "light", "crest", "peak", "shore",
            "drift", "bloom", "glade", "grove", "haven", "moor", "cliff", "dell", "fern", "ford",
            "gate", "glen", "haze", "isle", "knoll", "ledge", "loft", "nest", "path", "pond",
            "rain", "reef", "rise", "sage", "shade", "slope", "spring", "trail", "veil", "vista",
            "wind", "hollow", "ember", "arrow", "flare", "harbor", "bridge", "canyon", "dusk", "echo",
            "flame", "forge", "gleam", "heron", "inlet", "jewel", "kelp", "leaf", "meadow", "north",
            "orchid", "pine", "quartz", "raven", "sierra", "torch", "umber",
        )
    }
}


internal fun apply_default_signature_content(
    current: List<DecryptedSignature>,
    target_id: String,
    content: String,
    default_name: String,
    is_html: Boolean,
): List<DecryptedSignature> = if (current.any { it.id == target_id }) {
    current.map { if (it.id == target_id) it.copy(content = content) else it }
} else {
    current + DecryptedSignature(
        id = target_id,
        name = default_name,
        content = content,
        is_default = true,
        is_html = is_html,
        alias_id = null,
        placement = null,
    )
}

private const val archive_kind_preferences = "preferences"
private const val archive_kind_tag = "tag"
private const val archive_kind_label = "label"
private const val archive_kind_recovery_email = "recovery_email"
private const val archive_kind_signature = "signature"
private const val archive_write_chunk = 8
private enum class ArchivedFieldState { MISSING, PRESENT, UNREADABLE }
private const val field_key_separator = "|"

private val field_archive_kinds = listOf(
    archive_kind_tag,
    archive_kind_label,
    archive_kind_recovery_email,
    archive_kind_signature,
)

internal fun is_sealed_preferences_blob(encrypted_b64: String, nonce_b64: String): Boolean {
    val ciphertext = runCatching { android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT) }.getOrNull()
    val nonce = runCatching { android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT) }.getOrNull()
    return ciphertext != null && nonce != null && nonce.size == 12 && ciphertext.size >= 16
}
