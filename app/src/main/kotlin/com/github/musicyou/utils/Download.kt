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

private typealias AdaptiveFormat =
    com.github.innertube.models.PlayerResponse.StreamingData.AdaptiveFormat

object SongDownloader {
    private const val CHANNEL_ID = "downloads"
    private const val CHUNK_SIZE = 512 * 1024L
    private const val MAX_CHUNK_ATTEMPTS = 3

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
            var documentUri: Uri? = null
            runCatching {
                val chosen = fetchFormat(videoId, format, targetKbps, null)
                val fileName = sanitizeFileName(
                    listOfNotNull(artist?.takeIf { it.isNotBlank() }, title)
                        .joinToString(" - ")
                ) + ".${format.extension}"
                documentUri = createDocument(appContext, folderUri, format.mimeType, fileName)
                    ?: error("Cannot create file in the chosen folder")
                downloadInChunks(
                    appContext, videoId, format, targetKbps, chosen, documentUri!!
                ) { percent ->
                    notify(appContext, notificationId, title, percent, ongoing = true)
                }
                notify(
                    appContext, notificationId, title, 100, ongoing = false,
                    doneText = appContext.getString(R.string.download_finished)
                )
            }.onFailure { error ->
                // Never leave a truncated file behind pretending to be a song.
                documentUri?.let { uri ->
                    runCatching {
                        DocumentsContract.deleteDocument(appContext.contentResolver, uri)
                    }
                }
                notify(
                    appContext, notificationId, title, null, ongoing = false,
                    doneText = appContext.getString(
                        R.string.download_failed, error.message ?: "?"
                    )
                )
            }
        }
    }

    private suspend fun fetchFormat(
        videoId: String,
        format: DownloadFormat,
        targetKbps: Int,
        preferredItag: Int?
    ): AdaptiveFormat {
        val response = Innertube.player(videoId = videoId)?.getOrThrow()
            ?: error("No player response")
        val formats = (response.streamingData?.adaptiveFormats.orEmpty() +
            response.streamingData?.formats.orEmpty())
            .filter { it.url != null && it.mimeType.startsWith(format.sourceMimePrefix) }
        return formats.firstOrNull { it.itag == preferredItag }
            ?: formats.minByOrNull { abs(((it.bitrate ?: 0L) / 1000) - targetKbps) }
            ?: error("Format ${format.name} not available for this song")
    }

    /**
     * Googlevideo stream URLs must be fetched in Range chunks (the player
     * itself uses 512 KB subranges); one plain connection is cut off after
     * the first burst, which produced truncated files. Every chunk is
     * verified, retried with a fresh URL, and the final size must match
     * the format's contentLength before success is reported.
     */
    private suspend fun downloadInChunks(
        context: Context,
        videoId: String,
        format: DownloadFormat,
        targetKbps: Int,
        initial: AdaptiveFormat,
        documentUri: Uri,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        var current = initial
        val expectedTotal = initial.contentLength?.takeIf { it > 0 }
        var downloaded = 0L
        var lastPercent = -1
        val output = context.contentResolver.openOutputStream(documentUri, "wt")
            ?: error("Cannot open the destination file")
        output.use { out ->
            while (expectedTotal == null || downloaded < expectedTotal) {
                val chunkEnd = if (expectedTotal != null) {
                    minOf(downloaded + CHUNK_SIZE, expectedTotal) - 1
                } else {
                    downloaded + CHUNK_SIZE - 1
                }
                var attempt = 0
                var chunkBytes = -1L
                while (chunkBytes < 0) {
                    attempt++
                    try {
                        chunkBytes = downloadChunk(
                            current.url!!, downloaded, chunkEnd, out
                        )
                    } catch (e: Exception) {
                        if (attempt >= MAX_CHUNK_ATTEMPTS) throw e
                        // Stream URLs expire; fetch a fresh one for the same itag.
                        current = fetchFormat(videoId, format, targetKbps, current.itag)
                    }
                }
                if (chunkBytes == 0L) {
                    if (expectedTotal == null) break
                    error("Download stalled at $downloaded of $expectedTotal bytes")
                }
                downloaded += chunkBytes
                if (expectedTotal != null) {
                    val percent = (downloaded * 100 / expectedTotal).toInt()
                        .coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onProgress(percent)
                    }
                }
                // Unknown total: a short chunk means end of stream.
                if (expectedTotal == null && chunkBytes < CHUNK_SIZE) break
            }
            out.flush()
        }
        if (expectedTotal != null && downloaded != expectedTotal) {
            error("Download incomplete: $downloaded of $expectedTotal bytes")
        }
        if (downloaded == 0L) error("Download produced an empty file")
    }

    private fun downloadChunk(
        url: String,
        start: Long,
        endInclusive: Long,
        output: java.io.OutputStream
    ): Long {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; rv:91.0) Gecko/20100101 Firefox/91.0"
            )
            setRequestProperty("Range", "bytes=$start-$endInclusive")
            connectTimeout = 16000
            readTimeout = 30000
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL &&
                !(code == HttpURLConnection.HTTP_OK && start == 0L)
            ) {
                error("HTTP $code while downloading")
            }
            var written = 0L
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    written += read
                }
            }
            return written
        } finally {
            connection.disconnect()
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
