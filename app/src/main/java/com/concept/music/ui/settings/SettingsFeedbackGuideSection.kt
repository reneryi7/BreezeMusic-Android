package com.concept.music.ui.settings

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.BuildConfig
import com.concept.music.ui.theme.*

internal fun buildStandardIssueMarkdownTemplate(
    appVersionName: String = BuildConfig.VERSION_NAME,
    appVersionCode: Int = BuildConfig.VERSION_CODE,
    deviceBrand: String = Build.MANUFACTURER ?: "Android",
    deviceModel: String = Build.MODEL ?: "Device",
    androidRelease: String = Build.VERSION.RELEASE ?: "Unknown",
    sdkInt: Int = Build.VERSION.SDK_INT
): String {
    return """
        ### 问题类型 (Issue Type)
        - [x] BUG 缺陷 / 异常崩溃
        - [ ] 功能建议 / 体验优化
        - [ ] 音效 / 歌词 / 界面显示异常

        ### 运行环境 (Environment)
        - **应用版本**：BreezeMusic v$appVersionName (Build $appVersionCode)
        - **设备型号**：$deviceBrand $deviceModel
        - **系统版本**：Android $androidRelease (API $sdkInt)
        - **音频设备**：例如 手机扬声器 / Type-C 有线耳机 / 蓝牙耳机
        - **网络与状态**：例如 Wi-Fi / 已登录酷狗 VIP

        ### 复现步骤 (Steps to Reproduce)
        1. 打开微风音乐，进入「...」页面
        2. 点击「...」按钮或播放歌曲「...」
        3. 观察到「...」异常

        ### 期望行为 (Expected Behavior)
        请描述正常情况下预期的正确表现。

        ### 实际表现与日志截图 (Actual Behavior & Logs)
        请描述实际发生的问题、Toast 提示，并在此处粘贴截图或日志。
    """.trimIndent()
}

