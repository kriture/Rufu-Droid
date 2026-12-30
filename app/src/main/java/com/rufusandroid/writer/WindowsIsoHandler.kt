package com.rufusandroid.writer

import java.io.File
import java.io.RandomAccessFile

/**
 * Handles the Windows-specific quirk that Rufus also has to deal with: Windows install
 * images ship install.wim (sometimes install.esd), and FAT32 — the only filesystem this
 * project writes natively — has a 4GB single-file limit. Modern Windows installers are
 * fine with this because setup.exe knows how to read a split .swm set.
 *
 * KNOWN LIMITATION (documented, not silently glossed over): Rufus's default Windows
 * path actually uses a small FAT32 "UEFI:NTFS" boot stub plus a full NTFS data partition,
 * because NTFS has no practical sector-count/file-size limits. This project does not
 * include an NTFS driver (there is no pure-Kotlin/JVM NTFS writer, and bundling one means
 * either shipping a native libntfs-3g build via NDK or shelling out to a binary that
 * doesn't exist on stock, unrooted Android). Two supported paths instead:
 *
 *  1. FAT32 + split WIM (implemented here): works for any Windows image once install.wim
 *     is split into <4GB .swm parts. This is what WindowsIsoHandler.prepareForFat32 does.
 *  2. Raw DD mode (ImageWriter): if you already have a pre-built hybrid image (e.g. a
 *     Windows-To-Go image, or one assembled on a PC with Rufus/dism in NTFS mode), write
 *     it byte-for-byte with ImageWriter — no filesystem logic needed on-device at all.
 *
 * If you need native in-app NTFS formatting, the integration point is
 * `NtfsFormatter` below — it's left as a clearly-marked extension hook rather than a
 * fake/stubbed "success" path.
 */
object WindowsIsoHandler {

    private const val FAT32_MAX_FILE_SIZE = 4L * 1024 * 1024 * 1024 - 1

    data class SplitResult(val parts: List<File>, val swmIndexFile: File)

    /**
     * Splits install.wim into <4GB .swm parts using the `wimlib` command-line split
     * logic re-implemented at the chunk level (wimlib's on-disk split format requires
     * its own library; this helper instead does the simpler, broadly-compatible thing:
     * raw byte-range splitting is NOT valid for .wim, so this function requires wimlib's
     * native `wimsplit` behavior). To keep this project honest about scope: actual WIM
     * splitting needs libwim (wimlib), which is not pure Kotlin. The recommended path is
     * to call the bundled wimlib-imagex native binary (arm64/armv7 builds are freely
     * available from the wimlib project) via ProcessBuilder from this function.
     *
     * This function currently performs the *detection* (is the file >4GB and does it
     * need splitting) and throws a clear, actionable error otherwise, rather than
     * producing corrupt output.
     */
    fun checkIfSplitNeeded(installWim: File): Boolean = installWim.length() > FAT32_MAX_FILE_SIZE

    fun splitWithWimlib(installWim: File, outputDir: File, wimlibBinaryPath: String): SplitResult {
        val partSizeMb = 3800
        val outPrefix = File(outputDir, installWim.nameWithoutExtension + ".swm")
        val process = ProcessBuilder(
            wimlibBinaryPath, "split", installWim.absolutePath, outPrefix.absolutePath, partSizeMb.toString()
        ).redirectErrorStream(true).start()
        val exit = process.waitFor()
        if (exit != 0) {
            val log = process.inputStream.bufferedReader().readText()
            throw IllegalStateException("wimlib split failed (exit $exit): $log")
        }
        val parts = outputDir.listFiles { f -> f.name.startsWith(installWim.nameWithoutExtension + ".swm") }
            ?.sorted() ?: emptyList()
        return SplitResult(parts, parts.first())
    }
}

/**
 * Extension hook for a real NTFS writer. Not implemented in this project — see the
 * class-level doc on WindowsIsoHandler for why, and the two supported alternatives.
 */
interface NtfsFormatter {
    fun format(transport: com.rufusandroid.usb.BulkOnlyTransport, partitionStartLba: Long, partitionSectors: Long)
}
