// Port of the streamer parts of Moblin/Various/Model/ModelRemoteControl.swift @97e26d2 (v1 subset).
package io.github.mesmerize08.nexusirl.remote

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import androidx.core.graphics.scale
import io.github.mesmerize08.nexusirl.BuildConfig
import io.github.mesmerize08.nexusirl.R
import io.github.mesmerize08.nexusirl.chat.ChatController
import io.github.mesmerize08.nexusirl.obs.ObsController
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlAssistantStreamerState
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlAudioInfo
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlAudioLevel
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlChatMessage
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlFilter
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlResponse
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlRgbColor
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettings
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettingsBitratePreset
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettingsMic
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettingsScene
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettingsSrt
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettingsSrtConnectionPriority
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlSettingsStream
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStartStatusFilter
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusGeneral
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusGeneralFlame
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusItem
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusTopLeft
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusTopRight
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusTopRightBitrateInfo
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStatusTopRightBondingConnection
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStreamer
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlStreamerDelegate
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlWeb
import io.github.mesmerize08.nexusirl.settings.Database
import io.github.mesmerize08.nexusirl.settings.QuickButtonType
import io.github.mesmerize08.nexusirl.settings.SceneCamera
import io.github.mesmerize08.nexusirl.settings.SettingsArchive
import io.github.mesmerize08.nexusirl.settings.SettingsRemoteControl
import io.github.mesmerize08.nexusirl.settings.SettingsStore
import io.github.mesmerize08.nexusirl.settings.SettingsStream
import io.github.mesmerize08.nexusirl.stream.Microphones
import io.github.mesmerize08.nexusirl.stream.RecordingResult
import io.github.mesmerize08.nexusirl.stream.StreamController
import io.github.mesmerize08.nexusirl.stream.ThermalState
import io.github.mesmerize08.nexusirl.transport.srt.srtla.formatBondingStatistics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Upstream `handleGetSettings`: the current stream's SRTLA connection priorities. */
internal fun remoteControlSrtSettings(stream: SettingsStream?): RemoteControlSettingsSrt {
    val priorities = stream?.srt?.connectionPriorities ?: return RemoteControlSettingsSrt(false, emptyList())
    return RemoteControlSettingsSrt(
        priorities.enabled,
        priorities.priorities.map { RemoteControlSettingsSrtConnectionPriority(it.id, it.name, it.priority, it.enabled) },
    )
}

/** How the streamer's connection to the assistant is doing, for the settings screen. */
enum class RemoteControlConnection { OFF, CONNECTING, CONNECTED, WRONG_PASSWORD }

/**
 * Runs the streamer side of remote control while it is enabled: an iOS Moblin assistant (or any
 * compatible one) can see the status and preview and control scenes, going live, recording,
 * zoom, torch, mute, stealth mode and effects. Settings imports from the assistant are refused
 * unless allowed in the settings, and then each needs the user's yes on the phone ([pendingImport]).
 *
 * Call from the main thread.
 */
@SuppressLint("StaticFieldLeak") // Holds only the application context.
object RemoteControlController {
    private val handler = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var store: SettingsStore? = null
    private var scope: CoroutineScope? = null
    private var streamer: RemoteControlStreamer? = null
    private var web: RemoteControlWeb? = null

    // What each output asked for: the assistant connection and the web pages.
    private var streamerStatusMillis = 0L
    private var webStatus = false
    private var streamerPreview = false
    private var webPreview = false
    private var previewIntervalMillis = 1000L
    private var ticking = false
    private var previewTicking = false

    /** Increases per connection; callbacks from a replaced connection are ignored. */
    private var generation = 0

    private val mutableConnection = MutableStateFlow(RemoteControlConnection.OFF)
    val connection: StateFlow<RemoteControlConnection> = mutableConnection

    private val tallyState = Tally()

    /** Active tally indicator driven by the assistant or web remote control. */
    val tally: StateFlow<TallyState?> = tallyState.state

