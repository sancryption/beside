package com.beside.android.audio

import org.junit.Assert.*
import org.junit.Test

class NativeTtsCallbackTest {
    @Test fun nativeLookupFindsBoxedConcreteInvoke() {
        val callback = NativeTtsCallback { if (it.size == 2) 1 else 0 }
        callback.requireCompatibleAbi()
        val invoke = callback.javaClass.getMethod("invoke", FloatArray::class.java)
        assertEquals(Int::class.javaObjectType, invoke.returnType)
        assertEquals(1, invoke.invoke(callback, floatArrayOf(.1f, .2f)))
    }

    @Test fun callbackFailureStopsGenerationWithoutCrossingJni() {
        var calls = 0
        val callback = NativeTtsCallback { calls++; throw NoSuchMethodError("test") }
        assertEquals(0, callback(floatArrayOf(.1f)))
        assertTrue(callback.failed)
        assertEquals(0, callback(floatArrayOf(.2f)))
        assertEquals(1, calls)
    }

    @Test fun cancellationReturnIsPreserved() {
        val callback = NativeTtsCallback { 0 }
        assertEquals(0, callback(floatArrayOf(.1f)))
        assertFalse(callback.failed)
    }
}
