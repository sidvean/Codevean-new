package com.sidvean.codevean.feature.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * IO-safe helper for turning device camera captures, Photo Picker URIs, and SAF files
 * into token-budgeted text or downscaled Base64 multimodal attachments for Core.
 */
object CoreAttachmentProcessor {

    private const val MAX_IMAGE_DIMENSION_PX = 1280
    private const val THUMBNAIL_SIZE_PX = 120
    private const val MAX_TEXT_CHARS = 24_000
    private const val MAX_BINARY_INLINE_BYTES = 4 * 1024 * 1024 // 4 MB cap for inline PDFs

    fun createCameraCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val photoFile = File(dir, "core_capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photoFile
        )
    }

    fun cleanupTempCameraFile(context: Context, uri: Uri?) {
        if (uri == null) return
        runCatching {
            val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: return
            if (!fileName.startsWith("core_capture_")) return
            val cameraDir = File(context.cacheDir, "camera")
            val candidate = File(cameraDir, fileName)
            if (candidate.exists() && candidate.canonicalPath.startsWith(cameraDir.canonicalPath)) {
                candidate.delete()
            }
        }
    }

    suspend fun processImageUri(
        context: Context,
        uri: Uri,
        kind: CoreAttachmentKind
    ): Result<ComposerAttachment> = withContext(Dispatchers.IO) {
        try {
            suspendRunCatching {
                val resolver = context.contentResolver
                val meta = queryUriMetadata(context, uri)
                val displayName = meta.displayName
                    ?: if (kind == CoreAttachmentKind.CAMERA) "camera_photo.jpg" else "photo.jpg"

                val exifOrientation = runCatching {
                    resolver.openInputStream(uri)?.use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    } ?: ExifInterface.ORIENTATION_NORMAL
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

                // First pass: inspect bounds without loading full bitmap into RAM
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                } ?: error("Unable to open selected image.")

                val srcW = bounds.outWidth
                val srcH = bounds.outHeight
                if (srcW <= 0 || srcH <= 0) {
                    error("Selected file is not a supported image.")
                }

                var sampleSize = 1
                while (max(srcW / sampleSize, srcH / sampleSize) > MAX_IMAGE_DIMENSION_PX * 2) {
                    sampleSize *= 2
                }

                val rawDecoded = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(
                        stream,
                        null,
                        BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    )
                } ?: error("Failed to decode image.")

                val decoded = applyExifOrientation(rawDecoded, exifOrientation)

                val longest = max(decoded.width, decoded.height)
                val scaled = if (longest > MAX_IMAGE_DIMENSION_PX) {
                    val ratio = MAX_IMAGE_DIMENSION_PX.toFloat() / longest.toFloat()
                    val targetW = (decoded.width * ratio).roundToInt().coerceAtLeast(1)
                    val targetH = (decoded.height * ratio).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }

                val jpegBytes = ByteArrayOutputStream().use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    out.toByteArray()
                }

                val thumbRatio = THUMBNAIL_SIZE_PX.toFloat() / max(scaled.width, scaled.height).toFloat()
                val thumbW = (scaled.width * thumbRatio).roundToInt().coerceAtLeast(1)
                val thumbH = (scaled.height * thumbRatio).roundToInt().coerceAtLeast(1)
                val thumbBitmap = Bitmap.createScaledBitmap(scaled, thumbW, thumbH, true)
                if (thumbBitmap !== scaled) {
                    scaled.recycle()
                }

                val encodedBase64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
                ComposerAttachment(
                    id = "att_${UUID.randomUUID()}",
                    kind = kind,
                    displayName = displayName,
                    subtitle = formatByteSize(jpegBytes.size.toLong()),
                    mimeType = "image/jpeg",
                    inlineDataBase64 = encodedBase64,
                    inlineDataMimeType = "image/jpeg",
                    thumbnail = thumbBitmap.asImageBitmap()
                )
            }
        } finally {
            if (kind == CoreAttachmentKind.CAMERA) {
                cleanupTempCameraFile(context, uri)
            }
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }.getOrDefault(bitmap)
    }

    suspend fun processDocumentUri(
        context: Context,
        uri: Uri
    ): Result<ComposerAttachment> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: guessMimeFromName(queryUriMetadata(context, uri).displayName)
            if (mimeType.startsWith("image/", ignoreCase = true)) {
                return@suspendRunCatching processImageUri(context, uri, CoreAttachmentKind.FILE).getOrThrow()
            }

            val meta = queryUriMetadata(context, uri)
            val displayName = meta.displayName ?: "attached_file"

            val rawBytes = resolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BINARY_INLINE_BYTES) {
                        error("File exceeds 4 MB attachment limit.")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: error("Unable to read selected file.")

            val isPdf = mimeType.equals("application/pdf", ignoreCase = true) ||
                displayName.endsWith(".pdf", ignoreCase = true)

            if (isPdf) {
                val base64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
                return@suspendRunCatching ComposerAttachment(
                    id = "att_${UUID.randomUUID()}",
                    kind = CoreAttachmentKind.FILE,
                    displayName = displayName,
                    subtitle = "PDF • ${formatByteSize(rawBytes.size.toLong())}",
                    mimeType = "application/pdf",
                    inlineDataBase64 = base64,
                    inlineDataMimeType = "application/pdf"
                )
            }

            if (looksBinary(rawBytes)) {
                error("Unsupported binary file ($displayName). Attach source code, text, JSON, Markdown, CSV, PDF, or images.")
            }

            val decodedText = String(rawBytes, Charsets.UTF_8)
            val truncated = decodedText.length > MAX_TEXT_CHARS
            val content = if (truncated) {
                decodedText.take(MAX_TEXT_CHARS) + "\n... [truncated after $MAX_TEXT_CHARS chars]"
            } else {
                decodedText
            }

            ComposerAttachment(
                id = "att_${UUID.randomUUID()}",
                kind = CoreAttachmentKind.FILE,
                displayName = displayName,
                subtitle = formatByteSize(rawBytes.size.toLong()),
                mimeType = mimeType,
                textContent = content
            )
        }
    }

    private data class UriMeta(val displayName: String?, val sizeBytes: Long?)

    private fun queryUriMetadata(context: Context, uri: Uri): UriMeta {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (name.isNullOrBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')
        }
        return UriMeta(displayName = name, sizeBytes = size)
    }

    private fun guessMimeFromName(name: String?): String {
        val lower = name?.lowercase().orEmpty()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".json") -> "application/json"
            else -> "text/plain"
        }
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        val sampleLen = bytes.size.coerceAtMost(2048)
        if (sampleLen == 0) return false
        var suspicious = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F)) suspicious++
        }
        return suspicious.toFloat() / sampleLen.toFloat() > 0.15f
    }

    internal fun formatByteSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        else -> String.format("%.1f MB", bytes.toFloat() / (1024f * 1024f))
    }
}

