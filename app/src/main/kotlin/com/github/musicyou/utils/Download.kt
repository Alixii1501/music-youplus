package com.github.musicyou.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import com.github.innertube.Innertube
import com.github.innertube.requests.player
import com.github.musicyou.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

const val downloadFolderUriKey = "downloadFolderUri"

enum class DownloadFormat(val extension: String, val mimeType: String, val sourceMimePrefix: String) {
    M4A("m4a", "audio/mp4", "audio/mp4"),
    OPUS("opus", "audio/ogg", "audio/webm")
}

object SongDownloader {
    private const val CHANNEL_ID = "downloads"

    fun download(
        context: Context,
        videoId: String,
        title: String,
        artist: String?,
        format: DownloadFormat,
        targetKbps: Int,
        folderUri: Uri
    ) {
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            val notificationId = videoId.hashCode()
            notify(appContext, notificationId, title, null, ongoing = true)
            runCatching {
                val response = Innertube.player(videoId = videoId)?.getOrThrow()
                    ?: error("No player response")
                val formats = (response.streamingData?.adaptiveFormats.orEmpty() +
                    response.streamingData?.formats.orEmpty())
                    .filter { it.url != null && it.mimeType.startsWith(format.sourceMimePrefix) }
                val chosen = formats.minByOrNull {
                    abs(((it.bitrate ?: 0L) / 1000) - targetKbps)
                } ?: error("Format ${format.name} not available for this song")
                val fileName = sanitizeFileName(
                    listOfNotNull(artist?.takeIf { it.isNotBlank() }, title)
                        .joinToString(" - ")
                ) + ".${format.extension}"
                val documentUri = createDocument(appContext, folderUri, format.mimeType, fileName)
                    ?: error("Cannot create file in the chosen folder")
                downloadTo(appContext, chosen.url!!, documentUri) { percent ->
                    notify(appContext, notificationId, title, percent, ongoing = true)
                }
                notify(
                    appContext, notificationId, title, 100, ongoing = false,
                    doneText = appContext.getString(R.string.download_finished)
                )
            }.onFailure { error ->
                notify(
                    appContext, notificationId, title, null, ongoing = false,
                    doneText = appContext.getString(
                        R.string.download_failed, error.message ?: "?"
                    )
                )
            }
        }
    }

    private fun createDocument(
        context: Context, treeUri: Uri, mimeType: String, displayName: String
    ): Uri? {
        val parentDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocumentId)
        return DocumentsContract.createDocument(
            context.contentResolver, parentUri, mimeType, displayName
        )
    }

    private suspend fun downloadTo(
        context: Context, url: String, documentUri: Uri, onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; rv:91.0) Gecko/20100101 Firefox/91.0"
            )
            connectTimeout = 16000
            readTimeout = 30000
        }
        try {
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                context.contentResolver.openOutputStream(documentUri)?.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val percent = (downloaded * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                } ?: error("Cannot open the destination file")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "song" }

    private fun notify(
        context: Context,
        id: Int,
        title: String,
        percent: Int?,
        ongoing: Boolean,
        doneText: String? = null
    ) {
        val manager = context.getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.downloads),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.app_icon)
            .setContentTitle(title)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setAutoCancel(!ongoing)
        when {
            doneText != null -> builder.setContentText(doneText)
            percent != null -> builder
                .setContentText("$percent%")
                .setProgress(100, percent, false)
            else -> builder.setProgress(0, 0, true)
        }
        manager.notify(id, builder.build())
    }
}

fun persistDownloadFolder(context: Context, uri: Uri) {
    context.contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    )
    context.preferences.edit().putString(downloadFolderUriKey, uri.toString()).apply()
}

fun savedDownloadFolder(context: Context): Uri? =
    context.preferences.getString(downloadFolderUriKey, null)?.toUri()
