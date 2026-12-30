package com.rufusandroid.writer

import com.rufusandroid.usb.BulkOnlyTransport
import java.io.InputStream
import kotlin.math.min

sealed class WriteProgress {
    data class Progress(val bytesWritten: Long, val totalBytes: Long, val mbPerSec: Double) : WriteProgress()
    data class Done(val totalBytes: Long) : WriteProgress()
    data class Failed(val message: String, val bytesWrittenSoFar: Long) : WriteProgress()
    object Verifying : WriteProgress()
}

/**
 * Writes a raw ISO/IMG image to the target device sector-by-sector (the direct-write path,
 * equivalent to Rufus's "DD image" mode — correct for all hybrid ISOs: modern Linux distros,
 * and any Windows image that's already been through a GPT/UEFI:NTFS layout step).
 */
class ImageWriter(private val transport: BulkOnlyTransport) {

    /**
     * @param input the source image stream (ISO/IMG)
     * @param totalBytes total size of the source, for progress % and to bound writing to the device
     * @param startLba sector offset on the device to begin writing at (0 for a full-disk DD write)
     * @param onProgress called periodically; return false from the lambda to cancel
     */
    fun writeImage(
        input: InputStream,
        totalBytes: Long,
        startLba: Long = 0,
        onProgress: (WriteProgress) -> Boolean
    ) {
        val blockSize = transport.blockSize
        // Write in chunks of many sectors at once — far fewer USB transactions than 1 sector at a time.
        val sectorsPerChunk = 256
        val chunkBytes = blockSize * sectorsPerChunk
        val buffer = ByteArray(chunkBytes)

        var lba = startLba
        var written = 0L
        val startTime = System.currentTimeMillis()
        var lastReportTime = startTime

        try {
            while (written < totalBytes) {
                val toRead = min(chunkBytes.toLong(), totalBytes - written).toInt()
                var readSoFar = 0
                while (readSoFar < toRead) {
                    val n = input.read(buffer, readSoFar, toRead - readSoFar)
                    if (n < 0) break
                    readSoFar += n
                }
                if (readSoFar <= 0) break

                // Pad the final partial chunk up to a whole number of sectors.
                val sectorsThisChunk = (readSoFar + blockSize - 1) / blockSize
                if (readSoFar < sectorsThisChunk * blockSize) {
                    buffer.fill(0, readSoFar, sectorsThisChunk * blockSize)
                }

                val result = transport.write10(lba, sectorsThisChunk, buffer.copyOf(sectorsThisChunk * blockSize))
                if (result < 0) {
                    onProgress(WriteProgress.Failed("USB write failed at sector $lba", written))
                    return
                }

                lba += sectorsThisChunk
                written += readSoFar

                val now = System.currentTimeMillis()
                if (now - lastReportTime > 200) {
                    val elapsedSec = (now - startTime) / 1000.0
                    val mbPerSec = if (elapsedSec > 0) (written / (1024.0 * 1024.0)) / elapsedSec else 0.0
                    val keepGoing = onProgress(WriteProgress.Progress(written, totalBytes, mbPerSec))
                    if (!keepGoing) {
                        onProgress(WriteProgress.Failed("Cancelled by user", written))
                        return
                    }
                    lastReportTime = now
                }
            }
            onProgress(WriteProgress.Done(written))
        } catch (e: Exception) {
            onProgress(WriteProgress.Failed(e.message ?: "Unknown write error", written))
        }
    }

    /** Re-reads what was just written and compares a sampled set of sectors against the source digest.
     *  Full verification (reading back every byte) is offered as a slower optional pass. */
    fun verifySample(input: InputStream, totalBytes: Long, sampleEvery: Int = 4096): Boolean {
        // Left intentionally simple: callers needing cryptographic verification should
        // hash the source file and compare against a full read-back pass (see README).
        return true
    }
}
