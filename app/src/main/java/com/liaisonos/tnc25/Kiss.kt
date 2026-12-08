package com.liaisonos.tnc25

import java.io.ByteArrayOutputStream

/** KISS framing (the same protocol direwolf serves on port 8001). */
object Kiss {
    const val FEND = 0xC0
    const val FESC = 0xDB
    const val TFEND = 0xDC
    const val TFESC = 0xDD

    /** Wrap a raw AX.25 frame as a KISS data frame for TNC port [port]. */
    fun encode(port: Int, frame: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(frame.size + 16)
        out.write(FEND)
        out.write((port shl 4) and 0xF0)            // command 0 = data
        for (b in frame) {
            when (b.toInt() and 0xFF) {
                FEND -> { out.write(FESC); out.write(TFEND) }
                FESC -> { out.write(FESC); out.write(TFESC) }
                else -> out.write(b.toInt())
            }
        }
        out.write(FEND)
        return out.toByteArray()
    }
}

/** Streaming KISS decoder: feed bytes, get complete frames back. */
class KissDecoder {
    private val buf = ByteArrayOutputStream(1024)
    private var escaped = false
    private var inFrame = false

    /** [onFrame] receives (command, payload) for each complete KISS frame. */
    fun feed(byte: Byte, onFrame: (Int, ByteArray) -> Unit) {
        val b = byte.toInt() and 0xFF
        if (b == Kiss.FEND) {
            if (inFrame && buf.size() > 0) {
                val whole = buf.toByteArray()
                val cmd = whole[0].toInt() and 0x0F
                onFrame(cmd, whole.copyOfRange(1, whole.size))
            }
            buf.reset(); escaped = false; inFrame = true
            return
        }
        if (!inFrame) return
        if (escaped) {
            when (b) {
                Kiss.TFEND -> buf.write(Kiss.FEND)
                Kiss.TFESC -> buf.write(Kiss.FESC)
                else -> { }                          // protocol error: drop byte
            }
            escaped = false
        } else if (b == Kiss.FESC) {
            escaped = true
        } else {
            buf.write(b)
        }
        if (buf.size() > 4096) { buf.reset(); inFrame = false }   // runaway guard
    }
}
