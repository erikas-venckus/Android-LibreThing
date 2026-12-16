package io.github.seky443.librething.ui.settings

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import io.github.seky443.librething.util.StoredLogin
import io.github.seky443.librething.service.SpotifyConnectServiceState
import io.github.seky443.librething.service.SpotifyConnectService
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.seky443.librething.GoLibrespotApplication
import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.data.GoLibrespotConfig
import io.github.seky443.librething.util.BatteryOptimizationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private companion object {
        const val SERVICE_STOP_TIMEOUT_MS = 5_000L
        const val ENGINE_EXIT_GRACE_MS = 3_500L
    }

    private val settingsRepository = (application as GoLibrespotApplication).settingsRepository

    val goLibrespotConfig: StateFlow<GoLibrespotConfig> = settingsRepository.goLibrespotConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GoLibrespotConfig())

    val appPreferences: StateFlow<AppPreferences> = settingsRepository.appPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences())

    private val _isBatteryOptimizationExempt = MutableStateFlow(false)
    val isBatteryOptimizationExempt: StateFlow<Boolean> = _isBatteryOptimizationExempt.asStateFlow()

    fun refreshBatteryOptimizationStatus() {
        _isBatteryOptimizationExempt.value =
            BatteryOptimizationHelper.isIgnoringBatteryOptimizations(getApplication())
    }

    private val _hasStoredLogin = MutableStateFlow(false)
    val hasStoredLogin: StateFlow<Boolean> = _hasStoredLogin.asStateFlow()
    private val _clearingLogin = MutableStateFlow(false)
    val clearingLogin: StateFlow<Boolean> = _clearingLogin.asStateFlow()

    fun refreshStoredLogin() = viewModelScope.launch(Dispatchers.IO) {
        _hasStoredLogin.value = StoredLogin.exists(getApplication())
    }

    /** Stops the server if it runs, waits for the engine to have exited (it writes the login back
     * on the way out otherwise), then removes the stored login. [onDone] gets whether it worked. */
    fun clearStoredLogin(onDone: (Boolean) -> Unit) = viewModelScope.launch {
        if (_clearingLogin.value) return@launch
        _clearingLogin.value = true
        val app = getApplication<Application>()
        if (SpotifyConnectServiceState.isServiceRunning.value) {
            SpotifyConnectService.stop(app)
            withTimeoutOrNull(SERVICE_STOP_TIMEOUT_MS) { SpotifyConnectServiceState.isServiceRunning.first { !it } }
            // The engine gets a few seconds to exit before it is killed.
            delay(ENGINE_EXIT_GRACE_MS)
        }
        val ok = withContext(Dispatchers.IO) { StoredLogin.clear(app) }
        _hasStoredLogin.value = withContext(Dispatchers.IO) { StoredLogin.exists(app) }
        _clearingLogin.value = false
        onDone(ok)
    }

    fun updateConfig(transform: (GoLibrespotConfig) -> GoLibrespotConfig) {
        viewModelScope.launch { settingsRepository.updateGoLibrespotConfig(transform) }
    }

    fun updateAppPreferences(transform: (AppPreferences) -> AppPreferences) {
        viewModelScope.launch { settingsRepository.updateAppPreferences(transform) }
    }
}
