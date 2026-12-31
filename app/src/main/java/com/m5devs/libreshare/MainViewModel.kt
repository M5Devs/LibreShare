package com.m5devs.libreshare

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.m5devs.libreshare.server.LocalWebServer
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.wifi.WifiDirectState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val _service = MutableStateFlow<ShareForegroundService?>(null)
    private val pendingFiles = mutableListOf<Uri>()

    val wifiState: StateFlow<WifiDirectState> = _service
        .flatMapLatest { it?.wifiState ?: flowOf(WifiDirectState.Idle) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, WifiDirectState.Idle)

    val serverRunning: StateFlow<Boolean> = _service
        .flatMapLatest { it?.serverRunning ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val serverPort: StateFlow<Int> = _service
        .flatMapLatest { it?.serverPort ?: flowOf(LocalWebServer.DEFAULT_PORT) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LocalWebServer.DEFAULT_PORT)

    val serverError: StateFlow<String?> = _service
        .flatMapLatest { it?.serverError ?: flowOf<String?>(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val files: StateFlow<List<SharedFile>> = _service
        .flatMapLatest { it?.files ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val addingFiles: StateFlow<Boolean> = _service
        .flatMapLatest { it?.addingFiles ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = (binder as? ShareForegroundService.LocalBinder)?.service ?: return
            _service.value = service
            if (pendingFiles.isNotEmpty()) {
                service.addFiles(pendingFiles.toList())
                pendingFiles.clear()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            _service.value = null
        }
    }

    init {
        app.bindService(
            Intent(app, ShareForegroundService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
    }

    fun startGroup() = ShareForegroundService.startGroup(app)

    fun stopGroup() = ShareForegroundService.stopGroup(app)

    fun stopEverything() = ShareForegroundService.stopAll(app)

    fun setServerEnabled(enabled: Boolean) {
        if (enabled) ShareForegroundService.startServer(app) else ShareForegroundService.stopServer(app)
    }

    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val service = _service.value
        if (service != null) service.addFiles(uris) else pendingFiles.addAll(uris)
    }

    override fun onCleared() {
        runCatching { app.unbindService(connection) }
        super.onCleared()
    }
}
