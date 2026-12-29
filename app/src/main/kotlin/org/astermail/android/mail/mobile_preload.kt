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

package org.astermail.android.mail

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.astermail.android.api.network.low_network_state

object mobile_preload_pref {
    private const val prefs_name = "aster_mobile_preload"
    private const val key_enabled = "enabled"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Volatile
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(prefs_name, Context.MODE_PRIVATE)

    fun load(context: Context) {
        _enabled.value = prefs(context).getBoolean(key_enabled, false)
        loaded = true
    }

    fun ensure_loaded(context: Context) {
        if (!loaded) load(context)
    }

    fun set(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(key_enabled, value).apply()
        _enabled.value = value
        loaded = true
    }
}

internal fun message_preload_allowed(
    context: Context,
    sdk: Int = Build.VERSION.SDK_INT,
    on_mobile_data: () -> Boolean = {
        mobile_preload_pref.ensure_loaded(context)
        mobile_preload_pref.enabled.value
    },
): Boolean {
    if (low_network_state.active()) return false
    val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    if (power?.isPowerSaveMode == true) return false
    val connectivity = connectivity_of(context) ?: return false
    val network = connectivity.activeNetwork ?: return false
    if (!connectivity.isActiveNetworkMetered) return true
    if (low_network_state.extend_timeouts() || !on_mobile_data()) return false
    return runCatching { mobile_data_preload_allowed(connectivity, network, sdk) }.getOrDefault(false)
}

internal fun on_metered_network(context: Context): Boolean =
    runCatching { connectivity_of(context)?.isActiveNetworkMetered }.getOrNull() == true

private fun connectivity_of(context: Context): ConnectivityManager? =
    context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

private fun mobile_data_preload_allowed(connectivity: ConnectivityManager, network: Network, sdk: Int): Boolean {
    if (connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) return false
    val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
    if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return false
    if (sdk >= Build.VERSION_CODES.P) {
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
    }
    @Suppress("DEPRECATION")
    return connectivity.activeNetworkInfo?.isRoaming == false
}
