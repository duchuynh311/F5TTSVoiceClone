package com.f5ttsvoice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * ARM64-optimized ONNX Runtime engine for F5-TTS-Vietnamese (no Python/PyTorch bundled).
 * Models are downloaded once from Hugging Face to app internal storage (filesDir/models/f5_tts_vi/).
 */
class F5OnnxEngine(context: Context) {

    val modelDir = File(context.filesDir, "models/f5_tts_vi")
    private val preprocessFile = File(modelDir, "F5_Preprocess.onnx")
    private val transformerFile = File(modelDir, "F5_Transformer.onnx")
    private val decodeFile = File(modelDir, "F5_Decode.onnx")
    private val vocabFile = File(modelDir, "vocab.txt")

    private var env: OrtEnvironment? = null
    private var preprocessSession: OrtSession? = null
    private var transformerSession: OrtSession? = null
    private var decodeSession: OrtSession? = null
    private var vocab: Map<Char, Int> = emptyMap()

    fun isModelReady(): Boolean {
        return preprocessFile.exists() && transformerFile.exists() &&
            decodeFile.exists() && vocabFile.exists() &&
            transformerFile.length() > 1_000_000L
    }

    fun getTotalSizeMb(): Long {
        val bytes = listOf(preprocessFile, transformerFile, decodeFile, vocabFile)
            .filter { it.exists() }
            .sumOf { it.length() }
        return bytes / (1024 * 1024)
    }

    fun downloadModels(
        baseRepoUrl: String = DEFAULT_HF_BASE,
        onProgress: (label: String, pct: Int, doneMb: Long, totalMb: Long) -> Unit
    ) {
        if (!modelDir.exists()) modelDir.mkdirs()
        val files = listOf(
            "vocab.txt" to vocabFile,
            "F5_Preprocess.onnx" to preprocessFile,
            "F5_Decode.onnx" to decodeFile,
            "F5_Transformer.onnx" to transformerFile
        )
        files.forEachIndexed { idx, (name, dest) ->
            val url = "$baseRepoUrl/$name"
            val tmp = File(modelDir, "$name.part")
            if (tmp.exists()) tmp.delete()

            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) {
                val code = conn.responseCode
                conn.disconnect()
                throw RuntimeException("Không tải được $name (HTTP $code)")
            }
            val totalBytes = conn.contentLengthLong
            val totalMb = if (totalBytes > 0) totalBytes / (1024 * 1024) else 0L
            var downloaded = 0L
            var lastPct = -1

            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress("(${idx + 1}/4) $name", pct, downloaded / (1024 * 1024), totalMb)
                        }
                    }
                }
            }
            conn.disconnect()
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                throw RuntimeException("Không lưu được $name")
            }
        }
        close()
    }

    @Synchronized
    private fun ensureLoaded() {
        if (preprocessSession != null && transformerSession != null && decodeSession != null) return
        val e = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        preprocessSession = e.createSession(preprocessFile.absolutePath, opts)
        transformerSession = e.createSession(transformerFile.absolutePath, opts)
        decodeSession = e.createSession(decodeFile.absolutePath, opts)
        vocab = loadVocab()
    }

    private fun loadVocab(): Map<Char, Int> {
        val map = mutableMapOf<Char, Int>()
        vocabFile.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
            if (line.isNotEmpty()) map[line[0]] = idx
        }
        return map
    }

    fun encodeText(text: String): LongArray {
        val ids = mutableListOf<Long>()
        for (ch in text) {
            val id = vocab[ch] ?: vocab[ch.lowercaseChar()] ?: 0
            ids.add(id.toLong())
        }
        return ids.toLongArray()
    }

    /**
     * Synthesizes a single sentence chunk using the 3-stage F5-TTS ONNX pipeline.
     */
    fun synthesizeChunk(
        refAudio: FloatArray,
        refText: String,
        genText: String,
        nfeStep: Int,
        speed: Float
    ): FloatArray {
        ensureLoaded()
        val e = env!!
        val pre = preprocessSession!!
        val trans = transformerSession!!
        val dec = decodeSession!!

        // Compute target duration proportional to text length and speed
        val combinedText = "$refText $genText".trim()
        val textIds = encodeText(combinedText)
        val refLen = refAudio.size.coerceAtLeast(WavHelper.SAMPLE_RATE)
        val estGenLen = ((genText.length.coerceAtLeast(4) / refText.length.coerceAtLeast(4).toFloat()) *
            refLen / speed.coerceIn(0.5f, 2.0f)).toLong().coerceAtLeast(12000L)
        val maxDuration = (refLen + estGenLen) / 256L

        val audioTensor = OnnxTensor.createTensor(
            e,
            FloatBuffer.wrap(refAudio),
            longArrayOf(1, 1, refAudio.size.toLong())
        )
        val textTensor = OnnxTensor.createTensor(
            e,
            LongBuffer.wrap(textIds),
            longArrayOf(1, textIds.size.toLong())
        )
        val durTensor = OnnxTensor.createTensor(
            e,
            LongBuffer.wrap(longArrayOf(maxDuration)),
            longArrayOf(1)
        )

        val preInputs = mutableMapOf<String, OnnxTensor>()
        val preNames = pre.inputNames.toList()
        if (preNames.size >= 3) {
            preInputs[preNames[0]] = audioTensor
            preInputs[preNames[1]] = textTensor
            preInputs[preNames[2]] = durTensor
        }

        val preOut = pre.run(preInputs)
        val noiseInit = preOut[0] as OnnxTensor
        val ropeCos = if (preOut.size() > 1) preOut[1] as OnnxTensor else noiseInit
        val ropeSin = if (preOut.size() > 2) preOut[2] as OnnxTensor else noiseInit

        // Flow-matching Transformer loop (nfe_step iterations)
        val transNames = trans.inputNames.toList()
        var currentLatent = noiseInit
        for (step in 0 until nfeStep) {
            val stepTensor = OnnxTensor.createTensor(
                e,
                LongBuffer.wrap(longArrayOf(step.toLong())),
                longArrayOf(1)
            )
            val tInputs = mutableMapOf<String, OnnxTensor>()
            if (transNames.isNotEmpty()) tInputs[transNames[0]] = currentLatent
            if (transNames.size > 1) tInputs[transNames[1]] = ropeCos
            if (transNames.size > 2) tInputs[transNames[2]] = ropeSin
            if (transNames.size > 3) tInputs[transNames[3]] = stepTensor

            val tOut = trans.run(tInputs)
            stepTensor.close()
            if (step > 0) currentLatent.close()
            currentLatent = tOut[0] as OnnxTensor
        }

        // Vocoder decode stage
        val decInputName = dec.inputNames.iterator().next()
        val decOut = dec.run(mapOf(decInputName to currentLatent))
        val wavTensor = decOut[0] as OnnxTensor
        val buf = wavTensor.floatBuffer
        val samples = FloatArray(buf.remaining())
        buf.get(samples)

        decOut.close()
        preOut.close()
        audioTensor.close()
        textTensor.close()
        durTensor.close()
        return samples
    }

    fun close() {
        try {
            preprocessSession?.close()
            transformerSession?.close()
            decodeSession?.close()
        } catch (_: Exception) {
        }
        preprocessSession = null
        transformerSession = null
        decodeSession = null
    }

    companion object {
        // Configurable Hugging Face base URL hosting F5-TTS-Vietnamese ONNX exports
        const val DEFAULT_HF_BASE =
            "https://huggingface.co/hynt/F5-TTS-Vietnamese-ViVoice/resolve/main/onnx"
    }
}
