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
import com.beside.android.camera.SessionCamera
import com.beside.android.ui.*
import com.beside.core.safety.*

class MainActivity : ComponentActivity() {
    private val developmentPolicy = DevelopmentCapturePolicy()
    private val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos, developmentPolicy)
    private lateinit var camera: SessionCamera
    private var snapshot by mutableStateOf(boundary.snapshot())
    private var foreground by mutableStateOf(false)
    private var systemMotion by mutableStateOf(true)
    private var cameraConsent by mutableStateOf(false)
    private var preview by mutableStateOf(false)
    private var menu by mutableStateOf(false)
    private var diagnostics by mutableStateOf(false)
    private var reduceMotion by mutableStateOf(false)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        camera = SessionCamera(this, this, boundary, developmentPolicy, ::refresh)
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
                            CaptureState.READY, CaptureState.CAPTURING -> { boundary.pause(); camera.stop() }
                            CaptureState.FAULT -> Unit
                        }
                        refresh()
                    }, onCamera = { if (snapshot.cameraConfirmed) preview = true else cameraConsent = true },
                    onEnd = ::endSession, onMenu = { menu = true })
                if (cameraConsent) Dialog(onDismissRequest = { cameraConsent = false }) {
                    Surface(color = BesideColors.Background, shape = MaterialTheme.shapes.extraLarge) {
                        Column(Modifier.fillMaxWidth()
                            .heightIn(max=LocalConfiguration.current.screenHeightDp.dp*.85f)
                            .padding(24.dp).semantics { paneTitle="Camera consent" }) {
                            Text("Use your camera?",style=MaterialTheme.typography.headlineSmall,
                                modifier=Modifier.semantics { heading() })
                            Spacer(Modifier.height(16.dp))
                            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())) {
                                Text("Capture and measure basic image quality locally for this session, for up to 10 minutes. Frames are released after analysis. No images are saved or uploaded. Recognition and physical guidance are not available. You can pause or end at any time.",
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
                            Text("Live preview. No scene interpretation is available.")
                            AndroidView(factory = { context -> PreviewView(context).also { view ->
                                view.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                view.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                camera.showPreview(view)
                            } }, modifier = Modifier.fillMaxWidth().height(280.dp))
                            TextButton(onClick = { preview = false }) { Text("Close preview") }
                            TextButton(onClick = { boundary.pause(); camera.stop(); refresh() }) { Text("Pause camera and session") }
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
                        TextButton(onClick = { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            "package:$packageName".toUri())); menu = false }) { Text("App permissions") }
                        if (BuildConfig.DEBUG) TextButton(onClick = { diagnostics = true; menu = false }) { Text("Development diagnostics") }
                        if (snapshot.state != CaptureState.INACTIVE) TextButton(onClick = {
                            endSession(); menu = false
                        }) { Text("End session") }
                    } }, confirmButton = { TextButton(onClick = { menu = false }) { Text("Close") } })
                if (diagnostics && BuildConfig.DEBUG) AlertDialog(onDismissRequest = { diagnostics = false },
                    title = { Text("Development diagnostics") },
                    text = { Text("Local capture and quality development shell\nState: ${snapshot.state}\n" +
                        "Latest metadata: ${camera.diagnostic ?: "No frame"}\n" +
                        "Latest quality sample: ${camera.qualityDiagnostic ?: "Not sampled"}\n" +
                        "Quality thresholds are experimental. Occlusion, framing and evidence sufficiency remain UNKNOWN. Candidates are not spoken.\n" +
                        "Sensor timestamp and process elapsed time are separate clock fields. No latency inference.\n" +
                        "No task execution, speech, cloud or media storage.") },
                    confirmButton = { TextButton(onClick = { diagnostics = false }) { Text("Close") } },
                    dismissButton = { if (snapshot.state != CaptureState.INACTIVE) TextButton(onClick = {
                        endSession(); diagnostics = false
                    }) { Text("End session") } })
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
    }

    override fun onPause() {
        foreground = false
        boundary.foreground(false)
        camera.stop()
        cameraConsent = false
        preview = false
        refresh()
        super.onPause()
    }

    override fun onDestroy() {
        boundary.stop(); camera.stop()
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
        permissionPending = null
        camera.stop()
        cameraConsent = false
        preview = false
        refresh()
    }

    private fun refresh() {
        snapshot = boundary.snapshot()
        if (!snapshot.cameraConfirmed) preview = false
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
