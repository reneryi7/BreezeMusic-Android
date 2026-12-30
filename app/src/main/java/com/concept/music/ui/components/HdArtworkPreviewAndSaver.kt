package com.concept.music.ui.components

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.data.model.Song
import com.concept.music.data.repository.PlaylistCoverOverrideRepository
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.util.SecurityGuards
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URI

/**
 * 高清封面 / 头像下载支持的四大范围（严格遵循需求：包含歌曲封面、专辑封面、歌单封面、歌手头像；不含榜单和电台封面）
 */
enum class ArtworkDownloadCategory(val label: String, val filePrefix: String) {
    SONG_COVER("歌曲封面", "SongCover"),
    ALBUM_COVER("专辑封面", "AlbumCover"),
    PLAYLIST_COVER("歌单封面", "PlaylistCover"),
    ARTIST_AVATAR("歌手头像", "ArtistAvatar")
}

sealed class ArtworkSaveResult {
    data class Success(val savedPathHint: String, val message: String) : ArtworkSaveResult()
    data class PermissionDisabled(val message: String) : ArtworkSaveResult()
    data class Failure(val message: String) : ArtworkSaveResult()
}

object HdArtworkSaver {

    /**
     * 将酷狗封面/头像 URL 升级为 1000x1000 高清原图地址，并构建多级回退候选队列
     */
    fun buildHdArtworkUrlCandidates(rawUrl: String): List<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return emptyList()
        val httpsUrl = trimmed.replace("http://", "https://")
        val sizeSlotRegex = Regex("""/(100|120|150|165|200|240|300|400|480|720)/""")

