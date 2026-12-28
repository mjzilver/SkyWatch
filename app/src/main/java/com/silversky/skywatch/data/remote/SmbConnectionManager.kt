package com.silversky.skywatch.data.remote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.silversky.core.logger.Logger
import com.silversky.core.model.SmbEntry
import com.silversky.core.model.SmbEntryType
import com.silversky.core.model.SmbServer
import com.silversky.core.smb.SmbClient
import com.silversky.skywatch.error.AppErrorEvent
import com.silversky.skywatch.error.AppErrorReporter
import com.silversky.skywatch.model.BrowserTab
import com.silversky.skywatch.model.SavedServer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ConnectionState {
  data object Disconnected : ConnectionState

  data object Connecting : ConnectionState

  data class Connected(val client: SmbClient, val server: SmbServer) : ConnectionState

  data class Error(val message: String) : ConnectionState
}

@Singleton
class SmbConnectionManager
@Inject
constructor(
    private val logger: Logger,
) {
  private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
  val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

  private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  init {
    lifecycleScope.launch {
      AppErrorReporter.events.collectLatest { event ->
        when (event) {
          is AppErrorEvent.ConnectionLost,
          is AppErrorEvent.Unhandled -> disconnect()
        }
      }
    }
  }

  var smbClient by mutableStateOf<SmbClient?>(null)
    private set

  var currentSavedServer by mutableStateOf<SavedServer?>(null)
    private set

  var selectedServer by mutableStateOf<SmbServer?>(null)
    private set

  var selectedShare by mutableStateOf<SmbEntry?>(null)
    private set

  var selectedFile by mutableStateOf<SmbEntry?>(null)
    private set

  var selectedSeriesTitle by mutableStateOf<String?>(null)
    private set

  var lastBrowserTab by mutableStateOf(BrowserTab.Folders)
    private set

  suspend fun connect(savedServer: SavedServer) =
      withContext(Dispatchers.IO) {
        if (_connectionState.value is ConnectionState.Connecting) return@withContext

        currentSavedServer = savedServer
        disconnect()
        _connectionState.value = ConnectionState.Connecting

        val client =
            SmbClient(
                logger = logger,
                onConnectionLost = { serverName ->
                  AppErrorReporter.report(AppErrorEvent.ConnectionLost(serverName))
                },
            )
        try {
          if (savedServer.isGuest) {
            client.connectAsGuest(server = savedServer.server)
          } else {
            client.connect(
                server = savedServer.server,
                username = savedServer.username,
                password = savedServer.password,
            )
          }

          smbClient = client
          selectedServer = savedServer.server
          selectedShare = null
          selectedFile = null

          _connectionState.value = ConnectionState.Connected(client, savedServer.server)
        } catch (e: Exception) {
          logger.error("Failed to connect to ${savedServer.server.ipAddress}", e)
          client.close()
          _connectionState.value = ConnectionState.Error(e.message ?: "Connection failed")
        }
      }

  suspend fun reconnect(): Boolean =
      withContext(Dispatchers.IO) {
        val saved = currentSavedServer ?: return@withContext false
        try {
          disconnect()
          _connectionState.value = ConnectionState.Connecting

          val client =
              SmbClient(
                  logger = logger,
                  onConnectionLost = { serverName ->
                    AppErrorReporter.report(AppErrorEvent.ConnectionLost(serverName))
                  },
              )
          if (saved.isGuest) {
            client.connectAsGuest(server = saved.server)
          } else {
            client.connect(
                server = saved.server,
                username = saved.username,
                password = saved.password,
            )
          }

          smbClient = client
          selectedServer = saved.server
          _connectionState.value = ConnectionState.Connected(client, saved.server)
          true
        } catch (e: Exception) {
          logger.error("Failed to reconnect with fresh connection", e)
          disconnect()
          _connectionState.value = ConnectionState.Error(e.message ?: "Reconnection failed")
          false
        }
      }

  fun onShareSelected(share: SmbEntry) {
    selectedShare = share
  }

  fun onFileSelected(file: SmbEntry) {
    selectedFile = file
  }

  fun selectFileByPath(path: String, name: String) {
    val share = selectedShare?.shareName ?: return
    selectedFile =
        SmbEntry(
            name = name,
            path = path,
            type = SmbEntryType.File,
            shareName = share,
        )
  }

  fun onSeriesSelected(title: String) {
    selectedSeriesTitle = title
  }

  fun onTabSelected(tab: BrowserTab) {
    lastBrowserTab = tab
  }

  fun clearFile() {
    selectedFile = null
  }

  fun clearShare() {
    selectedShare = null
  }

  suspend fun disconnect() {
    val client = smbClient
    smbClient = null
    selectedServer = null
    selectedShare = null
    selectedFile = null
    _connectionState.value = ConnectionState.Disconnected

    withContext(Dispatchers.IO) {
      try {
        client?.close()
      } catch (e: Exception) {
        logger.error("Error closing SMB Client", e)
      }
    }
  }
}
