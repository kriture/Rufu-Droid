package com.rufusandroid

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rufusandroid.download.DownloadStatus
import com.rufusandroid.download.IsoDownloadManager
import com.rufusandroid.ui.MainScreen
import com.rufusandroid.ui.MainViewModel
import com.rufusandroid.usb.UsbDriveManager

class MainActivity : ComponentActivity() {

    private lateinit var usbDriveManager: UsbDriveManager
    private lateinit var isoDownloadManager: IsoDownloadManager
    private val viewModel = MainViewModel()

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { viewModel.onImageSelected(it, contentResolver) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbDriveManager = UsbDriveManager(this)
        isoDownloadManager = IsoDownloadManager(this)
        viewModel.attach(usbDriveManager, isoDownloadManager, applicationContext)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainScreen(
                        viewModel = viewModel,
                        onPickImageClick = {
                            pickImageLauncher.launch(arrayOf("*/*"))
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshDevices()
    }
}
