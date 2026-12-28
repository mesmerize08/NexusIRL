package io.github.mesmerize08.nexusirl

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.github.mesmerize08.nexusirl.chat.ChatController
import io.github.mesmerize08.nexusirl.diagnostics.Diagnostics
import io.github.mesmerize08.nexusirl.location.LocationController
import io.github.mesmerize08.nexusirl.media.pipeline.VideoEncoderSettings
import io.github.mesmerize08.nexusirl.moblink.MoblinkController
import io.github.mesmerize08.nexusirl.moblink.MoblinkStreamerController
import io.github.mesmerize08.nexusirl.obs.ObsController
import io.github.mesmerize08.nexusirl.remote.RemoteControlAssistantController
import io.github.mesmerize08.nexusirl.remote.RemoteControlController
import io.github.mesmerize08.nexusirl.settings.MoblinSettingsUrl
import io.github.mesmerize08.nexusirl.settings.QuickButtonType
import io.github.mesmerize08.nexusirl.stream.Microphones
import io.github.mesmerize08.nexusirl.stream.StreamConfig
import io.github.mesmerize08.nexusirl.stream.StreamController
import io.github.mesmerize08.nexusirl.stream.ThermalState
import io.github.mesmerize08.nexusirl.ui.AlertToastHost
import io.github.mesmerize08.nexusirl.ui.CameraPreview
import io.github.mesmerize08.nexusirl.ui.ChatControls
import io.github.mesmerize08.nexusirl.ui.ChatOverlay
import io.github.mesmerize08.nexusirl.ui.ChatSettingsScreen
import io.github.mesmerize08.nexusirl.ui.ConnectionPrioritiesScreen
import io.github.mesmerize08.nexusirl.ui.ImportExportScreen
import io.github.mesmerize08.nexusirl.ui.LiveStatusBar
import io.github.mesmerize08.nexusirl.ui.LocationScreen
import io.github.mesmerize08.nexusirl.ui.LutsScreen
import io.github.mesmerize08.nexusirl.ui.MoblinkScreen
import io.github.mesmerize08.nexusirl.ui.ObsScreen
import io.github.mesmerize08.nexusirl.ui.QuickButtonBar
import io.github.mesmerize08.nexusirl.ui.QuickButtonsScreen
import io.github.mesmerize08.nexusirl.ui.RemoteAssistantScreen
import io.github.mesmerize08.nexusirl.ui.RemoteControlScreen
import io.github.mesmerize08.nexusirl.ui.RemoteImportDialog
import io.github.mesmerize08.nexusirl.ui.SceneEditorScreen
import io.github.mesmerize08.nexusirl.ui.ScenePicker
import io.github.mesmerize08.nexusirl.ui.ScenesScreen
import io.github.mesmerize08.nexusirl.ui.SensitiveClipboard
import io.github.mesmerize08.nexusirl.ui.SettingsLinkDialog
import io.github.mesmerize08.nexusirl.ui.StreamEditorScreen
import io.github.mesmerize08.nexusirl.ui.StreamsScreen
import io.github.mesmerize08.nexusirl.ui.TallyOverlay
import io.github.mesmerize08.nexusirl.ui.TwitchBannersView
import io.github.mesmerize08.nexusirl.ui.WidgetEditorScreen
import io.github.mesmerize08.nexusirl.ui.WidgetsScreen
import io.github.mesmerize08.nexusirl.ui.summary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    /** A `moblin://` link waiting for confirmation. */
    private val pendingLink = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleLinkIntent(intent)
        }
        // Stream editors and import/export can show stream keys (docs/PORT_PLAN.md §9.4).
        // Debug builds only: automated UI tests may turn it off to take screenshots.
        if (!(BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_DEBUG_NO_SECURE, false))) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        requestPermissionsIfNeeded()
        followOrientationSettings()
        updateDisplayRotation()
        ChatController.start(this)
        LocationController.start(this)
        RemoteControlController.start(this)
        RemoteControlAssistantController.start(this)
        MoblinkController.start(this)
        MoblinkStreamerController.start(this)
        ObsController.start(this)
        Microphones.start(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                // Android 15+ draws edge to edge: keep content clear of the system bars, the camera
                // cutout and the keyboard (landscape puts the navigation bar on the side).
                Surface(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        App(pendingLink)
                        AlertToastHost(Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
                    }
                }
            }
        }
        // Debug builds only: allow automated tests to start a stream via an intent extra.
        if (BuildConfig.DEBUG) {
            intent.getStringExtra(EXTRA_DEBUG_URL)?.let {
                val video = DEFAULT_SETTINGS.copy(hevc = intent.getBooleanExtra(EXTRA_DEBUG_HEVC, false))
                StreamController.goLive(this, StreamConfig(url = it, video = video, srtLatency = 2000))
            }
        }
    }

    /**
     * Turning the phone 180 degrees (one landscape to the other) changes the display rotation
     * without a configuration change, so onConfigurationChanged never runs; the display listener
     * does, and keeps the camera picture upright (found on a Galaxy S26 Ultra).
     */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) = updateDisplayRotation()

        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    override fun onStart() {
        super.onStart()
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        updateDisplayRotation()
        StreamController.ensureDefaultScenes(this)
        StreamController.ensureBundledLuts(this)
        StreamController.ensureQuickButtons(this)
        StreamController.ensureBitratePresets(this)
        StreamController.setUiVisible(this, true)
    }

    override fun onStop() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        StreamController.setUiVisible(this, false)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        SensitiveClipboard.onWindowFocusChanged(hasFocus)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLinkIntent(intent)
    }

    private fun handleLinkIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW && intent.data?.scheme.equals("moblin", ignoreCase = true)) {
            pendingLink.value = intent.dataString
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        updateDisplayRotation()
    }

    /**
     * Upstream `updateOrientationLock`: the UI is portrait for portrait streams and with the
     * Portrait quick button, otherwise landscape either way round.
     */
    private fun followOrientationSettings() {
        val store = StreamController.settings(this)
        lifecycleScope.launch {
            store.database
                .map { database -> database.selectedStream?.portrait == true || database.portrait }
                .distinctUntilChanged()
                .collect { portraitUi ->
                    requestedOrientation = if (portraitUi) {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }
                    updateDisplayRotation()
                }
        }
    }

    private fun updateDisplayRotation() {
        val rotation = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            display?.rotation
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
        val degrees = when (rotation) {
            android.view.Surface.ROTATION_90 -> 90
            android.view.Surface.ROTATION_180 -> 180
            android.view.Surface.ROTATION_270 -> 270
            else -> 0
        }
        StreamController.setDisplayRotation(degrees)
    }

    private fun requestPermissionsIfNeeded() {
        val wanted = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        // The notification permission exists from Android 13.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }
        // Location only when it is turned on (text and map widgets).
        if (StreamController.settings(this).current.location.enabled) {
            wanted += Manifest.permission.ACCESS_FINE_LOCATION
            wanted += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        val missing = wanted
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            permissionRequest.launch(missing.toTypedArray())
        }
    }

    // Registered before the activity starts, as the Activity Result API requires.
    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.CAMERA] == true) {
            StreamController.cameraPermissionGranted()
        }
        LocationController.start(this)
    }

    companion object {
        const val EXTRA_DEBUG_URL = "debug_url"
        const val EXTRA_DEBUG_HEVC = "debug_hevc"
        const val EXTRA_DEBUG_NO_SECURE = "debug_no_secure"
        val DEFAULT_SETTINGS = VideoEncoderSettings(width = 1280, height = 720, fps = 30, bitrate = 3_000_000)
    }
}