    /** What a (re)connect depends on. The password is only read from the secret store here. */
    private data class Config(val enabled: Boolean, val urlRef: String, val passwordRef: String)

    private data class WebConfig(val enabled: Boolean, val port: Int, val tokenRef: String)

    private val mutableWebRunning = MutableStateFlow(false)

    /** Whether the web remote control is listening. */
    val webRunning: StateFlow<Boolean> = mutableWebRunning

    private val mutablePendingImport = MutableStateFlow<PendingRemoteImport?>(null)

    /** An assistant's settings import for the user to accept or reject (MainActivity asks). */
    val pendingImport: StateFlow<PendingRemoteImport?> = mutablePendingImport

    private val importTimeout = Runnable { rejectImport() }

    private fun takePendingImport(): PendingRemoteImport? {
        handler.removeCallbacks(importTimeout)
        return mutablePendingImport.value.also { mutablePendingImport.value = null }
    }

    /** The user said no, or did not answer in time. Main thread. */
    fun rejectImport() {
        takePendingImport()?.respond(false)
    }

    /** The user said yes: replaces all settings, unless the stream went live meanwhile. Main thread. */
    fun acceptImport() {
        val pending = takePendingImport() ?: return
        val context = context
        val scope = scope
        if (context == null || scope == null || StreamController.status.value.active) {
            pending.respond(false)
            return
        }
        scope.launch {
            val imported = try {
                withContext(Dispatchers.IO) {
                    SettingsArchive.replaceImages(pending.data, File(context.filesDir, SettingsArchive.IMAGES_DIRECTORY))
                }
                StreamController.settings(context).import(pending.json)
                StreamController.settingsImported(context)
                true
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Settings import from the assistant failed: ${e.javaClass.simpleName}")
                false
            }
            pending.respond(imported)
            ChatController.showToast(context.getString(if (imported) R.string.remote_import_done else R.string.remote_import_failed))
        }
    }

    fun start(context: Context) {
        if (scope != null) {
            return
        }
        val appContext = context.applicationContext
        this.context = appContext
        val settings = StreamController.settings(appContext)
        store = settings
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        newScope.launch {
            settings.database
                .map { Config(it.remoteControl.streamer.enabled, it.remoteControl.streamer.url.trim(), it.remoteControl.password) }
                .distinctUntilChanged()
                .collect(::reload)
        }
        newScope.launch {
            settings.database
                .map { WebConfig(it.remoteControl.web.enabled, it.remoteControl.web.androidPort, it.remoteControl.web.token) }
                .distinctUntilChanged()
                .collect(::reloadWeb)
        }
        // docs/PORT_PLAN.md §9.7: no imports while live, also not one already waiting.
        newScope.launch {
            StreamController.status.map { it.active }.distinctUntilChanged().collect { active ->
                if (active) rejectImport()
            }
        }
        // Tell the assistant about changes (upstream `remoteControlStreamerSendStateChanged`).
        newScope.launch {
            combine(
                StreamController.status,
                StreamController.recording,
                StreamController.camera,
                StreamController.selectedSceneId,
                settings.database,
            ) { _, _, _, _, _ -> }
                .combine(Microphones.selected) { _, _ -> state() }
                .distinctUntilChanged().collect(::onStateChanged)
        }
    }

    private var lastSentState: RemoteControlAssistantStreamerState? = null
    private var zoomThrottled = false
    private var pendingZoomState: RemoteControlAssistantStreamerState? = null

    /**
     * Upstream `remoteControlZoomChanged` (added upstream after 97e26d2): a pinch sends zoom
     * changes at most every 500 ms, ending with the latest; other changes go at once. Main thread.
     */
    private fun onStateChanged(state: RemoteControlAssistantStreamerState) {
        val last = lastSentState
        if (last != null && state.zoom != last.zoom && state == last.copy(zoom = state.zoom)) {
            if (zoomThrottled) {
                pendingZoomState = state
                return
            }
            zoomThrottled = true
            handler.postDelayed(zoomThrottleEnd, ZOOM_STATE_INTERVAL_MILLIS)
        }
        pendingZoomState = null
        lastSentState = state
        streamer?.stateChanged(state)
        web?.stateChanged(state)
    }

