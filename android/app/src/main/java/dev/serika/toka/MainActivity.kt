package dev.serika.toka

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.serika.toka.push.Push
import dev.serika.toka.ui.Shell
import dev.serika.toka.ui.TokaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var route by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val store = (application as TokaApp).store
        store.restore()
        if (savedInstanceState == null) route = routeOf(intent)

        setContent {
            TokaTheme {
                Shell(store, route) { route = null }

                LifecycleResumeEffect(store.signedIn, store.guest) {
                    val job = store.scope.launch {
                        store.loadMe()
                        // What came in since is offered, not pushed under your finger (store.live).
                        if (!store.forYou.loaded) store.forYou.refreshIfStale()
                        while (true) {
                            store.loadUnread()
                            delay(45_000)
                        }
                    }
                    if (store.signedIn || store.guest) store.live.start()
                    onPauseOrDispose {
                        job.cancel()
                        store.live.stop()
                    }
                }

                // Ask once, a moment after signing in; Settings has the switch from then on.
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) Push.register(store) }
                LaunchedEffect(store.signedIn) {
                    if (!store.signedIn) return@LaunchedEffect
                    val allowed = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    delay(1_500)
                    if (allowed) return@LaunchedEffect Push.register(store)
                    val prefs = getSharedPreferences("app", MODE_PRIVATE)
                    if (!prefs.getBoolean("asked-push", false)) {
                        prefs.edit { putBoolean("asked-push", true) }
                        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        routeOf(intent)?.let { route = it }
    }

    /** From a notification, or a toka.serika.dev link. */
    private fun routeOf(intent: Intent): String? = intent.getStringExtra(ROUTE)
        ?: intent.data?.let { uri -> (uri.encodedPath ?: "/") + (uri.encodedQuery?.let { "?$it" } ?: "") }

    companion object {
        const val ROUTE = "route"
    }
}
