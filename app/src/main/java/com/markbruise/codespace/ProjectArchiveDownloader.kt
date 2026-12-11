package com.markbruise.codespace

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL

object ProjectArchiveDownloader {
    private const val MAX_ARCHIVE_DOWNLOAD_BYTES = 32L * 1024 * 1024
    private const val CONNECT_TIMEOUT_MILLIS = 10_000
    private const val READ_TIMEOUT_MILLIS = 20_000

    @Throws(IOException::class)
    fun importFromUrl(
        store: StudioProjectStore,
        name: String,
        location: String,
        source: String,
    ) {
        val uri = try {
            URI(source.trim())
        } catch (error: URISyntaxException) {
            throw IOException("Enter a valid HTTPS project archive URL.", error)
        }
        if (uri.scheme != "https" || uri.host.isNullOrBlank() ||
            uri.userInfo != null || uri.fragment != null
        ) {
            throw IOException("Project archives must use HTTPS and cannot contain credentials or fragments.")
        }

        val connection = URL(uri.toASCIIString()).openConnection() as? HttpURLConnection
            ?: throw IOException("Could not open the project archive URL.")
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/zip, application/octet-stream")
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException(
                    if (status in 300..399) {
                        "Project archive redirects are not followed. Use the final HTTPS URL."
                    } else {
                        "Project archive download failed (HTTP $status)."
                    },
                )
            }
            // getContentLength() is available on API 21; the stream limit below
            // still enforces the cap when the server omits or overflows its length.
            val contentLength = connection.contentLength
            if (contentLength >= 0 && contentLength.toLong() > MAX_ARCHIVE_DOWNLOAD_BYTES) {
                throw IOException("The project archive exceeds the download size limit.")
            }
            connection.inputStream.use { input ->
                store.importProject(name, LimitedInputStream(input), location)
            }
        } finally {
            connection.disconnect()
        }
    }

    private class LimitedInputStream(input: InputStream) : FilterInputStream(input) {
        private var bytesRead = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) count(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val readCount = super.read(buffer, offset, length)
            if (readCount > 0) count(readCount)
            return readCount
        }

        private fun count(amount: Int) {
            bytesRead += amount
            if (bytesRead > MAX_ARCHIVE_DOWNLOAD_BYTES) {
                throw IOException("The project archive exceeds the download size limit.")
            }
        }
    }
}