        val hd1000 = when {
            httpsUrl.contains("{size}") -> httpsUrl.replace("{size}", "1000")
            sizeSlotRegex.containsMatchIn(httpsUrl) -> sizeSlotRegex.replaceFirst(httpsUrl, "/1000/")
            else -> httpsUrl
        }
        val hd480 = when {
            httpsUrl.contains("{size}") -> httpsUrl.replace("{size}", "480")
            sizeSlotRegex.containsMatchIn(httpsUrl) -> sizeSlotRegex.replaceFirst(httpsUrl, "/480/")
            else -> httpsUrl
        }
        val hd400 = when {
            httpsUrl.contains("{size}") -> httpsUrl.replace("{size}", "400")
            sizeSlotRegex.containsMatchIn(httpsUrl) -> sizeSlotRegex.replaceFirst(httpsUrl, "/400/")
            else -> httpsUrl
        }
        return listOf(hd1000, hd480, hd400, httpsUrl, trimmed)
            .map { it.replace("{size}", "400").trim() }
            .filter { SecurityGuards.isSafeExternalMediaUrl(it) }
            .distinct()
    }

    fun resolveBestPreviewUrl(rawUrl: String): String {
        return buildHdArtworkUrlCandidates(rawUrl).firstOrNull() ?: rawUrl.trim()
    }

    /**
     * 同步到「设置 -> 权限管理 -> 存储读写与相册导出 (STORAGE_EXPORT)」，与 2K 歌词海报保持同一权限级别
     */
    fun isStorageExportAllowed(context: Context): Boolean {
        return AppPermissionManager.isPermissionEnabled(AppPermissionType.STORAGE_EXPORT)
    }

    suspend fun saveArtworkToGallery(
        context: Context,
        rawUrl: String,
        category: ArtworkDownloadCategory,
        title: String,
        subtitle: String = "",
        songForFallback: Song? = null
    ): ArtworkSaveResult = withContext(Dispatchers.IO) {
        if (!isStorageExportAllowed(context)) {
            return@withContext ArtworkSaveResult.PermissionDisabled(
                "已关闭「存储读写与相册导出」权限，请先在「设置 -> 权限管理」中开启后再保存${category.label}"
            )
        }
        if (!hasGalleryWritePermission(context)) {
            return@withContext ArtworkSaveResult.PermissionDisabled(
                "未获得系统存储写入权限，请授权后再保存${category.label}"
            )
        }

        // 若歌曲本身封面为空，尝试通过 MusicRepository 补齐封面 URL
        var effectiveUrl = rawUrl.trim()
        if (effectiveUrl.isBlank() && songForFallback != null) {
            effectiveUrl = runCatching {
                songForFallback.coverUrl
            }.getOrDefault("")
        }
        if (effectiveUrl.isBlank()) {
            return@withContext ArtworkSaveResult.Failure("暂无可用的${category.label}地址")
        }

        var bitmap: Bitmap? = null
        var bitmapOwned = false

        // 0. 若命中应用受管私有目录内的自定义本地封面文件，直接安全解码（零网络消耗、离线可用）
        val managedLocalFile = PlaylistCoverOverrideRepository.resolveManagedCoverFile(context, effectiveUrl)
        if (managedLocalFile != null && managedLocalFile.exists() && managedLocalFile.length() > 0L) {
            bitmap = runCatching {
                val bytes = managedLocalFile.inputStream().use { input ->
                    SecurityGuards.readBoundedBytes(input, SecurityGuards.MAX_COVER_IMAGE_BYTES)
                }
                SecurityGuards.decodeBoundedBitmap(
                    bytes = bytes,
                    maxBytes = SecurityGuards.MAX_COVER_IMAGE_BYTES,
                    targetMaxDimensionPx = 2048
                )
            }.getOrNull()
            if (bitmap != null) bitmapOwned = true
        }

        val candidates = if (bitmap == null) buildHdArtworkUrlCandidates(effectiveUrl) else emptyList()

        // 1. 仅在开启「网络访问」权限时直连下载 1000x1000 高清原图字节流（严格遵循离线隔离模式）
        if (bitmap == null && AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
            for (candidateUrl in candidates) {
                bitmap = downloadBitmapDirectly(candidateUrl)
                if (bitmap != null) {
                    bitmapOwned = true
                    break
                }
            }
        }

        // 2. 回退使用 Coil ImageLoader（兼容离线磁盘已缓存图像）
        if (bitmap == null) {
            for (candidateUrl in candidates) {
                bitmap = loadBitmapViaCoil(context, candidateUrl)
                if (bitmap != null) {
                    bitmapOwned = false
                    break
                }
            }
        }

        val finalBitmap = bitmap
            ?: return@withContext ArtworkSaveResult.Failure("${category.label}下载失败，请检查网络或稍后重试")

        val safeTitle = sanitizeFileSegment(title.ifBlank { category.label }).take(36)
        val safeSub = sanitizeFileSegment(subtitle).take(24)
        val nameBody = if (safeSub.isNotBlank()) "${safeTitle}_${safeSub}" else safeTitle
        val fileName = "ConceptMusic_${category.filePrefix}_${nameBody}_${System.currentTimeMillis()}.png"

        return@withContext try {
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/ConceptMusic"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                ?: throw IllegalStateException("无法创建系统相册写入条目")

            try {
                val out = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("无法打开相册输出流")
                out.use { stream ->
                    if (!finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        throw IllegalStateException("高清图像编码写入失败")
                    }
                    stream.flush()
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, doneValues, null, null)
                }
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }

            val widthPx = finalBitmap.width
            val heightPx = finalBitmap.height
            ArtworkSaveResult.Success(
                savedPathHint = "Pictures/ConceptMusic/$fileName",
                message = "高清${category.label} (${widthPx}×${heightPx}) 已保存至相册 Pictures/ConceptMusic"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            ArtworkSaveResult.Failure("保存${category.label}失败：${e.message ?: "存储写入异常"}")
        } finally {
            if (bitmapOwned && !finalBitmap.isRecycled) {
                runCatching { finalBitmap.recycle() }
            }
        }
    }

    private fun sanitizeFileSegment(raw: String): String {
        return raw.replace(Regex("""[\\/:*?"<>|\u0000-\u001F\s]+"""), "_")
            .replace("..", "_")
            .trim('_')
    }

    private val artworkHttpClient by lazy {
        NetworkClientProvider.baseClient.newBuilder()
            .dns(SecurityGuards.publicOnlyDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun downloadBitmapDirectly(urlStr: String): Bitmap? {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) return null
        var currentUrl = urlStr.trim()
        return try {
            for (hop in 0 until 4) {
                if (!SecurityGuards.isSafeExternalMediaUrl(currentUrl)) return null
                val req = Request.Builder()
                    .url(currentUrl)
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                    )
                    .header("Referer", "https://www.kugou.com/")
                    .get()
                    .build()
                artworkHttpClient.newCall(req).execute().use { resp ->
                    if (resp.code in 300..399) {
                        val loc = resp.header("Location")?.trim().orEmpty()
                        if (loc.isEmpty()) return null
                        currentUrl = runCatching { URI(currentUrl).resolve(loc).toString() }.getOrDefault(loc)
                    } else if (resp.isSuccessful) {
                        val bytes = SecurityGuards.readBoundedBytes(resp.body, SecurityGuards.MAX_COVER_IMAGE_BYTES)
                        return SecurityGuards.decodeBoundedBitmap(
                            bytes = bytes,
                            maxBytes = SecurityGuards.MAX_COVER_IMAGE_BYTES,
                            targetMaxDimensionPx = 2048
                        )
                    } else {
                        return null
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun loadBitmapViaCoil(context: Context, urlStr: String): Bitmap? {
        if (!SecurityGuards.isSafeExternalMediaUrl(urlStr)) return null
        return try {
            val req = ImageRequest.Builder(context)
                .data(urlStr)
                .size(2048, 2048)
                .allowHardware(false)
                .apply {
                    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
                        networkCachePolicy(coil.request.CachePolicy.DISABLED)
                    }
                }
                .build()
            val res = context.imageLoader.execute(req)
            if (res is SuccessResult) {
                val drawable = res.drawable
                if (drawable is android.graphics.drawable.BitmapDrawable) {
                    drawable.bitmap
                } else null
            } else null
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * 沉浸式高清封面 / 歌手头像预览与保存弹窗
 *
 * @param iconOnlySaveButton
 *  - 当在播放页长按黑胶/方形封面触发时，传入 `true`：仅展示一个悬浮的下载保存图标按钮（不包含任何文字说明）
 *  - 当在专辑详情、歌单详情、歌手主页点击封面/头像触发时，传入 `false`：展示带「保存高清封面/头像」的胶囊按钮
 */
@Composable
fun HdArtworkPreviewDialog(
    artworkUrl: String,
    title: String,
    subtitle: String = "",
    category: ArtworkDownloadCategory,
    songForFallback: Song? = null,
    iconOnlySaveButton: Boolean = false,
    accentColor: Color = ConceptPrimary,
    canChangeCover: Boolean = false,
    hasCustomCover: Boolean = false,
    isUpdatingCover: Boolean = false,
    onChangeCoverClick: (() -> Unit)? = null,
    onResetCustomCoverClick: (() -> Unit)? = null,
    placeholderIcon: ImageVector? = null,
    placeholderGradientColors: List<Color>? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isSaving by remember { mutableStateOf(false) }

    val managedLocalFile = remember(artworkUrl) {
        PlaylistCoverOverrideRepository.resolveManagedCoverFile(context, artworkUrl)
            ?.takeIf { it.exists() && it.length() > 0L }
    }

    var resolvedCoverUrl by remember(artworkUrl, songForFallback?.id) {
        mutableStateOf(
            if (managedLocalFile != null) artworkUrl.trim()
            else HdArtworkSaver.resolveBestPreviewUrl(artworkUrl)
        )
    }
    val hasVisualCover = managedLocalFile != null || resolvedCoverUrl.isNotBlank() || artworkUrl.isNotBlank()

    LaunchedEffect(artworkUrl, songForFallback?.id) {
        if (resolvedCoverUrl.isBlank() && songForFallback != null) {
            val fetched = withContext(Dispatchers.IO) {
                runCatching {
                    songForFallback.coverUrl
                }.getOrDefault("")
            }
            if (fetched.isNotBlank()) {
                resolvedCoverUrl = HdArtworkSaver.resolveBestPreviewUrl(fetched)
            }
        }
    }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var panOffsetY by remember { mutableFloatStateOf(0f) }
    val animatedScale by animateFloatAsState(
        targetValue = zoomScale,
        animationSpec = ConceptMotion.gentleBounceSpring(),
        label = "artworkPreviewScale"
    )

    val performSaveAction: () -> Unit = {
        if (!isSaving) {
            isSaving = true
            coroutineScope.launch {
                val result = HdArtworkSaver.saveArtworkToGallery(
                    context = context,
                    rawUrl = resolvedCoverUrl.ifBlank { artworkUrl },
                    category = category,
                    title = title,
                    subtitle = subtitle,
                    songForFallback = songForFallback
                )
                isSaving = false
                when (result) {
                    is ArtworkSaveResult.Success -> {
                        Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                    }
                    is ArtworkSaveResult.PermissionDisabled -> {
                        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    }
                    is ArtworkSaveResult.Failure -> {
                        Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            performSaveAction()
        } else {
            Toast.makeText(context, "未获得系统存储写入权限，无法保存${category.label}到相册", Toast.LENGTH_SHORT).show()
        }
    }

    val triggerSaveAction: () -> Unit = {
        if (!isSaving) {
            if (!HdArtworkSaver.isStorageExportAllowed(context)) {
                Toast.makeText(
                    context,
                    "已关闭「存储读写与相册导出」权限，请先在「设置 -> 权限管理」中开启后再保存${category.label}",
                    Toast.LENGTH_LONG
                ).show()
            } else if (!hasGalleryWritePermission(context)) {
                runCatching {
                    storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }.onFailure {
                    Toast.makeText(context, "请在系统设置中授予存储写入权限后再试", Toast.LENGTH_SHORT).show()
                }
            } else {
                performSaveAction()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xEB070A12),
                            Color(0xF50B101C),
                            Color(0xFA06080E)
                        )
                    )
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .systemBarsPadding()
        ) {
            val isLandscape = maxWidth > maxHeight
            val previewSide = if (isLandscape) {
                (maxHeight * 0.72f).coerceIn(220.dp, 480.dp)
            } else {
                (maxWidth * 0.84f).coerceIn(240.dp, 460.dp)
            }

            // 顶部关闭按钮（纯图标）
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 20.dp)
                    .size(42.dp)
                    .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭预览",
                        tint = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            // 中央高清封面 / 歌手头像主体（支持双指缩放与双击放大还原）
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val cardShape = if (category == ArtworkDownloadCategory.ARTIST_AVATAR) {
                    RoundedCornerShape(36.dp)
                } else {
                    RoundedCornerShape(26.dp)
                }

                Surface(
                    shape = cardShape,
                    color = Color(0xFF141B29),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(previewSide)
                        .graphicsLayer {
                            scaleX = animatedScale
                            scaleY = animatedScale
                            translationX = panOffsetX
                            translationY = panOffsetY
                        }
                        .conceptSoftPopupShadow(
                            cornerRadius = if (category == ArtworkDownloadCategory.ARTIST_AVATAR) 36.dp else 26.dp,
                            isDark = true,
                            ambientAlphaMultiplier = 1.0f
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.16f), cardShape)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panOffsetX = 0f
                                        panOffsetY = 0f
                                    } else {
                                        zoomScale = 2.0f
                                    }
                                },
                                onTap = { /* 阻止点击封面本体时误触背景关闭 */ }
                            )
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (zoomScale * zoom).coerceIn(1f, 3.2f)
                                zoomScale = newScale
                                if (newScale > 1.02f) {
                                    val maxOffset = (newScale - 1f) * 280f
                                    panOffsetX = (panOffsetX + pan.x).coerceIn(-maxOffset, maxOffset)
                                    panOffsetY = (panOffsetY + pan.y).coerceIn(-maxOffset, maxOffset)
                                } else {
                                    panOffsetX = 0f
                                    panOffsetY = 0f
                                }
                            }
                        }
                ) {
                    if (hasVisualCover) {
                        val imageData: Any = managedLocalFile ?: resolvedCoverUrl.ifBlank { artworkUrl }
                        val hdImageRequest = remember(imageData, context) {
                            ImageRequest.Builder(context)
                                .data(imageData)
                                .size(2048, 2048)
                                .crossfade(200)
                                .build()
                        }
                        AsyncImage(
                            model = hdImageRequest,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(cardShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        colors = placeholderGradientColors ?: listOf(accentColor, Color(0xFF1B3A6B))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = placeholderIcon ?: Icons.Rounded.PhotoCamera,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(72.dp)
                            )
                        }
                    }
                }

                if (!iconOnlySaveButton && title.isNotBlank()) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        ),
                        color = Color.White.copy(alpha = 0.95f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    if (subtitle.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.68f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // 底部保存操作区
            if (iconOnlySaveButton) {
                // 播放页长按黑胶/方形封面：严格仅展示一个下载保存图标按钮（不含任何文字说明）
                Surface(
                    onClick = triggerSaveAction,
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.90f),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 28.dp, end = 28.dp)
                        .size(54.dp)
                        .conceptSoftPopupShadow(
                            cornerRadius = 27.dp,
                            isDark = true,
                            ambientAlphaMultiplier = 0.85f
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(25.dp)
                            )
                        }
                    }
                }
            } else if (canChangeCover && onChangeCoverClick != null) {
                // 「我喜欢」与自建歌单封面预览：底部居中提供「下载封面」与「更改封面」，已自定义时附带「恢复默认封面」轻量胶囊
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 26.dp, start = 20.dp, end = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (hasCustomCover && onResetCustomCoverClick != null) {
                        Surface(
                            onClick = { if (!isUpdatingCover) onResetCustomCoverClick() },
                            enabled = !isUpdatingCover && !isSaving,
                            shape = RoundedCornerShape(999.dp),
                            color = Color.White.copy(alpha = 0.11f),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RestartAlt,
                                    contentDescription = "恢复默认封面",
                                    tint = Color.White.copy(alpha = 0.86f),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "恢复默认封面（自动同步最新歌曲）",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.5.sp
                                    ),
                                    color = Color.White.copy(alpha = 0.88f)
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (hasVisualCover) {
                            Surface(
                                onClick = triggerSaveAction,
                                enabled = !isSaving && !isUpdatingCover,
                                shape = RoundedCornerShape(999.dp),
                                color = Color.White.copy(alpha = 0.14f),
                                shadowElevation = 0.dp,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    if (isSaving) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = "下载${category.label}",
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Text(
                                        text = if (isSaving) "保存中..." else "下载封面",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp
                                        ),
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = { if (!isUpdatingCover) onChangeCoverClick() },
                            enabled = !isUpdatingCover,
                            shape = RoundedCornerShape(999.dp),
                            color = accentColor.copy(alpha = 0.92f),
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .height(48.dp)
                                .conceptSoftPopupShadow(
                                    cornerRadius = 24.dp,
                                    isDark = true,
                                    ambientAlphaMultiplier = 0.82f
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 22.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                if (isUpdatingCover) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(17.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.PhotoCamera,
                                        contentDescription = "更改${category.label}",
                                        tint = Color.White,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Text(
                                    text = if (isUpdatingCover) "正在同步..." else "更改封面",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    ),
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            } else {
                // 专辑详情 / 外部歌单 / 歌手主页点击封面或头像预览：底部居中保存按钮
                Surface(
                    onClick = triggerSaveAction,
                    shape = RoundedCornerShape(999.dp),
                    color = accentColor.copy(alpha = 0.88f),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 28.dp)
                        .height(48.dp)
                        .conceptSoftPopupShadow(
                            cornerRadius = 24.dp,
                            isDark = true,
                            ambientAlphaMultiplier = 0.82f
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "保存${category.label}",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = if (isSaving) "正在保存..." else "保存高清${category.label}",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            ),
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}
