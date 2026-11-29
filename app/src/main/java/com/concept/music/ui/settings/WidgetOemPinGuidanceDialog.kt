package com.concept.music.ui.settings

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.widget.BreezeWidgetArtPipeline
import com.concept.music.widget.BreezeWidgetConfig
import com.concept.music.widget.BreezeWidgetControlIcon
import com.concept.music.widget.BreezeWidgetManager
import com.concept.music.widget.BreezeWidgetPalette
import com.concept.music.widget.BreezeWidgetPinAdapter
import com.concept.music.widget.BreezeWidgetPlaybackSnapshot
import com.concept.music.widget.BreezeWidgetPrefs
import com.concept.music.widget.BreezeWidgetRenderer
import com.concept.music.widget.BreezeWidgetSizeClass
import com.concept.music.widget.BreezeWidgetStyle
import com.concept.music.widget.BreezeWidgetThemeMode
import com.concept.music.widget.OemWidgetPinGuidance
import com.concept.music.widget.WidgetHostRom
import com.concept.music.widget.WidgetLoadedArtwork
import com.concept.music.widget.WidgetPinAttemptResult
import com.concept.music.widget.WidgetPinAttemptStatus
import com.concept.music.widget.WidgetPinStrategy
import com.concept.music.widget.resolveBreezeWidgetPalette
import com.concept.music.widget.resolveWidgetBackgroundSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val GUIDANCE_ROM_TABS = listOf(
    WidgetHostRom.COLOR_OS to "ColorOS",
    WidgetHostRom.HYPER_OS_MIUI to "澎湃OS",
    WidgetHostRom.ORIGIN_OS to "OriginOS",
    WidgetHostRom.HARMONY_EMUI to "鸿蒙/荣耀",
    WidgetHostRom.ONE_UI to "One UI",
    WidgetHostRom.AOSP_OTHER to "原生桌面"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OemWidgetPinGuidanceDialog(
    initialGuidance: OemWidgetPinGuidance,
    detectedRom: WidgetHostRom,
    targetSize: BreezeWidgetSizeClass,
    currentStyle: BreezeWidgetStyle,
    lastAttempt: WidgetPinAttemptResult?,
    onOpenPermissionSettings: (WidgetHostRom) -> Unit,
    onRetryPin: () -> Unit,
    onGoHomeDesktop: (OemWidgetPinGuidance) -> Unit,
    onDismiss: () -> Unit
) {
    var viewingRom by remember(initialGuidance.rom) { mutableStateOf(initialGuidance.rom) }
    val guidance = remember(viewingRom, targetSize) {
        if (viewingRom == initialGuidance.rom) {
            initialGuidance
        } else {
            BreezeWidgetPinAdapter.buildOemPinGuidance(viewingRom, targetSize)
        }
    }
    val scrollState = rememberScrollState()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = guidance.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = CircleShape,
                    color = ConceptPrimary.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "目标卡片：微风音乐 · ${targetSize.gridSpec} ${targetSize.label}（${currentStyle.label}）",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ConceptPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    // 全厂商指引快捷切换胶囊（默认锁定本机 ROM，也支持预览其他系统放置步骤）
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GUIDANCE_ROM_TABS.forEach { (romOption, shortLabel) ->
                            val isMatchCurrent = when (romOption) {
                                WidgetHostRom.HARMONY_EMUI -> viewingRom == WidgetHostRom.HARMONY_EMUI || viewingRom == WidgetHostRom.MAGIC_OS
                                WidgetHostRom.AOSP_OTHER -> viewingRom == WidgetHostRom.AOSP_OTHER || viewingRom == WidgetHostRom.FLYME
                                else -> viewingRom == romOption
                            }
                            val isDetected = when (romOption) {
                                WidgetHostRom.HARMONY_EMUI -> detectedRom == WidgetHostRom.HARMONY_EMUI || detectedRom == WidgetHostRom.MAGIC_OS
                                WidgetHostRom.AOSP_OTHER -> detectedRom == WidgetHostRom.AOSP_OTHER || detectedRom == WidgetHostRom.FLYME
                                else -> detectedRom == romOption
                            }
                            Surface(
                                shape = CircleShape,
                                color = if (isMatchCurrent) {
                                    ConceptPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                                },
                                modifier = Modifier.softClickable(
                                    pressScale = 0.94f,
                                    onClick = { viewingRom = romOption }
                                )
                            ) {
                                Text(
                                    text = if (isDetected) "$shortLabel·本机" else shortLabel,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (isMatchCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isMatchCurrent) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = guidance.subtitle,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 分步编号视觉时间线
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                text = "手动放置步骤",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            guidance.manualSteps.forEachIndexed { index, step ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (index == guidance.manualSteps.lastIndex) {
                                            ConceptVioletAccent.copy(alpha = 0.18f)
                                        } else {
                                            ConceptPrimary.copy(alpha = 0.16f)
                                        },
                                        modifier = Modifier
                                            .padding(top = 1.dp)
                                            .size(19.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "${index + 1}",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (index == guidance.manualSteps.lastIndex) ConceptVioletAccent else ConceptPrimary
                                            )
                                        }
                                    }
                                    Text(
                                        text = step,
                                        fontSize = 12.sp,
                                        lineHeight = 16.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ConceptPrimary.copy(alpha = 0.09f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = ConceptPrimary,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(15.dp)
                            )
                            Text(
                                text = guidance.permissionTip,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    if (viewingRom == detectedRom) {
                        lastAttempt?.let { attempt ->
                            val pkgLabel = attempt.launcherPackage.ifBlank { "未知桌面" }
                            val statusSummary = when (attempt.status) {
                                WidgetPinAttemptStatus.BLOCKED_BY_PERMISSION -> "检测到「创建桌面快捷方式」权限被拒"
                                WidgetPinAttemptStatus.OEM_MANUAL_RECOMMENDED -> "系统策略限制侧载包端内加桌，推荐直接从桌面添加"
                                WidgetPinAttemptStatus.LAUNCHER_UNSUPPORTED -> if (attempt.isSupported) "被桌面拒绝" else "当前桌面未开放端内添加"
                                WidgetPinAttemptStatus.REQUESTED_MAY_PIN_SILENTLY -> "已静默派发但未检测到新增（多因快捷方式权限未开）"
                                WidgetPinAttemptStatus.REQUESTED_AWAIT_CONFIRM -> "系统确认页已自动关闭（受桌面策略或锁定布局限制）"
                            }
                            Text(
                                text = "本机状态：$pkgLabel · $statusSummary（${attempt.strategy.label}）",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                            )
                        }
                    }
                }

                // 固定置底操作按钮区（独立于滚动区域外，绝不被截断）
                val preferDesktopPrimary = guidance.rom == WidgetHostRom.COLOR_OS || guidance.rom == WidgetHostRom.ORIGIN_OS
                if (preferDesktopPrimary) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ConceptPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(
                                shape = RoundedCornerShape(12.dp),
                                onClick = { onGoHomeDesktop(guidance) }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 11.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Home,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "一键前往桌面放置",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (guidance.supportsDirectPermissionJump) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(
                                        shape = RoundedCornerShape(12.dp),
                                        onClick = { onOpenPermissionSettings(detectedRom) }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 9.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "检查权限",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = onRetryPin
                                )
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "尝试端内拉起",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                } else {
                    if (guidance.supportsDirectPermissionJump) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ConceptPrimary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = { onOpenPermissionSettings(detectedRom) }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "检查「创建桌面快捷方式」权限",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = onRetryPin
                                )
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "极简模式重试",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = { onGoHomeDesktop(guidance) }
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 9.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Home,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "前往桌面",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("知道了")
            }
        }
    )
}
