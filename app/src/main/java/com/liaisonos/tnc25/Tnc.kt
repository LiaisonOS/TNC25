package com.liaisonos.tnc25

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Process-scoped TNC state (Mesh25 Remote's App pattern): the modem + KISS
 * server live HERE, not in an Activity, so they keep running while the UI is
 * away and TncService holds the process alive.
 *
 * Audio: when a DigiRig-style USB device (audio + HID) is present and
 * permitted, TX goes out the USB sound device framed by CM108 PTT and RX
 * comes from it continuously. With no USB device the TNC falls back to
 * phone-internal loopback (every TX fed straight back to the demodulator).
 */
object Tnc {
    const val PORT = 8001
    const val RATE = 48000

    val running = MutableStateFlow(false)
    val clients = MutableStateFlow(0)
    val baud = MutableStateFlow(1200)
    val log = MutableStateFlow<List<String>>(emptyList())
    val audioMode = MutableStateFlow("loopback")   // "loopback" | "USB (DigiRig)"
    val rxLevel = MutableStateFlow(0)              // 0..100 peak of last RX chunk

    private var server: KissServer? = null
    private var audio: UsbAudioIo? = null
    private var ptt: Cm108Ptt? = null
    private val rxChunks = Channel<ShortArray>(capacity = 64)

    /** All modem work on the one native thread. */
    private val scope = CoroutineScope(SupervisorJob() + DwCore.dispatcher)

    private fun addLog(line: String) {
        log.value = (log.value + line).takeLast(300)
    }

    fun start(ctx: Context) {
        if (running.value) return
        running.value = true
        scope.launch {
            DwCore.nativeInit(RATE, baud.value)
            addLog("TNC up - KISS 127.0.0.1:$PORT - ${baud.value} bd")
        }
        server = KissServer(
            PORT,
            onClients = { clients.value = it },
            onFrame = { raw -> scope.launch { txFrame(raw) } },
            onStatus = { addLog(it) },
        ).also { it.start() }
        startAudio(ctx)
    }

    private fun startAudio(ctx: Context) = runCatching { startAudioInner(ctx) }
        .onFailure {
            audioMode.value = "loopback"
            addLog("audio init failed (${it.message}) - using loopback")
        }.let { }

    private fun startAudioInner(ctx: Context) {
        val app = ctx.applicationContext
        val dev = Cm108Ptt.findDevice(app)
        val a = UsbAudioIo(app, RATE,
            onChunk = { chunk -> rxChunks.trySend(chunk) },
            onLevel = { rxLevel.value = it })
        if (dev != null && a.usbPresent()) {
            val p = Cm108Ptt(app)
            if (p.open(dev) && a.start()) {
                audio = a
                ptt = p
                audioMode.value = "USB (DigiRig)"
                addLog("USB audio + CM108 PTT (GPIO${p.gpio}) - ON AIR")
                scope.launch {                        // RX pump, on the modem thread
                    for (chunk in rxChunks) {
                        if (!running.value) break
                        DwCore.nativeRxSamples(chunk)
                        drainDecoded()
                    }
                }
                return
            }
            p.close()
            addLog("USB device found but audio/PTT open failed - using loopback")
        } else if (dev != null) {
            addLog("DigiRig HID found but no USB audio route - using loopback")
        }
        audioMode.value = "loopback"
        addLog("no USB audio device - internal loopback")
    }

    fun stop() {
        if (!running.value) return
        server?.stop()
        server = null
        audio?.stop(); audio = null
        ptt?.close(); ptt = null
        audioMode.value = "loopback"
        rxLevel.value = 0
        running.value = false
        addLog("TNC stopped")
    }

    fun setBaud(b: Int) {
        baud.value = b
        if (running.value) {
            scope.launch {
                DwCore.nativeInit(RATE, b)
                addLog("modem reconfigured: $b bd")
            }
        }
    }

    /** KISS client frame -> modulate -> air (USB + PTT, or loopback). */
    private fun txFrame(raw: ByteArray) {
        val pcm = DwCore.nativeTxFrame(raw)
        if (pcm == null) {
            addLog("TX rejected (${raw.size} B)")
            return
        }
        addLog("TX  ${DwCore.nativeFrameDesc(raw)}")
        val a = audio
        if (a != null) {
            ptt?.ptt(true)
            a.play(pcm)                                // returns when played out
            ptt?.ptt(false)
        } else {
            DwCore.nativeRxSamples(pcm)                // loopback "air"
            DwCore.nativeRxSamples(ShortArray(RATE / 10))
            drainDecoded()
        }
    }

    private fun drainDecoded(): Int {
        var n = 0
        while (true) {
            val f = DwCore.nativePollDecodedRaw() ?: break
            addLog("RX  ${DwCore.nativeFrameDesc(f)}")
            server?.broadcast(f)
            n++
        }
        return n
    }

    /** Phase-2 proof, kept as a built-in self-test (only while stopped). */
    fun selfTest() {
        if (running.value) return
        val nframes = 20
        scope.launch {
            DwCore.nativeInit(RATE, baud.value)
            addLog("self-test: $nframes frames @ ${baud.value} bd")
            var decoded = 0
            DwCore.nativeRxSamples(ShortArray(RATE / 2))
            for (n in 1..nframes) {
                val text = "VA2OPS-7>LTNC,WIDE1-1:TNC25 self-test frame " +
                           "%03d of %03d".format(n, nframes)
                val pcm = DwCore.nativeTxText(text)
                if (pcm == null) { addLog("TX failed on frame $n"); continue }
                DwCore.nativeRxSamples(pcm)
                DwCore.nativeRxSamples(ShortArray(RATE / 10))
                decoded += drainDecoded()
            }
            DwCore.nativeRxSamples(ShortArray(RATE))
            decoded += drainDecoded()
            addLog(if (decoded == nframes) "self-test PASS $decoded/$nframes"
                   else "self-test FAIL $decoded/$nframes")
        }
    }
}
