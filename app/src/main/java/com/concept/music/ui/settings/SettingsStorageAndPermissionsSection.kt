package com.concept.music.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionState
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioCacheLimit
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.DetailedCacheStats
import com.concept.music.ui.theme.*

/**
 * 存储与缓存二级页面完整内容：
 * 1. 总空间占用与多维构成比例条
 * 2. 听歌音频缓存上限档位调节（512MB ~ 10GB）
 * 3. 四大实际缓存分类明细（音频、封面/评论图片、页面秒开缓存、歌词与临时数据）及各自独立清理按钮
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StorageAndCacheSectionContent(
    context: Context,
    totalBytes: Long,
    stats: DetailedCacheStats,
    cacheLimit: AudioCacheLimit
) {
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(
            title = if (isEn) "Storage & Cache" else "存储与缓存总览",
            icon = Icons.Rounded.Storage
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEn) "Total Cache" else "当前总缓存占用",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    if (!isEn) {
                        Text(
                            text = "包含已听歌曲缓存、专辑封面图、页面秒开缓存与歌词数据",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = AudioCacheManager.formatSize(totalBytes),
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = VipGold,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    maxLines = 1,
                    softWrap = false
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
                CacheLegendDot(
                    if (isEn) "Audio ${AudioCacheManager.formatSize(stats.audioBytes)}" else "音频 ${AudioCacheManager.formatSize(stats.audioBytes)}",
                    ConceptAmberAccent
                )
                CacheLegendDot(
                    if (isEn) "Images ${AudioCacheManager.formatSize(stats.totalImageBytes)}" else "图片 ${AudioCacheManager.formatSize(stats.totalImageBytes)}",
                    ConceptPrimary
                )
                CacheLegendDot(
                    if (isEn) "Pages ${AudioCacheManager.formatSize(stats.swrMetadataBytes)}" else "页面缓存 ${AudioCacheManager.formatSize(stats.swrMetadataBytes)}",
                    ConceptMintAccent
                )
                CacheLegendDot(
                    if (isEn) "Temp ${AudioCacheManager.formatSize(stats.otherTempBytes)}" else "歌词/临时 ${AudioCacheManager.formatSize(stats.otherTempBytes)}",
                    ConceptVioletAccent
                )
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
                    text = if (isEn) "Audio Cache Limit" else "听歌缓存空间上限",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${AudioCacheManager.formatSize(stats.audioBytes)} / ${cacheLimit.label}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = ConceptAmberAccent,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
            if (!isEn) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "超出上限后自动清理最久未听缓存，避免占满手机空间",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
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
                            Toast.makeText(context, "听歌缓存上限已设为 ${limitOption.label}", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var cacheRefreshSpin by remember { mutableIntStateOf(0) }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ConceptPrimary.copy(alpha = 0.14f),
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                            cacheRefreshSpin += 1
                            AudioCacheManager.refreshCacheSize(context, force = true)
                            Toast.makeText(context, "已刷新各项缓存统计", Toast.LENGTH_SHORT).show()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ConceptFluidRefreshIcon(
                            tint = ConceptPrimary,
                            spinTrigger = cacheRefreshSpin,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isEn) "Refresh" else "刷新统计",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = ConceptPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ConceptPrimary,
                    contentColor = Color.White,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                            AudioCacheManager.clearCache(context) {
                                Toast.makeText(context, if (isEn) "All cache cleared" else "已清理全部缓存数据", Toast.LENGTH_SHORT).show()
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (isEn) "Clear All" else "一键清理全部",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        SettingsSectionCard(
            title = if (isEn) "Cache Details" else "分项缓存明细与独立管理",
            icon = Icons.Rounded.PieChart
        ) {
            CacheCategoryDetailRow(
                title = if (isEn) "Audio Cache" else "听歌音频缓存",
                badgeText = if (isEn) "${stats.audioTrackCount} tracks" else "共 ${stats.audioTrackCount} 首歌曲缓存",
                sizeText = AudioCacheManager.formatSize(stats.audioBytes),
                description = if (isEn) "" else "在线听歌时自动保存的音频文件，再次播放同一首歌时无需重新加载，也不再消耗流量。",
                accentColor = ConceptAmberAccent,
                icon = Icons.Rounded.LibraryMusic,
                actionLabel = if (isEn) "Clear" else "清理音频",
                onClearClick = {
                    AudioCacheManager.clearAudioCacheOnly(context) {
                        Toast.makeText(context, if (isEn) "Audio cache cleared" else "已清理听歌音频缓存", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            CacheCategoryDetailRow(
                title = if (isEn) "Image Cache" else "封面与评论图片缓存",
                badgeText = if (isEn) "Disk ${AudioCacheManager.formatSize(stats.imageDiskBytes)}" else "本地 ${AudioCacheManager.formatSize(stats.imageDiskBytes)} · 运行内存 ${AudioCacheManager.formatSize(stats.imageMemoryBytes)}",
                sizeText = AudioCacheManager.formatSize(stats.totalImageBytes),
                description = if (isEn) "" else "包含专辑高清封面、歌词海报底图、歌手写真、歌单封面及评论区配图缓存。",
                accentColor = ConceptPrimary,
                icon = Icons.Rounded.Image,
                actionLabel = if (isEn) "Clear" else "清理图片",
                onClearClick = {
                    AudioCacheManager.clearImageCacheOnly(context) {
                        Toast.makeText(context, if (isEn) "Image cache cleared" else "已清理封面与评论图片缓存", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            CacheCategoryDetailRow(
                title = if (isEn) "Page Cache" else "页面秒开缓存",
                badgeText = if (isEn) "${stats.swrSnapshotCount} snapshots" else "已缓存 ${stats.swrSnapshotCount} 份歌单与首页数据",
                sizeText = AudioCacheManager.formatSize(stats.swrMetadataBytes),
                description = if (isEn) "" else "用于加快首页、每日推荐、猜你喜欢、排行榜与个人歌单的打开速度；清理后联网会自动重新获取，不影响云端歌单。",
                accentColor = ConceptMintAccent,
                icon = Icons.Rounded.FlashOn,
                actionLabel = if (isEn) "Clear" else "清理页面",
                onClearClick = {
                    AudioCacheManager.clearSwrMetadataCacheOnly(context) {
                        Toast.makeText(context, if (isEn) "Page cache cleared" else "已清理页面秒开缓存", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            CacheCategoryDetailRow(
                title = if (isEn) "Lyrics & Temp Cache" else "歌词与临时数据缓存",
                badgeText = if (isEn) "${stats.lyricMemoryCount} lyrics" else "歌词 ${stats.lyricMemoryCount} 首 · 歌曲信息 ${stats.runtimeMetaCount} 条",
                sizeText = AudioCacheManager.formatSize(stats.otherTempBytes),
                description = if (isEn) "" else "包含已加载的逐字同步与双语歌词、临时播放地址、专辑信息和验证临时文件。",
                accentColor = ConceptVioletAccent,
                icon = Icons.Rounded.Lyrics,
                actionLabel = if (isEn) "Clear" else "清理临时",
                onClearClick = {
                    AudioCacheManager.clearLyricAndTempCacheOnly(context) {
                        Toast.makeText(context, if (isEn) "Temp cache cleared" else "已清理歌词与临时数据缓存", Toast.LENGTH_SHORT).show()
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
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
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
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

        if (description.isNotBlank()) {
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
    val visiblePermissionTypes = remember { AppPermissionManager.visiblePermissions() }
    val enabledCount = permissionState.enabledCount
    val totalCount = permissionState.totalCount
    val coreDisabledCount = permissionState.coreDisabledCount
    val isDownloadPermissionVisible = remember(visiblePermissionTypes) {
        AppPermissionType.MUSIC_DOWNLOAD in visiblePermissionTypes
    }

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
                                        text = when {
                                            coreDisabledCount == 0 && (!isDownloadPermissionVisible || permissionState.musicDownloadEnabled) ->
                                                "全部 $totalCount 项权限均已开启"
                                            coreDisabledCount == 0 ->
                                                "核心功能权限已就绪 · 音乐下载默认关闭"
                                            else ->
                                                "已开启 $enabledCount / $totalCount 项 · 已关闭 $coreDisabledCount 项核心权限"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (coreDisabledCount == 0) ConceptMintAccent else ConceptAmberAccent
                                    )
                                }
                            }
                        }

                        Text(
                            text = "微风音乐仅在需要时申请对应权限，所有请求均直接连接官方服务，不经过任何第三方中转。点击下方卡片可展开说明，您可随时自由开关各项功能。",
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
                                "直连官方无中转",
                                "用途透明公开",
                                "各项随时可关",
                                "不读取私人相册与通讯录"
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
                                    .heightIn(min = 40.dp),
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
                                        .heightIn(min = 40.dp)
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

        // 2. 逐项权限公开说明与独立开关卡片（批量在后台 IO 异步查询系统权限状态，彻底消除进页首帧主线程同步 Binder IPC 卡顿）
        var systemGrantMap by remember {
            mutableStateOf<Map<AppPermissionType, com.concept.music.service.SystemPermissionGrantStatus>>(emptyMap())
        }
        LaunchedEffect(context, refreshTick, permissionState) {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                visiblePermissionTypes.associateWith { permType ->
                    AppPermissionManager.querySystemGrantStatus(context, permType)
                }
            }
            systemGrantMap = loaded
        }
        val fallbackGrant = remember {
            com.concept.music.service.SystemPermissionGrantStatus(
                statusLabel = "检测中",
                isSystemGranted = true
            )
        }
        visiblePermissionTypes.forEach { permType ->
            val isEnabled = permissionState.isEnabled(permType)
            val systemGrant = systemGrantMap[permType] ?: fallbackGrant
            PermissionDisclosureCard(
                type = permType,
                enabled = isEnabled,
                systemGrant = systemGrant,
                onCheckedChange = { onTogglePermission(permType, it) },
                onOpenSystemSetting = { AppPermissionManager.openSystemPermissionSetting(context, permType) }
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
        AppPermissionType.MICROPHONE_RECOGNITION -> Icons.Rounded.GraphicEq to ConceptCyanAccent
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
                    text = if (enabled) {
                        type.purposeDescription
                    } else if (type == AppPermissionType.MUSIC_DOWNLOAD) {
                        "当前已隐藏：打开上方开关后，设置首页将显示「下载」入口并开放歌曲下载"
                    } else {
                        "已停用：${type.disabledImpactDescription}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else ConceptAmberAccent,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    maxLines = 2,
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
                                    color = accentColor,
                                    maxLines = 1,
                                    softWrap = false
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
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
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