    private val zoomThrottleEnd = Runnable {
        zoomThrottled = false
        pendingZoomState?.let(::onStateChanged)
    }

    private fun reload(config: Config) {
        rejectImport()
        if (streamer?.isConnected == true) {
            tallyState.hide()
        }
        streamer?.stop()
        streamer = null
        streamerStatusMillis = 0
        streamerPreview = false
        val password = store?.remoteControlPassword().orEmpty()
        val url = store?.remoteControlUrl().orEmpty().trim()
        if (!config.enabled || url.isEmpty() || password.isEmpty()) {
            mutableConnection.value = RemoteControlConnection.OFF
            return
        }
        mutableConnection.value = RemoteControlConnection.CONNECTING
        generation += 1
        val owner = generation
        streamer = RemoteControlStreamer(url, password, streamerId(), Delegate { owner == generation }).also { it.start() }
    }

    /** Increases per web server; callbacks from a stopped one are ignored. */
    private var webGeneration = 0

    /** The browser remote control (docs/PORT_PLAN.md §9.6: token, local interfaces only). */
    private fun reloadWeb(config: WebConfig) {
        if (web?.isConnected == true) {
            tallyState.hide()
        }
        web?.stop()
        web = null
        webStatus = false
        webPreview = false
        webGeneration += 1
        mutableWebRunning.value = false
        val context = context ?: return
        val token = store?.webControlToken().orEmpty()
        if (!config.enabled || token.length < 32) {
            return
        }
        val owner = webGeneration
        val server = RemoteControlWeb(
            port = config.port,
            token = token,
            delegate = Delegate(web = true) { owner == webGeneration },
            asset = { path -> runCatching { context.assets.open("web/$path").use { it.readBytes() } }.getOrNull() },
            acceptLocalAddress = RemoteControlAssistantController::isAllowedLocalAddress,
            snapshot = ::snapshotJpeg,
            recordings = MediaStoreRecordings(context),
            onPreviewWanted = { wanted ->
                handler.post {
                    if (owner == webGeneration) {
                        webPreview = wanted
                        updateLoops()
                    }
                }
            },
        )
        try {
            server.start()
            web = server
            mutableWebRunning.value = true
        } catch (e: Exception) {
            // The port is in use: shown as not running.
            server.stop()
        }
    }

    /** The current frame as a full-size JPEG for the web `/snapshot` route. Blocking. */
    private fun snapshotJpeg(): ByteArray? {
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: ByteArray? = null
        handler.post {
            StreamController.currentFrame { frame ->
                result = frame?.let {
                    val output = ByteArrayOutputStream()
                    it.compress(Bitmap.CompressFormat.JPEG, 90, output)
                    it.recycle()
                    output.toByteArray()
                }
                latch.countDown()
            }
        }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return result
    }

    /** Starts or stops the status and preview loops to match what the outputs asked for. */
    private fun updateLoops() {
        if ((streamerStatusMillis > 0 || webStatus) && !ticking) {
            ticking = true
            handler.post(statusTick)
        }
        if ((streamerPreview || webPreview) && !previewTicking) {
            previewTicking = true
            handler.post(previewTick)
        }
    }

    /** Upstream `getRemoteControlStreamerId`: a per-device id, not part of the settings. */
    private fun streamerId(): String {
        val preferences = context!!.getSharedPreferences("remote_control", Context.MODE_PRIVATE)
        return preferences.getString("streamerId", null) ?: UUID.randomUUID().toString().uppercase().also {
            preferences.edit { putString("streamerId", it) }
        }
    }

    private fun isOn(type: QuickButtonType) = context?.let { StreamController.isQuickButtonOn(it, type) } == true

