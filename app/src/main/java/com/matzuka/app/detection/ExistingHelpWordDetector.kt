package com.matzuka.app.detection

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter

class ExistingHelpWordDetector(
    private val context: Context,
    private val configuration: DetectionConfiguration = DetectionConfiguration(),
) : KeywordDetector {
    private var interpreter: Interpreter? = null
    private var labels: List<String> = emptyList()

    override suspend fun initialize(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (interpreter != null) return@runCatching
            val modelBytes = context.assets.open("help_word_model.tflite").use { it.readBytes() }
            labels = context.assets.open("help_word_labels.txt").bufferedReader().useLines { lines -> lines.map(String::trim).filter(String::isNotEmpty).toList() }
            require(labels == listOf("help_he", "help_en", "negative")) { "Unexpected model labels: $labels" }
            val model = ByteBuffer.allocateDirect(modelBytes.size).order(ByteOrder.nativeOrder()).apply { put(modelBytes); rewind() }
            interpreter = Interpreter(model, Interpreter.Options().setNumThreads(1))
            require(interpreter!!.getInputTensor(0).shape().contentEquals(intArrayOf(1, 16_000))) { "Model input must be [1,16000]" }
            require(interpreter!!.getOutputTensor(0).shape().contentEquals(intArrayOf(1, labels.size))) { "Unexpected model output" }
        }
    }

    override suspend fun process(samples: ShortArray): DetectionResult = withContext(Dispatchers.Default) {
        val local = interpreter ?: return@withContext DetectionResult(false)
        if (samples.size != 16_000) return@withContext DetectionResult(false)
        val input = Array(1) { FloatArray(16_000) }
        samples.forEachIndexed { index, value -> input[0][index] = (value / 32768f).coerceIn(-1f, 1f) }
        val output = Array(1) { FloatArray(labels.size) }
        var result = DetectionResult(false)
        val elapsed = measureTimeMillis {
            synchronized(local) { local.run(input, output) }
            val best = output[0].indices.maxByOrNull { output[0][it] } ?: -1
            val negative = labels.indexOf("negative").let { if (it >= 0) output[0][it] else 0f }
            val score = if (best >= 0) output[0][best] else 0f
            val label = labels.getOrNull(best).orEmpty()
            val detected = label == "help_he" && score >= configuration.confidenceThreshold && score - negative >= configuration.negativeMargin
            result = DetectionResult(detected, score, label)
        }
        result.copy(processingTimeMs = elapsed)
    }

    override suspend fun reset() = Unit

    override suspend fun close() {
        interpreter?.close()
        interpreter = null
    }
}
