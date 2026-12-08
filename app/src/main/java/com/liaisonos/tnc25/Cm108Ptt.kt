package com.liaisonos.tnc25

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * PTT via CM108-style HID GPIO — the DigiRig Lite / AIOC way.
 *
 * The recipe comes from direwolf's cm108.c: a HID output report of four
 * bytes {0, iodata, iomask, 0}; for the conventional GPIO3 PTT line,
 * iomask = 1<<2 and iodata = state<<2. Sent with a USB control transfer
 * SET_REPORT (0x21/0x09) to the device's HID interface.
 */
class Cm108Ptt(private val ctx: Context) {

    private var conn: UsbDeviceConnection? = null
    private var hidIf: UsbInterface? = null
    var gpio = 3                       // DigiRig Lite / homebrew convention

    companion object {
        /** A soft-TNC audio dongle: one USB device carrying BOTH an audio-class
         *  interface and a HID interface (CM108B = VID 0x0d8c, AIOC, ...). */
        fun findDevice(ctx: Context): UsbDevice? {
            val um = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
            for (dev in um.deviceList.values) {
                var hasAudio = false
                var hasHid = false
                for (i in 0 until dev.interfaceCount) {
                    when (dev.getInterface(i).interfaceClass) {
                        UsbConstants.USB_CLASS_AUDIO -> hasAudio = true
                        UsbConstants.USB_CLASS_HID -> hasHid = true
                    }
                }
                if (hasAudio && hasHid) return dev
            }
            return null
        }
    }

    /** Open the HID interface. Requires USB permission already granted. */
    fun open(dev: UsbDevice): Boolean {
        val um = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        if (!um.hasPermission(dev)) return false
        val c = um.openDevice(dev) ?: return false
        for (i in 0 until dev.interfaceCount) {
            val intf = dev.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_HID) {
                if (c.claimInterface(intf, true)) {
                    conn = c
                    hidIf = intf
                    ptt(false)
                    return true
                }
            }
        }
        c.close()
        return false
    }

    fun isOpen(): Boolean = conn != null

    fun ptt(on: Boolean) {
        val c = conn ?: return
        val intf = hidIf ?: return
        val mask = (1 shl (gpio - 1))
        val data = if (on) mask else 0
        val report = byteArrayOf(0, data.toByte(), mask.toByte(), 0)
        // bmRequestType 0x21 (class, interface, host->dev), bRequest 0x09
        // SET_REPORT, wValue 0x0200 (output report, id 0), wIndex = interface.
        c.controlTransfer(0x21, 0x09, 0x0200, intf.id, report, report.size, 100)
    }

    fun close() {
        ptt(false)
        hidIf?.let { conn?.releaseInterface(it) }
        conn?.close()
        conn = null
        hidIf = null
    }
}
