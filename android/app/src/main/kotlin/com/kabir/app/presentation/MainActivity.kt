package com.kabir.app.presentation

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kabir.app.engine
import com.kabir.app.overlay.FloatingService
import com.kabir.app.permissions.Permissions

enum class Page { HOME, SETTINGS, PERMISSIONS, MEMORY, AGENT, ROUTINES, MISSIONS }

class MainActivity : ComponentActivity() {
    private var requested by mutableStateOf<Page?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // System splash first (instant, offline); the cinematic one below takes over seamlessly.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) read(intent)
        val animationsOn = android.provider.Settings.Global.getFloat(
            contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        ) > 0f
        val deepLink = intent?.hasExtra(EXTRA_PAGE) == true || intent?.hasExtra(EXTRA_ROUTINE) == true
        setContent {
            KabirTheme {
                // Plays once per launch. The home screen and backend checks run underneath it from the first frame.
                var showSplash by remember {
                    val play = !SplashState.played && animationsOn && !deepLink
                    SplashState.played = true
                    mutableStateOf(play)
                }
                Box(Modifier.fillMaxSize()) {
                    Root()
                    if (showSplash) KabirSplash { showSplash = false }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent?) {
        requested = Page.entries.firstOrNull { it.name == intent?.getStringExtra(EXTRA_PAGE) }
        // From a scheduled-routine notification or a home-screen shortcut: the user just tapped it, so run it now.
        intent?.getStringExtra(EXTRA_ROUTINE)?.let { id ->
            intent.removeExtra(EXTRA_ROUTINE)
            (application as com.kabir.app.KabirApp).engine.runRoutineById(id)
            requested = Page.MISSIONS
        }
    }

    @Composable
    private fun Root() {
        val context = LocalContext.current
        val engine = context.engine
        var page by rememberSaveable { mutableStateOf(Page.HOME) }
        var explainOverlay by rememberSaveable { mutableStateOf(false) }
        var waitingForOverlay by rememberSaveable { mutableStateOf(false) }
        val ui by engine.ui.collectAsStateWithLifecycle()
        val settings by engine.settings.collectAsStateWithLifecycle()
        val floating by FloatingService.running.collectAsStateWithLifecycle()

        val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) engine.toggleListening()
            else engine.note("Microphone permission was denied. Enable it in Permissions, or just type.")
        }
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (!FloatingService.start(context)) engine.note("The floating assistant couldn't start.")
        }
        fun startFloating() {
            // The ongoing notification holds the Stop button, so ask to show it first.
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                !Permissions.granted(context, Manifest.permission.POST_NOTIFICATIONS)
            ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else if (!FloatingService.start(context)) engine.note("The floating assistant couldn't start.")
        }
        fun toggleFloating() {
            when {
                floating -> FloatingService.stop(context)
                Settings.canDrawOverlays(context) -> startFloating()
                else -> explainOverlay = true
            }
        }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Back from the overlay settings screen, or restoring after a reboot or system kill.
                if (waitingForOverlay) {
                    waitingForOverlay = false
                    if (Settings.canDrawOverlays(context)) startFloating()
                    else engine.note("Overlay access is still off, so the floating assistant can't appear.")
                } else if (FloatingService.isEnabled(context) && !FloatingService.running.value) {
                    if (!FloatingService.start(context)) {
                        FloatingService.stop(context)
                        engine.note("Floating assistant stopped: 'Display over other apps' access is off. Tap the floating icon to restore it.")
                    }
                }
                // A tool needed access: show the page that explains it.
                engine.accessRequests.collect { page = Page.PERMISSIONS }
            }
        }
        LaunchedEffect(requested) {
            requested?.let { page = it }
            requested = null
        }
        BackHandler(page != Page.HOME) { page = if (page == Page.ROUTINES || page == Page.MISSIONS) Page.AGENT else Page.HOME }

        when (page) {
            Page.HOME -> HomeScreen(
                ui = ui,
                settings = settings,
                engine = engine,
                floating = floating,
                onFloating = { toggleFloating() },
                onSettings = { page = Page.SETTINGS },
                onProfile = { page = Page.MEMORY },
                onAgent = { page = Page.AGENT },
                onMissions = { page = Page.MISSIONS },
                onMic = {
                    if (Permissions.granted(context, Manifest.permission.RECORD_AUDIO)) engine.toggleListening()
                    else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
            )
            Page.SETTINGS -> SettingsScreen(
                ui, settings, engine, floating,
                onFloating = { toggleFloating() }, onBack = { page = Page.HOME }, onNavigate = { page = it },
            )
            Page.PERMISSIONS -> PermissionsScreen(onBack = { page = Page.HOME })
            Page.MEMORY -> MemoryScreen(engine, onBack = { page = Page.HOME })
            Page.AGENT -> AgentScreen(engine, onBack = { page = Page.HOME }, onRoutines = { page = Page.ROUTINES }, onMissions = { page = Page.MISSIONS }, onMemory = { page = Page.MEMORY })
            Page.MISSIONS -> MissionsScreen(engine, onBack = { page = Page.AGENT })
            Page.ROUTINES -> RoutinesScreen(engine, onBack = { page = Page.AGENT })
        }

        if (explainOverlay) AlertDialog(
            onDismissRequest = { explainOverlay = false },
            title = { Text("Enable Floating Assistant") },
            text = {
                Text(
                    "Android will ask you to allow Kabir to display over other apps. Kabir shows a small button you can " +
                        "drag and tap. It does not read your screen, and the microphone stays off until you tap it.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    explainOverlay = false
                    waitingForOverlay = true
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                        )
                    }
                }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { explainOverlay = false }) { Text("Not now") } },
        )
        PromptHost(ui.prompt, engine)
    }

    override fun onStart() {
        super.onStart()
        engine.surfaceShown()
        engine.checkConnection(fresh = false)
    }

    // Never keep the microphone open once the app is not visible.
    override fun onStop() {
        engine.surfaceHidden()
        super.onStop()
    }

    companion object { const val EXTRA_PAGE = "page"; const val EXTRA_ROUTINE = "routine" }
}
