package com.concept.music.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.concept.music.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * 极简克制型应用语言模式（仅 phone / tablet 生效；car 独立车机版物理锁死纯中文）：
 * - [FOLLOW_SYSTEM]：跟随系统语言（系统为英文时自动展示极简英文界面，中文或其他语言默认中文）
 * - [ZH_CN]：强制简体中文
 * - [EN]：强制极简英文界面
 */
enum class AppLanguageMode(val storageKey: String) {
    FOLLOW_SYSTEM("system"),
    ZH_CN("zh-CN"),
    EN("en");

    companion object {
        fun fromStorageKey(key: String?): AppLanguageMode {
            return when (key?.trim()?.lowercase(Locale.ROOT)) {
                "zh", "zh-cn", "zh_cn" -> ZH_CN
                "en", "en-us", "en-gb" -> EN
                else -> FOLLOW_SYSTEM
            }
        }
    }
}

/**
 * 纯函数语言判定内核，便于 JVM 单测直接覆盖三风味与全部模式边界。
 */
internal fun resolveIsEnglishForMode(
    mode: AppLanguageMode,
    systemPrimaryLanguage: String?,
    isCarFlavor: Boolean = BuildConfig.IS_CAR_FLAVOR
): Boolean {
    if (isCarFlavor) return false
    return when (mode) {
        AppLanguageMode.ZH_CN -> false
        AppLanguageMode.EN -> true
        AppLanguageMode.FOLLOW_SYSTEM -> {
            val lang = systemPrimaryLanguage?.trim()?.lowercase(Locale.ROOT).orEmpty()
            lang.startsWith("en")
        }
    }
}

internal fun parseAppLanguageModeFromLocaleTag(
    firstLocaleTag: String?,
    isCarFlavor: Boolean = BuildConfig.IS_CAR_FLAVOR
): AppLanguageMode {
    if (isCarFlavor) return AppLanguageMode.ZH_CN
    val tag = firstLocaleTag?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (tag.isEmpty()) return AppLanguageMode.FOLLOW_SYSTEM
    return when {
        tag.startsWith("en") -> AppLanguageMode.EN
        tag.startsWith("zh") -> AppLanguageMode.ZH_CN
        else -> AppLanguageMode.FOLLOW_SYSTEM
    }
}

/**
 * 零 AppCompat 轻量应用语言管理器：
 * - Android 13+ (API 33+)：与系统 [LocaleManager] 双向同步，同时保留 SharedPreferences 供后台 Service / 小组件快速读取；
 * - Android 8–12 (API 26–32)：通过 SharedPreferences + `attachBaseContext(createConfigurationContext)` 本地化；
 * - 车机版 (`BuildConfig.IS_CAR_FLAVOR`)：全路径物理锁死为纯中文，R8 自动裁剪英文分支。
 */
object AppLanguageManager {
    private const val PREFS_NAME = "breeze_language_prefs"
    private const val KEY_LANGUAGE_MODE = "app_language_mode"

    @Volatile
    private var initialized: Boolean = false

    private val _languageMode = MutableStateFlow(
        if (BuildConfig.IS_CAR_FLAVOR) AppLanguageMode.ZH_CN else AppLanguageMode.FOLLOW_SYSTEM
    )
    val languageMode: StateFlow<AppLanguageMode> = _languageMode.asStateFlow()

    private val _isEnglishUi = MutableStateFlow(false)
    val isEnglishUiFlow: StateFlow<Boolean> = _isEnglishUi.asStateFlow()

    /**
     * 快速非 Composable 查询当前是否处于英文界面（车机恒定 false）。
     */
    val isEnglishUiNow: Boolean
        get() = if (BuildConfig.IS_CAR_FLAVOR) false else _isEnglishUi.value

    fun init(context: Context) {
        if (BuildConfig.IS_CAR_FLAVOR) {
            _languageMode.value = AppLanguageMode.ZH_CN
            _isEnglishUi.value = false
            initialized = true
            return
        }
        val appCtx = context.applicationContext ?: context
        syncFromSystemOrPrefs(appCtx)
        initialized = true
    }

