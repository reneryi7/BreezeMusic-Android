package com.concept.music.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.BuildConfig
import com.concept.music.ui.theme.*

/**
 * 关于微风音乐二级页面：
 * 1. 大气居中的品牌版本 Hero 卡片 + 简洁无冗余的仓库入口、更新日志二级入口与检查更新按钮
 * 2. 凝练简洁的项目介绍（几句话概括核心定位与特性标签）
 * 3. 精简正式的免责与版权声明（保留第一点研究用途声明 + 知识产权归属与正版倡导 + 精简免责条款）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AboutAppSectionContent(
    context: Context,
    appVersionInfo: com.concept.music.ui.components.AppVersionInfo = com.concept.music.ui.components.resolveAppVersionInfo(context),
    updateState: UpdateCheckResult,
    onOpenChangelog: () -> Unit,
    onOpenFeedback: () -> Unit = {},
    onTriggerCheckUpdate: () -> Unit
) {
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. 大气居中的品牌版本与核心入口卡片（同步使用全新设计的微风音乐应用图标与动态真实版本号）
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = conceptFloatingCardColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 顶部居中大气品牌横幅区域
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    ConceptPrimary.copy(alpha = 0.16f),
                                    ConceptCyanAccent.copy(alpha = 0.05f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(top = 26.dp, bottom = 18.dp, start = 20.dp, end = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        com.concept.music.ui.components.BreezeAppLogo(
                            size = 74.dp,
                            cornerRadius = 22.dp,
                            showAmbientHalo = true
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = if (isEn) "BreezeMusic" else "BreezeMusic · 微风音乐",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 20.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = ConceptPrimary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = appVersionInfo.fullBadgeText,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = ConceptPrimary,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (!isEn) {
                            Text(
                                text = "轻量 · 纯粹 · 高解析的第三方概念版客户端",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // 底部简洁统一的三项导航与操作区（每个入口职责唯一，绝无一大一小重复按钮）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 入口 1：GitHub 开源仓库（点击整行直接跳转仓库，右侧附轻量复制胶囊）
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(16.dp)) { openExternalUrl(context, ProjectLinks.GITHUB_REPO_URL) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(ConceptPrimary.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Code,
                                        contentDescription = null,
                                        tint = ConceptPrimary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isEn) "GitHub Repository" else "GitHub 开源仓库",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        fontSize = 13.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "github.com/${ProjectLinks.GITHUB_REPO_OWNER}/${ProjectLinks.GITHUB_REPO_NAME}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 11.5.sp,
                                        color = ConceptPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                                    modifier = Modifier
                                        .softCardClickable(shape = CircleShape) {
                                            if (copyTextToClipboard(context, "项目仓库地址", ProjectLinks.GITHUB_REPO_URL)) {
                                                Toast.makeText(context, "已复制仓库链接", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                ) {
                                    Text(
                                        text = if (isEn) "Copy" else "复制",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = "前往项目仓库",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    // 入口 2：版本更新日志（二级菜单入口，点击进入按版本号分类的可折叠日志页面）
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = onOpenChangelog)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(ConceptCyanAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = ConceptCyanAccent,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isEn) "Changelog (Chinese)" else "更新日志",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (!isEn) {
                                        Text(
                                            text = "查看 ${appVersionInfo.displayVersion} 及全部历史版本发版记录",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontSize = 11.8.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = ConceptCyanAccent.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = appVersionInfo.displayVersion,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ConceptCyanAccent,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = "查看更新日志",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    // 入口 3：问题反馈与建议（由一级设置精简并入，保留完整反馈规范与一键复制本机信息）
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = onOpenFeedback)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(ConceptRoseAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.BugReport,
                                        contentDescription = null,
                                        tint = ConceptRoseAccent,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isEn) "Feedback & Issues" else "问题反馈与建议",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (!isEn) {
                                        Text(
                                            text = "反馈填写指南 · 一键复制本机环境模板",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontSize = 11.8.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "进入问题反馈与建议",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    // 入口 4：检查更新按钮（大气通栏主按钮）
                    Button(
                        onClick = onTriggerCheckUpdate,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ConceptPrimary,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isEn) {
                                if (updateState is UpdateCheckResult.Checking) "Checking..." else "Check for Updates"
                            } else {
                                if (updateState is UpdateCheckResult.Checking) "正在快速检查更新..." else "检查更新"
                            },
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // 检查更新结果内联反馈（发现新版本时仅显示新版本号与下载按钮，不再直接输出 Markdown 更新内容）
                    when (updateState) {
                        is UpdateCheckResult.Idle -> {}
                        is UpdateCheckResult.Checking -> {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape),
                                color = ConceptPrimary
                            )
                        }
                        is UpdateCheckResult.HasUpdate -> {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ConceptMintAccent.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SystemUpdateAlt,
                                            contentDescription = null,
                                            tint = ConceptMintAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "发现新版本：${updateState.latestVersion}",
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 13.5.sp,
                                                color = ConceptMintAccent
                                            )
                                            if (updateState.publishedAt.isNotBlank()) {
                                                Text(
                                                    text = "发布日期：${updateState.publishedAt}",
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Button(
                                        onClick = { openExternalUrl(context, updateState.downloadUrl) },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ConceptMintAccent,
                                            contentColor = Color.White
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("前往下载更新", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                        is UpdateCheckResult.UpToDate -> {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ConceptMintAccent.copy(alpha = 0.12f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = ConceptMintAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "当前已是最新版本 (${updateState.versionText})",
                                                fontSize = 12.8.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = updateState.message,
                                                fontSize = 11.2.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = { openExternalUrl(context, ProjectLinks.GITHUB_RELEASES_URL) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("查看发布页", fontSize = 11.5.sp, color = ConceptMintAccent, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                        is UpdateCheckResult.Error -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = ConceptAmberAccent.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = updateState.message,
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { openExternalUrl(context, ProjectLinks.GITHUB_RELEASES_URL) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("前往查看", fontSize = 11.5.sp, color = ConceptAmberAccent, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. 精简版项目介绍（几句话说清核心定位与特点）
        SettingsSectionCard(
            title = "项目简介",
            icon = Icons.Rounded.AutoAwesome
        ) {
            Text(
                text = "BreezeMusic（微风音乐）是一款面向个人听歌体验打造的第三方「酷狗概念版」原生安卓客户端。项目参考开源方案 MakcRe/KuGouMusicApi 直接连接官方音乐接口，无需任何中间服务器；支持每日 VIP 畅听、Hi-Res 无损音质、蝰蛇音效调音、逐字同步与桌面悬浮歌词、流畅动效、桌面小组件、车载互联与耳机线控，致力于带来纯净、轻盈的听歌体验。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.5.sp,
                lineHeight = 20.sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "直连官方无中转",
                    "Hi-Res 无损与蝰蛇调音",
                    "逐字同步与桌面歌词",
                    "高刷丝滑交互动效",
                    "封面智能动态配色",
                    "多应用同播与耳机线控",
                    "桌面小组件与车载互联"
                ).forEach { tag ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ConceptPrimary.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = tag,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ConceptPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // 3. 精简正式的免责与版权声明（保留第一点，合并简化正版倡导与知识产权说明，精简免责条款）
        SettingsSectionCard(
            title = "免责与版权声明",
            icon = Icons.Rounded.Gavel
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DisclaimerClauseBlock(
                        title = "一、项目性质与技术研究用途声明",
                        content = "本软件（BreezeMusic / 微风音乐）系完全开源、非营利性质的个人计算机软件工程与移动开发技术学习项目，旨在探索 Kotlin 协程并发、Jetpack Compose 声明式 UI、AndroidX Media3 实时音频数字信号处理（DSP）及网络协议架构设计。本项目仅供个人学习、技术交流与编程研究使用，严禁任何组织或个人将本项目及其编译产物用于商业牟利、付费售卖、捆绑分发或任何违反中华人民共和国及相关国家/地区法律法规的用途。"
                    )
                    DisclaimerClauseBlock(
                        title = "二、知识产权归属与正版倡导",
                        content = "本客户端自身不存储、不托管任何音频文件，运行期间加载的音乐作品、歌词及封面等全部知识产权均归原版权方及对应内容平台所有。请广大用户尊重知识产权、支持正版音乐，前往官方正规渠道购买数字专辑或开通会员服务。"
                    )
                    DisclaimerClauseBlock(
                        title = "三、免责条款",
                        content = "本项目按「原样（AS-IS）」提供，仅限技术测试，请在下载或编译试用后 24 小时内卸载删除。因不当使用本软件引发的任何账号异常、版权纠纷或法律责任均由使用者自行承担，与开发者无关；如有权益疑问请通过 GitHub Issues 联系处理。"
                    )
                }
            }
        }
    }
}

/**
 * 更新日志独立二级页面：
 * 按版本号分类归档展示，每个版本卡片均支持点击展开和收起详情。
 * 采用 resolveChangelogHistory 确保每次发版都完整展示从 v1.0.0 到最新版本的全部历史更新日志，绝不覆盖替换旧版本。
 */
