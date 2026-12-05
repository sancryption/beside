package com.beside.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.beside.android.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.hypot

/** Pixel checks exercise real Compose drawing, not a generated visual substitute. */
class IrisRenderingTest {
    @get:Rule val compose=createComposeRule()
    @Test fun internalThreadsMoveWhilePupilAndOuterSilhouetteStayFixedAndMotionCanStop() {
        compose.mainClock.autoAdvance=false
        val enabled=mutableStateOf(true)
        val foreground=mutableStateOf(true)
        compose.setContent {
            BesideTheme { Box(Modifier.size(280.dp).background(BesideColors.Background).testTag("iris")) {
                BesideIris(IrisState.IDLE,Modifier.size(280.dp),enabled.value,foreground.value)
            } }
        }
        compose.mainClock.advanceTimeBy(2000)
        val a=compose.onNodeWithTag("iris").captureToImage()
        compose.mainClock.advanceTimeBy(3000)
        val b=compose.onNodeWithTag("iris").captureToImage()
        val pa=a.toPixelMap();val pb=b.toPixelMap()
        var internalChanges=0;var boundaryChanges=0
        val radius=a.width*.44
        for(y in 0 until a.height) for(x in 0 until a.width) {
            val r=hypot(x-a.width/2.0,y-a.height/2.0)/radius
            if(pa[x,y]!=pb[x,y]) {
                if(r in .3.. .85) internalChanges++
                if(r<.18 || r>1.01) boundaryChanges++
            }
        }
        assertTrue("Internal threads must animate",internalChanges>20)
        assertEquals("Pupil and circumference must stay fixed",0,boundaryChanges)
        compose.runOnIdle { enabled.value=false }
        compose.mainClock.advanceTimeBy(100)
        val reduced=compose.onNodeWithTag("iris").captureToImage()
        compose.mainClock.advanceTimeBy(3000)
        assertSamePixels(reduced,compose.onNodeWithTag("iris").captureToImage())
        compose.runOnIdle { enabled.value=true;foreground.value=false }
        compose.mainClock.advanceTimeBy(100)
        val background=compose.onNodeWithTag("iris").captureToImage()
        compose.mainClock.advanceTimeBy(3000)
        assertSamePixels(background,compose.onNodeWithTag("iris").captureToImage())
        println("IRIS_PIXELS internal_changed=$internalChanges fixed_boundary_changed=$boundaryChanges reduced_motion=PASS background=PASS")
    }
    private fun assertSamePixels(a:ImageBitmap,b:ImageBitmap) {
        val pa=a.toPixelMap();val pb=b.toPixelMap()
        var changed=0
        for(y in 0 until a.height) for(x in 0 until a.width) if(pa[x,y]!=pb[x,y]) changed++
        assertEquals("Stopped iris must remain pixel-stable",0,changed)
    }
}