    private val filterButtons = mapOf(
        RemoteControlFilter.GRAY_SCALE to QuickButtonType.GRAY_SCALE,
        RemoteControlFilter.SEPIA to QuickButtonType.SEPIA,
        RemoteControlFilter.PIXELLATE to QuickButtonType.PIXELLATE,
        RemoteControlFilter.FOUR_THREE to QuickButtonType.FOUR_THREE,
        RemoteControlFilter.CRT to QuickButtonType.CRT,
        RemoteControlFilter.PINCH to QuickButtonType.PINCH,
        RemoteControlFilter.WHIRLPOOL to QuickButtonType.WHIRLPOOL,
    )

    /** Upstream `createRemoteControlStateChanged`. */
    private fun state(): RemoteControlAssistantStreamerState {
        val camera = StreamController.camera.value
        return RemoteControlAssistantStreamerState(
            scene = StreamController.selectedSceneId.value,
            mic = Microphones.selected.value?.id,
            // Upstream: the preset matching the stream's bitrate, if any.
            bitrate = store?.current?.let { database ->
                database.bitratePresets.firstOrNull { it.bitrate == database.selectedStream?.bitrate }?.id
            },
            zoom = camera.zoom,
            streaming = StreamController.isLive,
            recording = StreamController.recording.value != null,
            muted = isOn(QuickButtonType.MUTE),
            stealthMode = isOn(QuickButtonType.BLACK_SCREEN),
            torchOn = camera.torch,
            batteryCharging = battery()?.isCharging,
            filters = filterButtons.mapValues { (_, button) -> isOn(button) },
        )
    }

    private fun battery(): BatteryManager? = context?.getSystemService(BatteryManager::class.java)

    private fun selectedScene(database: Database?) =
        database?.scenes?.firstOrNull { it.enabled && it.id == StreamController.selectedSceneId.value }

    /** Upstream `remoteControlStreamerGetStatus`. */
    private fun status(): RemoteControlResponse.GetStatus {
        val status = StreamController.status.value
        val database = store?.current
        val stream = database?.selectedStream
        val camera = StreamController.camera.value
        val muted = isOn(QuickButtonType.MUTE)
        val general = RemoteControlStatusGeneral(
            batteryCharging = battery()?.isCharging,
            batteryLevel = battery()?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            flame = when (status.thermal) {
                ThermalState.NORMAL, ThermalState.FAIR -> RemoteControlStatusGeneralFlame.WHITE
                ThermalState.SERIOUS -> RemoteControlStatusGeneralFlame.YELLOW
                ThermalState.CRITICAL -> RemoteControlStatusGeneralFlame.RED
            },
            isLive = StreamController.isLive,
            isRecording = StreamController.recording.value != null,
            isMuted = muted,
        )
        val topLeft = RemoteControlStatusTopLeft(
            // The stream name only: never the URL or key (docs/PORT_PLAN.md §9.4).
            stream = stream?.let { RemoteControlStatusItem(it.name) },
            // Upstream `statusCameraText`: the selected scene's camera, "None" for a scene without one.
            camera = if (selectedScene(database)?.camera == SceneCamera.NONE) {
                RemoteControlStatusItem("None")
            } else {
                camera.current?.let { RemoteControlStatusItem(it.label) }
            },
            mic = status.microphone.takeIf { it.isNotEmpty() }?.let { RemoteControlStatusItem(it) },
            zoom = RemoteControlStatusItem("%.1f".format(camera.zoom)),
            obs = ObsController.state.value.takeIf { it.configured }?.let { RemoteControlStatusItem(it.statusText) },
        )
        val audioLevel = when {
            muted -> RemoteControlAudioLevel.Muted
            status.audioLevelDbfs <= -160f -> RemoteControlAudioLevel.Unknown
            else -> RemoteControlAudioLevel.Value(status.audioLevelDbfs)
        }
        val bonding = if (StreamController.isLive) formatBondingStatistics(status.bonding) else null
        val topRight = RemoteControlStatusTopRight(
            audioInfo = RemoteControlAudioInfo(audioLevel, StreamController.audioChannels),
            // Upstream's formats ("5.0 Mbps (12.3 MB)", "1m 23s"): assistants and Moblin's test
            // harness read them.
            bitrate = if (StreamController.isLive) {
                RemoteControlStatusItem(
                    StatusFormat.speedAndTotal(status.sentBitsPerSecond, status.destinations, status.totalSentBytes),
                    status.live,
                )
            } else {
                null
            },
            bitrateInfo = if (StreamController.isLive) {
                RemoteControlStatusTopRightBitrateInfo(
                    status.sentBitsPerSecond,
                    status.totalSentBytes,
                )
            } else {
                null
            },
            uptime = if (StreamController.isLive) RemoteControlStatusItem(StatusFormat.uptime(status.uptimeSeconds), status.live) else null,
            // Upstream `isStatusBondingActive`: SRTLA while live. Usage is per second.
            srtla = bonding?.let { RemoteControlStatusItem(it.usage) },
            srtlaRtts = bonding?.let { RemoteControlStatusItem(it.rtts) },
            bondingInfo = status.bonding.takeIf { bonding != null }?.map {
                RemoteControlStatusTopRightBondingConnection(it.name, it.usage, it.rtt)
            },
            recording = StreamController.recording.value?.let { RemoteControlStatusItem("Recording") },
        )
        return RemoteControlResponse.GetStatus(general, topLeft, topRight)
    }

