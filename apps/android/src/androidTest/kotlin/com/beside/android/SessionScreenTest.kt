package com.beside.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class SessionScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun controlsAreNamedAndSessionCanBeInterrupted() {
        compose.onNodeWithText("Ready when you are.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Camera").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Camera").assertIsEnabled()
        compose.onNodeWithContentDescription("Pause").performScrollTo().performClick()
        compose.onNodeWithText("Take your time.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Resume").performScrollTo().performClick()
        compose.onNodeWithContentDescription("End").performScrollTo().performClick()
        compose.onNodeWithText("Session ended.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Camera").assertIsNotEnabled()
    }

    @Test fun decliningConsentDoesNotStartCamera() {
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Camera").performScrollTo().performClick()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("CAMERA ACTIVE").assertDoesNotExist()
        compose.onNodeWithContentDescription("End").performScrollTo().performClick()
    }

    @Test fun reducedMotionOptionIsReachable() {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(isToggleable()).performClick().assertIsOn()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithContentDescription("Start").performScrollTo().assertIsDisplayed()
    }

    @Test fun cameraCanStartPreviewAndStopThroughExistingSessionControls() {
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission("com.beside.android",android.Manifest.permission.CAMERA)
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Camera").performScrollTo().performClick()
        compose.onNodeWithText("Allow local camera").performClick()
        compose.waitUntil(20000) { compose.onAllNodesWithText("CAMERA ACTIVE").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Preview").performScrollTo().performClick()
        compose.onNodeWithText("Live preview. No scene interpretation is available.").assertIsDisplayed()
        compose.onNodeWithText("Pause camera and session").performScrollTo().performClick()
        compose.onNodeWithText("Take your time.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("CAMERA ACTIVE").assertDoesNotExist()
        compose.onNodeWithContentDescription("End").performScrollTo().performClick()
    }
}
