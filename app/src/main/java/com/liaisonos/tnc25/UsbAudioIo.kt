package com.liaisonos.tnc25

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Real audio to/from the USB sound device (DigiRig Lite). 48 kHz mono PCM16,
 * both directions. The record thread hands chunks to [onChunk]; playback is
 * blocking and returns only when the samples have actually left the phone,
 * so the caller can frame it with PTT on/off.
 */
class UsbAudioIo(
    private val ctx: Context,
    private val rate: Int,
    private val onChunk: (ShortArray) -> Unit,
    private val onLevel: (Int) -> Unit,
) {
    private var rec: AudioRecord? = null
    private var trk: AudioTrack? = null
    @Volatile private var alive = false

    private fun usbDevice(outputs: Boolean): AudioDeviceInfo? {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val kind = if (outputs) AudioManager.GET_DEVICES_OUTPUTS else AudioManager.GET_DEVICES_INPUTS
        return am.getDevices(kind).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    fun usbPresent(): Boolean = usbDevice(false) != null && usbDevice(true) != null

    /** Open both directions routed to the USB device. False if absent/failed. */
    fun start(): Boolean {
        val inDev = usbDevice(false) ?: return false
        val outDev = usbDevice(true) ?: return false

        // UNPROCESSED keeps AGC/noise suppression away from the discriminator
        // audio, but not every phone supports it — fall back to
        // VOICE_RECOGNITION, which also disables AGC on most devices.
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val source = if (am.getProperty(
                AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true")
            MediaRecorder.AudioSource.UNPROCESSED
        else
            MediaRecorder.AudioSource.VOICE_RECOGNITION

        val minRec = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(minRec * 4)
                .build()
        } catch (e: Exception) {           // missing RECORD_AUDIO, bad params...
            return false
        }
        r.setPreferredDevice(inDev)

        val minTrk = AudioTrack.getMinBufferSize(
            rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minTrk * 4)
            .build()
        t.setPreferredDevice(outDev)

        if (r.state != AudioRecord.STATE_INITIALIZED || t.state != AudioTrack.STATE_INITIALIZED) {
            r.release(); t.release()
            return false
        }
        rec = r; trk = t
        alive = true
        r.startRecording()

        thread(name = "usb-audio-rx", isDaemon = true) {
            val chunk = ShortArray(rate / 20)          // 50 ms
            while (alive) {
                val n = r.read(chunk, 0, chunk.size)
                if (n > 0) {
                    var peak = 0
                    for (i in 0 until n) { val a = abs(chunk[i].toInt()); if (a > peak) peak = a }
                    onLevel(peak * 100 / 32767)
                    onChunk(if (n == chunk.size) chunk.copyOf() else chunk.copyOf(n))
                }
            }
        }
        return true
    }

    /** Play PCM and return once it has actually been played out. */
    fun play(pcm: ShortArray) {
        val t = trk ?: return
        t.play()
        var off = 0
        while (off < pcm.size) {
            val n = t.write(pcm, off, pcm.size - off)   // blocking
            if (n <= 0) break
            off += n
        }
        // Poll the playback head until the buffer has drained.
        val deadline = System.currentTimeMillis() + 1000L * pcm.size / rate + 500
        while (t.playbackHeadPosition < pcm.size && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        t.stop()
        t.flush()
    }

    fun stop() {
        alive = false
        runCatching { rec?.stop() }
        rec?.release(); rec = null
        runCatching { trk?.stop() }
        trk?.release(); trk = null
    }
}
