package com.beside.android

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class VoiceScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun voiceRequiresSeparateConsentAndControlsRemainAvailable() {
        compose.onNodeWithText("Speak").assertDoesNotExist()
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithText("Speak").performScrollTo().performClick()
        compose.onNodeWithText("Use your microphone?").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Use your microphone?").assertDoesNotExist()
        compose.onNodeWithText("Listening.").assertDoesNotExist()
        compose.onNodeWithText("Speaking.").assertDoesNotExist()
        compose.onNodeWithContentDescription("Pause").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Resume").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("End").performScrollTo().performClick()
        compose.onNodeWithText("Speak").assertDoesNotExist()
    }

    @Test fun backgroundingDiscardsPendingMicrophoneConsent() {
        compose.onNodeWithContentDescription("Start").performScrollTo().performClick()
        compose.onNodeWithText("Speak").performScrollTo().performClick()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("Use your microphone?").assertDoesNotExist()
        compose.onNodeWithText("Hands-free voice is ready.").assertDoesNotExist()
        compose.onNodeWithText("Listening.").assertDoesNotExist()
        compose.onNodeWithContentDescription("Resume").performScrollTo().assertIsDisplayed()
    }
}
