package com.m5devs.libreshare.auth

import android.content.Context

interface AuthSettings {
    var mode: AuthMode
}

class SharedPreferencesAuthSettings(context: Context) : AuthSettings {

    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override var mode: AuthMode
        get() = runCatching {
            AuthMode.valueOf(preferences.getString(KEY_MODE, AuthMode.PIN.name).orEmpty())
        }.getOrDefault(AuthMode.PIN)
        set(value) {
            preferences.edit().putString(KEY_MODE, value.name).apply()
        }

    private companion object {
        const val PREFERENCES_NAME = "libreshare_auth"
        const val KEY_MODE = "auth_mode"
    }
}

class InMemoryAuthSettings(override var mode: AuthMode = AuthMode.PIN) : AuthSettings
