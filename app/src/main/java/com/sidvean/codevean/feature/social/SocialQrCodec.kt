package com.sidvean.codevean.feature.social

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-JVM QR payload parser, ZXing encoder/decoder, and high-DPI Developer QR Card PNG renderer.
 *
 * Supported payloads:
 * - `codevean://u/{handle}`
 * - `https://codevean.sidvean.me/u/{handle}` (and `http://`)
 * - Bare `@handle`
 */
object SocialQrCodec {

    const val SCHEME_CODEVEAN = "codevean"
    const val HOST_PROFILE = "u"
    const val WEB_PROFILE_HOST = "codevean.sidvean.me"

    private val VALID_HANDLE_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,31}$")

    fun normalizeHandle(raw: String?): String? {
        val cleaned = raw?.trim()?.removePrefix("@").orEmpty()
        if (cleaned.isEmpty() || cleaned.contains("..") || !VALID_HANDLE_REGEX.matches(cleaned)) {
            return null
        }
        return cleaned.lowercase(java.util.Locale.US)
    }

    fun buildProfileQrPayload(handle: String): String {
        val clean = normalizeHandle(handle) ?: "local"
        return "$SCHEME_CODEVEAN://$HOST_PROFILE/$clean"
    }

    fun buildProfileWebLink(handle: String): String {
        val clean = normalizeHandle(handle) ?: "local"
        return "https://$WEB_PROFILE_HOST/u/$clean"
    }

    /**
     * Parses a Codevean profile handle from `codevean://u/{handle}`,
     * `https://codevean.sidvean.me/u/{handle}`, or bare `@handle`.
     * Returns `null` for any invalid, malformed, or unrelated input.
     */
    fun parseProfileHandle(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > 256 || trimmed.any { it.isISOControl() }) {
            return null
        }

        // 1. Bare @handle (e.g. "@sidvean")
        if (trimmed.startsWith("@") && !trimmed.contains("://") && !trimmed.contains("/")) {
            return normalizeHandle(trimmed)
        }

        // 2. URI formats
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val host = parsed.host?.lowercase() ?: return null
        val segments = parsed.path.orEmpty()
            .trim('/')
            .split('/')
            .filter { it.isNotEmpty() }

        return when {
            scheme == SCHEME_CODEVEAN && host == HOST_PROFILE -> {
                if (segments.size != 1) return null
                normalizeHandle(segments[0])
            }
            scheme == "https" &&
                (host == WEB_PROFILE_HOST || host == "www.$WEB_PROFILE_HOST") -> {
                if (segments.size != 2 || !segments[0].equals("u", ignoreCase = true)) return null
                normalizeHandle(segments[1])
            }
            else -> null
        }
    }

    fun encodeQrMatrix(payload: String, sizePx: Int = 512): BitMatrix {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        return QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    }

    fun renderQrMatrixBitmap(
        payload: String,
        sizePx: Int = 540,
        foregroundColor: Int,
        backgroundColor: Int
    ): Bitmap {
        val matrix = encodeQrMatrix(payload, sizePx)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (matrix.get(x, y)) foregroundColor else backgroundColor
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private val qrDecodeHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true
    )

    /**
     * Strips `rowStride` and `pixelStride` padding from a CameraX YUV_420_888 Y-plane [ByteBuffer]
     * into a tightly packed `width * height` luminance [ByteArray], avoiding shearing on devices
     * (such as Samsung Exynos/Snapdragon cameras) with padded row strides.
     */
    fun packYPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray? {
        if (width <= 0 || height <= 0 || rowStride < width || pixelStride <= 0) return null
        val dup = buffer.duplicate()
        val basePos = dup.position()
        val limit = dup.limit()
        val packedSize = width * height
        val out = ByteArray(packedSize)

        if (pixelStride == 1 && rowStride == width) {
            if (limit - basePos < packedSize) return null
            dup.get(out, 0, packedSize)
            return out
        }

        if (pixelStride == 1) {
            for (row in 0 until height) {
                val rowStart = basePos + row * rowStride
                if (rowStart + width > limit) return null
                dup.position(rowStart)
                dup.get(out, row * width, width)
            }
            return out
        }

        for (row in 0 until height) {
            val rowStart = basePos + row * rowStride
            val lastSampleIndex = rowStart + (width - 1) * pixelStride
            if (lastSampleIndex >= limit) return null
            val dstRow = row * width
            for (col in 0 until width) {
                out[dstRow + col] = dup.get(rowStart + col * pixelStride)
            }
        }
        return out
    }

    fun decodeQrFromYuvPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): String? {
        val packed = packYPlane(
            buffer = buffer,
            width = width,
            height = height,
            rowStride = rowStride,
            pixelStride = pixelStride
        ) ?: return null
        return decodeQrFromYuvPlane(
            yBytes = packed,
            width = width,
            height = height,
            rowStride = width,
            pixelStride = 1
        )
    }

    fun decodeQrFromYuvPlane(
        yBytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int = width,
        pixelStride: Int = 1
    ): String? {
        if (width <= 0 || height <= 0 || rowStride < width || pixelStride <= 0) return null
        val contiguous = if (rowStride != width || pixelStride != 1) {
            packYPlane(
                buffer = ByteBuffer.wrap(yBytes),
                width = width,
                height = height,
                rowStride = rowStride,
                pixelStride = pixelStride
            ) ?: return null
        } else {
            if (yBytes.size < width * height) return null
            yBytes
        }
        val source = PlanarYUVLuminanceSource(
            contiguous,
            width,
            height,
            0,
            0,
            width,
            height,
            false
        )
        return decodeWithNormalAndInvertedFallback(source)
    }

    fun decodeQrFromBitmap(bitmap: Bitmap): String? {
        val scaled = downscaleIfNeeded(bitmap, maxSide = 1280)
        return try {
            val width = scaled.width
            val height = scaled.height
            val pixels = IntArray(width * height)
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            decodeWithNormalAndInvertedFallback(source)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    private fun decodeWithNormalAndInvertedFallback(source: com.google.zxing.LuminanceSource): String? {
        val reader = MultiFormatReader().apply { setHints(qrDecodeHints) }
        val normal = runCatching {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull()
        if (normal != null) return normal

        reader.reset()
        return runCatching {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text
        }.getOrNull()
    }

    suspend fun decodeQrFromGalleryUri(context: Context, uri: Uri): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream) ?: return@use null
                    try {
                        decodeQrFromBitmap(bmp)
                    } finally {
                        bmp.recycle()
                    }
                }
            }.getOrNull()
        }

    /**
     * Renders a crisp, shareable Developer QR Card PNG into `cacheDir/qr_cards/` for Android Share Sheet.
     */
    suspend fun renderDeveloperQrCardPng(
        context: Context,
        handle: String,
        displayName: String,
        verifiedGitHubLogin: String?,
        isFounder: Boolean,
        isPaperTheme: Boolean,
        avatarBitmap: Bitmap? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHandle = normalizeHandle(handle) ?: "local"
            val payload = buildProfileQrPayload(cleanHandle)
            val width = 1080
            val height = 1380

            val canvasBg = if (isPaperTheme) Color.parseColor("#F5F2EB") else Color.parseColor("#050505")
            val cardBg = if (isPaperTheme) Color.parseColor("#FFFFFF") else Color.parseColor("#0C0C0C")
            val cardStroke = if (isPaperTheme) Color.parseColor("#DDD7CB") else Color.parseColor("#242428")
            val textPrimary = if (isPaperTheme) Color.parseColor("#111111") else Color.parseColor("#F4F4F6")
            val textMuted = if (isPaperTheme) Color.parseColor("#5B5B60") else Color.parseColor("#9A9AA3")
            val redDot = Color.parseColor("#FF2A3C")
            val qrBg = Color.WHITE
            val qrFg = Color.parseColor("#0A0A0C")

            val outBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outBitmap)
            canvas.drawColor(canvasBg)

            // Outer Card
            val cardRect = RectF(64f, 64f, width - 64f, height - 64f)
            val corner = if (isPaperTheme) 24f else 54f
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardBg }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardStroke
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(cardRect, corner, corner, cardPaint)
            canvas.drawRoundRect(cardRect, corner, corner, strokePaint)

            // Eyebrow header
            val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textMuted
                textSize = 28f
                typeface = Typeface.MONOSPACE
                letterSpacing = 0.16f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("CODEVEAN DEVELOPER CARD", width / 2f, 152f, eyebrowPaint)

            // QR Container Plate
            val qrPlateSize = 720f
            val qrPlateLeft = (width - qrPlateSize) / 2f
            val qrPlateTop = 200f
            val qrPlateRect = RectF(
                qrPlateLeft,
                qrPlateTop,
                qrPlateLeft + qrPlateSize,
                qrPlateTop + qrPlateSize
            )
            val qrPlatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = qrBg }
            canvas.drawRoundRect(qrPlateRect, 42f, 42f, qrPlatePaint)

            val qrPadding = 36f
            val qrPixelSize = (qrPlateSize - qrPadding * 2).toInt()
            val qrBmp = renderQrMatrixBitmap(
                payload = payload,
                sizePx = qrPixelSize,
                foregroundColor = qrFg,
                backgroundColor = qrBg
            )
            canvas.drawBitmap(
                qrBmp,
                qrPlateLeft + qrPadding,
                qrPlateTop + qrPadding,
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            qrBmp.recycle()

            // Centered Avatar or Codevean Hex Mark over QR matrix
            val centerX = qrPlateRect.centerX()
            val centerY = qrPlateRect.centerY()
            val badgeRadius = 74f
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardBg }
            val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = redDot
                style = Paint.Style.STROKE
                strokeWidth = 6f
            }
            canvas.drawCircle(centerX, centerY, badgeRadius + 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = qrBg })
            canvas.drawCircle(centerX, centerY, badgeRadius, badgeBgPaint)
            if (avatarBitmap != null) {
                val save = canvas.save()
                val clipPath = Path().apply {
                    addCircle(centerX, centerY, badgeRadius - 4f, Path.Direction.CW)
                }
                canvas.clipPath(clipPath)
                val dst = Rect(
                    (centerX - badgeRadius).toInt(),
                    (centerY - badgeRadius).toInt(),
                    (centerX + badgeRadius).toInt(),
                    (centerY + badgeRadius).toInt()
                )
                canvas.drawBitmap(avatarBitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                canvas.restoreToCount(save)
            } else {
                // Draw Codevean Hexagonal Mark
                val hexPath = Path()
                val hexRadius = 38f
                for (i in 0 until 6) {
                    val angle = Math.toRadians((60 * i - 30).toDouble())
                    val hx = centerX + (hexRadius * cos(angle)).toFloat()
                    val hy = centerY + (hexRadius * sin(angle)).toFloat()
                    if (i == 0) hexPath.moveTo(hx, hy) else hexPath.lineTo(hx, hy)
                }
                hexPath.close()
                canvas.drawPath(
                    hexPath,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = textPrimary
                        style = Paint.Style.STROKE
                        strokeWidth = 7f
                    }
                )
                canvas.drawCircle(centerX, centerY, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = redDot })
            }
            canvas.drawCircle(centerX, centerY, badgeRadius, badgeBorderPaint)

            // Display Name
            val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 54f
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(displayName.trim().ifEmpty { "@$cleanHandle" }.take(28), width / 2f, 1020f, namePaint)

            // @handle
            val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 40f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("@$cleanHandle", width / 2f, 1086f, handlePaint)

            // Founder Pill or Verified GitHub Login
            var nextY = 1146f
            if (isFounder) {
                val pillWidth = 220f
                val pillHeight = 48f
                val pillRect = RectF(
                    width / 2f - pillWidth / 2f,
                    nextY - 34f,
                    width / 2f + pillWidth / 2f,
                    nextY + pillHeight - 34f
                )
                canvas.drawRoundRect(pillRect, 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = redDot })
                val pillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 24f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("FOUNDER", width / 2f, nextY - 2f, pillText)
                nextY += 62f
            }

            if (!verifiedGitHubLogin.isNullOrBlank()) {
                val ghPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = textMuted
                    textSize = 30f
                    typeface = Typeface.MONOSPACE
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(
                    "github.com/${verifiedGitHubLogin.trim().removePrefix("@")}",
                    width / 2f,
                    nextY,
                    ghPaint
                )
            }

            // Footer link
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textMuted
                textSize = 24f
                typeface = Typeface.MONOSPACE
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("Scan in Codevean to follow", width / 2f, height - 112f, footerPaint)

            val dir = File(context.cacheDir, "qr_cards").apply { mkdirs() }
            val outFile = File(dir, "codevean_qr_${cleanHandle}.png")
            FileOutputStream(outFile).use { fos ->
                outBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            outBitmap.recycle()
            outFile
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest.toFloat()
        val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}
