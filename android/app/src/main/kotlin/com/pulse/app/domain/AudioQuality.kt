package com.pulse.app.domain

import androidx.media3.common.C

object AudioQuality {
    private val names = mapOf(
        "audio/flac" to "FLAC", "audio/alac" to "ALAC", "audio/raw" to "WAV", "audio/opus" to "Opus",
        "audio/vorbis" to "Vorbis", "audio/mpeg" to "MP3", "audio/mp4a-latm" to "AAC", "audio/ac3" to "AC3",
    )
    private val lossless = setOf("audio/flac", "audio/alac", "audio/raw")

    fun bits(pcmEncoding: Int): Int? = when (pcmEncoding) {
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
        else -> null
    }

    fun describe(mime: String?, bitrate: Int, sampleRate: Int, pcmEncoding: Int): String {
        if (mime == null) return ""
        val name = names[mime] ?: mime.substringAfter('/').uppercase()
        val parts = mutableListOf(name)
        if (mime in lossless) {
            val b = bits(pcmEncoding)
            if (b != null) parts += "$b bits"
            if (sampleRate > 0) parts += khz(sampleRate)
            if ((b ?: 16) > 16 || sampleRate > 48_000) parts += "Hi-Res"
        } else if (bitrate > 0) {
            parts += "${(bitrate + 500) / 1000} kbps"
        }
        return parts.joinToString(" · ")
    }

    private fun khz(rate: Int): String {
        val k = rate / 1000.0
        return if (k % 1.0 == 0.0) "${k.toInt()} kHz" else "%.1f kHz".format(java.util.Locale.ROOT, k)
    }
}
