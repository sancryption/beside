package com.beside.android.audio

import androidx.annotation.Keep

/** Sherpa JNI looks up invoke([F)Ljava/lang/Integer; on the concrete class.
 * An explicit Function1 implementation emits that boxed bridge; an indy lambda does not.
 * Never let a callback exception cross JNI with an exception pending.
 */
@Keep
internal class NativeTtsCallback(private val consume: (FloatArray) -> Int) : (FloatArray) -> Int {
    var failed = false
        private set

    override fun invoke(samples: FloatArray): Int {
        if (failed) return 0
        return try {
            consume(samples)
        } catch (_: Throwable) {
            failed = true
            0
        }
    }

    fun requireCompatibleAbi() {
        check(javaClass.getMethod("invoke", FloatArray::class.java).returnType == Int::class.javaObjectType)
    }
}
