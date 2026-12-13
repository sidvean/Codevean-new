package com.sidvean.codevean.feature.social

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Lightweight disk cache for viewed Photo Stories under `cacheDir/story_media_cache/`.
 * Automatically evicts cached story images older than 24 hours so device storage stays tidy.
 */
object StoryImageCache {

    private const val CACHE_DIR_NAME = "story_media_cache"
    const val DEFAULT_MAX_AGE_MS: Long = 24L * 60L * 60L * 1000L
    private const val MAX_DOWNLOAD_BYTES: Long = 3L * 1024L * 1024L

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }

    /**
     * Deletes any cached story image older than [maxAgeMs] (default 24 hours).
     */
    fun pruneExpired(
        cacheDirectory: File,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        if (!cacheDirectory.isDirectory) return 0
        var removed = 0
        cacheDirectory.listFiles()?.forEach { file ->
            if (file.isFile && (nowMs - file.lastModified()) > maxAgeMs) {
                if (file.delete()) removed++
            }
        }
        return removed
    }

    suspend fun pruneExpired(context: Context): Int = withContext(Dispatchers.IO) {
        runCatching { pruneExpired(cacheDir(context)) }.getOrDefault(0)
    }

    /**
     * Loads a remote HTTPS story image from disk cache or downloads and caches it in `cacheDir`.
     * Never attaches any auth headers so GitHub tokens are never leaked to image CDNs/storage hosts.
     */
    suspend fun loadStoryBitmap(
        context: Context,
        okHttpClient: OkHttpClient,
        imageUrl: String
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = imageUrl.trim()
            val parsedUrl = cleanUrl.toHttpUrlOrNull()
                ?: error("Invalid photo story URL.")
            if (!parsedUrl.scheme.equals("https", ignoreCase = true)) {
                error("Only HTTPS photo story URLs are supported.")
            }

            val dir = cacheDir(context)
            pruneExpired(dir)

            val cacheFile = File(dir, "${sha256Hex(cleanUrl)}.img")
            if (cacheFile.isFile && cacheFile.length() > 0L) {
                val cachedBitmap = decodeSafeBitmap(cacheFile)
                if (cachedBitmap != null) {
                    return@runCatching cachedBitmap
                }
                cacheFile.delete()
            }

            val request = Request.Builder()
                .url(parsedUrl)
                .header("Accept", "image/webp,image/jpeg,image/png,image/*;q=0.8")
                .get()
                .build()

            val tempFile = File(dir, "${cacheFile.name}.tmp")
            try {
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Unable to load photo story (HTTP ${response.code}).")
                    }
                    val body = response.body ?: throw IOException("Empty photo story response.")
                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                total += read
                                if (total > MAX_DOWNLOAD_BYTES) {
                                    throw IOException("Photo story image exceeds safe download cap.")
                                }
                                output.write(buffer, 0, read)
                            }
                            output.flush()
                        }
                    }
                }
                if (cacheFile.exists()) cacheFile.delete()
                if (!tempFile.renameTo(cacheFile)) {
                    tempFile.copyTo(cacheFile, overwrite = true)
                    tempFile.delete()
                }
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }

            decodeSafeBitmap(cacheFile) ?: run {
                cacheFile.delete()
                error("Failed to decode photo story image.")
            }
        }
    }

    private fun decodeSafeBitmap(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = StoryPhotoProcessor.computeInSampleSize(
            rawWidth = bounds.outWidth,
            rawHeight = bounds.outHeight,
            targetMaxEdge = StoryPhotoProcessor.MAX_LONGEST_EDGE_PX
        )
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
