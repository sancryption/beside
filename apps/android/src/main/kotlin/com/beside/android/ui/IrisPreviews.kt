package com.beside.android.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** Isolated design tools only; future audio states are never activated by production controls. */
@Preview(name = "Listening — development only", backgroundColor = 0xFFF4F3F1, showBackground = true)
@Composable
private fun ListeningIrisPreview() { BesideIris(IrisState.LISTENING, Modifier.size(280.dp), activityAmplitude = .4f) }

@Preview(name = "Processing — development only", backgroundColor = 0xFFF4F3F1, showBackground = true)
@Composable
private fun ProcessingIrisPreview() { BesideIris(IrisState.PROCESSING, Modifier.size(280.dp)) }

@Preview(name = "Speaking — development only", backgroundColor = 0xFFF4F3F1, showBackground = true)
@Composable
private fun SpeakingIrisPreview() { BesideIris(IrisState.SPEAKING, Modifier.size(280.dp), activityAmplitude = .3f) }
