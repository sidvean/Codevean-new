package com.sidvean.codevean.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Local file storage helper for the user's custom profile avatar.
 * Copies and compresses a photo chosen via the zero-permission Android Photo Picker
 * into `filesDir/profile_avatar.jpg` on [Dispatchers.IO].
 */
object ProfileAvatarStorage {

    const val AVATAR_FILENAME = "profile_avatar.jpg"
    private const val TARGET_MAX_PX = 512
    private const val JPEG_QUALITY = 86

    fun avatarFile(context: Context): File = File(context.applicationContext.filesDir, AVATAR_FILENAME)

    /**
     * Reads [sourceUri], downsamples & center-crops to a square avatar (max 512px),
     * respects EXIF orientation, and saves a compressed JPEG to `filesDir/profile_avatar.jpg`.
     * Returns the saved file's absolute path on success.
     */
    suspend fun savePickedAvatar(
        context: Context,
        sourceUri: Uri
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val appContext = context.applicationContext
            val resolver = appContext.contentResolver

            val orientationDegrees = runCatching {
                resolver.openInputStream(sourceUri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            }.getOrDefault(0f)

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(sourceUri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            } ?: error("Unable to read selected image.")

            val rawWidth = boundsOpts.outWidth
            val rawHeight = boundsOpts.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) {
                error("Selected file is not a valid image.")
            }

            var inSampleSize = 1
            while ((rawWidth / (inSampleSize * 2)) >= TARGET_MAX_PX &&
                (rawHeight / (inSampleSize * 2)) >= TARGET_MAX_PX
            ) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                this.inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(sourceUri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: error("Failed to decode selected photo.")

            val rotated = if (orientationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(orientationDegrees) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            // Center-crop to square so circular avatar rendering stays sharp and centered
            val squareSize = min(rotated.width, rotated.height)
            val cropX = ((rotated.width - squareSize) / 2).coerceAtLeast(0)
            val cropY = ((rotated.height - squareSize) / 2).coerceAtLeast(0)
            val cropped = if (rotated.width != rotated.height) {
                Bitmap.createBitmap(rotated, cropX, cropY, squareSize, squareSize).also {
                    if (it !== rotated) rotated.recycle()
                }
            } else {
                rotated
            }

            val finalBitmap = if (cropped.width > TARGET_MAX_PX || cropped.height > TARGET_MAX_PX) {
                Bitmap.createScaledBitmap(cropped, TARGET_MAX_PX, TARGET_MAX_PX, true).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }

            val targetFile = avatarFile(appContext)
            val tempFile = File(appContext.filesDir, "$AVATAR_FILENAME.tmp")
            try {
                FileOutputStream(tempFile).use { out ->
                    val ok = finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    out.flush()
                    if (!ok) error("Failed to compress avatar photo.")
                }
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
            } finally {
                finalBitmap.recycle()
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            targetFile.absolutePath
        }
    }

    /**
     * Deletes the saved custom avatar file from `filesDir` so the UI falls back to GitHub photo or monogram.
     */
    suspend fun deleteCustomAvatar(context: Context) = withContext(Dispatchers.IO) {
        val file = avatarFile(context)
        if (file.exists()) {
            file.delete()
        }
    }
}
