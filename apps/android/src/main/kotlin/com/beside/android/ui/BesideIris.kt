package com.beside.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import kotlin.math.*
import kotlin.random.Random

enum class IrisState { IDLE, LISTENING, PROCESSING, SPEAKING, VISUAL_ASSISTANCE, PAUSED, UNAVAILABLE }

/** Shared angular field makes neighboring fibres flow together, with smaller independent detail. */
private fun flow(angle: Float, radius: Float): Float =
    .035f*sin(angle*7f+radius*9f) + .018f*sin(angle*17f-radius*12f) +
        .010f*sin(angle*31f+radius*21f)

private class Fibre(val angle: Float, val start: Float, val end: Float, val bend: Float,
    val phase: Float, val light: Float, val width: Float) {
    val radii=FloatArray(19) { start+(end-start)*it/18f }
    val angles=FloatArray(19) { i ->
        val r=radii[i]
        angle + flow(angle,r) + bend*sin((r-start)/(end-start)*PI.toFloat()) +
            .012f*sin(r*37f+phase)*sin((r-start)/(end-start)*PI.toFloat())
    }
    val baseX=FloatArray(19) { cos(angles[it])*radii[it] }
    val baseY=FloatArray(19) { sin(angles[it])*radii[it] }
    val sway=FloatArray(19) { sin((radii[it]-.195f)/.805f*PI.toFloat()).coerceAtLeast(0f)*.012f }
    val tension=FloatArray(19) { sway[it]*.5f*sin(radii[it]*11f) }
    val bucket=(((phase*10).toInt()%3)*4+((light-.13f)/.37f*4).toInt().coerceIn(0,3))*2 + if(width<.001f) 0 else 1
}
private class IrisGeometry {
    val fibres=Random(0xBE51DE).let { random ->
        // Irregular angular spacing, fine branching and different radial spans avoid a spoke wheel.
        List(1600) { index ->
            val a=random.nextFloat()*2f*PI.toFloat()
            val branch=index%4==0
            Fibre(a,if(branch) .36f+random.nextFloat()*.25f else .195f+random.nextFloat()*.055f,
                .89f+random.nextFloat()*.11f,(random.nextFloat()-.5f)*.055f,
                random.nextFloat()*2f*PI.toFloat(),.13f+random.nextFloat()*.37f,
                .00065f+random.nextFloat()*.0007f)
        }
    }
    // Batch subpaths by tone/brightness/width: 24 draws instead of 1600 separate GPU commands.
    val paths=Array(24) { Path() }
    val movingPaths=Array(4) { Path() }
    var staticImage:ImageBitmap?=null
    var cacheSide=0
    val disc=Path()
}

/** Seeded artwork with moving internal curvature/luminance; circumference and pupil stay fixed. */
@Composable
fun BesideIris(state: IrisState, modifier: Modifier=Modifier, motionEnabled: Boolean=true,
    foreground: Boolean=true, activityAmplitude: Float=0f) {
    val geometry=remember { IrisGeometry() }
    val phase=remember { mutableFloatStateOf(0f) }
    val strength=remember { mutableFloatStateOf(0f) }
    val target=when(state) {
        IrisState.IDLE -> .20f
        IrisState.LISTENING,IrisState.SPEAKING -> .28f+activityAmplitude.coerceIn(0f,1f)*.45f
        IrisState.PROCESSING -> .55f
        IrisState.VISUAL_ASSISTANCE -> .42f
        else -> 0f
    }
    LaunchedEffect(motionEnabled,foreground,target) {
        if(!motionEnabled || !foreground) { strength.floatValue=0f;return@LaunchedEffect }
        var last=0L
        while(target!=0f || strength.floatValue>.001f) withInfiniteAnimationFrameNanos { time ->
            if(last!=0L) {
                val dt=((time-last)/1_000_000_000f).coerceAtMost(.05f)
                strength.floatValue+=(target-strength.floatValue)*(dt*3f).coerceAtMost(1f)
                // Draw the exact same resting geometry for reduced motion and settled pause/error.
                if(target==0f && strength.floatValue<.001f) strength.floatValue=0f
                phase.floatValue=(phase.floatValue+dt*.48f)%(2f*PI.toFloat())
            }
            last=time
        }
    }
    Canvas(modifier.clearAndSetSemantics { }) {
        val radius=size.minDimension*.44f
        val p=phase.floatValue
        val motion=strength.floatValue
        drawCircle(BesideColors.Border,radius*1.085f,style=Stroke(.65f))
        // Rasterize the resting underweave once, capped at 4 MiB. Only actual internal paths
        // animate over it; this image is never rotated, pulsed or displaced.
        val side=size.minDimension.roundToInt().coerceIn(1,1024)
        if(geometry.staticImage==null || geometry.cacheSide!=side) {
            val image=ImageBitmap(side,side)
            val cr=side*.44f
            val cc=side*.5f
            geometry.paths.forEach { it.reset() }
            geometry.fibres.forEachIndexed { index,fibre ->
                if(index%25!=0) {
                    val path=geometry.paths[fibre.bucket]
                    for(i in fibre.baseX.indices) {
                        val x=cc+cr*fibre.baseX[i];val y=cc+cr*fibre.baseY[i]
                        if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
                    }
                }
            }
            CanvasDrawScope().draw(this,layoutDirection,androidx.compose.ui.graphics.Canvas(image),Size(side.toFloat(),side.toFloat())) {
                drawCircle(BesideColors.IrisBase,cr)
                geometry.paths.forEachIndexed { bucket,path ->
                    val colour=when(bucket/8) { 0 -> BesideColors.FibreLight;1 -> BesideColors.FibreMid;else -> BesideColors.FibreDark }
                    drawPath(path,colour,alpha=.16f+((bucket/2)%4)*.10f,
                        style=Stroke(cr*if(bucket%2==0) .0008f else .0012f))
                }
            }
            geometry.staticImage=image;geometry.cacheSide=side
        }
        drawImage(checkNotNull(geometry.staticImage),dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
        geometry.disc.reset()
        geometry.disc.addOval(androidx.compose.ui.geometry.Rect(center-Offset(radius,radius),center+Offset(radius,radius)))
        clipPath(geometry.disc) {
            geometry.movingPaths.forEach { it.reset() }
            geometry.fibres.forEachIndexed { index,fibre ->
                if(index%25!=0) return@forEachIndexed
                val tension=sin(p+fibre.phase)
                val coherent=sin(p+fibre.angle*5f)
                val path=geometry.movingPaths[(fibre.bucket/2)%4]
                for(i in fibre.radii.indices) {
                    // Tangential motion changes individual threads, without moving the disc or image.
                    val d=motion*(fibre.sway[i]*coherent+fibre.tension[i]*tension)
                    // Tiny-angle rotation; cached rest coordinates avoid per-point trigonometry.
                    val c=1f-d*d*.5f
                    val x=center.x+radius*(fibre.baseX[i]*c-fibre.baseY[i]*d)
                    val y=center.y+radius*(fibre.baseY[i]*c+fibre.baseX[i]*d)
                    if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
                }
            }
            geometry.movingPaths.forEachIndexed { bucket,path ->
                val light=.16f+bucket*.10f
                drawPath(path,BesideColors.FibreMid,alpha=(light+motion*sin(p+bucket*.7f)*.045f).coerceIn(0f,1f),
                    style=Stroke(radius*.0011f))
            }
        }
        drawCircle(BesideColors.IrisBase,radius*.998f,style=Stroke(radius*.008f))
        drawCircle(BesideColors.Pupil,radius*.205f)
    }
}
