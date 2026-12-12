package com.beside.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beside.core.safety.*
import com.beside.android.R
import com.beside.android.audio.VoiceState

enum class ControlIcon { CAMERA, START, PAUSE, END, MENU }

@Composable
fun BesideScreen(
    snapshot: CaptureSnapshot, status: String, supporting: String,
    motionEnabled: Boolean, foreground: Boolean,
    onPrimary: () -> Unit, onCamera: () -> Unit, onEnd: () -> Unit, onMenu: () -> Unit,
    voiceState: VoiceState = VoiceState.IDLE, voiceLevel: Float = 0f, onVoice: (() -> Unit)? = null,
) {
    val inactive = snapshot.state == CaptureState.INACTIVE
    val paused = snapshot.state == CaptureState.PAUSED
    val fault = snapshot.state == CaptureState.FAULT
    val primaryLabel = when { inactive -> "Start"; paused -> "Resume"; fault -> "Unavailable"; else -> "Pause" }
    val cameraLabel = if (snapshot.cameraConfirmed) "Preview" else "Camera"
    val voiceBusy = voiceState in setOf(VoiceState.OPENING, VoiceState.LISTENING, VoiceState.PROCESSING, VoiceState.SPEAKING)
    BoxWithConstraints(Modifier.fillMaxSize().background(BesideColors.Background).safeDrawingPadding()) {
        val contentHeight = maxHeight
        val irisWidth = minOf(maxWidth * .68f, contentHeight * .42f).coerceAtMost(350.dp)
        val largeType = LocalDensity.current.fontScale > 1.5f || maxWidth < 320.dp
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .heightIn(min = contentHeight).padding(horizontal = 26.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.beside_symbol), null, Modifier.size(49.dp,50.dp))
                    if(!largeType) {
                        Spacer(Modifier.width(11.dp))
                        Box(Modifier.width(1.dp).height(42.dp).background(BesideColors.Foreground))
                        Spacer(Modifier.width(12.dp))
                        Text("Beside.", fontSize = 32.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.4).sp, color = BesideColors.Foreground,
                            modifier = Modifier.semantics { heading() })
                    }
                }
                IconButton(onClick = onMenu, modifier = Modifier.size(48.dp)
                    .border(1.dp, BesideColors.Secondary, CircleShape).semantics { contentDescription = "Menu" }) {
                    LineIcon(ControlIcon.MENU, BesideColors.Foreground)
                }
            }
            if(largeType) Text("Beside.", fontSize=32.sp, fontWeight=FontWeight.Bold,
                letterSpacing=(-1.4).sp,color=BesideColors.Foreground,
                modifier=Modifier.fillMaxWidth().semantics { heading() })
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (fault) BesideColors.Muted else BesideColors.Available, CircleShape))
                Spacer(Modifier.width(9.dp))
                Text(when {
                    fault -> "UNAVAILABLE"
                    snapshot.cameraConfirmed -> "CAMERA ACTIVE"
                    paused -> "PAUSED"
                    else -> "AVAILABLE"
                }, color = BesideColors.Secondary, fontSize = 12.sp, letterSpacing = 2.sp)
            }
            Spacer(Modifier.height((contentHeight * .07f).coerceIn(24.dp, 66.dp)))
            BesideIris(when {
                fault -> IrisState.UNAVAILABLE
                voiceState == VoiceState.LISTENING -> IrisState.LISTENING
                voiceState in setOf(VoiceState.OPENING, VoiceState.PROCESSING) -> IrisState.PROCESSING
                voiceState == VoiceState.SPEAKING -> IrisState.SPEAKING
                paused -> IrisState.PAUSED
                voiceState == VoiceState.UNAVAILABLE -> IrisState.UNAVAILABLE
                snapshot.cameraConfirmed -> IrisState.VISUAL_ASSISTANCE
                else -> IrisState.IDLE
            }, Modifier.size(irisWidth), motionEnabled, foreground, voiceLevel)
            Spacer(Modifier.height(5.dp))
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(voiceState.label ?: status, fontSize = 27.sp, fontWeight = FontWeight.Medium,
                    color = BesideColors.Foreground, textAlign = TextAlign.Center)
                Spacer(Modifier.height(9.dp))
                Text(when (voiceState) {
                    VoiceState.UNAVAILABLE -> "Check microphone permission and local speech availability. You can use the session controls below."
                    VoiceState.NO_SPEECH -> "Choose Speak to try again."
                    VoiceState.WAKE_READY -> "Say Hey Beside, then wait for Listening."
                    VoiceState.PAUSED_WAKE -> "Say Hey Beside, then ask to resume or stop. The camera is off."
                    else -> supporting
                }, fontSize = 16.sp, color = BesideColors.Secondary, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(22.dp))
            Canvas(Modifier.size(154.dp, 20.dp).clearAndSetSemantics { }) {
                for (i in 0..28) {
                    val ornament = 3 + (i * 7 % 13)
                    val h = if (!voiceBusy) ornament.dp.toPx()
                        else (2 + ornament * if (motionEnabled) voiceLevel else 0f).dp.toPx()
                    val x = i * size.width / 28
                    drawLine(BesideColors.Muted, Offset(x, center.y - h / 2),
                        Offset(x, center.y + h / 2), 1.4.dp.toPx(), StrokeCap.Round)
                }
            }
            if (!inactive && !fault && onVoice != null) {
                TextButton(onClick = onVoice, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (voiceBusy) "Interrupt voice" else "Speak")
                }
            } else {
                Spacer(Modifier.height((contentHeight * .045f).coerceIn(24.dp, 44.dp)))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                CircleControl(cameraLabel, ControlIcon.CAMERA, false, !inactive && !paused && !fault, onCamera, Modifier.weight(1f))
                CircleControl(primaryLabel, if (inactive || paused || fault) ControlIcon.START else ControlIcon.PAUSE,
                    true, !fault, onPrimary, Modifier.weight(1f))
                CircleControl("End", ControlIcon.END, false, !inactive, onEnd, Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CircleControl(label: String, icon: ControlIcon, primary: Boolean, enabled: Boolean,
    action: () -> Unit, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(78.dp),contentAlignment=Alignment.Center) {
        Button(onClick = action, enabled = enabled, shape = CircleShape,
            modifier = Modifier.size(if (primary) 78.dp else 66.dp).semantics { contentDescription = label },
            contentPadding = PaddingValues(0.dp),
            border = if (primary) null else androidx.compose.foundation.BorderStroke(1.dp, BesideColors.Secondary),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (primary) BesideColors.Foreground else Color.Transparent,
                contentColor = if (primary) BesideColors.Background else BesideColors.Foreground,
                disabledContainerColor = if (primary) BesideColors.Secondary else Color.Transparent,
                disabledContentColor = if (primary) BesideColors.Background else BesideColors.Secondary)) {
            LineIcon(icon, if (primary) BesideColors.Background else BesideColors.Foreground)
        }
        }
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 15.sp, color = BesideColors.Secondary, textAlign = TextAlign.Center,
            modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
private fun LineIcon(icon: ControlIcon, color: Color) {
    Canvas(Modifier.size(28.dp).clearAndSetSemantics { }) {
        val s = size.width
        val stroke = 1.6.dp.toPx()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color,
            Offset(s * x1, s * y1), Offset(s * x2, s * y2), stroke, StrokeCap.Round)
        when (icon) {
            ControlIcon.CAMERA -> {
                drawRoundRect(color, Offset(s * .08f, s * .2f), androidx.compose.ui.geometry.Size(s * .84f, s * .62f),
                    androidx.compose.ui.geometry.CornerRadius(s * .12f), style = Stroke(stroke))
                drawCircle(color, s * .19f, Offset(s * .5f, s * .51f), style = Stroke(stroke))
            }
            ControlIcon.MENU -> for (y in listOf(.28f, .5f, .72f)) line(.18f, y, .82f, y)
            ControlIcon.END -> { line(.2f, .2f, .8f, .8f); line(.8f, .2f, .2f, .8f) }
            ControlIcon.PAUSE -> { line(.35f, .2f, .35f, .8f); line(.65f, .2f, .65f, .8f) }
            ControlIcon.START -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(s * .32f, s * .18f); lineTo(s * .78f, s * .5f)
                    lineTo(s * .32f, s * .82f); close()
                }
                drawPath(path, color, style = Stroke(stroke))
            }
        }
    }
}
