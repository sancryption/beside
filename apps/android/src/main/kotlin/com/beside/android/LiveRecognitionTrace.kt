package com.beside.android

import android.util.EventLog
import android.util.Log

/** Debug-only capture to the Android events ring. Enable temporarily with log.tag.BesideLive=DEBUG. */
internal object LiveRecognitionTrace {
    private const val TAG = "BesideLive"
    private const val EVENT_TAG = 4346692
    val enabled: Boolean get() = BuildConfig.DEBUG && Log.isLoggable(TAG, Log.DEBUG)

    fun write(message: () -> String) {
        if (enabled) EventLog.writeEvent(EVENT_TAG, message())
    }

    fun text(value: String) = value.take(200).replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")

    fun ms(nanos: Long) = nanos / 1_000_000
}
