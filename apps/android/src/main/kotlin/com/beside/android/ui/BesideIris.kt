package com.beside.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.*
import kotlin.random.Random

enum class IrisState { IDLE, LISTENING, PROCESSING, SPEAKING, VISUAL_ASSISTANCE, PAUSED, UNAVAILABLE }

private data class Fibre(val angle: Float, val bend: Float, val end: Float, val phase: Float, val light: Float)
private class IrisGeometry {
    val fibres = Random(0xBE51DE).let { random ->
        List(540) { index ->
            Fibre(
                index * (2f * PI.toFloat() / 540) + random.nextFloat() * .006f,
                (random.nextFloat() - .5f) * .13f,
                .86f + random.nextFloat() * .13f,
                random.nextFloat() * 2f * PI.toFloat(),
                .18f + random.nextFloat() * .48f,
            )
        }
    }
    val path = Path()
}

/** Stable seeded fibres; only internal curvature/radial starts/luminance change. */
@Composable
fun BesideIris(
    state: IrisState,
    modifier: Modifier = Modifier,
    motionEnabled: Boolean = true,
    foreground: Boolean = true,
    activityAmplitude: Float = 0f,
) {
    val geometry = remember { IrisGeometry() }
    val phase = remember { mutableFloatStateOf(0f) }
    val strength = remember { mutableFloatStateOf(0f) }
    val target = when (state) {
        IrisState.IDLE -> .10f
        IrisState.LISTENING, IrisState.SPEAKING -> .25f + activityAmplitude.coerceIn(0f, 1f) * .65f
        IrisState.PROCESSING -> .6f
        IrisState.VISUAL_ASSISTANCE -> .42f
        else -> 0f
    }
    LaunchedEffect(motionEnabled, foreground, target) {
        if (!motionEnabled || !foreground || target == 0f) {
            strength.floatValue = 0f
            return@LaunchedEffect
        }
        var last = 0L
        while (true) withFrameNanos { time ->
            if (last != 0L) {
                val dt = ((time - last) / 1_000_000_000f).coerceAtMost(.05f)
                phase.floatValue = (phase.floatValue + dt * .65f) % (2f * PI.toFloat())
                strength.floatValue += (target - strength.floatValue) * (dt * 3f).coerceAtMost(1f)
            }
            last = time
        }
    }
    Canvas(modifier.clearAndSetSemantics { }) {
        val radius = size.minDimension * .44f
        val centerPoint = center
        val p = phase.floatValue
        val motion = strength.floatValue
        drawCircle(BesideColors.Border, radius * 1.13f, style = Stroke(.8f))
        drawCircle(BesideColors.IrisBase, radius)
        geometry.fibres.forEach { fibre ->
            val wave = sin(p + fibre.phase + fibre.angle * 2f)
            val start = .285f + .012f * wave * motion
            fun point(r: Float, a: Float) = Offset(
                centerPoint.x + cos(a) * radius * r,
                centerPoint.y + sin(a) * radius * r,
            )
            val bend = fibre.bend + .018f * wave * motion
            val from = point(start, fibre.angle + bend)
            val c1 = point(.43f, fibre.angle + bend * 1.2f)
            val c2 = point(.72f, fibre.angle - bend * .25f)
            val to = point(fibre.end, fibre.angle)
            geometry.path.reset()
            geometry.path.moveTo(from.x, from.y)
            geometry.path.cubicTo(c1.x, c1.y, c2.x, c2.y, to.x, to.y)
            val colour = when ((fibre.phase * 10).toInt() % 3) {
                0 -> BesideColors.FibreLight
                1 -> BesideColors.FibreMid
                else -> BesideColors.FibreDark
            }
            drawPath(geometry.path, colour, alpha = (fibre.light + wave * motion * .06f).coerceIn(0f, 1f),
                style = Stroke(radius * .0022f))
        }
        drawCircle(Color(0xFF171D18), radius * .99f, style = Stroke(radius * .018f))
        drawCircle(BesideColors.Pupil, radius * (.285f + sin(p) * .004f * motion))
    }
}
