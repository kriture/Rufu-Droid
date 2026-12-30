package com.rufusandroid.writer

import com.rufusandroid.usb.BulkOnlyTransport
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes a minimal but spec-valid FAT32 filesystem (boot sector + FSInfo + two
 * empty FATs + root directory) to a partition. This is enough to then copy files
 * onto the partition using plain file-write calls layered on top (see Fat32Writer),
 * the same approach Rufus/Ventoy use for the small UEFI boot partition.
 */
object Fat32Formatter {

    fun format(
        transport: BulkOnlyTransport,
        partitionStartLba: Long,
        partitionSectors: Long,
        volumeLabel: String = "RUFUSAND"
    ) {
        val bytesPerSector = transport.blockSize
        val sectorsPerCluster = chooseClusterSize(partitionSectors)
        val reservedSectors = 32
        val numFats = 2

        val totalClusters = partitionSectors / sectorsPerCluster
        val fatSizeSectors = ((totalClusters * 4) + (bytesPerSector - 1)) / bytesPerSector + 1

        val boot = ByteArray(bytesPerSector)
        val bb = ByteBuffer.wrap(boot).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(byteArrayOf(0xEB.toByte(), 0x58, 0x90.toByte())) // jmp + nop
        bb.position(3)
        bb.put("MSWIN4.1".toByteArray(Charsets.US_ASCII))
        bb.putShort(11, bytesPerSector.toShort())
        bb.put(13, sectorsPerCluster.toByte())
        bb.putShort(14, reservedSectors.toShort())
        bb.put(16, numFats.toByte())
        bb.putShort(17, 0) // root entries (0 for FAT32)
        bb.putShort(19, 0) // total sectors 16 (0, use 32-bit field)
        bb.put(21, 0xF8.toByte()) // media descriptor
        bb.putShort(22, 0) // FAT size 16 (0 for FAT32)
        bb.putShort(24, 63) // sectors per track (legacy CHS; unused on modern hosts)
        bb.putShort(26, 255) // heads
        bb.putInt(28, 0) // hidden sectors
        bb.putInt(32, partitionSectors.toInt())
        bb.putInt(36, fatSizeSectors.toInt()) // FAT size 32
        bb.putShort(40, 0) // ext flags
        bb.putShort(42, 0) // FS version
        bb.putInt(44, 2) // root cluster
        bb.putShort(48, 1) // FSInfo sector
        bb.putShort(50, 6) // backup boot sector
        bb.put(64, 0x80.toByte()) // drive number
        bb.put(66, 0x29) // boot signature
        bb.putInt(67, 0x12345678) // volume serial
        bb.position(71)
        bb.put(volumeLabel.padEnd(11).take(11).toByteArray(Charsets.US_ASCII))
        bb.position(82)
        bb.put("FAT32   ".toByteArray(Charsets.US_ASCII))
        boot[510] = 0x55
        boot[511] = 0xAA.toByte()
        writeSector(transport, partitionStartLba, boot)

        // FSInfo sector
        val fsInfo = ByteArray(bytesPerSector)
        val fib = ByteBuffer.wrap(fsInfo).order(ByteOrder.LITTLE_ENDIAN)
        fib.putInt(0, 0x41615252)
        fib.putInt(484, 0x61417272)
        fib.putInt(488, -1) // free cluster count unknown
        fib.putInt(492, 3) // next free cluster hint (after root)
        fib.putInt(508, 0xAA550000.toInt())
        writeSector(transport, partitionStartLba + 1, fsInfo)

        // Backup boot sector + FSInfo at sector 6/7
        writeSector(transport, partitionStartLba + 6, boot)
        writeSector(transport, partitionStartLba + 7, fsInfo)

        // FATs: cluster 0/1 reserved entries, cluster 2 (root dir) marked end-of-chain
        val fat = ByteArray(bytesPerSector)
        val fatBb = ByteBuffer.wrap(fat).order(ByteOrder.LITTLE_ENDIAN)
        fatBb.putInt(0, 0x0FFFFFF8.toInt())
        fatBb.putInt(4, 0x0FFFFFFF.toInt())
        fatBb.putInt(8, 0x0FFFFFFF.toInt()) // root dir cluster, single cluster for now
        val fatStart = partitionStartLba + reservedSectors
        for (f in 0 until numFats) {
            writeSector(transport, fatStart + f * fatSizeSectors, fat)
        }

        // Root directory: single empty cluster, zeroed (just the volume label entry)
        val rootDirLba = fatStart + numFats * fatSizeSectors
        val rootCluster = ByteArray(bytesPerSector * sectorsPerCluster)
        val label = volumeLabel.padEnd(11).take(11).toByteArray(Charsets.US_ASCII)
        label.copyInto(rootCluster, 0)
        rootCluster[11] = 0x08 // ATTR_VOLUME_ID
        writeMultiSector(transport, rootDirLba, rootCluster)
    }

    private fun chooseClusterSize(partitionSectors: Long): Int = when {
        partitionSectors < 532_480 -> 1      // < 260MB -> 512B? spec says invalid; FAT32 min practical ~32MB w/ 1
        partitionSectors < 16_777_216 -> 8   // < 8GB -> 4KB clusters
        partitionSectors < 33_554_432 -> 16  // < 16GB -> 8KB
        else -> 32                           // 16KB clusters for bigger partitions
    }

    private fun writeSector(transport: BulkOnlyTransport, lba: Long, data: ByteArray) {
        transport.write10(lba, 1, data)
    }

    private fun writeMultiSector(transport: BulkOnlyTransport, lba: Long, data: ByteArray) {
        val sectors = data.size / transport.blockSize
        transport.write10(lba, sectors, data)
    }
}