/** App screens (simple state-based navigation). */
private sealed interface Screen {
    data object Main : Screen

    data object Streams : Screen

    data class EditStream(val id: UUID?) : Screen

    data object ImportExport : Screen

    data object Scenes : Screen

    data class EditScene(val id: UUID) : Screen

    data object Widgets : Screen

    data class EditWidget(val id: UUID) : Screen

    data object Luts : Screen

    data object Chat : Screen

    data object QuickButtons : Screen

    data object Location : Screen

    data object RemoteControl : Screen

    data object Moblink : Screen

    data object RemoteAssistant : Screen

    data object Obs : Screen

    data class ConnectionPriorities(val streamId: UUID) : Screen
}

@Composable
private fun App(pendingLink: MutableStateFlow<String?>) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val store = remember { StreamController.settings(context) }
    val status by StreamController.status.collectAsState()
    val database by store.database.collectAsState()
    val link by pendingLink.collectAsState()
    // Upstream handleSettingsUrls: links are rejected while live and validated before anything else.
    var parsedLink by remember { mutableStateOf<MoblinSettingsUrl?>(null) }
    LaunchedEffect(link) {
        parsedLink = null
        val text = link ?: return@LaunchedEffect
        if (status.active) {
            Toast.makeText(context, R.string.link_not_while_live, Toast.LENGTH_LONG).show()
            pendingLink.value = null
            return@LaunchedEffect
        }
        try {
            parsedLink = MoblinSettingsUrl.parse(text)
        } catch (e: MoblinSettingsUrl.InvalidSettingsUrlException) {
            Toast.makeText(context, resources.getString(R.string.link_failed) + ": " + e.message, Toast.LENGTH_LONG).show()
            pendingLink.value = null
        }
    }
    parsedLink?.let { settingsLink ->
        SettingsLinkDialog(
            link = settingsLink,
            database = database,
            onApply = { replaceCollisions ->
                store.update { settingsLink.apply(it, replaceCollisions) }
                pendingLink.value = null
                Toast.makeText(context, R.string.link_imported, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { pendingLink.value = null },
        )
    }
    // An assistant's settings import, when allowed in the remote control settings.
    RemoteControlController.pendingImport.collectAsState().value?.let { pending ->
        RemoteImportDialog(pending, onAccept = RemoteControlController::acceptImport, onReject = RemoteControlController::rejectImport)
    }
    var screen by remember { mutableStateOf<Screen>(Screen.Main) }
    // Widgets and LUTs open from the Scenes page or from the main screen's quick buttons; Back
    // returns to where they were opened from.
    var listsParent by remember { mutableStateOf<Screen>(Screen.Scenes) }
    // Upstream makeFlameRedToast(): warn once the device reaches the critical thermal state.
    LaunchedEffect(status.thermal) {
        if (status.thermal == ThermalState.CRITICAL) {
            Toast.makeText(context, R.string.thermal_critical, Toast.LENGTH_LONG).show()
        }
    }
    // Scenes follow the settings: edits, imports and links redraw the widgets.
    LaunchedEffect(database.scenes, database.widgets) {
        StreamController.refreshScene(context)
    }
    LaunchedEffect(database.color) {
        StreamController.refreshLuts(context)
    }
    // Effects and mute follow the quick buttons, including after imports.
    LaunchedEffect(database.quickButtons, database.sceneSwitchTransition) {
        StreamController.applyQuickButtons(context)
    }
    BackHandler(enabled = screen != Screen.Main) {
        screen = when (screen) {
            is Screen.EditStream -> Screen.Streams
            is Screen.EditScene -> Screen.Scenes
            Screen.Widgets, Screen.Luts -> listsParent
            is Screen.EditWidget -> Screen.Widgets
            else -> Screen.Main
        }
    }
    // Upstream stealth mode ("Black screen" quick button): the screen goes black while capture
    // continues; a double tap brings it back.
    if (database.quickButtons.any { it.type == QuickButtonType.BLACK_SCREEN && it.isOn }) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { StreamController.setQuickButton(context, QuickButtonType.BLACK_SCREEN, false) })
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Text(stringResource(R.string.stealth_mode_exit), color = Color.DarkGray, modifier = Modifier.padding(16.dp))
        }
        return
    }
    when (val current = screen) {
        Screen.Main -> MainScreen(
            onStreams = { screen = Screen.Streams },
            onScenes = { screen = Screen.Scenes },
            onImportExport = { screen = Screen.ImportExport },
            onChat = { screen = Screen.Chat },
            onWidgets = {
                listsParent = Screen.Main
                screen = Screen.Widgets
            },
            onLuts = {
                listsParent = Screen.Main
                screen = Screen.Luts
            },
            onQuickButtons = { screen = Screen.QuickButtons },
            onLocation = { screen = Screen.Location },
            onRemoteControl = { screen = Screen.RemoteControl },
            onMoblink = { screen = Screen.Moblink },
            onRemoteAssistant = { screen = Screen.RemoteAssistant },
            onObs = { screen = Screen.Obs },
            onConnectionPriorities = { store.current.selectedStream?.let { screen = Screen.ConnectionPriorities(it.id) } },
        )
        Screen.RemoteAssistant -> RemoteAssistantScreen(store, onBack = { screen = Screen.Main })
        Screen.Moblink -> MoblinkScreen(store, onBack = { screen = Screen.Main })
        is Screen.ConnectionPriorities -> ConnectionPrioritiesScreen(store, current.streamId, onBack = { screen = Screen.Main })
        Screen.Obs -> ObsScreen(store, onEditStream = { screen = Screen.EditStream(it) }, onBack = { screen = Screen.Main })
        Screen.RemoteControl -> RemoteControlScreen(store, onBack = { screen = Screen.Main })
        Screen.Location -> LocationScreen(store, onBack = { screen = Screen.Main })
        Screen.QuickButtons -> QuickButtonsScreen(store, onBack = { screen = Screen.Main })
        Screen.Chat -> ChatSettingsScreen(store, onBack = { screen = Screen.Main })
        Screen.Streams -> StreamsScreen(
            store,
            status.active,
            onEdit = { screen = Screen.EditStream(it) },
            onBack = { screen = Screen.Main },
        )
        is Screen.EditStream -> StreamEditorScreen(store, current.id, onDone = { screen = Screen.Streams })
        Screen.ImportExport -> ImportExportScreen(store, status.active, onBack = { screen = Screen.Main })
        Screen.Scenes -> ScenesScreen(
            store,
            onEdit = { screen = Screen.EditScene(it) },
            onWidgets = {
                listsParent = Screen.Scenes
                screen = Screen.Widgets
            },
            onLuts = {
                listsParent = Screen.Scenes
                screen = Screen.Luts
            },
            onBack = { screen = Screen.Main },
        )
        is Screen.EditScene -> SceneEditorScreen(store, current.id, onEditWidget = { screen = Screen.EditWidget(it) }, onBack = {
            screen = Screen.Scenes
        })
        Screen.Widgets -> WidgetsScreen(store, onEdit = { screen = Screen.EditWidget(it) }, onBack = { screen = listsParent })
        is Screen.EditWidget -> WidgetEditorScreen(store, current.id, onBack = { screen = Screen.Widgets })
        Screen.Luts -> LutsScreen(store, onBack = { screen = listsParent })
    }
}

