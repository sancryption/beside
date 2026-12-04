package com.beside.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.ui.BesideScreen
import com.beside.android.ui.BesideTheme
import com.beside.core.safety.CaptureSnapshot
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue

class LayoutAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private fun show(width: Int, height: Int, scale: Float) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                BesideTheme {
                    Box(Modifier.size(width.dp, height.dp)) {
                        BesideScreen(CaptureSnapshot(), "Ready when you are.",
                            "Start a session, then choose Camera.", false, true,
                            {}, {}, {}, {})
                    }
                }
            }
        }
    }

    @Test fun smallScreenAtDoubleFontScaleKeepsControlsReachable() {
        show(320, 568, 2f)
        compose.onNodeWithContentDescription("Start").performScrollTo().assertIsDisplayed()
            .assertHasClickAction().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("End").assertIsDisplayed()
        compose.onNodeWithContentDescription("Menu").performScrollTo().assertIsDisplayed()
    }

    @Test fun largerScreenStillExposesThreeControls() {
        val configuration = InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration
        assumeTrue(configuration.screenWidthDp >= 600 && configuration.screenHeightDp >= 800)
        show(600, 800, 1f)
        compose.onNodeWithContentDescription("Start").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Camera").assertIsDisplayed()
        compose.onNodeWithContentDescription("End").assertIsDisplayed()
    }

    @Test fun staticIrisDoesNotScheduleContinuingAnimation() {
        compose.mainClock.autoAdvance = false
        show(360, 800, 1f)
        compose.mainClock.advanceTimeBy(100)
        // Static rendering must become idle without needing an animation loop to progress.
        compose.waitForIdle()
        val first = compose.onRoot().captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(1_000)
        val second = compose.onRoot().captureToImage().asAndroidBitmap()
        assertTrue("Reduced-motion rendering changed", first.sameAs(second))
    }
}
