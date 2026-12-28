package com.concept.music.ui.account

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TabletMac
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.SavedAccount
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.LoginTabs
import com.concept.music.util.SecurityGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LoginScreen(viewModel: LibraryViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val hostView = LocalView.current
    DisposableEffect(context, hostView) {
        val window = context.findActivity()?.window
        SecurityGuards.acquireSensitiveWindowProtection(window, hostView)
        onDispose {
            SecurityGuards.releaseSensitiveWindowProtection(window, hostView)
        }
    }
    val state by viewModel.login.collectAsStateWithLifecycle()
    LaunchedEffect(state.completed) { if (state.completed) onBack() }
    val loginListState = rememberLazyListState()
    val isLoginTopBarScrolled by remember { derivedStateOf { loginListState.canScrollBackward } }
    ConceptStageBackground(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                isScrolled = isLoginTopBarScrolled
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isEnLogin = com.concept.music.util.LocalIsEnglishUi.current
                    TextButton(onClick = onBack) { Text(if (isEnLogin) "Back" else "返回") }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isEnLogin) "Sign In" else "登录酷狗账号", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold)
                }
            }
            val isEnLoginBody = com.concept.music.util.LocalIsEnglishUi.current
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { LazyColumn(state = loginListState, modifier = Modifier.widthIn(max = 600.dp).fillMaxSize().imePadding(), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Text(if (isEnLoginBody) "Sign In to Kugou" else "登录酷狗账号", style = MaterialTheme.typography.headlineMedium) }
        item {
            val loginTabItems = remember(isEnLoginBody) {
                listOf(
                    ConceptCategoryTabItem("0", if (isEnLoginBody) "SMS" else "手机验证码", accentColor = ConceptPrimary),
                    ConceptCategoryTabItem("1", if (isEnLoginBody) "Kugou QR" else "酷狗扫码", accentColor = ConceptMintAccent),
                    ConceptCategoryTabItem("2", if (isEnLoginBody) "QQ QR" else "QQ 扫码", accentColor = ConceptVioletAccent)
                )
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                ConceptSlidingCategoryTabs(
                    tabs = loginTabItems,
                    selectedKey = state.tab.toString(),
                    onSelectTab = { key ->
                        if (!state.busy) {
                            key.toIntOrNull()?.let { viewModel.chooseTab(it) }
                        }
                    },
                    itemSpacing = 24.dp,
                    fontSize = 14.5.sp,
                    indicatorWidth = 22.dp,
                    scrollable = true
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                )
            }
        }
        item(key = "login_tab_content_stage") {
            AnimatedContent(
                targetState = state.tab,
                transitionSpec = {
                    conceptCategoryContentTransition(if (targetState >= initialState) 1 else -1)
                },
                modifier = Modifier.fillMaxWidth(),
                label = "loginTabContentTransition"
            ) { activeTab ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    when (activeTab) {
                        LoginTabs.PHONE -> {
                            if (!isEnLoginBody) {
                                LoginCoexistenceHintCard(
                                    badge = "多端共存提示",
                                    title = "手机号直登可能影响同机官方 App 在线状态",
                                    body = "手机号验证码属于移动端同端登录通道，受酷狗官方风控策略影响，可能导致同设备的官方酷狗 App 被顶下线。如需与官方 App 同时在线，推荐使用「酷狗扫码」登录。",
                                    isRecommended = false,
                                    actionLabel = "改用酷狗扫码登录",
                                    actionEnabled = !state.busy,
                                    onAction = { viewModel.chooseTab(LoginTabs.KUGOU_QR) }
                                )
                            }
                            OutlinedTextField(state.mobile, viewModel::setMobile, Modifier.fillMaxWidth(), enabled = !state.busy,
                                singleLine = true, label = { Text(if (isEnLoginBody) "Phone Number (China)" else "中国大陆手机号") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                            OutlinedTextField(state.code, viewModel::setCode, Modifier.fillMaxWidth(), enabled = !state.busy,
                                singleLine = true, label = { Text(if (isEnLoginBody) "SMS Code" else "短信验证码") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(onClick = viewModel::sendCode, enabled = !state.busy && state.resendSeconds == 0 && state.mobile.length == 11) {
                                    Text(
                                        if (state.resendSeconds > 0) {
                                            if (isEnLoginBody) "Resend (${state.resendSeconds}s)" else "${state.resendSeconds} 秒后重发"
                                        } else {
                                            if (isEnLoginBody) "Send Code" else "发送验证码"
                                        }
                                    )
                                }
                                Button(onClick = { viewModel.phoneLogin() }, enabled = !state.busy && state.mobile.length == 11 && state.code.length >= 4) { Text(if (isEnLoginBody) "Sign In" else "登录") }
                            }
                            if (!isEnLoginBody) {
                                Text("请使用已有酷狗账号；如未注册，请先在官方 App 注册。", style = MaterialTheme.typography.bodySmall)
                            }
                            state.candidates.forEach { candidate ->
                                OutlinedCard(onClick = { if (!state.busy) viewModel.phoneLogin(candidate.userId) }, modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        if (candidate.avatarUrl.isNotEmpty()) {
                                            val avatarCtx = androidx.compose.ui.platform.LocalContext.current
                                            val avatarReq = remember(candidate.avatarUrl, avatarCtx) {
                                                val norm = com.concept.music.ui.components.normalizeKugouThumbUrl(candidate.avatarUrl, "150")
                                                coil.request.ImageRequest.Builder(avatarCtx)
                                                    .data(norm)
                                                    .size(160, 160)
                                                    .precision(coil.size.Precision.INEXACT)
                                                    .diskCacheKey(norm)
                                                    .build()
                                            }
                                            AsyncImage(avatarReq, "头像", Modifier.size(40.dp))
                                        }
                                        Column { Text(candidate.nickname); Text("酷狗 ID：${candidate.userId}") }
                                    }
                                }
                            }
                        }
                        LoginTabs.KUGOU_QR -> {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (!isEnLoginBody) {
                                    LoginCoexistenceHintCard(
                                        badge = "推荐共存",
                                        title = "推荐酷狗扫码 · 减少与官方 App 冲突",
                                        body = "酷狗扫码使用独立跨端通道登录，不会强刷为移动端会话顶掉官方酷狗 App，同时完整保留酷狗概念版权益与每日自动领 VIP。",
                                        isRecommended = true
                                    )
                                }
                                val bitmap = remember(state.qr?.imageUrl) { decodeQr(state.qr?.imageUrl) }
                                if (bitmap != null) Image(bitmap.asImageBitmap(), "酷狗登录二维码", Modifier.size(240.dp))
                                else if (state.qr != null) Text(if (isEnLoginBody) "QR failed, please refresh" else "二维码图片无法识别，请重新生成")
                                Text(state.qrStatus)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = viewModel::createQr, enabled = !state.busy) { Text(if (isEnLoginBody) "Refresh QR" else "重新生成") }
                                    if (bitmap != null) SaveQrButton(bitmap, filePrefix = "酷狗登录")
                                }
                                if (!isEnLoginBody) {
                                    Text("可保存二维码，在酷狗音乐 App 扫一扫中从相册识别；确认后返回本应用。", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        else -> {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                if (!isEnLoginBody) {
                                    LoginCoexistenceHintCard(
                                        badge = "多端说明",
                                        title = "QQ 扫码已关闭强制顶号策略",
                                        body = "已移除 QQ 授权的强制顶号标记与登录后二次刷端；若仍受官方账号风控策略影响导致官方 App 下线，建议优先改用「酷狗扫码」。",
                                        isRecommended = false,
                                        actionLabel = "改用酷狗扫码",
                                        actionEnabled = !state.busy,
                                        onAction = { viewModel.chooseTab(LoginTabs.KUGOU_QR) }
                                    )
                                }
                                val bitmap = remember(state.qqQrImageUrl) { decodeQr(state.qqQrImageUrl) }
                                if (bitmap != null) Image(bitmap.asImageBitmap(), "QQ 登录二维码", Modifier.size(240.dp))
                                else if (state.qqQrImageUrl != null) Text(if (isEnLoginBody) "QR failed, please refresh" else "二维码图片无法识别，请重新生成")
                                Text(state.qqQrStatus)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = viewModel::createQqQr, enabled = !state.busy) { Text(if (isEnLoginBody) "Refresh QR" else "重新生成") }
                                    if (bitmap != null) SaveQrButton(bitmap, filePrefix = "QQ登录")
                                }
                                if (!isEnLoginBody) {
                                    Text(
                                        "支持用另一台设备的手机 QQ 扫一扫；单机使用时可点击「保存二维码」，在手机 QQ 扫一扫中从相册识别，确认授权后返回本应用。",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.message?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.primary) } }
    } }
        }
    }
}

