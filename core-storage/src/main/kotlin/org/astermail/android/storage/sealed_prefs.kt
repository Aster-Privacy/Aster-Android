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

package org.astermail.android.storage

import android.content.SharedPreferences

class SealedPrefs(
    private val delegate: SharedPreferences,
    private val store: String,
    private val is_plain_name: (String) -> Boolean = { false },
) : SharedPreferences {

    private val sealed_state: SealedState = sealed_state_for(delegate)

    fun has_sealed_values(): Boolean = sealed_state.has_sealed_values()

    fun drops_write(name: String): Boolean = !LockKeyHolder.is_open() && holds_sealed_value(name)

    fun has_unsealed_secrets(): Boolean =
        runCatching {
            delegate.all.any { (name, value) ->
                value is String && !is_plain_name(name) && !LockSeal.is_sealed(value)
            }
        }.getOrDefault(false)

    fun seal_all(): Boolean = LockKeyHolder.with_key { key ->
        if (key == null) return@with_key false
        val editor = delegate.edit()
        val touched = HashMap<String, Boolean>()
        for ((name, value) in delegate.all) {
            if (value !is String || is_plain_name(name) || LockSeal.is_sealed(value)) continue
            editor.putString(name, LockSeal.seal(key, store, name, value))
            touched[name] = true
        }
        try {
            touched.isEmpty() || editor.commit()
        } finally {
            sealed_state.record(touched, cleared = false)
        }
    }

    fun unseal_all(lock_key: ByteArray? = null): Boolean =
        if (lock_key != null) unseal_with(lock_key) else LockKeyHolder.with_key { unseal_with(it) }

    private fun unseal_with(key: ByteArray?): Boolean {
        if (key == null) return !has_sealed_values()
        val editor = delegate.edit()
        val touched = HashMap<String, Boolean>()
        for ((name, value) in delegate.all) {
            if (value !is String || !LockSeal.is_sealed(value)) continue
            val opened = LockSeal.open(key, store, name, value) ?: return false
            editor.putString(name, opened)
            touched[name] = false
        }
        return try {
            touched.isEmpty() || editor.commit()
        } finally {
            sealed_state.record(touched, cleared = false)
        }
    }

    override fun getAll(): MutableMap<String, *> {
        val out = HashMap<String, Any?>()
        LockKeyHolder.with_key { key ->
            for ((name, value) in delegate.all) {
                if (value is String && LockSeal.is_sealed(value)) {
                    val opened = key?.let { LockSeal.open(it, store, name, value) }
                    if (opened != null) out[name] = opened
                } else {
                    out[name] = value
                }
            }
        }
        return out
    }

    override fun getString(key: String?, defValue: String?): String? {
        val name = key ?: return defValue
        val raw = delegate.getString(name, null) ?: return defValue
        if (!LockSeal.is_sealed(raw)) return raw
        return LockKeyHolder.with_key { lock_key ->
            lock_key?.let { LockSeal.open(it, store, name, raw) }
        } ?: defValue
    }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        delegate.getStringSet(key, defValues)

    override fun getInt(key: String?, defValue: Int): Int = delegate.getInt(key, defValue)

    override fun getLong(key: String?, defValue: Long): Long = delegate.getLong(key, defValue)

    override fun getFloat(key: String?, defValue: Float): Float = delegate.getFloat(key, defValue)

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = delegate.getBoolean(key, defValue)

    override fun contains(key: String?): Boolean = delegate.contains(key)

    override fun edit(): SharedPreferences.Editor = Editor(delegate.edit())

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = delegate.registerOnSharedPreferenceChangeListener(listener)

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = delegate.unregisterOnSharedPreferenceChangeListener(listener)

    private fun holds_sealed_value(name: String): Boolean =
        runCatching { LockSeal.is_sealed(delegate.getString(name, null)) }.getOrDefault(false)

    private inner class Editor(private val inner: SharedPreferences.Editor) : SharedPreferences.Editor {

        private var cleared = false
        private val removed = HashSet<String>()
        private val touched = HashMap<String, Boolean>()
        private var clear_pending = false

        private fun record_touched() {
            sealed_state.record(touched, clear_pending)
            touched.clear()
            clear_pending = false
        }

        private fun note(key: String?, stored: Any?) {
            if (key != null) touched[key] = LockSeal.is_sealed(stored as? String)
        }

        private fun write_string(key: String?, value: String?) {
            inner.putString(key, value)
            note(key, value)
        }

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key == null || is_plain_name(key)) {
                write_string(key, value)
                return@apply
            }
            val sealed = value?.let { plain ->
                LockKeyHolder.with_key { lock_key -> lock_key?.let { LockSeal.seal(it, store, key, plain) } }
            }
            if (sealed != null) {
                write_string(key, sealed)
            } else if (LockKeyHolder.is_open() || cleared || key in removed || !holds_sealed_value(key)) {
                write_string(key, value)
            }
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            apply { inner.putStringSet(key, values).also { note(key, null) } }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor =
            apply { inner.putInt(key, value).also { note(key, null) } }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor =
            apply { inner.putLong(key, value).also { note(key, null) } }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor =
            apply { inner.putFloat(key, value).also { note(key, null) } }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
            apply { inner.putBoolean(key, value).also { note(key, null) } }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) removed.add(key)
            inner.remove(key)
            note(key, null)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            cleared = true
            clear_pending = true
            touched.clear()
            inner.clear()
        }

        override fun commit(): Boolean =
            try {
                inner.commit()
            } finally {
                record_touched()
            }

        override fun apply() {
            try {
                inner.apply()
            } finally {
                record_touched()
            }
        }
    }

    internal class SealedState(private val delegate: SharedPreferences) {

        private val lock = Any()

        private var sealed_names: HashSet<String>? = null

        private var pending: ArrayList<(HashSet<String>) -> Unit>? = null

        private var epoch = 0L

        private val change_listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null) reset() else refresh(key)
        }

        init {
            runCatching { delegate.registerOnSharedPreferenceChangeListener(change_listener) }
        }

        private fun reset() {
            synchronized(lock) {
                sealed_names = null
                pending = null
                epoch += 1
            }
        }

        private fun apply_change(change: (HashSet<String>) -> Unit) {
            pending?.add(change)
            sealed_names?.let(change)
        }

        private fun refresh(name: String) {
            synchronized(lock) {
                if (sealed_names == null && pending == null) return
                val sealed = runCatching { LockSeal.is_sealed(delegate.getString(name, null)) }.getOrDefault(false)
                apply_change { names -> if (sealed) names.add(name) else names.remove(name) }
            }
        }

        fun record(touched: Map<String, Boolean>, cleared: Boolean) {
            if (touched.isEmpty() && !cleared) return
            val snapshot = HashMap(touched)
            synchronized(lock) {
                apply_change { names ->
                    if (cleared) names.clear()
                    for ((name, sealed) in snapshot) if (sealed) names.add(name) else names.remove(name)
                }
            }
        }

        fun has_sealed_values(): Boolean {
            val started = synchronized(lock) {
                sealed_names?.let { return it.isNotEmpty() }
                if (pending == null) pending = ArrayList()
                epoch
            }
            main_thread_io_guard.check("SealedPrefs.has_sealed_values")
            val scanned = runCatching {
                delegate.all.filterValues { LockSeal.is_sealed(it as? String) }.keys.toHashSet()
            }.getOrNull()
            if (scanned == null) {
                reset()
                return false
            }
            synchronized(lock) {
                sealed_names?.let { return it.isNotEmpty() }
                if (epoch != started) return scanned.isNotEmpty()
                pending?.forEach { change -> change(scanned) }
                pending = null
                sealed_names = scanned
                return scanned.isNotEmpty()
            }
        }
    }

    companion object {
        private val states = java.util.Collections.synchronizedMap(java.util.WeakHashMap<SharedPreferences, SealedState>())

        private fun sealed_state_for(delegate: SharedPreferences): SealedState =
            synchronized(states) { states.getOrPut(delegate) { SealedState(delegate) } }

        fun prime(delegate: SharedPreferences) {
            runCatching { sealed_state_for(delegate).has_sealed_values() }
        }
    }
}
