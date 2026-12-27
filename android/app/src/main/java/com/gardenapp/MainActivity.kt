package com.gardenapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.lifecycleScope
import com.gardenapp.core.dataStore
import com.gardenapp.core.network.AuthConfig
import com.gardenapp.core.network.ServerConfig
import com.gardenapp.core.notifications.InAppNotifier
import com.gardenapp.core.ui.components.OfflineBanner
import com.gardenapp.core.ui.theme.GardenAppTheme
import com.gardenapp.core.util.NetworkMonitor
import com.gardenapp.feature.auth.AUTH_TOKEN_KEY
import com.gardenapp.feature.auth.LoginScreen
import com.gardenapp.navigation.GardenNavGraph
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

val SERVER_URL_KEY = stringPreferencesKey("server_url")

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var inAppNotifier: InAppNotifier

    override fun onStart() {
        super.onStart()
        inAppNotifier.isForeground = true
    }

    override fun onStop() {
        inAppNotifier.isForeground = false
        super.onStop()
    }

    // Keeps the system splash up until DataStore has delivered its first value,
    // so the user never sees the blank-spinner frame below. Set from a plain
    // coroutine, not from composition: the splash blocks drawing, and under the
    // Compose test rule composition only advances once the UI is idle, so a
    // composition-side flag deadlocked every instrumented test.
    @Volatile private var prefsLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { !prefsLoaded }
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            dataStore.data.first()
            prefsLoaded = true
        }
        enableEdgeToEdge()
        setContent {
            // null = DataStore not loaded yet (brief); drives both the server
            // URL and the login gate.
            val prefs by dataStore.data.collectAsState(initial = null)
            val serverUrl = prefs?.get(SERVER_URL_KEY)
            val authToken = prefs?.get(AUTH_TOKEN_KEY)

            LaunchedEffect(serverUrl) {
                serverUrl?.let { ServerConfig.baseUrl = it }
            }
            LaunchedEffect(authToken) {
                AuthConfig.token = authToken
            }

            val isOnline by networkMonitor.isOnline.collectAsState(initial = true)

            GardenAppTheme {
                when {
                    prefs == null -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }

                    // Login is always daylight (dark ink on paper): the window
                    // background is Theme.Material.Light white, so dark-mode
                    // text would render white-on-white here.
                    authToken == null -> GardenAppTheme(darkTheme = false) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) { LoginScreen() }
                    }

                    else -> {
                        // In-app "toast" overlay for notification events that
                        // arrive while the app is open (see InAppNotifier).
                        val snackbarHostState = remember { SnackbarHostState() }
                        LaunchedEffect(Unit) {
                            inAppNotifier.events.collect { event ->
                                snackbarHostState.showSnackbar(
                                    "${event.title}: ${event.message}")
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                OfflineBanner(isOffline = !isOnline)
                                // The banner takes the status bar's space, so the screen below must not.
                                Box(
                                    if (isOnline) Modifier
                                    else Modifier.consumeWindowInsets(WindowInsets.statusBars),
                                ) { GardenNavGraph() }
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }
        }
    }
}
