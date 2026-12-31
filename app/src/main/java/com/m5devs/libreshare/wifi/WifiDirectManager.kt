package com.m5devs.libreshare.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface WifiDirectState {
    data object Idle : WifiDirectState
    data object Starting : WifiDirectState
    data class Active(val ssid: String, val passphrase: String, val hostIp: String) : WifiDirectState
    data class Error(val message: String) : WifiDirectState
}

/**
 * Owns the Wi-Fi Direct group used to share files. The phone is always the
 * group owner so its address is stable and clients only need SSID + passphrase.
 */
class WifiDirectManager(private val context: Context) {

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private val handler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<WifiDirectState>(WifiDirectState.Idle)
    val state: StateFlow<WifiDirectState> = _state.asStateFlow()

    private var groupInfoAttempts = 0
    private var retriedBusy = false

    val isSupported: Boolean
        get() = manager != null &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    val hasPermission: Boolean
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            isGranted(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    @SuppressLint("MissingPermission")
    fun startGroup() {
        val manager = manager
        if (manager == null || !isSupported) {
            _state.value = WifiDirectState.Error("This device does not support Wi-Fi Direct")
            return
        }
        if (!hasPermission) {
            _state.value = WifiDirectState.Error("Wi-Fi Direct permission is required")
            return
        }
        if (!wifiEnabled()) {
            _state.value = WifiDirectState.Error("Turn on Wi-Fi to create a group")
            return
        }
        if (_state.value is WifiDirectState.Active) return

        _state.value = WifiDirectState.Starting
        retriedBusy = false
        ensureChannel(manager) { ch ->
            registerReceiver()
            createGroup(manager, ch)
        }
    }

    @SuppressLint("MissingPermission")
    fun stopGroup() {
        handler.removeCallbacksAndMessages(null)
        val manager = manager
        val channel = channel
        if (manager != null && channel != null) {
            try {
                manager.removeGroup(channel, null)
            } catch (_: SecurityException) {
                // Permission was revoked while the group was active.
            }
        }
        unregisterReceiver()
        _state.value = WifiDirectState.Idle
    }

    /** Releases the channel; call from the host's onCleared. */
    fun release() {
        stopGroup()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                channel?.close()
            } catch (_: Exception) {
                // Channel already torn down.
            }
        }
        channel = null
    }

    @SuppressLint("MissingPermission")
    private fun createGroup(manager: WifiP2pManager, channel: WifiP2pManager.Channel) {
        try {
            manager.createGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    groupInfoAttempts = 0
                    requestGroupInfo()
                }

                override fun onFailure(reason: Int) {
                    if (reason == WifiP2pManager.BUSY && !retriedBusy) {
                        retriedBusy = true
                        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() = createGroup(manager, channel)
                            override fun onFailure(reason: Int) = fail(reason)
                        })
                    } else {
                        fail(reason)
                    }
                }
            })
        } catch (e: SecurityException) {
            _state.value = WifiDirectState.Error("Wi-Fi Direct permission was denied")
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupInfo() {
        val manager = manager ?: return
        val channel = channel ?: return
        try {
            manager.requestGroupInfo(channel) { group ->
                val ssid = group?.networkName.orEmpty()
                if (ssid.isEmpty()) {
                    // The group exists before its details are populated.
                    if (groupInfoAttempts < MAX_GROUP_INFO_ATTEMPTS) {
                        groupInfoAttempts++
                        handler.postDelayed({ requestGroupInfo() }, GROUP_INFO_RETRY_MS)
                    } else if (_state.value is WifiDirectState.Starting) {
                        _state.value = WifiDirectState.Error("Group started but no network details were reported")
                    }
                    return@requestGroupInfo
                }
                publishActive(ssid, group?.passphrase.orEmpty())
            }
        } catch (e: SecurityException) {
            _state.value = WifiDirectState.Error("Wi-Fi Direct permission was denied")
        }
    }

    @SuppressLint("MissingPermission")
    private fun publishActive(ssid: String, passphrase: String) {
        val manager = manager ?: return
        val channel = channel ?: return
        val fallbackIp = DEFAULT_GROUP_OWNER_IP
        _state.value = WifiDirectState.Active(ssid, passphrase, fallbackIp)

        try {
            manager.requestConnectionInfo(channel) { info ->
                val ip = info?.groupOwnerAddress?.hostAddress
                if (!ip.isNullOrEmpty()) {
                    _state.value = WifiDirectState.Active(ssid, passphrase, ip)
                }
            }
        } catch (_: SecurityException) {
            // Keep the fallback address.
        }
    }

    private fun ensureChannel(
        manager: WifiP2pManager,
        onReady: (WifiP2pManager.Channel) -> Unit,
    ) {
        channel?.let {
            onReady(it)
            return
        }
        try {
            val newChannel = manager.initialize(
                context,
                Looper.getMainLooper(),
                WifiP2pManager.ChannelListener {
                    channel = null
                    if (_state.value !is WifiDirectState.Idle) {
                        _state.value = WifiDirectState.Error("The Wi-Fi Direct channel was lost")
                    }
                },
            )
            if (newChannel == null) {
                _state.value = WifiDirectState.Error("Could not open the Wi-Fi Direct channel")
                return
            }
            channel = newChannel
            onReady(newChannel)
        } catch (e: SecurityException) {
            _state.value = WifiDirectState.Error("Wi-Fi Direct permission was denied")
        }
    }

    private fun fail(reason: Int) {
        val message = when (reason) {
            WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported on this device"
            WifiP2pManager.BUSY -> "Wi-Fi is busy, try again in a moment"
            else -> "Could not start the Wi-Fi Direct group"
        }
        _state.value = WifiDirectState.Error(message)
    }

    private fun wifiEnabled(): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        return wifi?.isWifiEnabled == true
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun registerReceiver() {
        if (receiver != null) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        val p2pReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val enabled = intent.getIntExtra(
                            WifiP2pManager.EXTRA_WIFI_STATE,
                            WifiP2pManager.WIFI_P2P_STATE_DISABLED,
                        ) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        if (!enabled && _state.value !is WifiDirectState.Idle) {
                            _state.value = WifiDirectState.Error("Wi-Fi was turned off")
                        }
                    }

                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        if (_state.value is WifiDirectState.Starting ||
                            _state.value is WifiDirectState.Active
                        ) {
                            requestGroupInfo()
                        }
                    }
                }
            }
        }
        receiver = p2pReceiver
        ContextCompat.registerReceiver(
            context,
            p2pReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun unregisterReceiver() {
        val current = receiver ?: return
        receiver = null
        try {
            context.unregisterReceiver(current)
        } catch (_: IllegalArgumentException) {
            // Receiver was already unregistered.
        }
    }

    companion object {
        const val DEFAULT_GROUP_OWNER_IP = "192.168.49.1"
        private const val MAX_GROUP_INFO_ATTEMPTS = 8
        private const val GROUP_INFO_RETRY_MS = 750L
    }
}
