package com.pulse.app.recognize

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** What to send to Shazam while listening: first after [firstSeconds], then every [stepSeconds], each time the last [windowSeconds]. */
data class ListenPlan(val firstSeconds: Double = 4.0, val stepSeconds: Double = 2.0, val windowSeconds: Double = 6.0, val maxSeconds: Double = 13.0) {
    fun attemptTimes(): List<Double> = generateSequence(firstSeconds) { it + stepSeconds }.takeWhile { it <= maxSeconds + 1e-6 }.toList()

    fun window(pcm: ShortArray, filled: Int, rate: Int): ShortArray = pcm.copyOfRange(maxOf(0, filled - (windowSeconds * rate).toInt()), filled)
}

/** Listens to the microphone and asks Shazam as soon as there is enough sound, again with more, until it answers or time runs out. */
class Recognizer(private val shazam: ShazamClient, private val plan: ListenPlan = ListenPlan()) {
    /** The RECORD_AUDIO permission is checked by the caller. Returns null when nothing was recognised. */
    suspend fun identifyProgressively(): SongMatch? = coroutineScope {
        val rate = SignatureGenerator.SAMPLE_RATE
        val pcm = ShortArray((plan.maxSeconds * rate).toInt())
        val filled = AtomicInteger(0)
        val recorder = launch(Dispatchers.IO) { record(pcm, filled) }
        try {
            for (t in plan.attemptTimes()) {
                val needed = (t * rate).toInt().coerceAtMost(pcm.size)
                while (filled.get() < needed) {
                    ensureActive()
                    if (!recorder.isActive) throw RecognizeException("Enregistrement interrompu")
                    delay(100)
                }
                val window = plan.window(pcm, filled.get(), rate)
                val match = withContext(Dispatchers.IO) { shazam.recognize(SignatureGenerator().generate(window)) }
                if (match != null) return@coroutineScope match
            }
            null
        } finally {
            recorder.cancel()
        }
    }

    @SuppressLint("MissingPermission")
    private fun CoroutineScope.record(pcm: ShortArray, filled: AtomicInteger) {
        val rate = SignatureGenerator.SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) throw RecognizeException("Micro indisponible")
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, rate))
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw RecognizeException("Impossible d'utiliser le micro")
        }
        try {
            record.startRecording()
            while (filled.get() < pcm.size) {
                ensureActive()
                val n = record.read(pcm, filled.get(), minOf(2048, pcm.size - filled.get()))
                if (n <= 0) throw RecognizeException("Enregistrement interrompu")
                filled.addAndGet(n)
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }
}
