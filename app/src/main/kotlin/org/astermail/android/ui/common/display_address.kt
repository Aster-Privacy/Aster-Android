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

package org.astermail.android.ui.common

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.storage.SecurePrefs
import org.json.JSONObject

const val DISPLAY_ADDRESS_PRIMARY = "primary"
const val DISPLAY_ADDRESS_DOMAIN_PREFIX = "domain-"
private val DISPLAY_EXCLUDED_PREFIXES = listOf("ghost-", "external-")
private const val DOMAIN_ACTIVE_STATUS = "active"

data class display_address_option(val id: String, val email: String)

data class display_address_entry(
    val display_sender_id: String?,
    val entitled: Boolean,
    val email: String,
)

fun effective_display_sender_id(display_sender_id: String?, entitled: Boolean): String? {
    val id = display_sender_id?.trim()
    if (!entitled || id.isNullOrEmpty() || id == DISPLAY_ADDRESS_PRIMARY) return null
    if (DISPLAY_EXCLUDED_PREFIXES.any { id.startsWith(it) }) return null
    return id
}

private fun usable_alias(alias: AliasInfo): Boolean =
    alias.is_enabled && !alias.decryption_failed && alias.address.contains('@') && !alias.address.startsWith("@")

private fun usable_domain_address(address: CustomDomainAddressInfo, domains: List<CustomDomain>): Boolean {
    if (!address.is_enabled || address.decryption_failed) return false
    if (!address.address.contains('@') || address.address.startsWith("@")) return false
    if (domains.isEmpty()) return true
    val domain = domains.firstOrNull { address.domain_id.isNotBlank() && it.id == address.domain_id }
        ?: domains.firstOrNull { it.domain_name.equals(address.domain_name, ignoreCase = true) }
        ?: return false
    return domain.status == DOMAIN_ACTIVE_STATUS
}

fun display_address_options(
    aliases: List<AliasInfo>,
    custom_domain_addresses: List<CustomDomainAddressInfo>,
    domains: List<CustomDomain> = emptyList(),
): List<display_address_option> {
    val seen = mutableSetOf<String>()
    val options = mutableListOf<display_address_option>()
    aliases.filter(::usable_alias).forEach { alias ->
        if (seen.add(alias.address.lowercase(Locale.ROOT))) options += display_address_option(alias.id, alias.address)
    }
    custom_domain_addresses.filter { usable_domain_address(it, domains) }.forEach { address ->
        if (seen.add(address.address.lowercase(Locale.ROOT))) {
            options += display_address_option(DISPLAY_ADDRESS_DOMAIN_PREFIX + address.id, address.address)
        }
    }
    return options
}

fun display_address_email(
    display_sender_id: String?,
    entitled: Boolean,
    user_email: String,
    aliases: List<AliasInfo>,
    custom_domain_addresses: List<CustomDomainAddressInfo>,
    domains: List<CustomDomain> = emptyList(),
): String {
    val id = effective_display_sender_id(display_sender_id, entitled) ?: return user_email
    aliases.firstOrNull { it.id == id }?.let { return if (usable_alias(it)) it.address else user_email }
    val domain_id = id.removePrefix(DISPLAY_ADDRESS_DOMAIN_PREFIX)
    custom_domain_addresses.firstOrNull { it.id == domain_id }?.let {
        return if (usable_domain_address(it, domains)) it.address else user_email
    }
    return user_email
}

fun display_option_matches(option_id: String, display_sender_id: String?): Boolean {
    val id = display_sender_id?.trim().orEmpty()
    if (id.isEmpty()) return false
    if (option_id == id) return true
    return option_id.removePrefix(DISPLAY_ADDRESS_DOMAIN_PREFIX) == id.removePrefix(DISPLAY_ADDRESS_DOMAIN_PREFIX)
}

fun resolve_display_address(
    display_loaded: Boolean,
    display_sender_id: String?,
    entitled: Boolean,
    resolved: String,
    cached: display_address_entry?,
    user_email: String,
    senders_loaded: Boolean,
): String {
    val effective_id = effective_display_sender_id(display_sender_id, entitled)
    if (!display_loaded) {
        val cached_email = cached?.email?.takeIf { it.isNotBlank() }
        return cached_email ?: user_email
    }
    if (effective_id == null) return user_email
    if (!resolved.equals(user_email, ignoreCase = true) && resolved.isNotBlank()) return resolved
    if (senders_loaded) return user_email
    val cached_id = cached?.let { effective_display_sender_id(it.display_sender_id, it.entitled) }
    if (cached_id != null && display_option_matches(cached_id, effective_id)) {
        cached.email.takeIf { it.isNotBlank() }?.let { return it }
    }
    return user_email
}

fun settings_for_current_account(state: SettingsUiState, current_account_id: String?): SettingsUiState {
    val user = state.user ?: return state
    return if (org.astermail.android.accounts.profile_belongs_to_current_account(user.user_id, current_account_id)) {
        state
    } else {
        SettingsUiState()
    }
}

fun shows_signs_in_line(display_email: String, account_email: String): Boolean =
    display_email.isNotBlank() && account_email.isNotBlank() &&
        !display_email.equals(account_email, ignoreCase = true)

object display_address_store {
    private const val prefs_name = "aster_display_address"

    private val state = MutableStateFlow<Map<String, display_address_entry>>(emptyMap())
    val entries: StateFlow<Map<String, display_address_entry>> = state.asStateFlow()

    @Volatile
    private var hydrated = false

    private fun key(account_email: String): String = account_email.trim().lowercase(Locale.ROOT)

