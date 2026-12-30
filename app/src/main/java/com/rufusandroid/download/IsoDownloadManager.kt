package com.rufusandroid.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment

/**
 * Thin wrapper around Android's built-in DownloadManager for fetching ISOs the user
 * points at by URL (official distro mirrors, etc.). Deliberately does NOT bundle a
 * fixed catalog of download links in source — distro download URLs change often and
 * shipping stale ones is worse than none; surface a URL input field in the UI instead
 * (see MainScreen) or let the user paste a mirror link from the distro's own site.
 */
class IsoDownloadManager(private val context: Context) {

    private val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun startDownload(url: String, displayName: String): Long {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(displayName)
            .setDescription("Downloading ISO image")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, displayName)
            .setAllowedOverMetered(false)
        return downloadManager.enqueue(request)
    }

    fun queryStatus(downloadId: Long): DownloadStatus {
        val query = DownloadManager.Query().setFilterById(downloadId)
        downloadManager.query(query).use { cursor ->
            if (!cursor.moveToFirst()) return DownloadStatus.NotFound
            val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val bytesIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val uriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
            val status = cursor.getInt(statusIdx)
            val downloaded = cursor.getLong(bytesIdx)
            val total = cursor.getLong(totalIdx)
            return when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.Complete(cursor.getString(uriIdx) ?: "")
                DownloadManager.STATUS_FAILED -> DownloadStatus.Failed
                else -> DownloadStatus.InProgress(downloaded, total)
            }
        }
    }
}

sealed class DownloadStatus {
    data class InProgress(val downloaded: Long, val total: Long) : DownloadStatus()
    data class Complete(val localUri: String) : DownloadStatus()
    object Failed : DownloadStatus()
    object NotFound : DownloadStatus()
}
