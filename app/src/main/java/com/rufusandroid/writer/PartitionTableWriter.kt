package com.rufusandroid.writer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.UUID

enum class PartitionScheme { MBR, GPT }

data class PartitionPlan(
    val scheme: PartitionScheme,
    /** Each entry: (type, startLba, sizeInSectors, bootable) */
    val partitions: List<PartitionEntry>
)

data class PartitionEntry(
    val name: String,
    val startLba: Long,
    val sizeInSectors: Long,
    val typeGuidOrMbrType: String, // e.g. "0C" for MBR FAT32 LBA, or a GPT type GUID string
    val bootable: Boolean = false
)

/**
 * Builds partition table sectors as raw bytes, matching what Rufus itself does —
 * no `sgdisk`/`parted` binary needed, since those aren't available unprivileged
 * on stock Android anyway.
 */
object PartitionTableWriter {

    fun buildMbr(plan: PartitionPlan, diskSignature: Int = 0x12345678): ByteArray {
        require(plan.scheme == PartitionScheme.MBR)
        val mbr = ByteArray(512)
        val bb = ByteBuffer.wrap(mbr).order(ByteOrder.LITTLE_ENDIAN)
        // Boot code region (446 bytes) left zeroed — not a bootable x86 MBR loader, partitions
        // themselves (e.g. isolinux, Windows BOOTMGR via UEFI) provide the actual boot path.
        bb.position(440)
        bb.putInt(diskSignature)
        bb.position(446)
        plan.partitions.take(4).forEach { p ->
            val entry = ByteArray(16)
            val eb = ByteBuffer.wrap(entry).order(ByteOrder.LITTLE_ENDIAN)
            val bootFlag: Byte = if (p.bootable) 0x80.toByte() else 0
            eb.put(bootFlag)
            eb.put(byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0xFF.toByte())) // CHS start, unused w/ LBA
            eb.put(p.typeGuidOrMbrType.toInt(16).toByte())
            eb.put(byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0xFF.toByte())) // CHS end, unused
            eb.putInt(p.startLba.toInt())
            eb.putInt(p.sizeInSectors.toInt())
            bb.put(entry)
        }
        mbr[510] = 0x55
        mbr[511] = 0xAA.toByte()
        return mbr
    }

    /** Returns (protectiveMbr, primaryGptHeaderAndTable, backupGptTable) sectors. */
    fun buildGpt(plan: PartitionPlan, totalSectors: Long): Triple<ByteArray, ByteArray, ByteArray> {
        require(plan.scheme == PartitionScheme.GPT)
        val protectiveMbr = ByteArray(512)
        val pmb = ByteBuffer.wrap(protectiveMbr).order(ByteOrder.LITTLE_ENDIAN)
        pmb.position(446)
        pmb.put(0x00)
        pmb.put(byteArrayOf(0, 2, 0))
        pmb.put(0xEE.toByte()) // protective GPT type
        pmb.put(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        pmb.putInt(1)
        pmb.putInt((minOf(totalSectors, 0xFFFFFFFFL) - 1).toInt())
        protectiveMbr[510] = 0x55
        protectiveMbr[511] = 0xAA.toByte()

        val entrySize = 128
        val entriesPerSector = 512 / entrySize
        val numEntries = 128
        val entryTableSectors = numEntries / entriesPerSector // 4 sectors (32 entries/sector * 4)

        val entryTable = ByteArray(numEntries * entrySize)
        val etb = ByteBuffer.wrap(entryTable).order(ByteOrder.LITTLE_ENDIAN)
        plan.partitions.forEachIndexed { idx, p ->
            if (idx >= numEntries) return@forEachIndexed
            val base = idx * entrySize
            etb.position(base)
            putGuid(etb, p.typeGuidOrMbrType)
            putGuid(etb, UUID.randomUUID().toString())
            etb.putLong(p.startLba)
            etb.putLong(p.startLba + p.sizeInSectors - 1)
            etb.putLong(0) // attributes
            val nameBytes = p.name.toByteArray(Charsets.UTF_16LE)
            etb.position(base + 56)
            etb.put(nameBytes, 0, minOf(nameBytes.size, 72))
        }

        val entriesCrc = crc32(entryTable)
        val firstUsableLba = 2L + entryTableSectors
        val lastUsableLba = totalSectors - entryTableSectors - 2
        val backupHeaderLba = totalSectors - 1

        val header = ByteArray(512)
        val hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        hb.put("EFI PART".toByteArray(Charsets.US_ASCII))
        hb.putInt(0x00010000) // revision 1.0
        hb.putInt(92) // header size
        hb.putInt(0) // CRC placeholder, filled below
        hb.putInt(0) // reserved
        hb.putLong(1) // current LBA
        hb.putLong(backupHeaderLba) // backup LBA
        hb.putLong(firstUsableLba)
        hb.putLong(lastUsableLba)
        putGuid(hb, UUID.randomUUID().toString()) // disk GUID
        hb.putLong(2) // partition entries starting LBA
        hb.putInt(numEntries)
        hb.putInt(entrySize)
        hb.putInt(entriesCrc)

        val headerCrc = crc32(header.copyOfRange(0, 92))
        ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).putInt(16, headerCrc)

        val primary = ByteArray(512 + entryTable.size)
        header.copyInto(primary, 0)
        entryTable.copyInto(primary, 512)

        // Backup: entry table first, then header, with current/backup LBA swapped
        val backupHeader = header.copyOf()
        val bhb = ByteBuffer.wrap(backupHeader).order(ByteOrder.LITTLE_ENDIAN)
        bhb.putLong(24, backupHeaderLba) // current LBA (this header's own location)
        bhb.putLong(32, 1) // backup LBA points back to primary
        bhb.putLong(72, backupHeaderLba - entryTableSectors) // entries start LBA for backup copy
        bhb.putInt(16, 0)
        val backupCrc = crc32(backupHeader.copyOfRange(0, 92))
        bhb.putInt(16, backupCrc)

        val backup = ByteArray(entryTable.size + 512)
        entryTable.copyInto(backup, 0)
        backupHeader.copyInto(backup, entryTable.size)

        return Triple(protectiveMbr, primary, backup)
    }

    private fun putGuid(bb: ByteBuffer, guidString: String) {
        // GPT GUIDs are mixed-endian: first 3 fields little-endian, last 2 big-endian.
        val clean = guidString.replace("-", "")
        val bytes = ByteArray(16)
        for (i in 0 until 16) {
            bytes[i] = ((Character.digit(clean[i * 2], 16) shl 4) + Character.digit(clean[i * 2 + 1], 16)).toByte()
        }
        // reorder first 8 bytes (time_low, time_mid, time_hi_and_version) to little-endian
        val reordered = ByteArray(16)
        reordered[0] = bytes[3]; reordered[1] = bytes[2]; reordered[2] = bytes[1]; reordered[3] = bytes[0]
        reordered[4] = bytes[5]; reordered[5] = bytes[4]
        reordered[6] = bytes[7]; reordered[7] = bytes[6]
        for (i in 8 until 16) reordered[i] = bytes[i]
        bb.put(reordered)
    }

    private fun crc32(data: ByteArray): Int {
        val crc = CRC32()
        crc.update(data)
        return crc.value.toInt()
    }

    // Well-known GPT partition type GUIDs
    const val GUID_EFI_SYSTEM = "C12A7328-F81F-11D2-BA4B-00A0C93EC93B"
    const val GUID_MS_BASIC_DATA = "EBD0A0A2-B9E5-4433-87C0-68B6B72699C7"
    const val GUID_LINUX_DATA = "0FC63DAF-8483-4772-8E79-3D69D8477DE4"
}
