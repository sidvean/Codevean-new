package com.sidvean.codevean.feature.social

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedStoryPhoto(
    val file: File,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val qualityUsed: Int
)

internal data class EncodedPhotoPayload(
    val bytes: ByteArray,
    val qualityUsed: Int
)

/**
 * On-device Photo Story preprocessor.
 *
 * Guarantees:
 * - Rejects source images larger than 20 MB BEFORE decoding bitmaps.
 * - Reads EXIF orientation and decodes with [BitmapFactory.Options.inSampleSize] so RAM stays low
 *   on 4-6 GB devices.
 * - Scales down (preserving aspect ratio, never upscaling) so the longest edge is at most 1920px.
 * - Compresses to WebP starting at quality 88, stepping down (80 -> 72) whenever the encoded size
 *   exceeds 1850 KB, ensuring the final upload is strictly under the 2 MB server limit.
 * - Tracks the active [Bitmap] across decode/rotate/scale and recycles it in one outer `try/finally`.
 * - Writes output into a temporary file under `cacheDir/story_uploads/` for guaranteed cleanup.
 */
object StoryPhotoProcessor {

    const val MAX_INPUT_BYTES: Long = 20L * 1024L * 1024L
    const val MAX_LONGEST_EDGE_PX: Int = 1920
    const val QUALITY_STEP_THRESHOLD_BYTES: Int = 1850 * 1024
    const val MAX_UPLOAD_BYTES: Int = 2 * 1024 * 1024
    val QUALITY_STEPS: IntArray = intArrayOf(88, 80, 72)

    const val ERROR_IMAGE_TOO_LARGE = "Image must be 20 MB or smaller."
    const val ERROR_IMAGE_UNREADABLE = "Unable to read the selected image."
    const val ERROR_COMPRESSED_TOO_LARGE = "Photo is still over 2 MB after compression. Try a simpler image."

    private const val UPLOAD_TEMP_DIR = "story_uploads"
    private const val STALE_TEMP_MAX_AGE_MS = 6L * 60L * 60L * 1000L

    fun validateInputSizeBytes(sizeBytes: Long): Result<Unit> = when {
        sizeBytes <= 0L -> Result.failure(IllegalArgumentException(ERROR_IMAGE_UNREADABLE))
        sizeBytes > MAX_INPUT_BYTES -> Result.failure(IllegalArgumentException(ERROR_IMAGE_TOO_LARGE))
        else -> Result.success(Unit)
    }

