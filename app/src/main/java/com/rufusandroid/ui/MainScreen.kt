package com.rufusandroid.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rufusandroid.usb.UsbDriveManager

@Composable
fun MainScreen(viewModel: MainViewModel, onPickImageClick: () -> Unit) {
    val context = LocalContext.current
    var selectedMode by remember { mutableStateOf(WriteMode.RAW_DD) }
    var selectedDevice by remember { mutableStateOf<UsbDriveManager.Candidate?>(null) }

    Column(Modifier.padding(16.dp)) {
        Text("Rufus for Android", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(4.dp))
        Text("Write bootable USB drives over USB-OTG", style = MaterialTheme.typography.bodyMedium)

        Spacer(Modifier.height(16.dp))
        Text("Target device", style = MaterialTheme.typography.titleMedium)
        if (viewModel.devices.isEmpty()) {
            Text(viewModel.statusMessage)
        } else {
            LazyColumn(Modifier.heightIn(max = 160.dp)) {
                items(viewModel.devices) { candidate ->
                    val isSelected = candidate == selectedDevice
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = if (isSelected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                                 else CardDefaults.cardColors()
                    ) {
                        Column(Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                        ) {
                            Text(candidate.device.productName ?: "USB mass storage device")
                            Text("VID:PID ${candidate.device.vendorId}:${candidate.device.productId}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(onClick = { selectedDevice = candidate }) {
                        Text(if (isSelected) "Selected" else "Select")
                    }
                }
            }
        }
        Button(onClick = { viewModel.refreshDevices() }, modifier = Modifier.padding(top = 8.dp)) {
            Text("Rescan USB devices")
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

        Text("Image file", style = MaterialTheme.typography.titleMedium)
        Button(onClick = onPickImageClick) {
            Text(if (viewModel.selectedImageUri == null) "Choose ISO / IMG file" else "Change image file")
        }
        viewModel.selectedImageUri?.let {
            Text("${viewModel.selectedImageSizeBytes / (1024 * 1024)} MB selected")
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

        Text("Write mode", style = MaterialTheme.typography.titleMedium)
        Row {
            RadioButton(selected = selectedMode == WriteMode.RAW_DD, onClick = { selectedMode = WriteMode.RAW_DD })
            Text("Raw image (DD mode) — recommended for Linux hybrid ISOs", Modifier.padding(top = 12.dp))
        }
        Row {
            RadioButton(selected = selectedMode == WriteMode.FAT32_FILES, onClick = { selectedMode = WriteMode.FAT32_FILES })
            Text("Partition + FAT32 + copy files — for Windows / UEFI-only images", Modifier.padding(top = 12.dp))
        }

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = {
                selectedDevice?.let { viewModel.startFlash(it, context.contentResolver, selectedMode) }
            },
            enabled = !viewModel.isWriting && selectedDevice != null && viewModel.selectedImageUri != null
        ) {
            Text(if (viewModel.isWriting) "Writing…" else "START")
        }

        Spacer(Modifier.height(16.dp))
        if (viewModel.isWriting || viewModel.progressPercent > 0) {
            LinearProgressIndicator(
                progress = viewModel.progressPercent / 100f,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(viewModel.statusMessage, modifier = Modifier.padding(top = 8.dp))

        Spacer(Modifier.height(24.dp))
        Text(
            "⚠ This writes raw sectors directly to the selected device. Double-check you've " +
            "selected the right USB drive — there is no undo.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
