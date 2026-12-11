package com.pulse.app.recognize

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Shazam audio fingerprint of 16 kHz mono 16-bit samples: spectral peaks per frequency band.
 * A port of the algorithm of SongRec (https://github.com/marin-m/SongRec, GPL-3.0), which reverse-engineered the format.
 */
class SignatureGenerator {
    class Peak(val fftPass: Int, val magnitude: Int, val frequencyBin: Int)

    class Signature(val sampleRateHz: Int, val numberSamples: Int, val peaks: Map<Int, List<Peak>>) {
        val seconds get() = numberSamples.toDouble() / sampleRateHz
        val peakCount get() = peaks.values.sumOf { it.size }
    }

    private class Ring<T>(val size: Int, init: (Int) -> T) {
        val items = MutableList(size) { init(it) }
        var position = 0
        var written = 0
        fun append(value: T) {
            items[position] = value
            position = (position + 1) % size
            written++
        }
        fun at(offset: Int): T = items[Math.floorMod(position + offset, size)]
    }

    private val samples = Ring(2048) { 0.0 }
    private val ffts = Ring(256) { DoubleArray(1025) }
    private val spread = Ring(256) { DoubleArray(1025) }
    private var numberSamples = 0
    private val peaks = HashMap<Int, MutableList<Peak>>()

    private fun peakCount() = peaks.values.sumOf { it.size }

    /** Consumes 128-sample blocks until a signature "has enough data" (3.1 s and 255 peaks), or the input runs out. */
    fun generate(pcm: ShortArray, maxSeconds: Double = Double.MAX_VALUE): Signature {
        var done = 0
        while (pcm.size - done >= 128 && ((numberSamples / SAMPLE_RATE.toDouble() < MIN_SECONDS || peakCount() < MAX_PEAKS) && numberSamples / SAMPLE_RATE.toDouble() < maxSeconds)) {
            processBlock(pcm, done)
            done += 128
        }
        return Signature(SAMPLE_RATE, numberSamples, peaks.mapValues { it.value.toList() })
    }

    private fun processBlock(pcm: ShortArray, start: Int) {
        numberSamples += 128
        for (i in 0 until 128) {
            samples.items[samples.position] = pcm[start + i].toDouble()
            samples.position = (samples.position + 1) % 2048
        }
        samples.written += 128
        doFft()
        doPeakSpreading()
        if (spread.written >= 46) doPeakRecognition()
    }

    private val re = DoubleArray(2048)
    private val im = DoubleArray(2048)

    private fun doFft() {
        for (i in 0 until 2048) {
            re[i] = samples.items[(samples.position + i) % 2048] * HANNING[i]
            im[i] = 0.0
        }
        fft(re, im)
        val power = DoubleArray(1025)
        for (k in 0..1024) power[k] = max((re[k] * re[k] + im[k] * im[k]) / (1 shl 17), 1e-10)
        ffts.append(power)
    }

    private fun doPeakSpreading() {
        val last = ffts.at(-1)
        val spreadLast = last.copyOf()
        for (position in 0 until 1025) {
            if (position < 1023) spreadLast[position] = max(spreadLast[position], max(spreadLast[position + 1], spreadLast[position + 2]))
            var maxValue = spreadLast[position]
            for (former in intArrayOf(-1, -3, -6)) {
                val old = spread.at(former)
                maxValue = max(old[position], maxValue)
                old[position] = maxValue
            }
        }
        spread.append(spreadLast)
    }

    private fun doPeakRecognition() {
        val fft46 = ffts.at(-46)
        val fft49 = spread.at(-49)
        for (bin in 10 until 1015) {
            if (fft46[bin] >= 1.0 / 64 && fft46[bin] >= fft49[bin - 1]) {
                var maxNeighbor = 0.0
                for (offset in NEIGHBORS) maxNeighbor = max(fft49[bin + offset], maxNeighbor)
                if (fft46[bin] > maxNeighbor) {
                    var maxOther = maxNeighbor
                    for (offset in OTHER_OFFSETS) maxOther = max(spread.at(offset)[bin - 1], maxOther)
                    if (fft46[bin] > maxOther) storePeak(fft46, bin)
                }
            }
        }
    }

    private fun storePeak(fft46: DoubleArray, bin: Int) {
        val fftNumber = spread.written - 46
        fun magnitude(value: Double) = ln(max(1.0 / 64, value)) * 1477.3 + 6144
        val m = magnitude(fft46[bin])
        val before = magnitude(fft46[bin - 1])
        val after = magnitude(fft46[bin + 1])
        val variation1 = m * 2 - before - after
        val variation2 = (after - before) * 32 / variation1
        val correctedBin = bin * 64 + variation2
        val hz = correctedBin * (16000.0 / 2 / 1024 / 64)
        val band = when {
            hz < 250 -> return
            hz < 520 -> 0
            hz < 1450 -> 1
            hz < 3500 -> 2
            hz <= 5500 -> 3
            else -> return
        }
        peaks.getOrPut(band) { mutableListOf() }.add(Peak(fftNumber, m.toInt(), correctedBin.toInt()))
    }

    companion object {
        const val SAMPLE_RATE = 16000
        private const val MIN_SECONDS = 3.1
        private const val MAX_PEAKS = 255
        private val NEIGHBORS = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
        private val OTHER_OFFSETS = (listOf(-53, -45) + (165..200 step 7) + (214..249 step 7)).toIntArray()

        /** numpy.hanning(2050)[1:-1] */
        private val HANNING = DoubleArray(2048) { 0.5 - 0.5 * cos(2 * PI * (it + 1) / 2049) }

        /** In-place radix-2 FFT. */
        fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
            }
            var len = 2
            while (len <= n) {
                val angle = -2 * PI / len
                val wr = cos(angle)
                val wi = sin(angle)
                var i = 0
                while (i < n) {
                    var cr = 1.0
                    var ci = 0.0
                    for (k in 0 until len / 2) {
                        val a = i + k
                        val b = a + len / 2
                        val xr = re[b] * cr - im[b] * ci
                        val xi = re[b] * ci + im[b] * cr
                        re[b] = re[a] - xr; im[b] = im[a] - xi
                        re[a] += xr; im[a] += xi
                        val ncr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = ncr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