@Composable
private fun MainScreen(
    onStreams: () -> Unit,
    onScenes: () -> Unit,
    onImportExport: () -> Unit,
    onChat: () -> Unit,
    onWidgets: () -> Unit,
    onLuts: () -> Unit,
    onQuickButtons: () -> Unit,
    onLocation: () -> Unit,
    onRemoteControl: () -> Unit,
    onMoblink: () -> Unit,
    onRemoteAssistant: () -> Unit,
    onObs: () -> Unit,
    onConnectionPriorities: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { StreamController.settings(context) }
    val database by store.database.collectAsState()
    val status by StreamController.status.collectAsState()
    val obs by ObsController.state.collectAsState()
    val stream = database.selectedStream
    // The preview canvas follows the selected stream's resolution and frame rate.
    LaunchedEffect(stream?.resolution, stream?.fps) {
        StreamController.refreshPreview(context)
    }
    var showLicenses by remember { mutableStateOf(false) }
    if (showLicenses) {
        LicensesDialog(onDismiss = { showLicenses = false })
    }
    var showDiagnostics by remember { mutableStateOf(false) }
    // The screen's scope, not the dialog's: closing the dialog must not cancel the work.
    val diagnosticsScope = rememberCoroutineScope()
    if (showDiagnostics) {
        DiagnosticsDialog(onDismiss = { showDiagnostics = false }, onCreate = { sections ->
            diagnosticsScope.launch {
                val file = withContext(Dispatchers.IO) {
                    runCatching { Diagnostics.create(context, sections) }.getOrNull()
                }
                if (file != null) {
                    Diagnostics.share(context, file)
                } else {
                    Toast.makeText(context, R.string.share_diagnostics_failed, Toast.LENGTH_LONG).show()
                }
            }
        })
    }
    // The preview has the canvas's shape (portrait streams are tall, 4:3 resolutions narrower).
    val aspect = stream?.let { it.canvasWidth.toFloat() / it.canvasHeight } ?: (16f / 9f)
    val localOverlaysHidden = database.quickButtons.any { it.type == QuickButtonType.LOCAL_OVERLAYS && it.isOn }
    val tally by RemoteControlController.tally.collectAsState()
    val preview: @Composable () -> Unit = {
        Box(modifier = Modifier.aspectRatio(aspect)) {
            CameraPreview(aspect = aspect, showControls = !localOverlaysHidden, overlay = {
                if (!localOverlaysHidden) {
                    ChatOverlay(database.chat, Modifier.padding(8.dp))
                }
            })
            TallyOverlay(tally)
        }
    }
    val controls: @Composable ColumnScope.() -> Unit = {
        LiveStatusBar(status)
        // Under the status, not over the preview: the preview's gesture layer would take the taps.
        TwitchBannersView()
        if (status.detail.isNotEmpty()) {
            Text(status.detail, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (stream != null) {
            Text(stream.name, style = MaterialTheme.typography.titleMedium)
            Text(stream.summary(), style = MaterialTheme.typography.bodySmall)
            // Upstream's OBS status line.
            if (obs.configured) {
                Text("OBS: ${obs.statusText}", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Text(stringResource(R.string.no_streams))
        }
        // The main action, full width and red while live so it is hard to miss or mis-tap.
        Button(
            onClick = {
                if (status.active) {
                    StreamController.stop(context)
                } else {
                    StreamController.goLive(context)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                }
            },
            enabled = stream != null || status.active,
            colors = if (status.active) {
                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (status.active) R.string.end_stream else R.string.go_live))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onStreams, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.streams), maxLines = 1) }
            OutlinedButton(onClick = onScenes, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.scenes), maxLines = 1) }
        }
        ScenePicker(store)
        QuickButtonBar(
            store,
            onWidgets = onWidgets,
            onLuts = onLuts,
            onObs = onObs,
            onConnectionPriorities = onConnectionPriorities,
            onEdit = onQuickButtons,
        )
        ChatControls(store, onSettings = onChat)
        if (status.encoder.isNotEmpty()) {
            Text("Encoder ${status.encoder}", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onImportExport) { Text(stringResource(R.string.import_export)) }
        TextButton(onClick = onLocation) { Text(stringResource(R.string.location)) }
        TextButton(onClick = onRemoteControl) { Text(stringResource(R.string.remote_control)) }
        TextButton(onClick = onMoblink) { Text(stringResource(R.string.moblink)) }
        TextButton(onClick = onRemoteAssistant) { Text(stringResource(R.string.remote_assistant)) }
        Text(stringResource(R.string.attribution), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { showLicenses = true }) {
            Text(stringResource(R.string.open_source_licenses))
        }
        TextButton(onClick = { showDiagnostics = true }) {
            Text(stringResource(R.string.share_diagnostics))
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth >= maxHeight) {
            // Landscape: preview on the left (as large as fits), controls scroll on the right.
            Row(modifier = Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { preview() }
                Column(
                    modifier = Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = controls,
                )
            }
        } else {
            // Portrait (portrait streams, or the Portrait quick button): preview on top, controls below.
            Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(modifier = Modifier.fillMaxWidth().weight(0.6f), contentAlignment = Alignment.TopCenter) { preview() }
                Column(
                    modifier = Modifier.fillMaxWidth().weight(0.4f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = controls,
                )
            }
        }
    }
}

/** Explains what a diagnostics report contains, then creates and shares it. */
@Composable
private fun DiagnosticsDialog(onDismiss: () -> Unit, onCreate: (List<Pair<String, List<String>>>) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_diagnostics)) },
        text = { Text(stringResource(R.string.share_diagnostics_text)) },
        confirmButton = {
            TextButton(onClick = {
                // The state is read now, on the main thread; the slow part runs after the dialog closes.
                onCreate(Diagnostics.sections(context))
                onDismiss()
            }) { Text(stringResource(R.string.share_diagnostics_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