    /**
     * 同步系统「应用语言」(API 33+) 或本地持久化偏好至内存状态流。
     * 在 `Application.onCreate`、`MainActivity.onCreate/onResume/onConfigurationChanged` 调用。
     */
    fun syncFromSystemOrPrefs(context: Context) {
        if (BuildConfig.IS_CAR_FLAVOR) {
            _languageMode.value = AppLanguageMode.ZH_CN
            _isEnglishUi.value = false
            return
        }
        val appCtx = context.applicationContext ?: context
        val prefs = runCatching {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()

        val resolvedMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sysAppLocales = runCatching {
                appCtx.getSystemService(LocaleManager::class.java)?.applicationLocales
            }.getOrNull()
            if (sysAppLocales != null) {
                val firstTag = if (sysAppLocales.isEmpty) null else sysAppLocales[0]?.toLanguageTag()
                val fromSystem = parseAppLanguageModeFromLocaleTag(firstTag, isCarFlavor = false)
                if (prefs != null && prefs.getString(KEY_LANGUAGE_MODE, null) != fromSystem.storageKey) {
                    prefs.edit().putString(KEY_LANGUAGE_MODE, fromSystem.storageKey).apply()
                }
                fromSystem
            } else {
                AppLanguageMode.fromStorageKey(prefs?.getString(KEY_LANGUAGE_MODE, null))
            }
        } else {
            AppLanguageMode.fromStorageKey(prefs?.getString(KEY_LANGUAGE_MODE, null))
        }

        _languageMode.value = resolvedMode
        _isEnglishUi.value = resolveIsEnglishForMode(
            mode = resolvedMode,
            systemPrimaryLanguage = readSystemPrimaryLanguage(appCtx),
            isCarFlavor = false
        )
    }

    /**
     * 切换应用语言模式：
     * - API 33+ 写入系统 [LocaleManager.applicationLocales]（自动同步系统「应用语言」并刷新资源与 Activity）；
     * - API 26–32 持久化后温和 `recreate()` 当前 Activity；
     * - 同步通知媒体通知栏与桌面小组件刷新文案。
     */
    fun setLanguageMode(context: Context, mode: AppLanguageMode) {
        if (BuildConfig.IS_CAR_FLAVOR) return
        val appCtx = context.applicationContext ?: context
        val prevMode = _languageMode.value
        val prevEnglish = _isEnglishUi.value

        runCatching {
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANGUAGE_MODE, mode.storageKey)
                .apply()
        }

        val nextEnglish = resolveIsEnglishForMode(
            mode = mode,
            systemPrimaryLanguage = readSystemPrimaryLanguage(appCtx),
            isCarFlavor = false
        )
        _languageMode.value = mode
        _isEnglishUi.value = nextEnglish

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val lm = appCtx.getSystemService(LocaleManager::class.java)
                val targetList = when (mode) {
                    AppLanguageMode.FOLLOW_SYSTEM -> LocaleList.getEmptyLocaleList()
                    AppLanguageMode.ZH_CN -> LocaleList.forLanguageTags("zh-CN")
                    AppLanguageMode.EN -> LocaleList.forLanguageTags("en")
                }
                if (lm != null && lm.applicationLocales != targetList) {
                    lm.applicationLocales = targetList
                }
            }
        } else if (prevMode != mode || prevEnglish != nextEnglish) {
            context.findHostActivity()?.let { act ->
                runCatching { act.recreate() }
            }
        }

        runCatching { com.concept.music.service.PlaybackService.refreshNotificationLanguage() }
        runCatching { com.concept.music.widget.BreezeWidgetManager.requestRefreshAll(appCtx) }
    }

    /**
     * 为 Activity.attachBaseContext 包装本地化 Context（仅 API 26–32 需要手动覆写，API 33+ 由系统 LocaleManager 原生托管）。
     */
    fun wrapActivityBaseContext(newBase: Context): Context {
        if (BuildConfig.IS_CAR_FLAVOR || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return newBase
        }
        val mode = readPersistedMode(newBase)
        val targetLocale = when (mode) {
            AppLanguageMode.ZH_CN -> Locale.SIMPLIFIED_CHINESE
            AppLanguageMode.EN -> Locale.ENGLISH
            AppLanguageMode.FOLLOW_SYSTEM -> return newBase
        }
        val config = Configuration(newBase.resources.configuration)
        config.setLocales(LocaleList(targetLocale))
        return newBase.createConfigurationContext(config)
    }

    /**
     * 为后台 Service / 桌面小组件 / 通知渠道获取严格匹配当前应用语言设置的 Context。
     */
    fun localizedContext(context: Context): Context {
        if (BuildConfig.IS_CAR_FLAVOR) return context
        if (!initialized) {
            syncFromSystemOrPrefs(context)
        }
        val useEnglish = isEnglishUi(context)
        val currentLang = runCatching {
            context.resources.configuration.locales.get(0)?.language
        }.getOrNull()?.lowercase(Locale.ROOT).orEmpty()
        val targetLocale = when {
            useEnglish && !currentLang.startsWith("en") -> Locale.ENGLISH
            !useEnglish && !currentLang.startsWith("zh") -> Locale.SIMPLIFIED_CHINESE
            else -> return context
        }
        return runCatching {
            val config = Configuration(context.resources.configuration)
            config.setLocales(LocaleList(targetLocale))
            context.createConfigurationContext(config)
        }.getOrDefault(context)
    }

    fun isEnglishUi(context: Context): Boolean {
        if (BuildConfig.IS_CAR_FLAVOR) return false
        if (!initialized) {
            syncFromSystemOrPrefs(context)
        }
        return _isEnglishUi.value
    }

    /**
     * 非 Composable 场景（如 PlaybackService 通知栏按钮、小组件远程视图、ViewModel 提示）极简双语文案选择器。
     */
    fun text(zh: String, en: String): String {
        return if (isEnglishUiNow) en else zh
    }

    private fun readPersistedMode(context: Context): AppLanguageMode {
        val sp = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
        return AppLanguageMode.fromStorageKey(sp?.getString(KEY_LANGUAGE_MODE, null))
    }

    private fun readSystemPrimaryLanguage(context: Context): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sysLocales = runCatching {
                context.getSystemService(LocaleManager::class.java)?.systemLocales
            }.getOrNull()
            if (sysLocales != null && !sysLocales.isEmpty) {
                return sysLocales[0]?.language
            }
        }
        val resLang = runCatching {
            android.content.res.Resources.getSystem().configuration.locales.get(0)?.language
        }.getOrNull()
        return resLang ?: Locale.getDefault().language
    }

    private tailrec fun Context.findHostActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findHostActivity()
        else -> null
    }
}

