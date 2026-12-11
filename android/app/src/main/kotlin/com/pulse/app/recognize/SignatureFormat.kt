package com.pulse.app.recognize

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32

/** Binary container of a Shazam signature (header, CRC-32, one block of peaks per frequency band). */
object SignatureFormat {
    private const val PREFIX = "data:audio/vnd.shazam.sig;base64,"

    fun encode(signature: SignatureGenerator.Signature): ByteArray {
        val contents = ByteArrayOutputStream()
        for ((band, list) in signature.peaks.toSortedMap()) {
            val peaks = ByteArrayOutputStream()
            var pass = 0
            for (peak in list) {
                if (peak.fftPass - pass >= 255) {
                    peaks.write(0xFF)
                    peaks.write(le32(peak.fftPass))
                    pass = peak.fftPass
                }
                peaks.write(peak.fftPass - pass)
                peaks.write(le16(peak.magnitude))
                peaks.write(le16(peak.frequencyBin))
                pass = peak.fftPass
            }
            val body = peaks.toByteArray()
            contents.write(le32(0x60030040 + band))
            contents.write(le32(body.size))
            contents.write(body)
            contents.write(ByteArray((4 - body.size % 4) % 4))
        }
        val tail = contents.toByteArray()
        val checked = ByteArrayOutputStream()
        checked.write(le32(tail.size + 8))
        checked.write(le32(0x94119C00.toInt()))
        repeat(3) { checked.write(le32(0)) }
        checked.write(le32(3 shl 27))
        repeat(2) { checked.write(le32(0)) }
        checked.write(le32((signature.numberSamples + signature.sampleRateHz * 0.24).toInt()))
        checked.write(le32((15 shl 19) + 0x40000))
        checked.write(le32(0x40000000))
        checked.write(le32(tail.size + 8))
        checked.write(tail)
        val body = checked.toByteArray()
        val crc = CRC32().apply { update(body) }.value.toInt()
        return le32(0xCAFE2580.toInt()) + le32(crc) + body
    }

    fun toUri(signature: SignatureGenerator.Signature): String = PREFIX + Base64.getEncoder().encodeToString(encode(signature))

    private fun le32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun le16(v: Int) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
}
