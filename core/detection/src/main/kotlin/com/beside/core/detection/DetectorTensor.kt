package com.beside.core.detection

import kotlin.math.floor
import kotlin.math.roundToInt

/** Builds float32 NCHW using the selected export's channel order, padding and scale. */
object DetectorTensor {
    private val nanoMean = floatArrayOf(103.53f, 116.28f, 123.675f)
    private val nanoDeviation = floatArrayOf(57.375f, 57.12f, 58.395f)

    fun build(pixels: IntArray, mapping: DetectionImageMapping, active: () -> Boolean): FloatArray? {
        val width = mapping.cropWidth
        val height = mapping.cropHeight
        require(pixels.size.toLong() == width.toLong() * height)
        val side = mapping.inputSide
        val plane = side * side
        val centered = mapping.centeredLetterbox
        val letterbox = mapping.topLeftLetterbox || centered
        val resizedWidth = if (centered) mapping.centeredWidth else if (letterbox && mapping.uprightWidth < mapping.uprightHeight)
            (mapping.uprightWidth.toLong() * side / mapping.uprightHeight).toInt() else side
        val resizedHeight = if (centered) mapping.centeredHeight else if (letterbox && mapping.uprightHeight < mapping.uprightWidth)
            (mapping.uprightHeight.toLong() * side / mapping.uprightWidth).toInt() else side
        require(resizedWidth > 0 && resizedHeight > 0)
        val output = FloatArray(3 * plane) { if (centered) 114f / 255 else if (letterbox) 114f else 0f }
        val padLeft = mapping.padLeft
        val padTop = mapping.padTop

        fun pixel(x: Int, y: Int): Int {
            if (!letterbox && (x !in 0 until mapping.uprightWidth || y !in 0 until mapping.uprightHeight)) return 0
            val u = x.coerceIn(0, mapping.uprightWidth - 1)
            val v = y.coerceIn(0, mapping.uprightHeight - 1)
            val index = when (mapping.rotationDegrees) {
                90 -> (height - 1 - u) * width + v
                180 -> (height - 1 - v) * width + width - 1 - u
                270 -> u * width + width - 1 - v
                else -> v * width + u
            }
            return pixels[index]
        }
        for (y in 0 until resizedHeight) {
            if (!active()) { output.fill(0f); return null }
            val sourceY = if (letterbox) (y + .5) * mapping.uprightHeight / resizedHeight - .5
                else y / mapping.scaleY
            val iy = floor(sourceY).toInt()
            val dy = sourceY - iy
            for (x in 0 until resizedWidth) {
                val sourceX = if (letterbox) (x + .5) * mapping.uprightWidth / resizedWidth - .5
                    else x / mapping.scaleX
                val ix = floor(sourceX).toInt()
                val dx = sourceX - ix
                val a = pixel(ix, iy)
                val b = pixel(ix + 1, iy)
                val c = pixel(ix, iy + 1)
                val d = pixel(ix + 1, iy + 1)
                for (channel in 0..2) {
                    val shift = 8 * if (centered) 2 - channel else channel
                    val top = (a ushr shift and 255) * (1 - dx) + (b ushr shift and 255) * dx
                    val bottom = (c ushr shift and 255) * (1 - dx) + (d ushr shift and 255) * dx
                    val value = (top * (1 - dy) + bottom * dy).roundToInt().toFloat()
                    output[channel * plane + (y + padTop) * side + x + padLeft] = when {
                        centered -> value / 255
                        letterbox -> value
                        else -> (value - nanoMean[channel]) / nanoDeviation[channel]
                    }
                }
            }
        }
        return output
    }
}