/**
 * 全局 Compose 语言状态入口，由 `ConceptMusicTheme` 提供。
 */
val LocalIsEnglishUi = staticCompositionLocalOf { false }

/**
 * 高频 UI 极简双语文案选择器（保留中文原文在源码中 100% 可读，不破坏存量静态测试）。
 */
@Composable
@ReadOnlyComposable
fun breezeText(zh: String, en: String): String {
    return if (LocalIsEnglishUi.current) en else zh
}

/**
 * 零闪帧单行自适应缩放文本组件（基于 `rememberTextMeasurer`，100% 兼容 Compose BOM 2024.06.00）：
 * - 在可用宽度内优先使用 `maxFontSize`；
 * - 若英文长词或 1.2× 系统大字体下超宽，在首帧即一次性按步长收敛至不溢出字号，兜底 `minFontSize` + Ellipsis；
 * - 中文短文案一次测量即命中 `maxFontSize`，与原版布局像素完全一致。
 */
@Composable
fun AdaptiveSingleLineText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    maxFontSize: TextUnit = 12.sp,
    minFontSize: TextUnit = 9.5.sp,
    stepSp: Float = 0.5f,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    contentAlignment: Alignment = Alignment.Center,
    style: TextStyle = LocalTextStyle.current
) {
    val textMeasurer = rememberTextMeasurer()
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = contentAlignment
    ) {
        val maxWidthPx = constraints.maxWidth
        val resolvedFontSize = remember(
            text,
            style,
            fontWeight,
            letterSpacing,
            maxFontSize,
            minFontSize,
            stepSp,
            maxWidthPx
        ) {
            if (maxWidthPx == Constraints.Infinity || maxWidthPx <= 0 || !maxFontSize.isSpecified || !minFontSize.isSpecified) {
                maxFontSize
            } else {
                val maxSp = maxFontSize.value
                val minSp = minFontSize.value.coerceAtMost(maxSp)
                val step = stepSp.coerceAtLeast(0.25f)
                var candidate = maxSp
                while (candidate > minSp + 0.01f) {
                    val probeStyle = style.copy(
                        fontSize = candidate.sp,
                        fontWeight = fontWeight ?: style.fontWeight,
                        letterSpacing = if (letterSpacing.isSpecified) letterSpacing else style.letterSpacing
                    )
                    val measured = textMeasurer.measure(
                        text = text,
                        style = probeStyle,
                        maxLines = 1,
                        softWrap = false
                    )
                    if (measured.size.width <= maxWidthPx) {
                        break
                    }
                    candidate = (candidate - step).coerceAtLeast(minSp)
                }
                candidate.sp
            }
        }
        Text(
            text = text,
            color = color,
            fontSize = resolvedFontSize,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            textAlign = textAlign,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
