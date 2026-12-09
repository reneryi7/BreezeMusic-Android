package com.concept.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softCardClickable

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onConfirmWithCallback: (name: String, onComplete: (Boolean) -> Unit) -> Unit,
    onDismissStart: () -> Unit = {},
    modifier: Modifier = Modifier,
    title: String = "新建歌单",
    subtitle: String = "输入歌单名称，创建专属音乐集",
    isPlayerStyle: Boolean = false,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent
) {
    var name by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }

    val isDark = isConceptDarkTheme()
    val baseBg = conceptSheetContainerColor()
    val roles = rememberCoverColorRoles(if (isPlayerStyle) accentColor else ConceptPrimary)
    val secondaryRoles = rememberCoverColorRoles(if (isPlayerStyle) secondaryAccentColor else ConceptCyanAccent)
    val panelShape = RoundedCornerShape(26.dp)
    val panelBrush = remember(isPlayerStyle, isDark, baseBg, roles, secondaryRoles) {
        if (isPlayerStyle) {
            val topColor = if (isDark) {
                roles.primaryContainer.copy(alpha = 0.56f).compositeOver(baseBg.copy(alpha = 0.96f))
            } else {
                roles.primaryContainer.copy(alpha = 0.72f).compositeOver(baseBg.copy(alpha = 0.97f))
            }
            val midColor = if (isDark) {
                secondaryRoles.primaryContainer.copy(alpha = 0.22f).compositeOver(baseBg.copy(alpha = 0.97f))
            } else {
                secondaryRoles.primaryContainer.copy(alpha = 0.28f).compositeOver(baseBg.copy(alpha = 0.98f))
            }
            Brush.verticalGradient(listOf(topColor, midColor, baseBg.copy(alpha = 0.99f)))
        } else {
            null
        }
    }
    val innerStrokeBrush = remember(isPlayerStyle, isDark, roles) {
        if (!isPlayerStyle) null
        else if (isDark) {
            Brush.verticalGradient(
                listOf(
                    roles.primary.copy(alpha = 0.22f),
                    Color.White.copy(alpha = 0.05f),
                    Color.Transparent
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.88f),
                    roles.primary.copy(alpha = 0.12f),
                    Color.Transparent
                )
            )
        }
    }
    val iconBoxBg = if (isPlayerStyle) roles.secondaryContainer else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val iconTint = if (isPlayerStyle) roles.onSecondaryContainer else MaterialTheme.colorScheme.primary
    val cancelBg = when {
        !isPlayerStyle -> conceptElevatedSurfaceColor()
        isDark -> Color.White.copy(alpha = 0.07f).compositeOver(baseBg)
        else -> Color.White.copy(alpha = 0.75f)
    }
    val confirmContainer = if (isPlayerStyle) roles.primary else MaterialTheme.colorScheme.primary
    val confirmContent = if (isPlayerStyle) roles.onPrimary else Color.White
    val shadowColor = if (isPlayerStyle && !isDark) roles.palette.tone30.copy(alpha = 0.22f) else Color.Black

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = if (isPlayerStyle && !isDark) 0.52f else 0.56f,
        zIndex = 95f,
        dismissable = !isSubmitting
    ) {
        Box(
            modifier = modifier
                .imePadding()
                .widthIn(max = 400.dp)
                .fillMaxWidth(0.88f)
                .wrapContentHeight()
                .shadow(
                    elevation = if (isPlayerStyle && isDark) 28.dp else 24.dp,
                    shape = panelShape,
                    ambientColor = shadowColor,
                    spotColor = shadowColor
                )
                .clip(panelShape)
                .then(
                    if (panelBrush != null) Modifier.background(panelBrush)
                    else Modifier.background(baseBg)
                )
                .then(
                    if (innerStrokeBrush != null) Modifier.border(0.6.dp, innerStrokeBrush, panelShape)
                    else Modifier
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.size(52.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = iconBoxBg,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(18.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    placeholder = { Text("例如：我最爱的白噪音、学习歌单") },
                    singleLine = true,
                    enabled = !isSubmitting,
                    shape = RoundedCornerShape(14.dp),
                    colors = if (isPlayerStyle) {
                        OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = roles.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                            cursorColor = roles.primary,
                            focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.04f) else Color.White.copy(alpha = 0.55f),
                            unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.03f) else Color.White.copy(alpha = 0.42f)
                        )
                    } else {
                        OutlinedTextFieldDefaults.colors()
                    },
                    trailingIcon = {
                        if (name.isNotEmpty()) {
                            IconButton(onClick = { name = "" }, enabled = !isSubmitting) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清空",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(22.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 无边框色阶取消按钮，告别生硬边框线
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = cancelBg,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .softCardClickable(
                                enabled = !isSubmitting,
                                shape = RoundedCornerShape(14.dp),
                                onClick = requestDismiss
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "取消",
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (name.isNotBlank() && !isSubmitting) {
                                isSubmitting = true
                                onConfirmWithCallback(name.trim()) { success ->
                                    isSubmitting = false
                                    if (success) {
                                        requestDismiss()
                                    }
                                }
                            }
                        },
                        enabled = name.isNotBlank() && !isSubmitting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = confirmContainer,
                            contentColor = confirmContent,
                            disabledContainerColor = confirmContainer.copy(alpha = 0.32f),
                            disabledContentColor = confirmContent.copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = confirmContent,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Text("创建", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            }
        }
    }
}
