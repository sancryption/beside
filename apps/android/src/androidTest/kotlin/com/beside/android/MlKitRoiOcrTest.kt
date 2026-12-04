package com.beside.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.camera.MlKitRoiOcr
import com.beside.core.ocr.*
import com.beside.core.safety.CaptureToken
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Real ML Kit inference on procedural in-memory labels. Never saves images or logs recognized text. */
class MlKitRoiOcrTest {
    private val token = CaptureToken("ocr-instrumentation", 1, 1)
    private fun request(index: Int, roi: PixelRegion = PixelRegion(20,20,620,180)): OcrRequest {
        val now=SystemClock.elapsedRealtimeNanos()
        return OcrRequest("request-$index",OcrObservation("obs-$index",token,0,"generated-bitmap",now),
            640,240,roi,0,now+20_000_000_000L,true)
    }
    private fun source(blank: Boolean = false): Bitmap {
        val bitmap=Bitmap.createBitmap(640,240,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap);canvas.drawColor(Color.WHITE)
        if (!blank) {
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.BLACK;textSize=64f;typeface=android.graphics.Typeface.DEFAULT_BOLD }
            canvas.drawText("BOX B",40f,110f,paint)
            paint.textSize=28f
            canvas.drawText("DISTRACTOR",20f,230f,paint) // Entire glyph above baseline is outside the requested crop.
        }
        return bitmap
    }
    private fun infer(adapter: MlKitRoiOcr, req: OcrRequest, bitmap: Bitmap): OcrResult {
        val done=CountDownLatch(1);val result=AtomicReference<OcrResult>()
        val failure=adapter.submitBitmap(req,bitmap) { result.set(it);done.countDown() }
        assertNull("Request must be accepted",failure)
        assertTrue("Native OCR did not finish before test timeout",done.await(25,TimeUnit.SECONDS))
        return result.get()
    }

    @Test fun bundledLatinOcrReadsOnlyRoiAndMeasuresActualInference() {
        val adapter=MlKitRoiOcr({it==token});val bitmap=source()
        val durations=mutableListOf<Long>()
        var firstRequestNs=0L
        try {
            repeat(11) { index ->
                val r=infer(adapter,request(index),bitmap) as OcrResult.Candidates
                assertEquals(listOf("BOX B"),r.lines.map { it.text.trim() })
                assertTrue(r.lines.all { it.box != null && it.box!!.bottom <= .75 })
                assertTrue(r.lines.all { OcrUncertainty.IDENTITY_UNVERIFIED in it.uncertainty })
                val elapsed=r.finishedElapsedNs-r.request.observation.receivedElapsedNs
                if (index>0) durations.add(elapsed) else firstRequestNs=elapsed
            }
            // Scalar-only feasibility output. One warmup and ten timed calls; no phone acceptance claim.
            val sorted=durations.sorted()
            println("OCR_FEASIBILITY fixture=procedural-label-v1 sdk=16.0.1 count=10 first_request_ns=$firstRequestNs p50_ns=${sorted[4]} p95_ns=${sorted[9]} samples_ns=${durations.joinToString(",")}")
        } finally { adapter.close();bitmap.recycle() }
    }

    @Test fun blankCropReturnsUnknownRatherThanAbsentLabel() {
        val adapter=MlKitRoiOcr({true});val bitmap=source(true)
        try {
            val r=infer(adapter,request(20),bitmap) as OcrResult.Candidates
            assertTrue(r.lines.isEmpty());assertTrue(OcrUncertainty.NO_TEXT in r.uncertainty)
        } finally { adapter.close();bitmap.recycle() }
    }

    @Test fun callbackDoesNotHoldAdapterLockWhileOwnerClosesFromAnotherThread() {
        val adapter=MlKitRoiOcr({true});val bitmap=source(true)
        val done=CountDownLatch(1);val closed=CountDownLatch(1)
        val unlocked=AtomicReference(false)
        try {
            assertNull(adapter.submitBitmap(request(40),bitmap) {
                Thread { adapter.close();closed.countDown() }.start()
                unlocked.set(closed.await(3,TimeUnit.SECONDS))
                done.countDown()
            })
            assertTrue(done.await(25,TimeUnit.SECONDS))
            assertTrue("Callback must not own adapter monitor",unlocked.get())
        } finally { adapter.close();bitmap.recycle() }
    }

    @Test fun cancelBeforeMainThreadDeliveryDiscardsResult() {
        val adapter=MlKitRoiOcr({true});val bitmap=source();val done=CountDownLatch(1)
        val result=AtomicReference<OcrResult>()
        val req=request(30)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                assertNull(adapter.submitBitmap(req,bitmap) { result.set(it);done.countDown() })
                adapter.cancel(req.requestId)
            }
            assertTrue(done.await(5,TimeUnit.SECONDS))
            assertEquals(OcrResult.Rejected(OcrFailure.CANCELLED),result.get())
        } finally { adapter.close();bitmap.recycle() }
    }
}
