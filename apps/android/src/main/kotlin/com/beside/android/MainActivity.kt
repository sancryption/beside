package com.beside.android

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.beside.android.audio.VoiceController
import com.beside.android.audio.VoiceState
import com.beside.android.camera.SessionCamera
import com.beside.android.camera.PerceptionDiagnostics
import com.beside.android.ui.*
import com.beside.core.safety.*
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val developmentPolicy = DevelopmentCapturePolicy()
    private val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos, developmentPolicy, visualAssistance = true)
    private lateinit var camera: SessionCamera
    private lateinit var voice: VoiceController
    private var voiceState by mutableStateOf(VoiceState.IDLE)
    private var voiceLevel by mutableFloatStateOf(0f)
    private var microphoneConsent by mutableStateOf(false)
    private var voiceToken by mutableStateOf<CaptureToken?>(null)
    private enum class MicrophoneMode { MANUAL, HANDS_FREE, ANDROID_FALLBACK }
    private data class MicRequest(val token: CaptureToken, val wasReady: Boolean, val mode: MicrophoneMode)
    private var microphonePending: MicRequest? = null
    private var microphoneResult: Boolean? = null
    private var snapshot by mutableStateOf(boundary.snapshot())
    private var foreground by mutableStateOf(false)
    private var systemMotion by mutableStateOf(true)
    private var cameraConsent by mutableStateOf(false)
    private var preview by mutableStateOf(false)
    private var menu by mutableStateOf(false)
    private var diagnostics by mutableStateOf(false)
    private var diagnosticRevision by mutableIntStateOf(0)
    private var reduceMotion by mutableStateOf(false)
    private var recognitionLocale by mutableStateOf("en-US")
    private val recognitionLocales = listOf("en-US" to "English (US)", "en-IN" to "English (India)",
        "en-GB" to "English (UK)")
    private var permissionPending: CaptureToken? = null
    private val animationSettings = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { systemMotion = ValueAnimator.areAnimatorsEnabled() }
    }

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val expected = permissionPending
        permissionPending = null
        boundary.permissions(granted)
        // Permission grants never revive a paused or superseded session.
        if (granted && foreground && expected != null && boundary.snapshot().token == expected &&
            boundary.snapshot().state == CaptureState.READY) beginCapture()
        refresh()
    }

    private val microphoneRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (microphonePending != null) {
            microphoneResult = granted
            finishMicrophoneRequest()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        camera = SessionCamera(this, this, boundary, developmentPolicy, visualDemandOnly = true, changed = ::refresh)
        voice = VoiceController(this, boundary, { state, level ->
            voiceState = state
            voiceLevel = level
        }, ::refreshAfterSpokenCommand, camera::requestVisualText)
        if (!BuildConfig.STRICT_OFFLINE_VOICE) {
            recognitionLocale = getPreferences(MODE_PRIVATE).getString("recognition-locale", "en-US") ?: "en-US"
            voice.recognitionLocale(Locale.forLanguageTag(recognitionLocale))
        }
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false, animationSettings)
        setContent {
            BesideTheme {
                BesideScreen(snapshot, status(boundary.authorizedStatus()), supporting(boundary.authorizedStatus()),
                    !reduceMotion && systemMotion, foreground,
                    onPrimary = {
                        when (snapshot.state) {
                            CaptureState.INACTIVE -> boundary.start()
                            CaptureState.PAUSED -> boundary.resume()
                            CaptureState.READY, CaptureState.CAPTURING -> pauseSession()
                            CaptureState.FAULT -> Unit
                        }
                        refresh()
                    }, onCamera = { if (snapshot.cameraConfirmed) preview = true else cameraConsent = true },
                    onEnd = ::endSession, onMenu = { menu = true },
                    voiceState = voiceState, voiceLevel = voiceLevel, onVoice = ::onVoice)
                if (microphoneConsent) AlertDialog(
                    onDismissRequest = { microphoneConsent = false },
                    title = { Text("Use your microphone?") },
                    text = { Text(if (voice.supportsHandsFree)
                        "Hands-free voice keeps the microphone on locally for up to 10 minutes while Beside is open. Say Hey Beside, then speak when listening starts. When Listening appears after a reply, you can speak again. On supported devices, saying Hey Beside during a reply interrupts it. Saying pause the session stops the camera and keeps wake detection on so you can ask to resume. Beside does not save or upload recordings. You can turn off the microphone in Session options."
                    else "Speak starts with on-device recognition. If it is unavailable, Android general recognition may send speech to its provider for online processing, even when offline is preferred. Beside does not save recordings. Choose strictly offline to prevent that fallback.") },
                    confirmButton = { TextButton(onClick = { allowMicrophone(if (voice.supportsHandsFree)
                        MicrophoneMode.HANDS_FREE else MicrophoneMode.ANDROID_FALLBACK) }) {
                        Text(if (voice.supportsHandsFree) "Enable hands-free voice" else "Allow Android fallback")
                    } },
                    dismissButton = { TextButton(onClick = { allowMicrophone(MicrophoneMode.MANUAL) }) {
                        Text(if (voice.supportsHandsFree) "Use Speak only" else "Use strictly offline")
                    } },
                )
                if (cameraConsent) Dialog(onDismissRequest = { cameraConsent = false }) {
                    Surface(color = BesideColors.Background, shape = MaterialTheme.shapes.extraLarge) {
                        Column(Modifier.fillMaxWidth()
                            .heightIn(max=LocalConfiguration.current.screenHeightDp.dp*.85f)
                            .padding(24.dp).semantics { paneTitle="Camera consent" }) {
                            Text("Use your camera?",style=MaterialTheme.typography.headlineSmall,
                                modifier=Modifier.semantics { heading() })
                            Spacer(Modifier.height(16.dp))
                            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())) {
                                Text("Use the camera locally for up to 10 minutes. Ask what the camera sees or ask it to read text in the center of the image. No images are saved or uploaded. You can pause or end at any time.",
                                    style=MaterialTheme.typography.bodyMedium)
                            }
                            Spacer(Modifier.height(12.dp))
                            TextButton(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                                cameraConsent = false
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                    boundary.permissions(true)
                                    beginCapture()
                                } else {
                                    permissionPending = snapshot.token
                                    permissionRequest.launch(Manifest.permission.CAMERA)
                                }
                            }) { Text("Allow local camera") }
                            TextButton(modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),
                                onClick = { cameraConsent = false }) { Text("Not now") }
                            TextButton(modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),
                                onClick = ::endSession) { Text("End session") }
                        }
                    }
                }
                if (preview && snapshot.cameraConfirmed) Dialog(onDismissRequest = { preview = false }) {
                    DisposableEffect(Unit) { onDispose { camera.showPreview(null) } }
                    Surface(color = BesideColors.Background) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp).semantics { paneTitle = "Camera preview" }) {
                            Text("Camera active", modifier = Modifier.semantics { heading() })
                            Text("Live preview from the rear camera.")
                            AndroidView(factory = { context -> PreviewView(context).also { view ->
                                view.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                view.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                camera.showPreview(view)
                            } }, modifier = Modifier.fillMaxWidth().height(280.dp))
                            TextButton(onClick = { preview = false }) { Text("Close preview") }
                            TextButton(onClick = ::pauseSession) { Text("Pause camera and session") }
                            TextButton(onClick = ::endSession) { Text("End session") }
                        }
                    }
                }
                if (menu) AlertDialog(onDismissRequest = { menu = false }, title = { Text("Session options") },
                    text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                        Row(Modifier.fillMaxWidth().toggleable(reduceMotion, role = Role.Checkbox,
                            onValueChange = { reduceMotion = it })) {
                            Checkbox(reduceMotion, null)
                            Text("Reduce motion", Modifier.padding(top = 12.dp))
                        }
                        if (!BuildConfig.STRICT_OFFLINE_VOICE) {
                            Text("Speech recognition language")
                            recognitionLocales.forEach { (tag, label) ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .selectable(recognitionLocale == tag, role = Role.RadioButton, onClick = {
                                        voice.cancel()
                                        recognitionLocale = tag
                                        voice.recognitionLocale(Locale.forLanguageTag(tag))
                                        getPreferences(MODE_PRIVATE).edit().putString("recognition-locale", tag).apply()
                                    })) {
                                    RadioButton(recognitionLocale == tag, onClick = null)
                                    Text(label, Modifier.padding(top = 12.dp))
                                }
                            }
                        }
                        TextButton(onClick = { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            "package:$packageName".toUri())); menu = false }) { Text("App permissions") }
                        if (voiceToken != null && voice.hasConsent(snapshot.token)) TextButton(onClick = {
                            voiceToken = null
                            voice.revoke()
                            menu = false
                        }) { Text("Turn off microphone for this session") }
                        if (voice.supportsHandsFree && snapshot.token != null &&
                            !voice.handsFreeEnabled(snapshot.token)) TextButton(onClick = {
                            menu = false
                            microphoneConsent = true
                        }) { Text("Enable hands-free voice") }
                        if (BuildConfig.DEBUG) TextButton(onClick = { diagnostics = true; menu = false }) { Text("Development diagnostics") }
                        if (snapshot.state != CaptureState.INACTIVE) TextButton(onClick = {
                            endSession(); menu = false
                        }) { Text("End session") }
                    } }, confirmButton = { TextButton(onClick = { menu = false }) { Text("Close") } })
                if (diagnostics && BuildConfig.DEBUG) {
                    DisposableEffect(Unit) {
                        camera.diagnosticsActive = true
                        onDispose { camera.diagnosticsActive = false }
                    }
                    PerceptionDiagnostics(camera, snapshot.cameraConfirmed, snapshot.state.name, diagnosticRevision,
                        onEnd = { endSession(); diagnostics = false }, onClose = { diagnostics = false })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        systemMotion = ValueAnimator.areAnimatorsEnabled()
        boundary.foreground(true)
        boundary.permissions(ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        refresh()
        finishMicrophoneRequest()
    }

    override fun onPause() {
        foreground = false
        boundary.foreground(false)
        voice.revoke()
        microphoneConsent = false
        voiceToken = null
        camera.stop()
        cameraConsent = false
        preview = false
        refresh()
        super.onPause()
    }

    override fun onStop() {
        microphonePending = null
        microphoneResult = null
        super.onStop()
    }

    override fun onDestroy() {
        boundary.stop(); camera.stop()
        voice.close()
        contentResolver.unregisterContentObserver(animationSettings)
        super.onDestroy()
    }

    private fun beginCapture() {
        snapshot = boundary.enableCamera(explicitConsent = true)
        val token = snapshot.token
        if (snapshot.state == CaptureState.CAPTURING && token != null) {
            camera.start(token)
            camera.scheduleExpiry(token, developmentPolicy.maxCaptureNs / 1_000_000L + 1L)
        }
    }

    private fun endSession() {
        boundary.stop()
        voice.revoke()
        voiceToken = null
        microphonePending = null
        microphoneResult = null
        microphoneConsent = false
        permissionPending = null
        camera.stop()
        cameraConsent = false
        preview = false
        refresh()
    }

    private fun refresh() {
        snapshot = boundary.snapshot()
        if (::voice.isInitialized) {
            voice.reconcile(snapshot.token)
            voiceToken = snapshot.token.takeIf(voice::hasConsent)
        }
        if (diagnostics) diagnosticRevision++
        if (!snapshot.cameraConfirmed) preview = false
    }

    private fun onVoice() {
        if (voiceState in setOf(VoiceState.OPENING, VoiceState.LISTENING, VoiceState.PROCESSING, VoiceState.SPEAKING)) {
            voice.interrupt()
            return
        }
        val token = snapshot.token ?: return
        if (voice.hasConsent(token)) voice.listen(token) else microphoneConsent = true
    }

    private fun allowMicrophone(mode: MicrophoneMode) {
        microphoneConsent = false
        val current = boundary.snapshot()
        val token = current.token ?: return
        if (!foreground) return
        if (voice.permitted()) activateVoice(token, mode)
        else if (microphonePending == null) {
            microphonePending = MicRequest(token, current.state == CaptureState.READY, mode)
            microphoneRequest.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun finishMicrophoneRequest() {
        if (!foreground) return
        val request = microphonePending ?: return
        val granted = microphoneResult ?: return
        microphonePending = null
        microphoneResult = null
        val current = boundary.snapshot()
        val token = current.token ?: return
        if (token.processNamespace != request.token.processNamespace || token.session != request.token.session) return
        if (!granted) {
            voiceState = VoiceState.UNAVAILABLE
            return
        }
        // The OS permission dialog may pause the activity. Restore readiness only for a
        // request made before camera capture, and never restore camera access here.
        val active = if (request.wasReady && current.state == CaptureState.PAUSED) boundary.resume() else current
        refresh()
        active.token?.let { activateVoice(it, request.mode) }
    }

    private fun activateVoice(token: CaptureToken, mode: MicrophoneMode) {
        voice.cancel()
        val handsFree = mode == MicrophoneMode.HANDS_FREE
        if (voice.consent(token, mode == MicrophoneMode.ANDROID_FALLBACK, handsFree)) {
            voiceToken = token
            if (handsFree) voice.startHandsFree(token) else voice.listen(token)
        }
    }

    private fun pauseSession() {
        boundary.pause()
        voice.revoke()
        voiceToken = null
        camera.stop()
        refresh()
    }

    private fun refreshAfterSpokenCommand() {
        val previous = snapshot
        refresh()
        if (previous.state == CaptureState.CAPTURING && snapshot.state != CaptureState.CAPTURING) camera.stop()
    }
}

private fun status(message: ControlMessage): String = when (message) {
    ControlMessage.READY -> "Ready when you are."
    ControlMessage.SESSION_READY -> "Your session is ready."
    ControlMessage.CAMERA_STARTING -> "Opening your camera."
    ControlMessage.CAMERA_ACTIVE -> "Your camera is active."
    ControlMessage.PAUSED -> "Take your time."
    ControlMessage.ENDED -> "Session ended."
    ControlMessage.PERMISSION_REQUIRED -> "Camera permission needed."
    ControlMessage.CAMERA_UNAVAILABLE -> "Camera unavailable."
    ControlMessage.CLEANUP_FAILED -> "Camera cleanup needs attention."
    ControlMessage.CAPTURE_EXPIRED -> "Camera session paused."
}

private fun supporting(message: ControlMessage): String = when (message) {
    ControlMessage.READY -> "Start a session, then choose Camera."
    ControlMessage.SESSION_READY -> "Choose Camera to begin local capture."
    ControlMessage.CAMERA_STARTING -> "Waiting for the first local frame."
    ControlMessage.CAMERA_ACTIVE -> "Local capture only. Preview is available."
    ControlMessage.PAUSED -> "Camera off. Resume when you’re ready."
    ControlMessage.ENDED -> "Camera off. Start again whenever you like."
    ControlMessage.PERMISSION_REQUIRED -> "Allow Camera in app permissions, then try again."
    ControlMessage.CAMERA_UNAVAILABLE -> "Camera stopped. Resume to try again."
    ControlMessage.CLEANUP_FAILED -> "Capture disabled. Close and restart the app."
    ControlMessage.CAPTURE_EXPIRED -> "The development capture limit was reached."
}