/**
 * Horizontal preview strip rendered right above the Core composer pill when photos,
 * camera captures, files, or GitHub repos are queued for the next message.
 */
@Composable
fun PendingAttachmentsStrip(
    attachments: List<ComposerAttachment>,
    isAttaching: Boolean,
    onRemoveAttachment: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (attachments.isEmpty() && !isAttaching) return
    val colors = LocalCodeveanColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("core_pending_attachments_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        attachments.forEach { attachment ->
            PendingAttachmentChip(
                attachment = attachment,
                onRemove = { onRemoveAttachment(attachment.id) }
            )
        }
        if (isAttaching) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.8.dp,
                    color = colors.textPrimary,
                    trackColor = colors.hairline
                )
                Text(
                    text = "Attaching...",
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun PendingAttachmentChip(
    attachment: ComposerAttachment,
    onRemove: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(12.dp)

    Row(
        modifier = Modifier
            .widthIn(max = 220.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            .testTag("core_pending_attachment_${attachment.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (attachment.thumbnail != null) {
            Image(
                bitmap = attachment.thumbnail,
                contentDescription = attachment.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
            )
        } else {
            val icon = when (attachment.kind) {
                CoreAttachmentKind.CAMERA -> Icons.Outlined.PhotoCamera
                CoreAttachmentKind.PHOTO -> Icons.Outlined.PhotoLibrary
                CoreAttachmentKind.FILE -> Icons.Outlined.Description
                CoreAttachmentKind.GITHUB_REPO -> Icons.Outlined.AccountTree
            }
            val iconTint = when (attachment.kind) {
                CoreAttachmentKind.GITHUB_REPO -> Color(0xFF4ADE80)
                CoreAttachmentKind.FILE -> Color(0xFF7DD3FC)
                else -> colors.textPrimary
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = attachment.displayName,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!attachment.subtitle.isNullOrBlank()) {
                Text(
                    text = attachment.subtitle,
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onRemove)
                .testTag("core_remove_attachment_${attachment.id}"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Remove ${attachment.displayName}",
                tint = colors.textMuted,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/**
 * Carbon + Red Dot Material 3 ModalBottomSheet launched from the `+` icon on the left side
 * of the Core composer pill. Supports:
 * - Camera capture (runtime CAMERA permission + FileProvider)
 * - Photos (zero-permission Android Photo Picker)
 * - Files (zero-permission Storage Access Framework)
 * - GitHub Repository context picker (when GitHub is connected, or deep-link to connect)
 * - Workspace context chips (@file, @folder, @terminal)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoreAttachmentSheet(
    isGitHubConnected: Boolean,
    isLoadingGitHubRepos: Boolean,
    gitHubRepos: List<GitHubRepoDto>,
    gitHubReposError: String?,
    selectedContextChips: Set<ComposerContextChip>,
    onDismiss: () -> Unit,
    onPickCamera: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onLoadGitHubRepos: () -> Unit,
    onSelectGitHubRepo: (GitHubRepoDto) -> Unit,
    onConnectGitHub: () -> Unit,
    onToggleContextChip: (ComposerContextChip) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showGitHubRepoPicker by remember { mutableStateOf(false) }
    var repoSearchQuery by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = colors.canvas.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp)
                .testTag("core_attachment_sheet")
        ) {
            if (!showGitHubRepoPicker) {
                Text(
                    text = "Add to Core",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp
                    ),
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Attach photos, files, camera captures, or a GitHub repo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 2x2 Action Grid: Camera | Photos / Files | GitHub Repo
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AttachmentSourceTile(
                        icon = Icons.Outlined.PhotoCamera,
                        title = "Camera",
                        subtitle = "Take a photo",
                        onClick = {
                            onDismiss()
                            onPickCamera()
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "core_attach_camera_tile"
                    )
                    AttachmentSourceTile(
                        icon = Icons.Outlined.PhotoLibrary,
                        title = "Photos",
                        subtitle = "Device gallery",
                        onClick = {
                            onDismiss()
                            onPickPhoto()
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "core_attach_photos_tile"
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AttachmentSourceTile(
                        icon = Icons.Outlined.AttachFile,
                        title = "Files",
                        subtitle = "Code, text, PDF",
                        onClick = {
                            onDismiss()
                            onPickFile()
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "core_attach_files_tile"
                    )
                    AttachmentSourceTile(
                        icon = Icons.Outlined.AccountTree,
                        title = "GitHub Repo",
                        subtitle = if (isGitHubConnected) "Attach repo context" else "Connect GitHub",
                        showLiveDot = isGitHubConnected,
                        onClick = {
                            if (isGitHubConnected) {
                                showGitHubRepoPicker = true
                                if (gitHubRepos.isEmpty() && !isLoadingGitHubRepos) {
                                    onLoadGitHubRepos()
                                }
                            } else {
                                onDismiss()
                                onConnectGitHub()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "core_attach_github_repo_tile"
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))
                HairlineDivider()
                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "WORKSPACE CONTEXT",
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.8.sp
                    ),
                    color = colors.textMuted
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ComposerContextChip.entries.forEach { chip ->
                        val active = chip in selectedContextChips
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) colors.surfaceElevated else colors.canvas)
                                .border(
                                    width = 1.dp,
                                    color = if (active) colors.textPrimary else colors.hairline,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable(role = Role.Checkbox) { onToggleContextChip(chip) }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                                .testTag("core_sheet_context_${chip.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (active) {
                                RedDotIndicator(size = 5.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = chip.tag,
                                style = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = if (active) colors.textPrimary else colors.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }
            } else {
                // GitHub Repository Picker sub-view inside the bottom sheet
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = { showGitHubRepoPicker = false },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("core_github_picker_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Attach GitHub Repository",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp
                            ),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Injects repo file tree & README into Core",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                    IconButton(
                        onClick = onLoadGitHubRepos,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("core_github_picker_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh repositories",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Search input
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    BasicTextField(
                        value = repoSearchQuery,
                        onValueChange = { repoSearchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 14.sp,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("core_github_repo_search"),
                        decorationBox = { inner ->
                            if (repoSearchQuery.isEmpty()) {
                                Text(
                                    text = "Filter repositories...",
                                    style = TextStyle(
                                        fontFamily = InterFontFamily,
                                        fontSize = 14.sp
                                    ),
                                    color = colors.textMuted
                                )
                            }
                            inner()
                        }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                when {
                    isLoadingGitHubRepos -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.textPrimary,
                                    trackColor = colors.hairline
                                )
                                Text(
                                    text = "Loading GitHub repositories...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }

                    !gitHubReposError.isNullOrBlank() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = gitHubReposError,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                            Text(
                                text = "Tap Refresh above or verify your GitHub connection in Tools.",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                        }
                    }

                    else -> {
                        val filtered = remember(gitHubRepos, repoSearchQuery) {
                            val q = repoSearchQuery.trim().lowercase()
                            if (q.isEmpty()) {
                                gitHubRepos
                            } else {
                                gitHubRepos.filter { repo ->
                                    repo.fullName.lowercase().contains(q) ||
                                        repo.language?.lowercase()?.contains(q) == true ||
                                        repo.description?.lowercase()?.contains(q) == true
                                }
                            }
                        }

                        if (filtered.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(120.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No matching repositories found.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(filtered, key = { it.id }) { repo ->
                                    GitHubRepoAttachmentRow(
                                        repo = repo,
                                        onClick = { onSelectGitHubRepo(repo) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentSourceTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showLiveDot: Boolean = false,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(14.dp)

    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 90.dp)
            .clip(shape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (showLiveDot) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.success)
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 11.5.sp
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GitHubRepoAttachmentRow(
    repo: GitHubRepoDto,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(12.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(shape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("core_github_repo_row_${repo.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (repo.private) Icons.Outlined.Lock else Icons.Outlined.AccountTree,
                contentDescription = null,
                tint = colors.textPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = repo.fullName,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = listOfNotNull(
                repo.language?.takeIf { it.isNotBlank() },
                repo.defaultBranch.takeIf { it.isNotBlank() },
                if (repo.private) "Private" else "Public"
            ).joinToString(" · ")
            Text(
                text = meta,
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 11.sp
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Self-contained Compose host wiring Google Play-compliant Android launchers:
 * - Zero-permission Photo Picker ([ActivityResultContracts.PickVisualMedia])
 * - Zero-permission Storage Access Framework ([ActivityResultContracts.OpenDocument])
 * - Runtime CAMERA permission + FileProvider ([ActivityResultContracts.TakePicture])
 * - Connected GitHub repository picker inside [CoreAttachmentSheet]
 */
@Composable
fun CoreAttachmentSheetHost(
    isVisible: Boolean,
    isGitHubConnected: Boolean,
    isLoadingGitHubRepos: Boolean,
    gitHubRepos: List<GitHubRepoDto>,
    gitHubReposError: String?,
    selectedContextChips: Set<ComposerContextChip>,
    onDismiss: () -> Unit,
    onAttachCameraPhoto: (Uri) -> Unit,
    onAttachGalleryPhoto: (Uri) -> Unit,
    onAttachDocumentFile: (Uri) -> Unit,
    onLoadGitHubRepos: () -> Unit,
    onSelectGitHubRepo: (GitHubRepoDto) -> Unit,
    onConnectGitHub: () -> Unit,
    onToggleContextChip: (ComposerContextChip) -> Unit,
    onAttachmentStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onAttachGalleryPhoto(uri)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onAttachDocumentFile(uri)
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { saved ->
        val capturedUri = pendingCameraUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
        pendingCameraUriString = null
        if (saved && capturedUri != null) {
            onAttachCameraPhoto(capturedUri)
        } else {
            CoreAttachmentProcessor.cleanupTempCameraFile(context, capturedUri)
        }
    }

    fun launchCameraCapture() {
        runCatching {
            val captureUri = CoreAttachmentProcessor.createCameraCaptureUri(context)
            pendingCameraUriString = captureUri.toString()
            takePictureLauncher.launch(captureUri)
        }.onFailure { err ->
            pendingCameraUriString = null
            onAttachmentStatus(err.message ?: "Unable to launch camera on this device.")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            onAttachmentStatus("Camera permission denied. Allow Camera access to capture photos.")
        }
    }

    if (isVisible) {
        CoreAttachmentSheet(
            isGitHubConnected = isGitHubConnected,
            isLoadingGitHubRepos = isLoadingGitHubRepos,
            gitHubRepos = gitHubRepos,
            gitHubReposError = gitHubReposError,
            selectedContextChips = selectedContextChips,
            onDismiss = onDismiss,
            onPickCamera = {
                val hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (hasCameraPermission) {
                    launchCameraCapture()
                } else {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            onPickPhoto = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickFile = {
                documentPickerLauncher.launch(arrayOf("*/*"))
            },
            onLoadGitHubRepos = onLoadGitHubRepos,
            onSelectGitHubRepo = onSelectGitHubRepo,
            onConnectGitHub = onConnectGitHub,
            onToggleContextChip = onToggleContextChip
        )
    }
}
