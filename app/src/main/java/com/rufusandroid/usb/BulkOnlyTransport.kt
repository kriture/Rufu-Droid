package com.rufusandroid.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Implements the USB Mass Storage Bulk-Only Transport (BBB) spec plus the
 * minimal SCSI command subset needed to read/write raw sectors:
 * INQUIRY, READ CAPACITY(10), READ(10), WRITE(10), TEST UNIT READY.
 *
 * This is the layer that makes "write raw bytes to a USB stick from an
 * Android phone over OTG" possible at all — standard Android APIs expose
 * USB *accessories* and ADB, but not a block-device path to an arbitrary
 * mass-storage stick, so this talks the wire protocol directly.
 */
class BulkOnlyTransport(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface
) {
    private lateinit var bulkIn: UsbEndpoint
    private lateinit var bulkOut: UsbEndpoint
    private var cswTag = 1

    var blockSize: Int = 512
        private set
    var totalBlocks: Long = 0
        private set

    init {
        for (i in 0 until usbInterface.endpointCount) {
            val ep = usbInterface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_IN) bulkIn = ep else bulkOut = ep
            }
        }
        if (!connection.claimInterface(usbInterface, true)) {
            throw IllegalStateException("Could not claim USB interface — device may be in use")
        }
    }

    /** Resets the mass-storage interface per spec (class-specific request 0xFF). */
    fun massStorageReset() {
        connection.controlTransfer(
            0x21 /* host-to-device, class, interface */, 0xFF, 0, usbInterface.id, null, 0, 1000
        )
        clearHalt(bulkIn)
        clearHalt(bulkOut)
    }

    private fun clearHalt(ep: UsbEndpoint) {
        // CLEAR_FEATURE(ENDPOINT_HALT) — some Android USB stacks need this nudged via a raw
        // control transfer since UsbDeviceConnection has no direct clearHalt call.
        connection.controlTransfer(0x02, 0x01, 0, ep.address.toInt(), null, 0, 1000)
    }

    fun inquiry(): Boolean {
        val cdb = ByteArray(6) // INQUIRY
        cdb[0] = 0x12
        cdb[4] = 36
        val data = ByteArray(36)
        return sendCommand(cdb, data, data.size, isRead = true) == data.size
    }

    /** READ CAPACITY(10) -> fills blockSize / totalBlocks */
    fun readCapacity(): Boolean {
        val cdb = ByteArray(10)
        cdb[0] = 0x25
        val data = ByteArray(8)
        val ok = sendCommand(cdb, data, data.size, isRead = true) == data.size
        if (ok) {
            val bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            val lastLba = bb.int.toLong() and 0xFFFFFFFFL
            val len = bb.int
            blockSize = len
            totalBlocks = lastLba + 1
        }
        return ok
    }

    fun testUnitReady(): Boolean {
        val cdb = ByteArray(6) // all zero = TEST UNIT READY (0x00)
        return sendCommand(cdb, null, 0, isRead = true) >= 0
    }

    /** Reads `numBlocks` starting at `lba` into `out` (must be >= numBlocks*blockSize). */
    fun read10(lba: Long, numBlocks: Int, out: ByteArray): Int {
        val cdb = ByteArray(10)
        cdb[0] = 0x28 // READ(10)
        writeLba(cdb, lba, numBlocks)
        return sendCommand(cdb, out, numBlocks * blockSize, isRead = true)
    }

    /** Writes `numBlocks` from `data` starting at `lba`. */
    fun write10(lba: Long, numBlocks: Int, data: ByteArray): Int {
        val cdb = ByteArray(10)
        cdb[0] = 0x2A // WRITE(10)
        writeLba(cdb, lba, numBlocks)
        return sendCommand(cdb, data, numBlocks * blockSize, isRead = false)
    }

    private fun writeLba(cdb: ByteArray, lba: Long, numBlocks: Int) {
        cdb[2] = (lba shr 24).toByte()
        cdb[3] = (lba shr 16).toByte()
        cdb[4] = (lba shr 8).toByte()
        cdb[5] = lba.toByte()
        cdb[7] = (numBlocks shr 8).toByte()
        cdb[8] = numBlocks.toByte()
    }

    /**
     * Sends one CBW (Command Block Wrapper), transfers the data stage, then reads the
     * CSW (Command Status Wrapper) and checks its status byte. Returns bytes transferred,
     * or -1 on a protocol/status failure.
     */
    private fun sendCommand(cdb: ByteArray, data: ByteArray?, dataLen: Int, isRead: Boolean): Int {
        val tag = cswTag++
        val cbw = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN)
        cbw.putInt(0x43425355) // dCBWSignature
        cbw.putInt(tag)
        cbw.putInt(dataLen)
        val flagsByte: Byte = if (dataLen == 0) 0 else if (isRead) 0x80.toByte() else 0
        cbw.put(flagsByte)
        cbw.put(0) // LUN 0
        cbw.put(cdb.size.toByte())
        cbw.put(cdb)
        cbw.put(ByteArray(16 - cdb.size)) // pad CDB to 16

        val cbwBytes = cbw.array()
        val sent = connection.bulkTransfer(bulkOut, cbwBytes, cbwBytes.size, 5000)
        if (sent != cbwBytes.size) return -1

        var transferred = 0
        if (dataLen > 0 && data != null) {
            transferred = if (isRead) {
                connection.bulkTransfer(bulkIn, data, dataLen, 10000)
            } else {
                connection.bulkTransfer(bulkOut, data, dataLen, 10000)
            }
            if (transferred < 0) return -1
        }

        val csw = ByteArray(13)
        val cswLen = connection.bulkTransfer(bulkIn, csw, 13, 5000)
        if (cswLen != 13) return -1
        val cswBuf = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN)
        val sig = cswBuf.int
        cswBuf.int // tag, not re-checked here for simplicity
        cswBuf.int // residue
        val status = cswBuf.get()
        if (sig != 0x53425355 || status != 0.toByte()) return -1
        return transferred
    }
}
