package io.github.seky443.librething.ui.screensaver

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.dreams.DreamService
import android.view.KeyEvent
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.seky443.librething.GoLibrespotApplication
import io.github.seky443.librething.MainActivity
import io.github.seky443.librething.service.SpotifyConnectService
import io.github.seky443.librething.service.SpotifyConnectServiceState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import io.github.seky443.librething.ui.dashboard.DashboardViewModel

/**
 * LibreThing as an Android screensaver, showing [ScreensaverContent]: from Android 13 on, where a
 * screensaver's window belongs to an activity, the whole app runs in it. The system offers it unless
 * the setting has switched the component off; the user picks it in Android's own screensaver
 * settings.
 *
 * Compose and the view model need the owners an activity would provide, so the service is them.
 */
class ScreensaverService :
    DreamService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner,
    OnBackPressedDispatcherOwner,
    HasDefaultViewModelProviderFactory {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    // Back goes to whatever on screen wants it (closing Settings, say), and otherwise leaves.
    override val onBackPressedDispatcher = OnBackPressedDispatcher { finish() }

    // The app's view models need the application handed to them.
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = ViewModelProvider.AndroidViewModelFactory.getInstance(application)
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras().apply { set(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY, application) }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Touches operate the app, at the brightness it has when open.
        isInteractive = true
        isScreenBright = true
        val window = window ?: return
        val fullApp = window.context is Activity
        if (!fullApp) {
            isFullscreen = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Registered before the dispatcher's own, which therefore takes precedence while
            // something on screen wants back.
            window.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
            onBackPressedDispatcher.setOnBackInvokedDispatcher(window.onBackInvokedDispatcher)
        }
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeViewModelStoreOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        window.decorView.setViewTreeOnBackPressedDispatcherOwner(this)
        val repository = (application as GoLibrespotApplication).settingsRepository
        val viewModel = ViewModelProvider(this)[DashboardViewModel::class.java]
        setContentView(
            // The activity's context, where there is one: the app's dialogs and sheets need it.
            ComposeView(if (fullApp) window.context else this).apply {
                setContent {
                    val prefs by repository.appPreferences.collectAsState(initial = null)
                    prefs?.let {
                        ScreensaverContent(
                            prefs = it,
                            preferences = repository.appPreferences,
                            viewModel = viewModel,
                            fullApp = fullApp,
                            onOpenApp = ::openApp,
                            onExit = ::finish,
                        )
                    }
                }
            },
        )
    }

    /** Back as a key, before Android 13 reports it as a gesture callback. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // Whether this dream is what started the server, and so what stops it again.
    private var startedServer = false

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        lifecycleScope.launch {
            val repository = (application as GoLibrespotApplication).settingsRepository
            val screensaverOnly = repository.appPreferences.first().screensaverOnlyModeEnabled
            // The dream may have ended while the setting loaded; nobody would stop a server started now.
            if (lifecycleRegistry.currentState != Lifecycle.State.RESUMED) return@launch
            if (screensaverOnly && !SpotifyConnectServiceState.isServiceRunning.value) {
                startedServer = try {
                    SpotifyConnectService.start(applicationContext, controllerOnly = true)
                    true
                } catch (e: IllegalStateException) {
                    // Android may refuse a foreground service from here; the screensaver just has no player then.
                    false
                }
            }
        }
    }

    override fun onDreamingStopped() {
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        stopServerIfStarted()
        super.onDreamingStopped()
    }

    private fun stopServerIfStarted() {
        if (!startedServer) return
        startedServer = false
        SpotifyConnectService.stop(applicationContext)
    }

    override fun onDestroy() {
        stopServerIfStarted()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private fun component(context: Context) = ComponentName(context, ScreensaverService::class.java)

        fun isRegistered(context: Context): Boolean =
            context.packageManager.getComponentEnabledSetting(component(context)) !=
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED

        fun setRegistered(context: Context, registered: Boolean) {
            context.packageManager.setComponentEnabledSetting(
                component(context),
                // "Default" is the manifest's own state: on.
                if (registered) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        /** Android's screensaver settings; false if this device has no such screen. */
        fun openSystemSettings(context: Context): Boolean = try {
            context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }
}
