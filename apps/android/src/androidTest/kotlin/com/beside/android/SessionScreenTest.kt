package com.beside.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class SessionScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun controlsAreNamedAndSessionCanBeInterrupted() {
        compose.onNodeWithText("Ready when you are.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Camera").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Start").performClick()
        compose.onNodeWithContentDescription("Camera").assertIsEnabled()
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithText("Take your time.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Resume").performClick()
        compose.onNodeWithContentDescription("End").performClick()
        compose.onNodeWithText("Session ended.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Camera").assertIsNotEnabled()
    }

    @Test fun decliningConsentDoesNotStartCamera() {
        compose.onNodeWithContentDescription("Start").performClick()
        compose.onNodeWithContentDescription("Camera").performClick()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("CAMERA ACTIVE").assertDoesNotExist()
        compose.onNodeWithContentDescription("End").performClick()
    }

    @Test fun reducedMotionOptionIsReachable() {
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(isToggleable()).performClick().assertIsOn()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithContentDescription("Start").assertIsDisplayed()
    }
}
