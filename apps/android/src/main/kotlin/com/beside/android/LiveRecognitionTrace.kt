package com.beside.android

import android.util.Log

/** Debug-only capture to the Android log ring. Enable temporarily with log.tag.BesideLive=DEBUG. */
internal object LiveRecognitionTrace {
    private const val TAG = "BesideLive"
    val enabled: Boolean get() = BuildConfig.DEBUG && Log.isLoggable(TAG, Log.DEBUG)

    fun write(message: () -> String) {
        if (enabled) Log.d(TAG, message())
    }

    fun text(value: String) = value.take(200).replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")

    fun ms(nanos: Long) = nanos / 1_000_000
}
