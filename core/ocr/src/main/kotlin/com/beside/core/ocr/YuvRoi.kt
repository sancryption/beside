package com.beside.core.ocr

import java.nio.ByteBuffer

/** Callback-scoped read-only plane; never retain beyond the SensorHub frame lease. */
class OcrYuvPlane(buffer: ByteBuffer, val width: Int, val height: Int, private val rowStride: Int, private val pixelStride: Int) {
    private val bytes = buffer.asReadOnlyBuffer()
    private val offset = buffer.position()
    init {
        require(width in 1..32768 && height in 1..32768 && rowStride > 0 && pixelStride > 0)
        require((width - 1L) * pixelStride + 1 <= rowStride)
        require(offset.toLong() + (height - 1L) * rowStride + (width - 1L) * pixelStride < buffer.limit())
    }
    internal fun sample(x: Int, y: Int): Int = bytes.get((offset.toLong() + y.toLong()*rowStride + x.toLong()*pixelStride).toInt()).toInt() and 255
}

object Yuv420Roi {
    /** Bounded conventional BT.601 limited-range conversion. Device color/accuracy remains to be measured. */
    fun extract(width: Int, height: Int, roi: PixelRegion, y: OcrYuvPlane, u: OcrYuvPlane, v: OcrYuvPlane): IntArray {
        require(width in 1..32768 && height in 1..32768 && roi.right <= width && roi.bottom <= height)
        require(roi.width <= 1024 && roi.height <= 1024 && roi.width.toLong()*roi.height <= 524288)
        require(y.width == width && y.height == height)
        require(listOf(u, v).all { it.width == (width+1)/2 && it.height == (height+1)/2 })
        return IntArray(roi.width * roi.height) { at ->
            val x = roi.left + at % roi.width
            val row = roi.top + at / roi.width
            val yy = maxOf(0, y.sample(x, row)-16)
            val uu = u.sample(x/2, row/2)-128
            val vv = v.sample(x/2, row/2)-128
            val r = ((298*yy + 409*vv + 128) shr 8).coerceIn(0,255)
            val g = ((298*yy - 100*uu - 208*vv + 128) shr 8).coerceIn(0,255)
            val b = ((298*yy + 516*uu + 128) shr 8).coerceIn(0,255)
            (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