/**
 * 问题反馈与建议二级页面：
 * 1. 标准 GitHub Issue 提交可视化介绍示例图（仿真窗口 + ①~⑤ 编号标注）
 * 2. 「写什么、怎么写」详细规范说明（涵盖 BUG、接口报错、体验不足三类场景）
 * 3. 一键复制预填本机环境的 Markdown 模板 + 一键跳转 GitHub Issues 仓库页面
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeedbackGuideSectionContent(context: Context) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. 介绍示例图卡片
        SettingsSectionCard(
            title = "标准问题反馈示例",
            icon = Icons.Rounded.BugReport
        ) {
            Text(
                text = "提交反馈时，参照下方示例写明场景与现象，能帮助更快定位并修复问题：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 仿真 GitHub New Issue 界面可视化示例图
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF0D1117),
                contentColor = Color(0xFFE6EDF3),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // 浏览器顶部栏
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF161B22))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFFF5F56)))
                            Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFFFBD2E)))
                            Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF27C93F)))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "${ProjectLinks.GITHUB_REPO_OWNER} / ${ProjectLinks.GITHUB_REPO_NAME} · New Issue",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF8B949E),
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF238636).copy(alpha = 0.22f)
                        ) {
                            Text(
                                text = "示例图",
                                fontSize = 10.sp,
                                color = Color(0xFF3FB950),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // ① 标题区
                        IssueDiagramCalloutLabel(
                            stepNumber = "①",
                            title = "标题 (Title)：[问题分类] + 触发场景 + 核心现象",
                            accentColor = ConceptPrimary
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = ConceptPrimary.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "[BUG] 开启蝰蛇音效切换 Hi-Res 音质时偶发短暂杂音",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFE6EDF3),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }

                        // ② 标签区（使用自适应流式单行胶囊，彻底杜绝窄屏下「enhancement · 建议」挤压折行变形）
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "标签：",
                                fontSize = 11.sp,
                                color = Color(0xFF8B949E),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            IssueTagChip("bug · 缺陷/闪退", Color(0xFFDA3633))
                            IssueTagChip("error · 报错码", Color(0xFFD29922))
                            IssueTagChip("enhancement · 建议", Color(0xFF1F6FEB))
                        }

                        // ③ 正文模板区
                        IssueDiagramCalloutLabel(
                            stepNumber = "②",
                            title = "正文 (Write)：环境信息 + 复现步骤 + 预期与实际对比 + 截图/日志",
                            accentColor = ConceptCyanAccent
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF161B22),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "### 1. 运行环境 (Environment)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF58A6FF),
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = "• 版本: BreezeMusic v${BuildConfig.VERSION_NAME} | 系统: Android 14 (HyperOS)\n• 机型: Redmi K70 | 输出: Type-C 有线耳机 | VIP: 已激活",
                                    fontSize = 10.5.sp,
                                    color = Color(0xFFC9D1D9),
                                    lineHeight = 15.sp
                                )

                                Text(
                                    text = "### 2. 复现步骤 (Steps to Reproduce)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF58A6FF),
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = "1. 播放歌曲《晴天 - 周杰伦》并打开「蝰蛇 3D 音效」\n2. 点击音质按钮由「高品 320K」切换为「Hi-Res」\n3. 拖动进度条至 01:25 副歌位置",
                                    fontSize = 10.5.sp,
                                    color = Color(0xFFC9D1D9),
                                    lineHeight = 15.sp
                                )

                                Text(
                                    text = "### 3. 预期行为 vs 实际表现 (Expected vs Actual)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF58A6FF),
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = "• 预期：无缝平滑切换到 Hi-Res 音质继续播放\n• 实际：切换瞬间出现约 0.5 秒咔哒声，或弹出错误码提示",
                                    fontSize = 10.5.sp,
                                    color = Color(0xFFC9D1D9),
                                    lineHeight = 15.sp
                                )

                                Text(
                                    text = "### 4. 报错截图或日志附件 (Screenshots / Logs)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF58A6FF),
                                    fontFamily = FontFamily.Monospace
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF0D1117),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "[在此粘贴报错提示截图、异常界面录屏或相关日志]",
                                        fontSize = 10.sp,
                                        color = Color(0xFF8B949E),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        // 底部仿真提交栏
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "支持 Markdown 格式与直接粘贴图片",
                                fontSize = 10.sp,
                                color = Color(0xFF8B949E)
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF238636)
                            ) {
                                Text(
                                    text = "Submit new issue",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. 写什么、怎么写详细说明
        SettingsSectionCard(
            title = "写什么、怎么写 · 反馈规范指南",
            icon = Icons.Rounded.EditNote
        ) {
            FeedbackRuleItem(
                badge = "1. 标题怎么写",
                title = "一句话概括「分类 + 场景 + 现象」",
                desc = "请勿只写“播放不了”或“有bug”。推荐格式：\n• 缺陷闪退：[BUG] 横屏播放页旋转回竖屏时歌词字号未恢复\n• 接口报错：[报错] 扫码登录后点击领取每日 VIP 提示 20028 验证失败\n• 功能建议：[建议] 希望在播放队列抽屉增加按歌手筛选功能"
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            FeedbackRuleItem(
                badge = "2. 正文写什么",
                title = "四要素：环境 + 复现路径 + 现象对比 + 歌曲信息",
                desc = "• 若遇到某首歌无法播放、音质异常或歌词不同步，请写明「歌名 + 歌手 + 专辑名」（也可在单曲详情里复制歌曲编号）。\n• 若遇到登录、领 VIP 或发评论失败，请附上屏幕上的提示文字或错误码。"
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            FeedbackRuleItem(
                badge = "3. 提交前检查",
                title = "先看已有反馈，一次只提一个问题",
                desc = "• 提交前可先在反馈列表查看是否已有相同问题；\n• 建议一条反馈只描述一个具体问题，方便逐项跟进修复。"
            )
        }

        // 3. 快捷复制模板与跳转仓库 Issues 按钮
        SettingsSectionCard(
            title = "提交问题到 GitHub 仓库",
            icon = Icons.AutoMirrored.Rounded.OpenInNew
        ) {
            Text(
                text = "点击下方按钮可自动生成包含您当前机型（${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE}）的反馈模板，再前往 GitHub 粘贴提交：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 17.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            ConceptTonalActionButton(
                text = "复制反馈模板（自动附带本机型号与版本）",
                icon = Icons.Rounded.ContentCopy,
                accentColor = ConceptPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp),
                onClick = {
                    val template = buildStandardIssueMarkdownTemplate()
                    if (copyTextToClipboard(context, "GitHub Issue 模板", template)) {
                        Toast.makeText(context, "已复制反馈模板（含本机环境信息），可直接前往粘贴", Toast.LENGTH_LONG).show()
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { openExternalUrl(context, ProjectLinks.GITHUB_ISSUES_URL) },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ConceptRoseAccent,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "浏览已有反馈",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = {
                        val template = buildStandardIssueMarkdownTemplate()
                        if (copyTextToClipboard(context, "GitHub Issue 模板", template)) {
                            Toast.makeText(context, "已自动复制模板，正在打开新建反馈页面...", Toast.LENGTH_SHORT).show()
                        }
                        openExternalUrl(context, ProjectLinks.GITHUB_NEW_ISSUE_URL)
                    },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(Icons.Rounded.AddCircleOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "去提交新反馈",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun IssueDiagramCalloutLabel(
    stepNumber: String,
    title: String,
    accentColor: Color
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.25f)
        ) {
            Text(
                text = stepNumber,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = accentColor,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = accentColor
        )
    }
}

@Composable
private fun IssueTagChip(text: String, color: Color) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.22f),
        modifier = Modifier.heightIn(min = 22.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            Text(
                text = text,
                fontSize = 9.5.sp,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FeedbackRuleItem(
    badge: String,
    title: String,
    desc: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = ConceptRoseAccent.copy(alpha = 0.14f)
            ) {
                Text(
                    text = badge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = ConceptRoseAccent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = desc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp,
            fontSize = 12.sp
        )
    }
}