    private fun prefs(context: Context): SharedPreferences? =
        runCatching { SecurePrefs.open_off_main(context.applicationContext, prefs_name) }.getOrNull()

    fun read(account_email: String): display_address_entry? =
        if (account_email.isBlank()) null else state.value[key(account_email)]

    fun email_for(account_email: String): String =
        read(account_email)?.email?.takeIf { it.isNotBlank() } ?: account_email

    suspend fun hydrate(context: Context) {
        if (hydrated) return
        val loaded = withContext(Dispatchers.IO) {
            val all = runCatching { prefs(context)?.all }.getOrNull().orEmpty()
            all.mapNotNull { (account, raw) ->
                val entry = (raw as? String)?.let { runCatching { decode(it) }.getOrNull() } ?: return@mapNotNull null
                account to entry
            }.toMap()
        }
        hydrated = true
        state.value = loaded + state.value
    }

    fun write(context: Context, account_email: String, entry: display_address_entry) {
        if (account_email.isBlank()) return
        val account_key = key(account_email)
        if (state.value[account_key] == entry) return
        state.value = state.value + (account_key to entry)
        val encoded = runCatching { encode(entry) }.getOrNull() ?: return
        SecurePrefs.edit_off_main(context, prefs_name) { it.putString(account_key, encoded) }
    }

    fun forget(context: Context, account_email: String?) {
        if (account_email.isNullOrBlank()) return
        val account_key = key(account_email)
        state.value = state.value - account_key
        SecurePrefs.edit_off_main(context, prefs_name) { it.remove(account_key) }
    }

    fun clear(context: Context) {
        state.value = emptyMap()
        SecurePrefs.edit_off_main(context, prefs_name) { it.clear() }
    }

    private fun encode(entry: display_address_entry): String = JSONObject()
        .put("id", entry.display_sender_id ?: JSONObject.NULL)
        .put("entitled", entry.entitled)
        .put("email", entry.email)
        .toString()

    private fun decode(raw: String): display_address_entry {
        val json = JSONObject(raw)
        return display_address_entry(
            display_sender_id = if (json.isNull("id")) null else json.optString("id").takeIf { it.isNotBlank() },
            entitled = json.optBoolean("entitled", false),
            email = json.optString("email"),
        )
    }
}

@Composable
fun remember_display_address(state: SettingsUiState, user_email: String): String {
    val context = LocalContext.current
    LaunchedEffect(Unit) { display_address_store.hydrate(context) }
    val cache by display_address_store.entries.collectAsState()
    val cached = if (user_email.isBlank()) null else cache[user_email.trim().lowercase(Locale.ROOT)]
    val senders_loaded = state.aliases_loaded && state.custom_domain_addresses_loaded
    val resolved = display_address_email(
        state.display_sender_id,
        state.display_address_entitled,
        user_email,
        state.aliases,
        state.custom_domain_addresses,
        state.domains,
    )
    val shown = resolve_display_address(
        display_loaded = state.display_address_loaded,
        display_sender_id = state.display_sender_id,
        entitled = state.display_address_entitled,
        resolved = resolved,
        cached = cached,
        user_email = user_email,
        senders_loaded = senders_loaded,
    )
    val settled = state.display_address_loaded &&
        (senders_loaded || effective_display_sender_id(state.display_sender_id, state.display_address_entitled) == null)
    LaunchedEffect(user_email, settled, shown, state.display_sender_id, state.display_address_entitled) {
        if (!settled || user_email.isBlank()) return@LaunchedEffect
        display_address_store.write(
            context,
            user_email,
            display_address_entry(state.display_sender_id, state.display_address_entitled, shown),
        )
    }
    return shown
}

@Composable
fun remember_cached_display_email(account_email: String): String {
    val context = LocalContext.current
    LaunchedEffect(Unit) { display_address_store.hydrate(context) }
    val cache by display_address_store.entries.collectAsState()
    if (account_email.isBlank()) return account_email
    return cache[account_email.trim().lowercase(Locale.ROOT)]?.email?.takeIf { it.isNotBlank() } ?: account_email
}

@Composable
fun signs_in_as_line(
    display_email: String,
    account_email: String,
    color: Color,
    font_size: TextUnit,
    modifier: Modifier = Modifier,
) {
    if (!shows_signs_in_line(display_email, account_email)) return
    Text(
        text = stringResource(R.string.signs_in_as, account_email),
        color = color,
        fontSize = font_size,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.copy_address_on_tap(
            address = account_email,
            click_label = stringResource(R.string.copy_aster_address),
        ),
    )
}

@Composable
fun remember_address_copy(): (String) -> Unit {
    val context = LocalContext.current
    val copy_action = remember_copy_action()
    val clip_label = stringResource(R.string.email)
    return remember(context, copy_action, clip_label) {
        { address ->
            if (address.isNotBlank()) copy_action(clip_label, address, copied_toast_text(context, address))
        }
    }
}

@Composable
fun Modifier.copy_address_on_tap(
    address: String,
    click_label: String,
    shape: Shape = RoundedCornerShape(6.dp),
): Modifier {
    val copy = remember_address_copy()
    return this
        .clip(shape)
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = ripple(),
            onClickLabel = click_label,
            role = Role.Button,
        ) { copy(address) }
}

@Composable
fun Modifier.copy_display_address_on_tap(
    display_email: String,
    account_email: String,
    shape: Shape = RoundedCornerShape(6.dp),
): Modifier {
    if (!shows_signs_in_line(display_email, account_email)) return this
    return copy_address_on_tap(
        address = display_email,
        click_label = stringResource(R.string.copy_display_address),
        shape = shape,
    )
}