    private fun settings(): RemoteControlSettings {
        val database = store?.current
        return RemoteControlSettings(
            streams = database?.streams.orEmpty().map { RemoteControlSettingsStream(it.id, it.name) },
            scenes = database?.scenes.orEmpty().filter { it.enabled }.map { RemoteControlSettingsScene(it.id, it.name) },
            bitratePresets = database?.bitratePresets.orEmpty().map { RemoteControlSettingsBitratePreset(it.id, it.bitrate) },
            mics = Microphones.mics.value.map { RemoteControlSettingsMic(it.id, it.name) },
            srt = remoteControlSrtSettings(database?.selectedStream),
        )
    }

    private val statusTick = object : Runnable {
        override fun run() {
            if (streamerStatusMillis <= 0 && !webStatus) {
                ticking = false
                return
            }
            val status = status()
            if (streamerStatusMillis > 0) {
                streamer?.sendStatus(status.general, status.topLeft, status.topRight)
            }
            if (webStatus) {
                web?.sendStatus(status.general, status.topLeft, status.topRight)
            }
            handler.postDelayed(this, if (streamerStatusMillis > 0) streamerStatusMillis else 1000)
        }
    }

    private val previewTick = object : Runnable {
        override fun run() {
            if (!streamerPreview && !webPreview) {
                previewTicking = false
                return
            }
            val toStreamer = streamerPreview
            val toWeb = webPreview
            StreamController.currentFrame(PREVIEW_LONG_SIDE) { frame ->
                frame?.let { jpeg(it) }?.let {
                    if (toStreamer) streamer?.sendPreview(it)
                    if (toWeb) web?.sendPreview(it)
                }
            }
            handler.postDelayed(this, previewIntervalMillis)
        }
    }

    private const val PREVIEW_LONG_SIDE = 400
    private const val TAG = "RemoteControl"

    private const val REQUEST_TIMEOUT_SECONDS = 3L
    private const val ZOOM_STATE_INTERVAL_MILLIS = 500L

    /** See [Delegate.importSettings]. */
    const val TEST_IMPORT_MARKER = "accept-remote-settings-import-for-tests"

