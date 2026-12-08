package com.liaisonos.tnc25

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/**
 * Kotlin face of the direwolf modem core (libdwcore.so).
 *
 * The native core is not thread-safe: everything must happen on one thread.
 * All calls go through [dispatcher], a single-thread executor — callers use
 * `withContext(DwCore.dispatcher) { ... }`.
 */
object DwCore {

    /** The one thread the native modem lives on. */
    val dispatcher: CoroutineDispatcher =
        Executors.newSingleThreadExecutor { r -> Thread(r, "dwcore") }.asCoroutineDispatcher()

    init {
        System.loadLibrary("dwcore")
    }

    /** (Re)configure the modem. Resets the decoded-frame queue. */
    external fun nativeInit(sampleRate: Int, baud: Int)

    /**
     * Modulate one frame given in TNC2 monitor format
     * ("VA2OPS-7>LTNC,WIDE1-1:hello"), with preamble/postamble.
     * Returns 16-bit mono PCM at the configured rate, or null on bad input.
     */
    external fun nativeTxText(text: String): ShortArray?

    /**
     * Modulate one raw AX.25 frame (as delivered by a KISS client).
     * Returns PCM, or null if the bytes are not a plausible frame.
     */
    external fun nativeTxFrame(raw: ByteArray): ShortArray?

    /** Feed received PCM into the demodulator. Returns total frames decoded
     *  since nativeInit. Decoded frames queue up for [nativePollDecodedRaw]. */
    external fun nativeRxSamples(pcm: ShortArray): Int

    /** Oldest pending decoded frame as raw AX.25 bytes, or null when drained. */
    external fun nativePollDecodedRaw(): ByteArray?

    /** "SRC>DST,PATH:info" display text for a raw AX.25 frame. */
    external fun nativeFrameDesc(raw: ByteArray): String

    /** Current PTT state the core is asking for (phase 4: drives CM108). */
    external fun nativePtt(): Int
}