@Composable
internal fun ChangelogSubPageContent(
    appVersionInfo: com.concept.music.ui.components.AppVersionInfo? = null
) {
    val changelogItems = remember(appVersionInfo) {
        resolveChangelogHistory(appVersionInfo)
    }
    var expandedVersions by rememberSaveable(appVersionInfo?.displayVersion) {
        mutableStateOf(listOf(changelogItems.firstOrNull()?.version ?: "v${BuildConfig.VERSION_NAME}"))
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 按版本号分类的可折叠版本卡片列表（完整保留并展示所有历史版本）
        changelogItems.forEachIndexed { idx, item ->
            val isExpanded = expandedVersions.contains(item.version)
            ChangelogVersionAccordionCard(
                item = item,
                isLatest = idx == 0,
                isExpanded = isExpanded,
                onToggleExpand = {
                    expandedVersions = if (isExpanded) {
                        expandedVersions - item.version
                    } else {
                        expandedVersions + item.version
                    }
                }
            )
        }
    }
}

@Composable
internal fun ChangelogVersionAccordionCard(
    item: ChangelogVersionItem,
    isLatest: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = conceptFloatingCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = RoundedCornerShape(22.dp), onClick = onToggleExpand)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = item.version,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp
                        ),
                        color = if (isLatest) ConceptPrimary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = item.date,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = if (isExpanded) "收起" else "展开",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ConceptPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Icon(
                            imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (isExpanded) "收起版本日志" else "展开版本日志",
                            tint = ConceptPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (isLatest) ConceptPrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = item.tag,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isLatest) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = item.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 17.5.sp
            )

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(animationSpec = tween(240)) + fadeIn(animationSpec = tween(200)),
                exit = shrinkVertically(animationSpec = tween(220)) + fadeOut(animationSpec = tween(160))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )

                    if (item.moduleGroups.isNotEmpty()) {
                        item.moduleGroups.forEach { group ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = group.moduleTitle,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                        color = ConceptPrimary,
                                        fontSize = 12.5.sp
                                    )
                                    group.points.forEach { pt ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Text(
                                                text = "• ",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ConceptPrimary
                                            )
                                            Text(
                                                text = pt,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontSize = 11.8.sp,
                                                lineHeight = 17.5.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item.highlights.forEach { line ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "• ",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ConceptPrimary
                                )
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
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
}

@Composable
private fun DisclaimerClauseBlock(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 12.sp
        )
        Text(
            text = content,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.2.sp,
            lineHeight = 16.8.sp
        )
    }
}