    /** Upstream `VideoLowFpsImage`: 400 pixels on the long side, JPEG quality 0.3. */
    private fun jpeg(frame: Bitmap): ByteArray {
        val scale = PREVIEW_LONG_SIDE.toFloat() / maxOf(frame.width, frame.height)
        val small = frame.scale(
            (frame.width * scale).toInt().coerceAtLeast(1),
            (frame.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        val output = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 30, output)
        if (small !== frame) {
            small.recycle()
        }
        frame.recycle()
        return output.toByteArray()
    }

    /** Requests from the assistant connection or (with [web]) from web pages. */
    private class Delegate(private val web: Boolean = false, private val isCurrent: () -> Boolean) : RemoteControlStreamerDelegate {
        /**
         * Runs [block] on the main thread with the app context, if this connection is still
         * current, and waits for it (briefly): like upstream, a request has taken effect when it is
         * answered, so a status read right after "go live" sees the stream starting.
         */
        private fun main(block: (Context) -> Unit) {
            val done = CountDownLatch(1)
            handler.post {
                try {
                    if (isCurrent()) {
                        context?.let(block)
                    }
                } finally {
                    done.countDown()
                }
            }
            if (Looper.myLooper() != Looper.getMainLooper()) {
                done.await(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
        }

        override fun connected() = main {
            if (web) {
                this@RemoteControlController.web?.stateChanged(state())
                return@main
            }
            mutableConnection.value = RemoteControlConnection.CONNECTED
            streamer?.stateChanged(state())
        }

        /**
         * Put to the user on the phone when "Allow settings import" is on ([RemoteImportPolicy]),
         * otherwise refused. Automated tests: a debug build with the marker file
         * [TEST_IMPORT_MARKER] (created over `adb run-as`, which only works on debug builds)
         * accepts imports without asking so Moblin's system-test harness can configure the phone.
         */
        override fun importSettings(data: ByteArray, respond: (Boolean) -> Unit) {
            val context = context ?: return respond(false)
            val (json, database) = try {
                SettingsArchive.readSettingsJson(data).let { it to Database.fromJson(it) }
            } catch (e: Exception) {
                return respond(false)
            }
            if (!web && BuildConfig.DEBUG && File(context.filesDir, TEST_IMPORT_MARKER).exists()) {
                return respond(importForTests(context, data, json))
            }
            handler.post {
                val decision = RemoteImportPolicy.decide(
                    allowed = store?.current?.remoteControl?.streamer?.allowSettingsImport == true,
                    fromWeb = web,
                    live = StreamController.status.value.active,
                    waiting = mutablePendingImport.value != null,
                )
                if (!isCurrent() || decision != RemoteImportDecision.ASK) {
                    android.util.Log.i(TAG, "Settings import from the assistant refused: $decision")
                    respond(false)
                    return@post
                }
                mutablePendingImport.value = PendingRemoteImport(
                    data,
                    json,
                    database,
                    SystemClock.elapsedRealtime() + RemoteImportPolicy.ANSWER_TIMEOUT_MILLIS,
                    respond,
                )
                handler.postDelayed(importTimeout, RemoteImportPolicy.ANSWER_TIMEOUT_MILLIS)
            }
        }

        /** The test harness's import: applied at once, never live. */
        private fun importForTests(context: Context, data: ByteArray, json: String): Boolean {
            val done = CountDownLatch(1)
            var imported = false
            handler.post {
                if (isCurrent() && !StreamController.status.value.active) {
                    imported = try {
                        SettingsArchive.replaceImages(data, File(context.filesDir, SettingsArchive.IMAGES_DIRECTORY))
                        StreamController.settings(context).import(json)
                        StreamController.settingsImported(context)
                        true
                    } catch (e: Exception) {
                        false
                    }
                }
                done.countDown()
            }
            done.await(10, TimeUnit.SECONDS)
            return imported
        }

        override fun disconnected() = main {
            if (web) {
                tallyState.hide()
                return@main
            }
            // The answer could not reach the assistant any more.
            rejectImport()
            tallyState.hide()
            mutableConnection.value = RemoteControlConnection.CONNECTING
            streamerStatusMillis = 0
            streamerPreview = false
        }

        override fun wrongPassword() = main { mutableConnection.value = RemoteControlConnection.WRONG_PASSWORD }

        override fun getStatus(): RemoteControlResponse.GetStatus = status()

        override fun getSettings(): RemoteControlSettings = settings()

        override fun setStream(id: UUID) = main { context ->
            // Like upstream, not while live.
            if (!StreamController.status.value.active) {
                StreamController.settings(context).update { it.selectStream(id) }
            }
        }

        override fun setScene(id: UUID) = main { StreamController.selectScene(it, id) }

        override fun setMic(id: String) = main { Microphones.select(id) }

        override fun setBitratePreset(id: UUID) = main { context ->
            StreamController.settings(context).current.bitratePresets.firstOrNull { it.id == id }?.let {
                StreamController.setBitrate(context, it.bitrate)
            }
        }

        // Upstream: the current stream's entry, clamped, then updateSrtlaPriorities.
        override fun setSrtConnectionPriority(id: UUID, priority: Int, enabled: Boolean) = main { context ->
            StreamController.settings(context).current.selectedStream?.let { stream ->
                StreamController.updateConnectionPriorities(context, stream.id) { it.withPriority(id, priority, enabled) }
            }
        }

        override fun setSrtConnectionPrioritiesEnabled(enabled: Boolean) = main { context ->
            StreamController.settings(context).current.selectedStream?.let { stream ->
                StreamController.updateConnectionPriorities(context, stream.id) { it.copy(enabled = enabled) }
            }
        }

        override fun setRecord(on: Boolean) = main { context ->
            if (on) {
                StreamController.startRecording(context)
            } else {
                // The remote only sees recording stop; say on the phone when writing failed.
                StreamController.stopRecording(context) { result ->
                    when (result) {
                        RecordingResult.FAILED -> ChatController.showToast(context.getString(R.string.recording_not_finished))
                        RecordingResult.CUT_SHORT -> ChatController.showToast(context.getString(R.string.recording_cut_short))
                        else -> {}
                    }
                }
            }
        }

        override fun setLive(on: Boolean) = main { context ->
            if (on) StreamController.goLive(context) else StreamController.stop(context)
        }

        override fun setZoom(x: Float) = main { StreamController.setZoom(x) }

        override fun setMute(on: Boolean) = main { StreamController.setQuickButton(it, QuickButtonType.MUTE, on) }

        override fun setStealthMode(on: Boolean) = main { StreamController.setQuickButton(it, QuickButtonType.BLACK_SCREEN, on) }

        override fun setTorch(on: Boolean) = main { StreamController.setQuickButton(it, QuickButtonType.TORCH, on) }

        override fun setFilter(filter: RemoteControlFilter, on: Boolean) = main { context ->
            filterButtons[filter]?.let { StreamController.setQuickButton(context, it, on) }
        }

        override fun startStatus(interval: Int, filter: RemoteControlStartStatusFilter) = main {
            if (web) {
                webStatus = true
            } else {
                streamerStatusMillis = interval.coerceAtLeast(1) * 1000L
            }
            updateLoops()
        }

        override fun stopStatus() = main {
            if (web) webStatus = false else streamerStatusMillis = 0
        }

        // Web pages ask for previews per page (RemoteControlWeb.onPreviewWanted).
        override fun startPreview() = main {
            val fps = store?.current?.remoteControl?.streamer?.previewFps ?: 1f
            if (!web && fps > 0) {
                streamerPreview = true
                // Upstream: an interval of 1/fps, between 0.2 and 1 second.
                previewIntervalMillis = (1000 / fps).toLong().coerceIn(200, 1000)
                updateLoops()
            }
        }

        override fun stopPreview() = main {
            if (!web) streamerPreview = false
        }

        override fun twitchEventSubNotification(message: String) = main { ChatController.handleForwardedTwitchEventSub(message) }

        override fun chatMessages(history: Boolean, messages: List<RemoteControlChatMessage>) {
            val posts = messages.map { it.id to it.toChatPost() }
            main { ChatController.appendForwarded(history, posts) }
        }

        override fun showTally(message: String, background: RemoteControlRgbColor, foreground: RemoteControlRgbColor) =
            main { tallyState.show(message, background, foreground) }

        override fun hideTally() = main { tallyState.hide() }
    }

    /** Whether remote control is set up enough to try (upstream `isRemoteControlStreamerConfigured`). */
    fun isConfigured(remoteControl: SettingsRemoteControl) = remoteControl.streamer.enabled && remoteControl.streamer.url.isNotBlank()
}
