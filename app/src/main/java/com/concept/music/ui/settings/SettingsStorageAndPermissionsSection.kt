package com.concept.music.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.data.model.AudioQuality
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionState
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioCacheLimit
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.DetailedCacheStats
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.MusicDownloadManager
import com.concept.music.service.DownloadTaskStatus
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 存储与缓存二级页面完整内容：
 * 1. 总空间占用与多维构成比例条
 * 2. 流媒体音频缓存上限档位调节（512MB ~ 10GB）
 * 3. 四大实际缓存分类明细（音频流、封面/评论图片、歌单SWR快照、KRC歌词与WebView临时缓存）及各自独立清理按钮
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StorageAndCacheSectionContent(
    context: Context,
    totalBytes: Long,
    stats: DetailedCacheStats,
    cacheLimit: AudioCacheLimit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(
            title = "存储与缓存总览",
            icon = Icons.Rounded.Storage
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "当前总缓存占用",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = "包含在线音频流、封面图片、歌单秒开快照与歌词缓存",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = AudioCacheManager.formatSize(totalBytes),
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = VipGold,
                        fontWeight = FontWeight.ExtraBold
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 四色分项缓存构成比例条
            val denom = totalBytes.coerceAtLeast(1L).toFloat()
            val audioFrac = (stats.audioBytes / denom).coerceIn(0f, 1f)
            val imgFrac = (stats.totalImageBytes / denom).coerceIn(0f, 1f)
            val swrFrac = (stats.swrMetadataBytes / denom).coerceIn(0f, 1f)
            val otherFrac = (stats.otherTempBytes / denom).coerceIn(0f, 1f)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (totalBytes > 0L) {
                    if (audioFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(audioFrac.coerceAtLeast(0.02f))
                                .fillMaxHeight()
                                .background(ConceptAmberAccent)
                        )
                    }
                    if (imgFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(imgFrac.coerceAtLeast(0.02f))
                                .fillMaxHeight()
                                .background(ConceptPrimary)
                        )
                    }
                    if (swrFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(swrFrac.coerceAtLeast(0.02f))
                                .fillMaxHeight()
                                .background(ConceptMintAccent)
                        )
                    }
                    if (otherFrac > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(otherFrac.coerceAtLeast(0.02f))
                                .fillMaxHeight()
                                .background(ConceptVioletAccent)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CacheLegendDot("音频 ${AudioCacheManager.formatSize(stats.audioBytes)}", ConceptAmberAccent)
                CacheLegendDot("图片 ${AudioCacheManager.formatSize(stats.totalImageBytes)}", ConceptPrimary)
                CacheLegendDot("歌单快照 ${AudioCacheManager.formatSize(stats.swrMetadataBytes)}", ConceptMintAccent)
                CacheLegendDot("歌词/临时 ${AudioCacheManager.formatSize(stats.otherTempBytes)}", ConceptVioletAccent)
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "流媒体音频缓存容量上限",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = "${AudioCacheManager.formatSize(stats.audioBytes)} / ${cacheLimit.label}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = ConceptAmberAccent,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "超出设定上限时，播放器将按 LRU（最久未播放）策略自动淘汰旧音频缓存",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioCacheLimit.entries.forEach { limitOption ->
                    ConceptBorderlessChoicePill(
                        selected = cacheLimit == limitOption,
                        label = limitOption.label,
                        accentColor = ConceptAmberAccent,
                        onClick = {
                            AudioCacheManager.setCacheLimit(context, limitOption)
                            Toast.makeText(context, "音频缓存上限已设为 ${limitOption.label}", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                var cacheRefreshSpin by remember { mutableIntStateOf(0) }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ConceptPrimary.copy(alpha = 0.14f),
                    modifier = Modifier
                        .height(38.dp)
                        .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                            cacheRefreshSpin += 1
                            AudioCacheManager.refreshCacheSize(context)
                            Toast.makeText(context, "已刷新各项缓存统计", Toast.LENGTH_SHORT).show()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ConceptFluidRefreshIcon(
                            tint = ConceptPrimary,
                            spinTrigger = cacheRefreshSpin,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("刷新统计", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ConceptPrimary)
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    onClick = {
                        AudioCacheManager.clearCache(context) {
                            Toast.makeText(context, "已清理全部缓存数据", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ConceptPrimary,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("一键清理全部", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        SettingsSectionCard(
            title = "分项缓存明细与独立管理",
            icon = Icons.Rounded.PieChart
        ) {
            CacheCategoryDetailRow(
                title = "流媒体音频缓存",
                badgeText = "共 ${stats.audioTrackCount} 首音频片段",
                sizeText = AudioCacheManager.formatSize(stats.audioBytes),
                description = "在线播放时自动保存的 Hi-Res / SQ 无损与高品音频数据块，再次播放同一歌曲时免缓冲且不消耗流量。",
                accentColor = ConceptAmberAccent,
                icon = Icons.Rounded.LibraryMusic,
                actionLabel = "清理音频",
                onClearClick = {
                    AudioCacheManager.clearAudioCacheOnly(context) {
                        Toast.makeText(context, "已清理流媒体音频缓存", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            CacheCategoryDetailRow(
                title = "封面与评论图片缓存",
                badgeText = "磁盘 ${AudioCacheManager.formatSize(stats.imageDiskBytes)} · 内存 ${AudioCacheManager.formatSize(stats.imageMemoryBytes)}",
                sizeText = AudioCacheManager.formatSize(stats.totalImageBytes),
                description = "包含专辑高清封面、歌词海报底图、歌手写真、歌单封面及评论区配图缓存。",
                accentColor = ConceptPrimary,
                icon = Icons.Rounded.Image,
                actionLabel = "清理图片",
                onClearClick = {
                    AudioCacheManager.clearImageCacheOnly(context) {
                        Toast.makeText(context, "已清理封面与评论图片缓存", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            CacheCategoryDetailRow(
                title = "歌单与发现页本地快照",
                badgeText = "${stats.swrSnapshotCount} 份歌单离线快照",
                sizeText = AudioCacheManager.formatSize(stats.swrMetadataBytes),
                description = "每日推荐、私人 FM、新歌速递、排行榜及个人收藏歌单的启动加速缓存，清理后联网会自动重新同步，不影响云端歌单。",
                accentColor = ConceptMintAccent,
                icon = Icons.Rounded.FlashOn,
                actionLabel = "清理快照",
                onClearClick = {
                    AudioCacheManager.clearSwrMetadataCacheOnly(context) {
                        Toast.makeText(context, "已清理歌单与发现页本地快照", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            CacheCategoryDetailRow(
                title = "逐字歌词与音源直链缓存",
                badgeText = "歌词 ${stats.lyricMemoryCount} 首 · 音源元数据 ${stats.runtimeMetaCount} 条",
                sizeText = AudioCacheManager.formatSize(stats.otherTempBytes),
                description = "包含已解析的 KRC 逐字双语歌词、临时音源链接、专辑发行信息及安全验证临时文件。",
                accentColor = ConceptVioletAccent,
                icon = Icons.Rounded.Lyrics,
                actionLabel = "清理临时",
                onClearClick = {
                    AudioCacheManager.clearLyricAndTempCacheOnly(context) {
                        Toast.makeText(context, "已清理歌词、音源直链与临时缓存", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}

@Composable
private fun CacheLegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun CacheCategoryDetailRow(
    title: String,
    badgeText: String,
    sizeText: String,
    description: String,
    accentColor: Color,
    icon: ImageVector,
    actionLabel: String,
    onClearClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = sizeText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = accentColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            ConceptTonalActionButton(
                text = actionLabel,
                icon = Icons.Rounded.CleaningServices,
                accentColor = accentColor,
                onClick = onClearClick
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.5.sp,
            lineHeight = 16.5.sp
        )
    }
}

/**
 * 权限管理二级页面（大气、高可读性的权限公开透明说明与自主开关中心）：
 * 1. 顶部全景概览横幅：直观呈现已开启权限数量、最小化隐私承诺及「系统权限设置 / 一键全部开启」快捷入口；
 * 2. 7 大核心权限独立卡片：清晰公开每项权限的 Android 系统标识、获取用途、隐私保护承诺，以及关闭后的具体功能影响；
 * 3. 独立自主开关：用户可随时开启或关闭任意一项权限，关闭后立即拦截或停用对应功能。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PermissionsSectionContent(
    context: Context,
    permissionState: AppPermissionState,
    refreshTick: Int,
    onTogglePermission: (AppPermissionType, Boolean) -> Unit,
    onEnableAll: () -> Unit
) {
    val enabledCount = permissionState.enabledCount
    val totalCount = permissionState.totalCount
    val restrictedCount = (totalCount - enabledCount).coerceAtLeast(0)
    val coreDisabledCount = AppPermissionType.entries
        .count { it != AppPermissionType.MUSIC_DOWNLOAD && !permissionState.isEnabled(it) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 1. 顶部大气概览 Hero 卡片
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = conceptFloatingCardColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    ConceptMintAccent.copy(alpha = 0.16f),
                                    ConceptPrimary.copy(alpha = 0.06f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(15.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(ConceptMintAccent, ConceptPrimary)
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column {
                                    Text(
                                        text = "应用权限公开与自主管控",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 17.5.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = if (restrictedCount == 0) {
                                            "当前已启用全部 $totalCount 项权限 · 所有功能正常可用"
                                        } else {
                                            "已启用 $enabledCount / $totalCount 项 · 已自主关闭 $restrictedCount 项权限"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (restrictedCount == 0) ConceptMintAccent else ConceptAmberAccent
                                    )
                                }
                            }
                        }

                        Text(
                            text = "微风音乐遵循「最小化按需获取」与「纯端侧透明直连」原则。下方完整公开项目中声明与使用的每项权限用途，您可随时自主开关；关闭某项权限后，对应功能将立即停用，不影响其他无关模块正常运行。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "零私服纯端侧直连",
                                "用途透明公开",
                                "支持独立自主关停",
                                "绝不读取私人相册与通讯录"
                            ).forEach { badge ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ConceptMintAccent.copy(alpha = 0.12f)
                                ) {
                                    Text(
                                        text = badge,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ConceptMintAccent,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ConceptTonalActionButton(
                                text = "系统应用权限页",
                                icon = Icons.Rounded.SettingsApplications,
                                accentColor = ConceptPrimary,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp),
                                onClick = { AppPermissionManager.openAppDetailsSettings(context) }
                            )

                            if (coreDisabledCount > 0) {
                                Button(
                                    onClick = onEnableAll,
                                    shape = RoundedCornerShape(13.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ConceptMintAccent,
                                        contentColor = Color(0xFF061310)
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DoneAll,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "恢复默认权限",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. 逐项权限公开说明与独立开关卡片（平板端自动隐藏手机专属车载蓝牙项，保持大屏界面纯净）
        var localPermRefreshTick by remember { mutableIntStateOf(0) }
        var showKeepAliveGuidance by remember { mutableStateOf(false) }
        val permNotifLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->
            localPermRefreshTick += 1
            if (granted) {
                com.concept.music.service.PlaybackService.refreshMediaNotificationCustomLayout()
                Toast.makeText(context, "已授予系统通知权限", Toast.LENGTH_SHORT).show()
            } else {
                com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
            }
        }
        val visiblePermissionTypes = remember {
            AppPermissionType.entries.filter { perm ->
                !(BuildConfig.IS_TABLET_FLAVOR && perm == AppPermissionType.BLUETOOTH_CAR_INTERCONNECT)
            }
        }
        visiblePermissionTypes.forEach { permType ->
            val isEnabled = permissionState.isEnabled(permType)
            val systemGrant = remember(permType, refreshTick, localPermRefreshTick, isEnabled) {
                AppPermissionManager.querySystemGrantStatus(context, permType)
            }
            PermissionDisclosureCard(
                type = permType,
                enabled = isEnabled,
                systemGrant = systemGrant,
                onCheckedChange = { onTogglePermission(permType, it) },
                onOpenSystemSetting = {
                    when (permType) {
                        AppPermissionType.NOTIFICATION_MEDIA -> {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !com.concept.music.service.BackgroundKeepAliveAdapter.hasPostNotificationsPermission(context)
                            ) {
                                runCatching {
                                    permNotifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                }.onFailure {
                                    com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                                }
                            } else {
                                com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                            }
                        }
                        AppPermissionType.BACKGROUND_GUARDIAN -> {
                            showKeepAliveGuidance = true
                        }
                        else -> AppPermissionManager.openSystemPermissionSetting(context, permType)
                    }
                }
            )
        }

        if (showKeepAliveGuidance) {
            val diag = remember(refreshTick, localPermRefreshTick, permissionState) {
                com.concept.music.service.BackgroundKeepAliveAdapter.diagnose(context)
            }
            BackgroundKeepAliveGuidanceDialog(
                diagnostics = diag,
                onRequestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        runCatching {
                            permNotifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }.onFailure {
                            com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                        }
                    } else {
                        com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                    }
                },
                onOpenNotificationSettings = {
                    com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                },
                onRequestBatteryWhitelist = {
                    com.concept.music.service.BackgroundKeepAliveAdapter.requestIgnoreBatteryOptimizations(context)
                },
                onOpenOemBatterySettings = { rom ->
                    com.concept.music.service.BackgroundKeepAliveAdapter.openOemBatteryStrategySettings(context, rom)
                },
                onOpenOemAutoStartSettings = { rom ->
                    com.concept.music.service.BackgroundKeepAliveAdapter.openOemAutoStartSettings(context, rom)
                },
                onOpenAppDetails = {
                    com.concept.music.service.BackgroundKeepAliveAdapter.openAppDetailsSettings(context)
                },
                onDismiss = { showKeepAliveGuidance = false }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionDisclosureCard(
    type: AppPermissionType,
    enabled: Boolean,
    systemGrant: com.concept.music.service.SystemPermissionGrantStatus,
    onCheckedChange: (Boolean) -> Unit,
    onOpenSystemSetting: () -> Unit
) {
    val (icon, accentColor) = when (type) {
        AppPermissionType.NETWORK_ACCESS -> Icons.Rounded.Public to ConceptPrimary
        AppPermissionType.NOTIFICATION_MEDIA -> Icons.Rounded.NotificationsActive to ConceptCyanAccent
        AppPermissionType.SYSTEM_OVERLAY -> Icons.Rounded.PictureInPictureAlt to ConceptVioletAccent
        AppPermissionType.STORAGE_EXPORT -> Icons.Rounded.PhotoLibrary to ConceptAmberAccent
        AppPermissionType.LOCAL_AUDIO_IMPORT -> Icons.Rounded.LibraryMusic to ConceptCyanAccent
        AppPermissionType.MUSIC_DOWNLOAD -> Icons.Rounded.Download to ConceptCyanAccent
        AppPermissionType.BACKGROUND_GUARDIAN -> Icons.Rounded.BatteryChargingFull to ConceptMintAccent
        AppPermissionType.MOTION_ORIENTATION -> Icons.Rounded.ScreenRotation to ConceptCoralAccent
        AppPermissionType.AUDIO_HARDWARE -> Icons.Rounded.Headphones to ConceptRoseAccent
        AppPermissionType.CLIPBOARD_ACCESS -> Icons.Rounded.ContentPaste to ConceptPrimary
        AppPermissionType.BLUETOOTH_CAR_INTERCONNECT -> Icons.Rounded.DirectionsCar to ConceptCyanAccent
    }
    var detailsExpanded by rememberSaveable(type.name) { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (detailsExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 260, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "permChevronRotation"
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = conceptFloatingCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(
                shape = RoundedCornerShape(22.dp),
                onClick = { detailsExpanded = !detailsExpanded }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 15.dp)

        ) {
            // 1. 卡片头部：色阶图标 + 权限标题 + 状态胶囊 + 独立开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(
                                if (enabled) accentColor.copy(alpha = 0.15f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = type.title,
                            tint = if (enabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = type.title,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = accentColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = type.badge,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (enabled && systemGrant.isSystemGranted) {
                                    ConceptMintAccent.copy(alpha = 0.14f)
                                } else {
                                    ConceptAmberAccent.copy(alpha = 0.15f)
                                }
                            ) {
                                Text(
                                    text = if (!enabled) "应用内已关闭" else systemGrant.statusLabel,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (enabled && systemGrant.isSystemGranted) {
                                        ConceptMintAccent
                                    } else {
                                        ConceptAmberAccent
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                Switch(
                    checked = enabled,
                    onCheckedChange = onCheckedChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = accentColor
                    )
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            // 2. 一句话精简摘要（或关闭时的停用提示）+ 右侧展开详情/系统设置无框胶囊
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (enabled) type.purposeDescription else "已停用：${type.disabledImpactDescription}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else ConceptAmberAccent,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (systemGrant.actionButtonLabel != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = accentColor.copy(alpha = 0.13f),
                            modifier = Modifier.softCardClickable(
                                shape = RoundedCornerShape(8.dp),
                                onClick = onOpenSystemSetting
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = systemGrant.actionButtonLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(8.dp),
                            onClick = { detailsExpanded = !detailsExpanded }
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (detailsExpanded) "收起" else "详情",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = chevronRotation }
                            )
                        }
                    }
                }
            }

            // 3. 按需展开的技术标识、完整隐私承诺与关闭影响详情（避免默认满屏堆砌长文）
            AnimatedVisibility(
                visible = detailsExpanded,
                enter = expandVertically(expandFrom = Alignment.Top, clip = true, animationSpec = tween(durationMillis = 280, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))) + fadeIn(animationSpec = tween(durationMillis = 220, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))),
                exit = shrinkVertically(shrinkTowards = Alignment.Top, clip = true, animationSpec = tween(durationMillis = 240, easing = CubicBezierEasing(0.32f, 0f, 0.67f, 0f))) + fadeOut(animationSpec = tween(durationMillis = 180))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = type.manifestPermissionName,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.52f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "功能用途：${type.purposeDescription}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 17.5.sp
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                            )
                            Text(
                                text = "隐私与数据边界：${type.privacyCommitment}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 17.5.sp
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                            )
                            Text(
                                text = "关闭影响：${type.disabledImpactDescription}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else ConceptAmberAccent,
                                fontSize = 12.sp,
                                lineHeight = 17.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
