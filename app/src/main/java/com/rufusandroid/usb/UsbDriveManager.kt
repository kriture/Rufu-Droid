package com.rufusandroid.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * Finds attached USB mass-storage devices and handles the runtime permission
 * dance Android requires before you may open() a USB device.
 */
class UsbDriveManager(private val context: Context) {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val ACTION_USB_PERMISSION = "com.rufusandroid.USB_PERMISSION"

    data class Candidate(val device: UsbDevice, val massStorageInterface: UsbInterface)

    /** All attached devices that expose a Mass Storage / Bulk-Only / SCSI interface. */
    fun findCandidates(): List<Candidate> {
        val result = mutableListOf<Candidate>()
        for (device in usbManager.deviceList.values) {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE &&
                    intf.interfaceSubclass == 0x06 && // SCSI transparent
                    intf.interfaceProtocol == 0x50     // Bulk-Only Transport
                ) {
                    result.add(Candidate(device, intf))
                }
            }
        }
        return result
    }

    fun hasPermission(device: UsbDevice) = usbManager.hasPermission(device)

    fun requestPermission(device: UsbDevice, onResult: (granted: Boolean) -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == ACTION_USB_PERMISSION) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    onResult(granted)
                    context.unregisterReceiver(this)
                }
            }
        }
        val flags = PendingIntent.FLAG_MUTABLE
        val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION), flags)
        context.registerReceiver(receiver, IntentFilter(ACTION_USB_PERMISSION))
        usbManager.requestPermission(device, pi)
    }

    fun open(candidate: Candidate): BulkOnlyTransport {
        val connection = usbManager.openDevice(candidate.device)
            ?: throw IllegalStateException("Failed to open USB device — permission or hardware issue")
        return BulkOnlyTransport(connection, candidate.massStorageInterface)
    }
}
