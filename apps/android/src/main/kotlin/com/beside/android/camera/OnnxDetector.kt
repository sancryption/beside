package com.beside.android.camera

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.beside.android.BuildConfig
import com.beside.core.detection.DetectorArtifact
import com.beside.core.detection.DetectorEncoding
import com.beside.core.detection.SynchronousDetectorRuntime
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal val detectorClassNames = ("person,bicycle,car,motorcycle,airplane,bus,train,truck,boat,traffic light,fire hydrant," +
    "stop sign,parking meter,bench,bird,cat,dog,horse,sheep,cow,elephant,bear,zebra,giraffe,backpack,umbrella," +
    "handbag,tie,suitcase,frisbee,skis,snowboard,sports ball,kite,baseball bat,baseball glove,skateboard,surfboard," +
    "tennis racket,bottle,wine glass,cup,fork,knife,spoon,bowl,banana,apple,sandwich,orange,broccoli,carrot," +
    "hot dog,pizza,donut,cake,chair,couch,potted plant,bed,dining table,toilet,tv,laptop,mouse,remote,keyboard," +
    "cell phone,microwave,oven,toaster,sink,refrigerator,book,clock,vase,scissors,teddy bear,hair drier,toothbrush").split(',')

internal enum class DetectorModel(
    val id: String, val bytes: Int, val hash: String, val input: String,
    encoding: DetectorEncoding, side: Int, val classNames: List<String> = detectorClassNames,
) {
    YOLOX("yolox-nano", 3659407, "c789161ed43c8269fcd4e67c67eeeb4e80c622da2eb296a20bc6007bd18a0b7d",
        "images", DetectorEncoding.YOLOX_GRID, 416),
    NANODET("nanodet-plus-m-320", 4793615, "4f12723cce3d48e47ca92cb925ba74d97a965c069208edca660bbb9f7ce2c610",
        "data", DetectorEncoding.NANODET_PLUS_DFL, 320),
    YOLOE("yoloe-26n-320", 9814042, "1373b53fb056a9cdddd2bd436b4bd735224f5c025ad0a561652b45294e2c7a65",
        "images", DetectorEncoding.YOLOE_XYWH, 320, detectorClassNames + yoloeExtraNames),
    YOLOE_EXPANDED("yoloe-26n-320-expanded", 10042477, "91bf88bc88d76efba879a05c3c0fade56859faeb27403ee69b7cff81babcc825",
        "images", DetectorEncoding.YOLOE_XYWH, 320, detectorClassNames + yoloeExtraNames + yoloeExpandedNames);

    val artifact = DetectorArtifact(id, hash, "onnxruntime-android:1.22.0/cpu/1-thread", encoding, side, classNames.size)
    val letterbox get() = this == YOLOX
    val centeredLetterbox get() = artifact.encoding == DetectorEncoding.YOLOE_XYWH
    val fileName get() = "$id.onnx"
}

internal enum class ModelStatus { DISABLED, WAITING, LOADING, READY, MISSING, HASH_MISMATCH, INCOMPATIBLE }
internal fun bundledDetector(): DetectorModel = when {
    BuildConfig.USE_EXPANDED_YOLOE -> DetectorModel.YOLOE_EXPANDED
    BuildConfig.USE_YOLOE -> DetectorModel.YOLOE
    else -> DetectorModel.YOLOX
}

internal class ModelUnavailable(val status: ModelStatus) : IllegalStateException(status.name)

/** One worker owns the session and input buffer until synchronous inference returns. */
internal class OnnxDetector private constructor(
    private val session: OrtSession,
    private val model: DetectorModel,
) : SynchronousDetectorRuntime, AutoCloseable {
    private val inputShape = inputShape(model)
    private val input = ByteBuffer.allocateDirect(4 * 3 * model.artifact.inputSide * model.artifact.inputSide)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    var lastScoreCorrections = 0
        private set

    override fun infer(inputNchwBgr: FloatArray): FloatArray {
        require(inputNchwBgr.size == input.capacity())
        try {
            input.clear()
            input.put(inputNchwBgr).flip()
            OnnxTensor.createTensor(environment, input, inputShape).use { tensor ->
                session.run(mapOf(model.input to tensor)).use { outputs ->
                    val result = outputs[0] as OnnxTensor
                    require(result.info.isFloatShape(outputShape(model)))
                    val floats = checkNotNull(result.floatBuffer)
                    val output = FloatArray(floats.remaining()).also(floats::get)
                    lastScoreCorrections = normalizeOrtScoreEndpoints(output, model.artifact)
                    return output
                }
            }
        } finally {
            input.clear()
            while (input.hasRemaining()) input.put(0f)
            input.clear()
        }
    }

    override fun close() = session.close()

    companion object {
        private val environment by lazy { OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR) }
        private fun inputShape(model: DetectorModel) =
            model.artifact.inputSide.toLong().let { longArrayOf(1, 3, it, it) }
        private fun outputShape(model: DetectorModel) =
            longArrayOf(1, model.artifact.rows.toLong(), model.artifact.columns.toLong())
        private fun TensorInfo.isFloatShape(expected: LongArray) = type == OnnxJavaType.FLOAT && shape.contentEquals(expected)

        fun load(directory: File, model: DetectorModel, bundled: (() -> InputStream)? = null): OnnxDetector {
            val file = File(directory, model.fileName)
            val stream = try {
                if (file.isFile) file.inputStream() else bundled?.invoke()
            } catch (_: FileNotFoundException) { null } ?: throw ModelUnavailable(ModelStatus.MISSING)
            // Read no more than the pinned size plus one byte and load the exact verified bytes.
            val bytes = ByteArray(model.bytes)
            stream.buffered().use { input ->
                var offset = 0
                while (offset < bytes.size) {
                    val read = input.read(bytes, offset, bytes.size - offset)
                    if (read < 0) throw ModelUnavailable(ModelStatus.HASH_MISMATCH)
                    offset += read
                }
                if (input.read() != -1) throw ModelUnavailable(ModelStatus.HASH_MISMATCH)
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            if (hash != model.hash) throw ModelUnavailable(ModelStatus.HASH_MISMATCH)
            val session = OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(1)
                options.setInterOpNumThreads(1)
                options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
                environment.createSession(bytes, options)
            }
            try {
                require(session.inputNames == setOf(model.input) && session.outputNames == setOf("output"))
                require((session.inputInfo.getValue(model.input).info as TensorInfo).isFloatShape(inputShape(model)))
                require((session.outputInfo.getValue("output").info as TensorInfo).isFloatShape(outputShape(model)))
                return OnnxDetector(session, model)
            } catch (failure: Exception) {
                session.close()
                throw failure
            }
        }
    }
}

/** ORT 1.22 MLAS uses a float32 polynomial sigmoid with bounded endpoint roundoff. */
internal fun normalizeOrtScoreEndpoints(output: FloatArray, artifact: DetectorArtifact): Int {
    require(output.size == artifact.rows * artifact.columns)
    val epsilon = 4 * Math.ulp(1f)
    val scoreStart = if (artifact.encoding == DetectorEncoding.YOLOX_GRID) 4 else artifact.classOffset
    val scoreEnd = artifact.classOffset + artifact.classCount
    var corrected = 0
    for (row in 0 until artifact.rows) for (column in scoreStart until scoreEnd) {
        val index = row * artifact.columns + column
        val raw = output[index]
        // Larger excursions, NaNs and geometry/logit errors reach the strict decoder and are rejected.
        if (raw in -epsilon..(1f + epsilon) && raw !in 0f..1f) {
            output[index] = raw.coerceIn(0f, 1f)
            corrected++
        }
    }
    return corrected
}
