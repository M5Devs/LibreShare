package com.m5devs.libreshare.network

import android.content.Context

enum class NetworkMode {
    WIFI_DIRECT,
    LAN,
}

class NetworkModeStore(context: Context) {

    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    var mode: NetworkMode
        get() = runCatching {
            NetworkMode.valueOf(
                preferences.getString(KEY_MODE, NetworkMode.WIFI_DIRECT.name).orEmpty(),
            )
        }.getOrDefault(NetworkMode.WIFI_DIRECT)
        set(value) {
            preferences.edit().putString(KEY_MODE, value.name).apply()
        }

    private companion object {
        const val PREFERENCES_NAME = "libreshare_network"
        const val KEY_MODE = "network_mode"
    }
}