@Composable
private fun LoginCoexistenceHintCard(
    badge: String,
    title: String,
    body: String,
    isRecommended: Boolean,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null
) {
    val containerColor = if (isRecommended) {
        ConceptPrimary.copy(alpha = 0.10f)
    } else {
        conceptFloatingCardColor()
    }
    val badgeBg = if (isRecommended) {
        ConceptPrimary.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val badgeFg = if (isRecommended) {
        ConceptPrimary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = badge,
                        color = badgeFg,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                TextButton(
                    onClick = onAction,
                    enabled = actionEnabled,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(actionLabel, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

internal fun decodeQr(data: String?): Bitmap? = runCatching {
    if (data.isNullOrBlank() || data.length > 2 * 1024 * 1024) return null
    val base64Payload = if (data.contains(";base64,", ignoreCase = true) || data.contains(",")) {
        data.substringAfter(',')
    } else {
        data.trim()
    }
    if (base64Payload.isBlank() || base64Payload.length > 2 * 1024 * 1024) return null
    val bytes = Base64.decode(base64Payload, Base64.DEFAULT)
    if (!com.concept.music.util.SecurityGuards.isSafeImagePayload(bytes, maxBytes = 1024 * 1024, maxDimensionPx = 2048)) {
        return null
    }
    com.concept.music.util.SecurityGuards.decodeBoundedBitmap(
        bytes = bytes,
        maxBytes = 1024 * 1024,
        targetMaxDimensionPx = 1024,
        hardMaxDimensionPx = 2048
    )
}.getOrNull()

@Composable
private fun SaveQrButton(bitmap: Bitmap, filePrefix: String = "酷狗登录") {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val save = {
        scope.launch {
            busy = true
            try { withContext(Dispatchers.IO) { saveQr(context, bitmap, filePrefix) }; message = "二维码已保存到相册" }
            catch (e: Exception) { message = "保存失败：${e.message}" }
            finally { busy = false }
        }
        Unit
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) save() else message = "未获得相册保存权限，可使用验证码登录"
    }
    Column {
        Button(onClick = {
            if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(com.concept.music.service.AppPermissionType.STORAGE_EXPORT)) {
                message = "已在权限管理中关闭「相册图片写入与导出」权限，请先在设置中开启"
                return@Button
            }
            if (Build.VERSION.SDK_INT <= 28 && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            else save()
        }, enabled = !busy) { Text("保存二维码") }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun saveQr(context: Context, bitmap: Bitmap, filePrefix: String) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "${filePrefix}_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ConceptMusic")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建图片")
    try {
        resolver.openOutputStream(uri)?.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } ?: error("无法写入图片")
        if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(viewModel: LibraryViewModel, onBack: () -> Unit, onLogin: () -> Unit) {
    val context = LocalContext.current
    val state by viewModel.accountState.collectAsStateWithLifecycle()
    val loginDevices by viewModel.loginDevices.collectAsStateWithLifecycle()
    val loginDevicesLoading by viewModel.loginDevicesLoading.collectAsStateWithLifecycle()
    val loginDevicesError by viewModel.loginDevicesError.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<SavedAccount?>(null) }
    var kickingDevice by remember { mutableStateOf<LoginDeviceItem?>(null) }
    var deviceRefreshSpin by remember { mutableIntStateOf(0) }
    val isLoggedIn = state.auth == AuthState.READY && !state.currentId.isNullOrBlank()
    val cardBg = conceptFloatingCardColor()
    val elevatedBg = conceptElevatedSurfaceColor()

    LaunchedEffect(state.currentId, state.auth) {
        if (isLoggedIn) {
            viewModel.loadLoginDevices()
        }
    }

    ConceptStageBackground {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "账号与设备管理",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold)
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回"
                            )
                        }
                    },
                    actions = {
                        FilledTonalButton(
                            onClick = onLogin,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("添加账号", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            },
            containerColor = Color.Transparent
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "accounts_section_header") {
                        Text(
                            text = "已保存的酷狗账号",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }

                    if (state.accounts.isEmpty()) {
                        item(key = "accounts_empty") {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cardBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "还没有保存的账号",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(onClick = onLogin, shape = RoundedCornerShape(14.dp)) {
                                        Text("立即登录酷狗账号", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    } else {
                        items(state.accounts, key = { "acc_${it.userId}" }) { account ->
                            val isCurrent = account.userId == state.currentId
                            val avatarModel = rememberOptimizedAsyncImageModel(account.avatarUrl, sizePx = 128)
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cardBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .background(ConceptPrimary.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (avatarModel != null) {
                                                AsyncImage(
                                                    model = avatarModel,
                                                    contentDescription = "头像",
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(Icons.Rounded.Person, contentDescription = null, tint = ConceptPrimary)
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = account.nickname,
                                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (isCurrent) {
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = ConceptPrimary.copy(alpha = 0.16f)
                                                    ) {
                                                        Text(
                                                            text = "当前使用",
                                                            color = ConceptPrimary,
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                if (account.needsLogin) {
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                                    ) {
                                                        Text(
                                                            text = "凭证失效",
                                                            color = MaterialTheme.colorScheme.error,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = "酷狗 ID：${account.userId}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (account.needsLogin) {
                                        Text(
                                            text = "当前登录凭证已失效，请重新登录以恢复同步与会员权益",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (!isCurrent) {
                                            FilledTonalButton(
                                                onClick = { viewModel.selectAccount(account.userId) },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                            ) {
                                                Text(com.concept.music.util.breezeText("切换", "Switch"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        TextButton(onClick = onLogin) {
                                            Text(com.concept.music.util.breezeText("重新登录", "Re-login"), fontWeight = FontWeight.SemiBold)
                                        }
                                        TextButton(onClick = { removing = account }) {
                                            Text(
                                                text = if (isCurrent) com.concept.music.util.breezeText("退出账号", "Log Out") else com.concept.music.util.breezeText("移除", "Remove"),
                                                color = MaterialTheme.colorScheme.error,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isLoggedIn) {
                        item(key = "login_devices_header") {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "已登录设备管理",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                                    )
                                    Text(
                                        text = "实时检测 Windows 桌面端、移动端等全平台在线设备，可远程安全下线",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = elevatedBg,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .softClickable(enabled = !loginDevicesLoading) {
                                            deviceRefreshSpin += 1
                                            viewModel.loadLoginDevices()
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        ConceptFluidRefreshIcon(
                                            tint = ConceptPrimary,
                                            isRefreshing = loginDevicesLoading,
                                            spinTrigger = deviceRefreshSpin,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (loginDevicesLoading && loginDevices.isEmpty()) {
                            item(key = "login_devices_loading") {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = cardBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(color = ConceptPrimary, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                                    }
                                }
                            }
                        } else if (loginDevicesError != null && loginDevices.isEmpty()) {
                            item(key = "login_devices_error") {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = cardBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WifiOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Text(
                                            text = loginDevicesError ?: "获取登录设备列表失败",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Button(
                                            onClick = {
                                                deviceRefreshSpin += 1
                                                viewModel.loadLoginDevices()
                                            },
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("重新加载", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        } else if (loginDevices.isEmpty()) {
                            item(key = "login_devices_empty") {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = cardBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "暂未查询到其他已登录设备",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = {
                                            deviceRefreshSpin += 1
                                            viewModel.loadLoginDevices()
                                        }) {
                                            Text("刷新", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        } else {
                            if (loginDevicesError != null) {
                                item(key = "login_devices_inline_error") {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = loginDevicesError ?: "云端设备列表同步失败，请重试",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(onClick = {
                                                deviceRefreshSpin += 1
                                                viewModel.loadLoginDevices()
                                            }) {
                                                Text("重试", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                            itemsIndexed(
                                items = loginDevices,
                                key = { idx, dev -> "dev_${idx}_${dev.mid}_${dev.t}" }
                            ) { _, device ->
                                val activeTimeLabel = remember(device.loginTime, device.loginTimestampSec, device.isCurrentDevice) {
                                    formatLoginDeviceActiveTimeLabel(device)
                                }
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = cardBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(13.dp))
                                                .background(
                                                    if (device.isCurrentDevice) ConceptPrimary.copy(alpha = 0.16f) else elevatedBg
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = resolveLoginDeviceIcon(device),
                                                contentDescription = null,
                                                tint = if (device.isCurrentDevice) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            // 1. 设备名 + 本机标识
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = device.deviceName.ifBlank { "未知设备" },
                                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (device.isCurrentDevice) {
                                                    Surface(
                                                        shape = RoundedCornerShape(7.dp),
                                                        color = ConceptPrimary.copy(alpha = 0.16f)
                                                    ) {
                                                        Text(
                                                            text = "本机",
                                                            color = ConceptPrimary,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            // 2. 客户端平台与版本信息行
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = device.platform.ifBlank { "MID: ${device.mid.take(12)}" },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (device.clientVer.isNotBlank()) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = elevatedBg
                                                    ) {
                                                        Text(
                                                            text = "v${device.clientVer}",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            // 3. 独立最近活跃具体时间行（绝不与平台名混排导致省略号截断）
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Schedule,
                                                    contentDescription = null,
                                                    tint = if (device.isCurrentDevice) ConceptPrimary.copy(alpha = 0.85f)
                                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = activeTimeLabel,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontSize = 11.8.sp,
                                                    fontWeight = if (device.isCurrentDevice) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = if (device.isCurrentDevice) ConceptPrimary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (!device.isCurrentDevice && device.canKickOut) {
                                            FilledTonalButton(
                                                onClick = { kickingDevice = device },
                                                shape = RoundedCornerShape(11.dp),
                                                colors = ButtonDefaults.filledTonalButtonColors(
                                                    containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                                    contentColor = MaterialTheme.colorScheme.error
                                                ),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Text("下线", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                            if (loginDevices.all { it.isCurrentDevice }) {
                                item(key = "login_devices_only_self_hint") {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = cardBg,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "云端暂未检测到其他已登录终端；使用同一账号登录酷狗官方 App 或电脑端后可在此查看并管理",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(onClick = {
                                                deviceRefreshSpin += 1
                                                viewModel.loadLoginDevices()
                                            }) {
                                                Text("刷新", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "accounts_nav_bar_pad") {
                        Spacer(Modifier.navigationBarsPadding().height(16.dp))
                    }
                }
            }
        }
    }
    removing?.let { account -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("移除账号？") },
        text = { Text("清除本机保存的 ${account.nickname} 的登录凭证和设置，其他账号保留。") },
        confirmButton = { TextButton(onClick = { viewModel.removeAccount(account.userId); removing = null }) { Text("移除") } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text("取消") } }) }
    kickingDevice?.let { device ->
        AlertDialog(
            onDismissRequest = { kickingDevice = null },
            title = { Text("移出登录设备？") },
            text = { Text("确定将「${device.deviceName.ifBlank { device.mid }}」从当前账号登录态中下线吗？") },
            confirmButton = {
                TextButton(onClick = {
                    val target = device
                    kickingDevice = null
                    viewModel.kickLoginDevice(target) { _, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text("确认移出", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { kickingDevice = null }) { Text("取消") } }
        )
    }
}

internal fun formatLoginDeviceActiveTimeLabel(device: LoginDeviceItem): String {
    val raw = device.loginTime.trim()
    val formattedFromEpoch = if (device.loginTimestampSec in 946_684_800L..4_102_444_800L) {
        runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(device.loginTimestampSec * 1000L))
        }.getOrDefault("")
    } else ""

    val concreteTime = when {
        raw.isNotBlank() && raw != "当前在线" && raw != "近期活跃" && raw.any { it.isDigit() } -> raw
        formattedFromEpoch.isNotBlank() -> formattedFromEpoch
        else -> ""
    }

    return when {
        device.isCurrentDevice && concreteTime.isNotBlank() -> "当前在线 · 最近活跃 $concreteTime"
        device.isCurrentDevice -> "当前在线"
        concreteTime.isNotBlank() -> "最近活跃：$concreteTime"
        raw.isNotBlank() -> "状态：$raw（服务端未返回具体时间）"
        else -> "状态：在线中（服务端未返回具体时间）"
    }
}

private fun resolveLoginDeviceIcon(device: LoginDeviceItem): ImageVector {
    val raw = "${device.deviceType} ${device.deviceName} ${device.platform}".lowercase()
    return when {
        device.deviceType == "windows" || raw.contains("win") || raw.contains("pc") || raw.contains("desktop") -> Icons.Rounded.DesktopWindows
        device.deviceType == "mac" || raw.contains("mac") -> Icons.Rounded.LaptopMac
        device.deviceType == "tablet" || raw.contains("pad") || raw.contains("平板") -> Icons.Rounded.TabletMac
        device.deviceType == "ios" || raw.contains("iphone") || raw.contains("ios") -> Icons.Rounded.PhoneIphone
        device.deviceType == "car" || raw.contains("car") || raw.contains("车") -> Icons.Rounded.DirectionsCar
        device.deviceType == "tv" || raw.contains("tv") || raw.contains("电视") -> Icons.Rounded.Tv
        device.deviceType == "web" || raw.contains("web") || raw.contains("网页") -> Icons.Rounded.Language
        else -> Icons.Rounded.PhoneAndroid
    }
}
