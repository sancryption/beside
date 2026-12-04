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
        saveActualUi("consent")
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("CAMERA ACTIVE").assertDoesNotExist()
        compose.onNodeWithContentDescription("End").performScrollTo().performClick()
    }

    @Test fun reducedMotionOptionIsReachable() {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(isToggleable()).performClick().assertIsOn()
        saveActualUi("settings")
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithContentDescription("Start").performScrollTo().assertIsDisplayed()
    }
    @Test fun consentKeepsEndSessionVisibleAtCurrentFontScale() {
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Camera").performScrollTo().performClick()
        compose.onNodeWithText("End session").assertIsDisplayed().performClick()
        compose.onNodeWithText("Session ended.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("CAMERA ACTIVE").assertDoesNotExist()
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
    private fun saveActualUi(name:String) {
        compose.waitForIdle()
        android.os.SystemClock.sleep(500) // Let the native dialog window finish its real-time transition.
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val scale=if(context.resources.configuration.fontScale>1.1f) "large-font" else "default"
        val directory=java.io.File(context.getExternalFilesDir(null),"ui-validation").apply { mkdirs() }
        val bitmap=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try { java.io.File(directory,"$name-$scale.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
        } } finally { bitmap.recycle() }
    }
}
