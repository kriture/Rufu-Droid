package com.rufusandroid.writer

import com.rufusandroid.usb.BulkOnlyTransport

/**
 * Adds a second partition after the main Linux live image for persistent storage —
 * the same thing Rufus's "persistent partition size" slider does for Ubuntu/Debian-family
 * ISOs (an ext4-formatted `casper-rw` style partition that the live kernel's boot
 * parameters point at, e.g. `persistent` on the kernel cmdline).
 *
 * Like NTFS, a correct ext4 filesystem (journal, block groups, inode tables) needs a real
 * mkfs implementation; this class documents that boundary rather than writing a fake
 * header. Two supported options:
 *
 *  1. Call a bundled static `mke2fs` binary (musl-linked arm64 builds exist from the
 *     e2fsprogs project) via ProcessBuilder against a loop-mapped region — practical on
 *     rooted devices or if you ship the binary and target a file-backed image instead of
 *     the raw block device directly.
 *  2. Pre-size the partition only (this class's `planPartition`) and format it on first
 *     boot — many live distros will auto-format an unformatted persistence partition
 *     labeled correctly, or prompt the user; check your specific distro's live-boot docs.
 */
object PersistentOverlay {

    const val LINUX_PERSISTENCE_LABEL = "persistence"

    data class Plan(val startLba: Long, val sizeInSectors: Long)

    fun planPartition(afterLba: Long, desiredSizeMb: Int, blockSize: Int): Plan {
        val sectorsNeeded = (desiredSizeMb.toLong() * 1024 * 1024) / blockSize
        // Align start to a 1MB boundary, matching Rufus/Ventoy convention for best
        // performance on flash media with large erase blocks.
        val alignmentSectors = (1024 * 1024L) / blockSize
        val alignedStart = ((afterLba + alignmentSectors - 1) / alignmentSectors) * alignmentSectors
        return Plan(alignedStart, sectorsNeeded)
    }

    /** Writes just a recognizable empty-partition signature; see class doc for the honest scope here. */
    fun reserveUnformatted(transport: BulkOnlyTransport, plan: Plan) {
        val zero = ByteArray(transport.blockSize)
        transport.write10(plan.startLba, 1, zero)
    }
}
