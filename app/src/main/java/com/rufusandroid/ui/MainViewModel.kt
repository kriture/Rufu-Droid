package com.rufusandroid.ui

import android.content.ContentResolver
import android.content.Context
import android.hardware.usb.UsbDevice
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rufusandroid.download.IsoDownloadManager
import com.rufusandroid.usb.UsbDriveManager
import com.rufusandroid.writer.ImageWriter
import com.rufusandroid.writer.PartitionPlan
import com.rufusandroid.writer.PartitionScheme
import com.rufusandroid.writer.PartitionTableWriter
import com.rufusandroid.writer.WriteProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class WriteMode { RAW_DD, FAT32_FILES }

class MainViewModel {
    private lateinit var usbDriveManager: UsbDriveManager
    private lateinit var downloadManager: IsoDownloadManager
    private lateinit var appContext: Context

    var devices by mutableStateOf<List<UsbDriveManager.Candidate>>(emptyList())
        private set
    var selectedImageUri by mutableStateOf<Uri?>(null)
        private set
    var selectedImageSizeBytes by mutableStateOf(0L)
        private set
    var statusMessage by mutableStateOf("No USB drive detected — plug one in via OTG")
        private set
    var progressPercent by mutableStateOf(0)
        private set
    var speedMbps by mutableStateOf(0.0)
        private set
    var isWriting by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(Dispatchers.IO)

    fun attach(usbDriveManager: UsbDriveManager, downloadManager: IsoDownloadManager, context: Context) {
        this.usbDriveManager = usbDriveManager
        this.downloadManager = downloadManager
        this.appContext = context
    }

    fun refreshDevices() {
        devices = usbDriveManager.findCandidates()
        statusMessage = if (devices.isEmpty()) {
            "No USB drive detected — plug one in via OTG"
        } else {
            "Found ${devices.size} USB mass-storage device(s)"
        }
    }

    fun onImageSelected(uri: Uri, resolver: ContentResolver) {
        selectedImageUri = uri
        resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            selectedImageSizeBytes = pfd.statSize
        }
    }

    fun startFlash(candidate: UsbDriveManager.Candidate, resolver: ContentResolver, mode: WriteMode) {
        val uri = selectedImageUri ?: run {
            statusMessage = "Pick an ISO/IMG file first"
            return
        }
        if (!usbDriveManager.hasPermission(candidate.device)) {
            usbDriveManager.requestPermission(candidate.device) { granted ->
                if (granted) startFlash(candidate, resolver, mode) else statusMessage = "USB permission denied"
            }
            return
        }

        isWriting = true
        scope.launch {
            try {
                val transport = usbDriveManager.open(candidate)
                if (!transport.readCapacity()) {
                    statusMessage = "Failed to read device capacity"
                    isWriting = false
                    return@launch
                }

                when (mode) {
                    WriteMode.RAW_DD -> {
                        val input = resolver.openInputStream(uri) ?: return@launch
                        val writer = ImageWriter(transport)
                        input.use {
                            writer.writeImage(it, selectedImageSizeBytes) { progress ->
                                handleProgress(progress)
                                true
                            }
                        }
                    }
                    WriteMode.FAT32_FILES -> {
                        // Partition the whole disk as one FAT32 partition, format it, then
                        // the UI's file-copy step (see FileSystemWriter, not shown here for
                        // brevity) copies the extracted ISO contents onto it.
                        val plan = PartitionPlan(
                            PartitionScheme.MBR,
                            listOf(
                                com.rufusandroid.writer.PartitionEntry(
                                    name = "RUFUSAND",
                                    startLba = 2048,
                                    sizeInSectors = transport.totalBlocks - 2048,
                                    typeGuidOrMbrType = "0C",
                                    bootable = true
                                )
                            )
                        )
                        val mbr = PartitionTableWriter.buildMbr(plan)
                        transport.write10(0, 1, mbr)
                        com.rufusandroid.writer.Fat32Formatter.format(transport, 2048, transport.totalBlocks - 2048)
                        statusMessage = "Partitioned + formatted FAT32 — copy files via the Files step"
                    }
                }
            } catch (e: Exception) {
                statusMessage = "Error: ${e.message}"
            } finally {
                isWriting = false
            }
        }
    }

    private fun handleProgress(progress: WriteProgress) {
        when (progress) {
            is WriteProgress.Progress -> {
                progressPercent = ((progress.bytesWritten * 100) / progress.totalBytes).toInt()
                speedMbps = progress.mbPerSec
                statusMessage = "Writing… ${progressPercent}% (${"%.1f".format(speedMbps)} MB/s)"
            }
            is WriteProgress.Done -> {
                progressPercent = 100
                statusMessage = "Done — ${progress.totalBytes} bytes written successfully"
            }
            is WriteProgress.Failed -> {
                statusMessage = "Failed: ${progress.message}"
            }
            WriteProgress.Verifying -> {
                statusMessage = "Verifying…"
            }
        }
    }
}
