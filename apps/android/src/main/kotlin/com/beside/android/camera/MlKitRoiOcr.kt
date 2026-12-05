package com.beside.android.camera

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.beside.core.ocr.*
import com.beside.core.safety.CaptureToken
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/** On-demand local adapter. No UI, retained results, logging, network or authoritative state writes. */
class MlKitRoiOcr(
    private val admits: (CaptureToken) -> Boolean,
    private val nowNs: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val reuseAcrossGenerations: Boolean = false,
) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val fence = OcrJobFence(nowNs, admits, retireGenerationIds = reuseAcrossGenerations)
    private var recognizer: TextRecognizer? = null // Only accessed on the worker.
    private var closed = false
    private class Run(val request: OcrRequest, var callback: ((OcrResult) -> Unit)?) {
        var crop: Bitmap? = null
        var timeout: Runnable? = null
        var nativeFinished = false
        var cancelled = false
    }
    private var active: Run? = null

    /** Caller holds the source bitmap stable during this synchronous copy. It remains caller-owned. */
    @Synchronized fun submitBitmap(request: OcrRequest, source: Bitmap, callback: (OcrResult) -> Unit): OcrFailure? =
        submit(request, callback) {
            require(!source.isRecycled && source.width == request.sourceWidth && source.height == request.sourceHeight)
            val roi = request.roi
            val partial = Bitmap.createBitmap(source, roi.left, roi.top, roi.width, roi.height)
            try { checkNotNull(partial.copy(Bitmap.Config.ARGB_8888, false)) }
            finally { if (partial !== source) partial.recycle() }
        }

    /** Must be called INSIDE the sole SensorHub read lease. Never closes or retains ImageProxy. */
    @Synchronized fun submitFrame(request: OcrRequest, image: ImageProxy, callback: (OcrResult) -> Unit): OcrFailure? =
        submit(request, callback) {
            require(image.format == ImageFormat.YUV_420_888 && image.planes.size == 3)
            require(image.width == request.sourceWidth && image.height == request.sourceHeight)
            require(image.imageInfo.timestamp == request.observation.captureTimestampNs)
            require(image.imageInfo.rotationDegrees == request.rotationDegrees)
            val crop = image.cropRect
            require(request.roi.left >= crop.left && request.roi.top >= crop.top && request.roi.right <= crop.right && request.roi.bottom <= crop.bottom)
            fun plane(index: Int, width: Int, height: Int) = image.planes[index].let {
                OcrYuvPlane(it.buffer, width, height, it.rowStride, it.pixelStride)
            }
            val pixels = Yuv420Roi.extract(image.width, image.height, request.roi,
                plane(0, image.width, image.height), plane(1, (image.width+1)/2, (image.height+1)/2),
                plane(2, (image.width+1)/2, (image.height+1)/2))
            try { Bitmap.createBitmap(pixels, request.roi.width, request.roi.height, Bitmap.Config.ARGB_8888) }
            finally { pixels.fill(0) } // Best effort; no secure heap-erasure claim.
        }

    /** Source storage contains exactly the CameraX crop. Bitmap creation copies only the requested ROI. */
    @Synchronized internal fun submitPackedCrop(request: OcrRequest, crop: PixelRegion, pixels: IntArray,
        callback: (OcrResult) -> Unit): OcrFailure? = submit(request, callback) {
        val roi = request.roi
        require(crop.right <= request.sourceWidth && crop.bottom <= request.sourceHeight &&
            roi.left >= crop.left && roi.top >= crop.top && roi.right <= crop.right && roi.bottom <= crop.bottom)
        require(pixels.size == crop.width * crop.height)
        val offset = (roi.top - crop.top) * crop.width + roi.left - crop.left
        Bitmap.createBitmap(pixels, offset, crop.width, roi.width, roi.height, Bitmap.Config.ARGB_8888)
    }

    /** Null means accepted, with one terminal callback on main; rejection means no callback. */
    private fun submit(request: OcrRequest, callback: (OcrResult) -> Unit, copy: () -> Bitmap): OcrFailure? {
        if (closed) return OcrFailure.CLOSED
        if (active != null) return OcrFailure.BUSY
        val snapshot = try { request.copy(objects = request.objects.toList()) } catch (_: IllegalArgumentException) {
            return OcrFailure.INVALID_INPUT
        }
        fence.begin(snapshot)?.let { return it }
        val run = Run(snapshot, callback)
        active = run
        try {
            run.crop = copy()
            fence.status(request.requestId)?.let {
                run.crop?.recycle(); run.crop = null
                fence.complete(request.requestId, null, true)
                active = null
                return it
            }
        } catch (_: Exception) {
            run.crop?.recycle(); run.crop = null
            fence.complete(request.requestId, null, true)
            active = null
            return OcrFailure.INVALID_INPUT
        }
        val timeout = Runnable { deliver(run, OcrResult.Rejected(OcrFailure.EXPIRED)) }
        run.timeout = timeout
        val remainingNs = maxOf(0, request.deadlineElapsedNs - nowNs())
        main.postDelayed(timeout, remainingNs / 1_000_000 + if (remainingNs % 1_000_000 == 0L) 0 else 1)
        worker.execute { process(run) }
        return null
    }

    private fun process(run: Run) {
        if (fence.status(run.request.requestId) != null) { finish(run, null, true); return }
        try {
            val client = recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { recognizer = it }
            val task = client.process(InputImage.fromBitmap(checkNotNull(run.crop), run.request.rotationDegrees))
            task.addOnCompleteListener(worker) { completed ->
                try {
                    val lines = if (completed.isSuccessful && fence.status(run.request.requestId) == null) {
                        completed.result.textBlocks.asSequence().flatMap { it.lines.asSequence() }.take(129).map { line ->
                            val rect = line.boundingBox
                            // Out-of-crop SDK geometry is unavailable, never silently clipped into an identity claim.
                            val box = rect?.takeIf { it.left >= 0 && it.top >= 0 && it.right > it.left && it.bottom > it.top &&
                                it.right <= run.request.rotatedWidth && it.bottom <= run.request.rotatedHeight }
                                ?.let { PixelRegion(it.left, it.top, it.right, it.bottom) }
                            RawOcrLine(line.text.take(513), box, line.confidence)
                        }.toList()
                    } else null
                    finish(run, lines, !completed.isSuccessful)
                } catch (_: Exception) { finish(run, null, true) }
            }
        } catch (_: Exception) { finish(run, null, true) }
    }

    private fun finish(run: Run, lines: List<RawOcrLine>?, failed: Boolean) {
        synchronized(this) {
            if (run.nativeFinished) return
            run.nativeFinished = true
        }
        // Native Task has completed (or launch failed), so pixels may now be released.
        run.crop?.recycle(); run.crop = null
        val result = fence.complete(run.request.requestId, lines, failed)
        val dispose = synchronized(this) {
            if (active === run && run.callback == null) active = null
            closed
        }
        if (dispose) disposeRecognizer()
        else if (reuseAcrossGenerations) {
            val client = recognizer
            recognizer = null
            try { client?.close() } catch (_: RuntimeException) { /* Terminal delivery still owns the result. */ }
        }
        main.post { deliver(run, result) }
    }

    private fun deliver(run: Run, result: OcrResult) {
        val delivery = synchronized(this) {
        val callback = run.callback ?: return
        run.callback = null
        run.timeout?.let { main.removeCallbacks(it) }
        if (active === run && run.nativeFinished) active = null
        val guarded = when {
            closed || run.cancelled || !admits(run.request.observation.token) -> OcrResult.Rejected(OcrFailure.CANCELLED)
            nowNs() >= run.request.deadlineElapsedNs -> OcrResult.Rejected(OcrFailure.EXPIRED)
            else -> result
        }
            callback to guarded
        }
        // Caller code may wait for another thread which closes/cancels this adapter.
        // Claim exactly once under the lock, then invoke without owning the adapter monitor.
        delivery.first(delivery.second) // Owner must recheck at state admission.
    }

    @Synchronized fun cancel(requestId: String) {
        fence.cancel(requestId)
        active?.takeIf { it.request.requestId == requestId }?.let { run ->
            run.cancelled = true
            main.post { deliver(run, OcrResult.Rejected(OcrFailure.CANCELLED)) }
        }
    }
    @Synchronized fun busy(): Boolean = active != null

    private fun disposeRecognizer() {
        val client = recognizer
        recognizer = null // Claim once before SDK invocation; no retry if SDK close fails.
        try { client?.close() } finally { worker.shutdown() }
    }

    /** Nonblocking cancellation. busy() remains true until any native reader has actually exited. */
    @Synchronized override fun close() {
        if (closed) return
        closed = true
        fence.close()
        active?.let { run -> main.post { deliver(run, OcrResult.Rejected(OcrFailure.CANCELLED)) } }
        if (!fence.busy()) worker.execute { disposeRecognizer() }
    }
}
