package com.f5ttsvoice

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavHelper {
    const val SAMPLE_RATE = 24000

    fun writePcm16Wav(file: File, samples: FloatArray, sampleRate: Int = SAMPLE_RATE) {
        val pcmBytes = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = s.coerceIn(-1f, 1f)
            bb.putShort((clamped * 32767f).toInt().toShort())
        }
        writeRawPcm16Wav(file, pcmBytes, sampleRate)
    }

    fun writeRawPcm16Wav(file: File, pcmBytes: ByteArray, sampleRate: Int = SAMPLE_RATE) {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val totalDataLen = pcmBytes.size + 36

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1.toShort()) // PCM format
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort((channels * bitsPerSample / 8).toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcmBytes.size)

        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(pcmBytes)
        }
    }

    fun readWavToFloat(file: File): Pair<FloatArray, Int> {
        val bytes = file.readBytes()
        if (bytes.size < 44) return FloatArray(0) to SAMPLE_RATE
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val sampleRate = bb.getInt(24)
        val channels = bb.getShort(22).toInt().coerceAtLeast(1)
        val bits = bb.getShort(34).toInt().coerceAtLeast(16)

        // Find "data" chunk safely
        var dataOffset = 12
        var dataSize = bytes.size - 44
        while (dataOffset + 8 <= bytes.size) {
            val id = String(bytes, dataOffset, 4, Charsets.US_ASCII)
            val size = bb.getInt(dataOffset + 4)
            if (id == "data") {
                dataOffset += 8
                dataSize = size.coerceAtMost(bytes.size - dataOffset)
                break
            }
            dataOffset += 8 + size.coerceAtLeast(0)
        }

        val bytesPerSample = bits / 8
        val frameSize = bytesPerSample * channels
        val numFrames = (dataSize / frameSize).coerceAtLeast(0)
        val out = FloatArray(numFrames)
        for (i in 0 until numFrames) {
            val pos = dataOffset + i * frameSize
            if (pos + 1 < bytes.size) {
                val sample = bb.getShort(pos).toInt()
                out[i] = sample / 32768f
            }
        }
        return out to sampleRate
    }

    fun concatFloats(chunks: List<FloatArray>, pauseSamples: Int = 4800): FloatArray {
        val out = ByteArrayOutputStream()
        val totalLen = chunks.sumOf { it.size } + pauseSamples * (chunks.size - 1).coerceAtLeast(0)
        val result = FloatArray(totalLen)
        var offset = 0
        chunks.forEachIndexed { idx, chunk ->
            chunk.copyInto(result, offset)
            offset += chunk.size
            if (idx < chunks.size - 1) offset += pauseSamples
        }
        out.close()
        return result
    }
}