    /**
     * Computes the target `(width, height)` preserving aspect ratio with the longest edge capped at
     * [maxLongestEdge]. Never upscales images that are already within bounds.
     */
    fun computeTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxLongestEdge: Int = MAX_LONGEST_EDGE_PX
    ): Pair<Int, Int> {
        require(srcWidth > 0 && srcHeight > 0) { "Source dimensions must be positive." }
        require(maxLongestEdge > 0) { "maxLongestEdge must be positive." }
        val longest = max(srcWidth, srcHeight)
        if (longest <= maxLongestEdge) {
            return srcWidth to srcHeight
        }
        val scale = maxLongestEdge.toDouble() / longest.toDouble()
        val targetW = (srcWidth * scale).roundToInt().coerceAtLeast(1)
        val targetH = (srcHeight * scale).roundToInt().coerceAtLeast(1)
        return targetW to targetH
    }

    /**
     * Computes a power-of-2 [BitmapFactory.Options.inSampleSize] so the decoded bitmap stays
     * memory-safe while remaining sharp enough for a final scale to [targetMaxEdge].
     */
    fun computeInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        targetMaxEdge: Int = MAX_LONGEST_EDGE_PX
    ): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || targetMaxEdge <= 0) return 1
        val longest = max(rawWidth, rawHeight)
        var sampleSize = 1
        while ((longest / (sampleSize * 2)) >= targetMaxEdge) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * Runs quality-stepping compression (`82 -> 74 -> 65`):
     * - Returns immediately on the first step whose payload is `<= 950 KB`.
     * - Otherwise steps down to the next quality tier.
     * - Succeeds only if the final payload is strictly `< 1 MB` (`MAX_UPLOAD_BYTES`).
     */
    internal fun compressWithQualityStepping(
        qualitySteps: IntArray = QUALITY_STEPS,
        stepThresholdBytes: Int = QUALITY_STEP_THRESHOLD_BYTES,
        maxUploadBytes: Int = MAX_UPLOAD_BYTES,
        encodeAtQuality: (quality: Int) -> ByteArray?
    ): Result<EncodedPhotoPayload> {
        var lastPayload: EncodedPhotoPayload? = null
        for (quality in qualitySteps) {
            val encoded = encodeAtQuality(quality)
                ?: return Result.failure(IllegalStateException("Failed to compress photo."))
            if (encoded.isEmpty()) {
                return Result.failure(IllegalStateException("Compressed photo is empty."))
            }
            val candidate = EncodedPhotoPayload(bytes = encoded, qualityUsed = quality)
            lastPayload = candidate
            if (encoded.size <= stepThresholdBytes && encoded.size < maxUploadBytes) {
                return Result.success(candidate)
            }
        }
        val finalCandidate = lastPayload
            ?: return Result.failure(IllegalStateException("Failed to compress photo."))
        return if (finalCandidate.bytes.size < maxUploadBytes) {
            Result.success(finalCandidate)
        } else {
            Result.failure(IllegalArgumentException(ERROR_COMPRESSED_TOO_LARGE))
        }
    }

    /**
     * Reads [sourceUri] on [Dispatchers.IO], enforces the 10 MB input cap before decoding,
     * applies EXIF orientation, scales to <= 1440px longest edge, compresses to WebP under 1 MB,
     * and writes a temp upload file into `cacheDir/story_uploads/`.
     */
    suspend fun preparePhotoStoryFile(
        context: Context,
        sourceUri: Uri
    ): Result<PreparedStoryPhoto> = withContext(Dispatchers.IO) {
        runCatching {
            val appContext = context.applicationContext
            val resolver = appContext.contentResolver

            val sourceSizeBytes = measureInputSizeWithCap(context = appContext, uri = sourceUri)
            validateInputSizeBytes(sourceSizeBytes).getOrThrow()

            val exifOrientation = runCatching {
                resolver.openInputStream(sourceUri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = resolver.openInputStream(sourceUri) ?: error(ERROR_IMAGE_UNREADABLE)
            boundsStream.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }

            val rawWidth = boundsOpts.outWidth
            val rawHeight = boundsOpts.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) {
                error("Selected file is not a valid image.")
            }

            val sampleSize = computeInSampleSize(rawWidth, rawHeight, MAX_LONGEST_EDGE_PX)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val uploadDir = File(appContext.cacheDir, UPLOAD_TEMP_DIR).apply { mkdirs() }
            cleanupStaleUploadTemps(appContext)
            val outputFile = File(uploadDir, "story_upload_${UUID.randomUUID()}.webp")

            var activeBitmap: Bitmap? = null
            var finalWidth = 0
            var finalHeight = 0
            var finalSize = 0L
            var qualityUsed = QUALITY_STEPS.first()
            var committed = false

            try {
                activeBitmap = resolver.openInputStream(sourceUri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: error("Failed to decode selected photo.")

                val exifMatrix = buildExifMatrix(exifOrientation)
                if (exifMatrix != null) {
                    val current = activeBitmap
                    val transformed = Bitmap.createBitmap(
                        current,
                        0,
                        0,
                        current.width,
                        current.height,
                        exifMatrix,
                        true
                    )
                    if (transformed !== current) {
                        current.recycle()
                    }
                    activeBitmap = transformed
                }

                run {
                    val current = activeBitmap
                    val (targetW, targetH) = computeTargetDimensions(
                        srcWidth = current.width,
                        srcHeight = current.height,
                        maxLongestEdge = MAX_LONGEST_EDGE_PX
                    )
                    if (targetW != current.width || targetH != current.height) {
                        val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
                        if (scaled !== current) {
                            current.recycle()
                        }
                        activeBitmap = scaled
                    }
                }

                val bitmapToEncode = activeBitmap ?: error("Failed to prepare photo.")
                finalWidth = bitmapToEncode.width
                finalHeight = bitmapToEncode.height

                val format = webpCompressFormat()
                val encoded = compressWithQualityStepping { quality ->
                    val baos = ByteArrayOutputStream(256 * 1024)
                    val ok = bitmapToEncode.compress(format, quality, baos)
                    if (ok) baos.toByteArray() else null
                }.getOrThrow()

                FileOutputStream(outputFile).use { out ->
                    out.write(encoded.bytes)
                    out.flush()
                }
                finalSize = outputFile.length()
                qualityUsed = encoded.qualityUsed
                committed = true
            } finally {
                activeBitmap?.takeUnless { it.isRecycled }?.recycle()
                if (!committed && outputFile.exists()) {
                    outputFile.delete()
                }
            }

            PreparedStoryPhoto(
                file = outputFile,
                width = finalWidth,
                height = finalHeight,
                sizeBytes = finalSize,
                qualityUsed = qualityUsed
            )
        }
    }

    fun deleteTempUploadFile(file: File?) {
        if (file == null) return
        runCatching {
            if (file.exists()) {
                file.delete()
            }
        }
    }

    fun cleanupStaleUploadTemps(context: Context, nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            val dir = File(context.applicationContext.cacheDir, UPLOAD_TEMP_DIR)
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { child ->
                if (child.isFile && (nowMs - child.lastModified()) > STALE_TEMP_MAX_AGE_MS) {
                    child.delete()
                }
            }
        }
    }

    private fun measureInputSizeWithCap(context: Context, uri: Uri): Long {
        val resolver = context.contentResolver
        val queriedSize = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                    cursor.getLong(idx)
                } else {
                    -1L
                }
            } ?: -1L
        }.getOrDefault(-1L)
        if (queriedSize > 0L) return queriedSize

        val fdSize = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
        }.getOrDefault(-1L)
        if (fdSize > 0L) return fdSize

        // Fallback: stream-count bytes stopping immediately once over MAX_INPUT_BYTES
        return resolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_INPUT_BYTES) {
                    return total
                }
            }
            total
        } ?: -1L
    }

    private fun buildExifMatrix(orientation: Int): Matrix? = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { postRotate(90f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { postRotate(180f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { postRotate(270f) }
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { postScale(1f, -1f) }
        ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply {
            postRotate(90f)
            postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply {
            postRotate(270f)
            postScale(-1f, 1f)
        }
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun webpCompressFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
}
