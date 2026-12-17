package com.sidvean.codevean.feature.projects

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale

private const val MAX_AVATAR_BYTES = 2 * 1024 * 1024
private const val AVATAR_TARGET_PX = 192
private const val AVATAR_CONNECT_TIMEOUT_MS = 5_000
private const val AVATAR_READ_TIMEOUT_MS = 5_000
private const val MAX_AVATAR_REDIRECTS = 2

internal fun calculateAvatarInSampleSize(
    rawWidth: Int,
    rawHeight: Int,
    targetPx: Int = AVATAR_TARGET_PX
): Int {
    if (rawWidth <= 0 || rawHeight <= 0 || targetPx <= 0) return 1
    var inSampleSize = 1
    while ((rawHeight / (inSampleSize * 2)) >= targetPx && (rawWidth / (inSampleSize * 2)) >= targetPx) {
        inSampleSize *= 2
    }
    return inSampleSize
}

private object RemoteAvatarCache {
    private val cache = LruCache<String, ImageBitmap>(24)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }

    fun evictAll() {
        synchronized(cache) {
            cache.evictAll()
        }
    }
}

internal fun invalidateProfileAvatarCache(path: String = "") {
    RemoteAvatarCache.evictAll()
}

private suspend fun loadLocalAvatarBitmap(
    filePath: String,
    cacheKey: String
): ImageBitmap? = withContext(Dispatchers.IO) {
    RemoteAvatarCache.get(cacheKey)?.let { return@withContext it }
    val file = File(filePath)
    if (!file.isFile || file.length() <= 0L) return@withContext null
    runCatching {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateAvatarInSampleSize(
                rawWidth = boundsOpts.outWidth,
                rawHeight = boundsOpts.outHeight,
                targetPx = 384
            )
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
            ?: return@runCatching null
        RemoteAvatarCache.put(cacheKey, decoded)
        decoded
    }.getOrNull()
}

private fun isSafeAvatarHttpsUrl(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.trim()?.lowercase(Locale.US).orEmpty()
    if (host.isEmpty() || host == "localhost" || host.endsWith(".local")) return false
    val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
    if (resolved.isEmpty()) return false
    return resolved.none { addr ->
        addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
    }
}

private suspend fun loadAvatarBitmap(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
    val normalized = url.trim()
    RemoteAvatarCache.get(normalized)?.let { return@withContext it }

    var currentUrl = normalized
    var redirects = 0
    while (redirects <= MAX_AVATAR_REDIRECTS) {
        if (!isSafeAvatarHttpsUrl(currentUrl)) return@withContext null
        val connection = (runCatching { URL(currentUrl).openConnection() as? HttpURLConnection }.getOrNull())
            ?: return@withContext null
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = AVATAR_CONNECT_TIMEOUT_MS
            connection.readTimeout = AVATAR_READ_TIMEOUT_MS
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "image/*")

            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                if (location.isEmpty()) return@withContext null
                currentUrl = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                    ?: return@withContext null
                redirects++
                continue
            }
            if (status !in 200..299) return@withContext null

            val declaredLength = connection.contentLengthLong
            if (declaredLength > MAX_AVATAR_BYTES) return@withContext null

            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_AVATAR_BYTES) return@withContext null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = calculateAvatarInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight)
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.asImageBitmap()
                ?: return@withContext null
            RemoteAvatarCache.put(normalized, decoded)
            return@withContext decoded
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            return@withContext null
        } finally {
            connection.disconnect()
        }
    }
    null
}

/**
 * Lightweight cached circular avatar supporting local custom photo override -> GitHub HTTPS avatar -> monogram fallback.
 * Reused by [ProjectsTopBar], [ProfileScreen], [AppSettingsScreen], and social components.
 */
@Composable
internal fun RemoteAvatarImage(
    avatarUrl: String?,
    fallbackLabel: String,
    modifier: Modifier = Modifier,
    customAvatarPath: String? = null,
    avatarCacheVersion: Long = 0L,
    forceCircular: Boolean = false,
    contentDescription: String? = null
) {
    val cleanLocalPath = customAvatarPath?.trim()?.takeIf { it.isNotEmpty() }
    val cleanUrl = avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
    val localCacheKey = remember(cleanLocalPath, avatarCacheVersion) {
        cleanLocalPath?.let { "local:$it:$avatarCacheVersion" }
    }

    var loadedBitmap by remember(localCacheKey, cleanUrl) {
        val cachedLocal = localCacheKey?.let { RemoteAvatarCache.get(it) }
        val cachedRemote = if (cachedLocal == null) cleanUrl?.let { RemoteAvatarCache.get(it) } else null
        mutableStateOf(cachedLocal ?: cachedRemote)
    }

    LaunchedEffect(localCacheKey, cleanLocalPath, cleanUrl) {
        if (cleanLocalPath != null && localCacheKey != null) {
            val local = loadLocalAvatarBitmap(cleanLocalPath, localCacheKey)
            if (local != null) {
                loadedBitmap = local
                return@LaunchedEffect
            }
        }
        if (cleanUrl != null) {
            loadedBitmap = loadAvatarBitmap(cleanUrl)
        } else {
            loadedBitmap = null
        }
    }

    val bitmap = loadedBitmap
    if (bitmap != null) {
        val colors = LocalCodeveanColors.current
        val avatarShape = if (!forceCircular && colors.isPaperTheme) RoundedCornerShape(4.dp) else CircleShape
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(avatarShape)
                .border(1.dp, colors.hairline, avatarShape)
        )
    } else {
        ProfileMonogramAvatar(
            label = fallbackLabel,
            forceCircular = forceCircular,
            modifier = modifier
        )
    }
}

@Composable
internal fun ProfileMonogramAvatar(
    label: String,
    forceCircular: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val initial = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
    val avatarShape = if (!forceCircular && colors.isPaperTheme) RoundedCornerShape(4.dp) else CircleShape
    Box(
        modifier = modifier
            .clip(avatarShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, avatarShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary
        )
    }
}

@Composable
internal fun CodeveanSheetDragHandle() {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(top = 12.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.textDim)
        )
    }
}
