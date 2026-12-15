package com.concept.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.concept.music.BuildConfig
import com.concept.music.MainActivity
import com.concept.music.R
import com.concept.music.service.ConceptMusicWidgetProvider
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.util.SecurityGuards

/**
 * 桌面小组件 RemoteViews 统一构建器（Wave 5 重做）：
 * - **`car` flavor 物理隔离**：直通冻结版 [CarWidgetRemoteViewsBuilder]，保持 4×2 11 个必需 ID 零改动；
 * - **真多骨架差异化**：手机/平板按 [BreezeWidgetStyle.LIQUID_EDITORIAL]（液态杂志·默认）与
 *   [BreezeWidgetStyle.WATERCOLOR_GALLERY]（轻盈水彩画廊）分发 7 套独立 `widget_v2_*.xml`；
 * - **IPC 载荷降 55%+（~695 KB → ~160–310 KB）**：
 *   1. 全控钮改用原生 `VectorDrawable` + `setColorFilter` + `selectableItemBackgroundBorderless` 水波纹（立省 ~244 KB）；
 *   2. 音质徽标改用原生 `TextView` 细描边胶囊；
 *   3. 背景与 `LIQUID_EDITORIAL` 封面在 API 31+ 改用 `RGB_565` (2 B/px) + 4×4 Bayer 微颗粒防色带 + `setImageAlpha`；
 * - **全量修复存量 Bug**：`buildPartialLyricUpdate` 校验 `omitBackgroundBitmap` 杜绝浅色降级暗底深色字隐形；
 *   `buildPartialControlsUpdate` 统一 `alignLeft` 杜绝点击播放封面跳位；4×4 独立译文行与纯音乐自动居中大封面。
 */
internal object BreezeWidgetRemoteViewsBuilder {

    internal const val DEFAULT_SYSTEM_OUTLINE_MAX_BG_EDGE_PX = 208
    internal const val DEFAULT_LEGACY_MAX_BG_EDGE_PX = 264
    internal const val DEFAULT_LEGACY_STAGE_4X4_MAX_BG_EDGE_PX = 200
    internal const val COMPACT_CARD_4X2_MAX_HEIGHT_DP = 95
    internal const val COMPACT_STAGE_4X4_MAX_HEIGHT_DP = 255
    internal const val NARROW_CAPSULE_HIDE_PREV_WIDTH_DP = 276

    internal fun isCompactStageHeight(hostHeightDp: Int): Boolean =
        hostHeightDp in 1..COMPACT_STAGE_4X4_MAX_HEIGHT_DP

    internal fun resolvePhoneLayoutRes(
        sizeClass: BreezeWidgetSizeClass,
        style: BreezeWidgetStyle
    ): Int = when (sizeClass) {
        BreezeWidgetSizeClass.CAPSULE_4X1 -> R.layout.widget_v2_compact_4x1
        BreezeWidgetSizeClass.SQUARE_2X2 -> when (style) {
            BreezeWidgetStyle.LIQUID_EDITORIAL -> R.layout.widget_v2_editorial_2x2
            BreezeWidgetStyle.WATERCOLOR_GALLERY -> R.layout.widget_v2_watercolor_2x2
        }
        BreezeWidgetSizeClass.CARD_4X2 -> when (style) {
            BreezeWidgetStyle.LIQUID_EDITORIAL -> R.layout.widget_v2_editorial_4x2
            BreezeWidgetStyle.WATERCOLOR_GALLERY -> R.layout.widget_v2_watercolor_4x2
        }
        BreezeWidgetSizeClass.STAGE_4X4 -> when (style) {
            BreezeWidgetStyle.LIQUID_EDITORIAL -> R.layout.widget_v2_editorial_4x4
            BreezeWidgetStyle.WATERCOLOR_GALLERY -> R.layout.widget_v2_watercolor_4x4
        }
    }

    private fun resolveEffectivePalette(
        config: BreezeWidgetConfig,
        palette: BreezeWidgetPalette,
        artwork: WidgetLoadedArtwork?,
        omitBackgroundBitmap: Boolean
    ): BreezeWidgetPalette {
        if (!omitBackgroundBitmap || palette.isDarkSurface) return palette
        return resolveBreezeWidgetPalette(
            config = config.copy(themeMode = BreezeWidgetThemeMode.DARK_ABYSS),
            isAppDark = true,
            coverSeedColor = artwork?.extractedPalette?.dominantAccent,
            coverSecondaryColor = artwork?.extractedPalette?.secondaryAccent,
            coverTertiaryColor = artwork?.extractedPalette?.tertiaryAccent,
            isSystemDark = true
        )
    }

    private fun resolveExactHostDimensionsDp(
        widgetOptions: Bundle?,
        isLandscape: Boolean
    ): Pair<Int, Int> {
        if (widgetOptions != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes: ArrayList<SizeF>? = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    widgetOptions.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    widgetOptions.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                }
            }.getOrNull()
            if (!sizes.isNullOrEmpty()) {
                val chosen = if (isLandscape) {
                    sizes.maxByOrNull { it.width }
                } else {
                    sizes.maxByOrNull { it.height }
                }
                if (chosen != null && chosen.width >= 48f && chosen.height >= 36f) {
                    return chosen.width.toInt() to chosen.height.toInt()
                }
            }
        }
        val minW = widgetOptions?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        val maxW = widgetOptions?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) ?: 0
        val minH = widgetOptions?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        val maxH = widgetOptions?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
        val hostWidthDp = (if (isLandscape && maxW > 0) maxW else minW).takeIf { it > 0 } ?: maxW
        val hostHeightDp = (if (!isLandscape && maxH > 0) maxH else minH).takeIf { it > 0 } ?: maxH
        return hostWidthDp to hostHeightDp
    }

    fun build(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetId: Int,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        artwork: WidgetLoadedArtwork,
        widgetOptions: Bundle? = null,
        stageLyricSlotIndex: Int = 0,
        maxBgEdgeOverridePx: Int? = null,
        forSystemPreview: Boolean = false,
        omitBackgroundBitmap: Boolean = false
    ): RemoteViews {
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (hostWidthDp, hostHeightDp) = resolveExactHostDimensionsDp(widgetOptions, isLandscape)
        val effectivePalette = resolveEffectivePalette(config, palette, artwork, omitBackgroundBitmap)

        // 车机 flavor 物理隔离，直通冻结版 4×2 构建器
        if (BuildConfig.IS_CAR_FLAVOR) {
            return CarWidgetRemoteViewsBuilder.build(
                context = context,
                providerClass = providerClass,
                appWidgetId = appWidgetId,
                config = config,
                snapshot = snapshot,
                palette = effectivePalette,
                artwork = artwork,
                hostWidthDp = hostWidthDp,
                hostHeightDp = hostHeightDp,
                maxBgEdgeOverridePx = maxBgEdgeOverridePx,
                forSystemPreview = forSystemPreview,
                omitBackgroundBitmap = omitBackgroundBitmap,
                openNowPlayingFactory = ::buildOpenNowPlayingPendingIntent,
                broadcastClickBinder = ::bindBroadcastClick
            )
        }

        val bgAlpha = config.sanitizedBackgroundAlpha
        val layoutRes = resolvePhoneLayoutRes(sizeClass, config.style)
        val views = RemoteViews(context.packageName, layoutRes)

        val useSystemOutlineClip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val useLegacyCompactPayload = !useSystemOutlineClip && sizeClass == BreezeWidgetSizeClass.STAGE_4X4
        val isEditorial = config.style == BreezeWidgetStyle.LIQUID_EDITORIAL
        val isEditorialPoster2x2 = isEditorial && sizeClass == BreezeWidgetSizeClass.SQUARE_2X2

        // 1. 背景层（API 31+ 为 RGB_565 2B/px + 4×4 Bayer 微颗粒 + setImageAlpha 零重绘控透明度）
        if (omitBackgroundBitmap) {
            val fallbackBgRes = if (sizeClass == BreezeWidgetSizeClass.CAPSULE_4X1) {
                R.drawable.bg_widget_capsule_preview
            } else {
                R.drawable.bg_widget_concept
            }
            views.setImageViewResource(R.id.widget_bg_image, fallbackBgRes)
            views.setInt(R.id.widget_bg_image, "setImageAlpha", 255)
        } else if (isEditorialPoster2x2 && artwork.primaryCover != null && !artwork.primaryCover.isRecycled) {
            // 2×2 全出血封面海报已有满铺封面层，省略底层模糊背景 Bitmap 进一步压低 IPC 载荷
            views.setImageViewResource(R.id.widget_bg_image, R.drawable.bg_widget_concept)
        } else {
            val rawBgSpec = resolveWidgetBackgroundSpec(
                sizeClass = sizeClass,
                hostWidthDp = hostWidthDp,
                hostHeightDp = hostHeightDp
            )
            val effectiveMaxBgEdge = maxBgEdgeOverridePx ?: when {
                useSystemOutlineClip -> DEFAULT_SYSTEM_OUTLINE_MAX_BG_EDGE_PX
                useLegacyCompactPayload -> DEFAULT_LEGACY_STAGE_4X4_MAX_BG_EDGE_PX
                else -> DEFAULT_LEGACY_MAX_BG_EDGE_PX
            }
            val maxSide = maxOf(rawBgSpec.widthPx, rawBgSpec.heightPx).coerceAtLeast(1)
            val bgScaleDown = if (maxSide > effectiveMaxBgEdge) {
                effectiveMaxBgEdge.toFloat() / maxSide.toFloat()
            } else {
                1f
            }
            val bgBitmap = BreezeWidgetRenderer.renderCardBackground(
                widthPx = (rawBgSpec.widthPx * bgScaleDown).toInt().coerceAtLeast(64),
                heightPx = (rawBgSpec.heightPx * bgScaleDown).toInt().coerceAtLeast(48),
                cornerRadiusPx = rawBgSpec.cornerRadiusPx * bgScaleDown,
                style = config.style,
                palette = effectivePalette,
                coverBitmap = artwork.primaryCover,
                backgroundAlpha = bgAlpha,
                isStage4x4 = sizeClass == BreezeWidgetSizeClass.STAGE_4X4,
                clipToSystemOutline = useSystemOutlineClip
            )
            views.setImageViewBitmap(R.id.widget_bg_image, bgBitmap)
            if (useSystemOutlineClip) {
                views.setInt(R.id.widget_bg_image, "setImageAlpha", (bgAlpha * 255f).toInt().coerceIn(88, 255))
            }
        }

        // 2. 封面 / 明信片舞台图（LIQUID_EDITORIAL 直角 RGB_565 交由系统同心圆角 clipToOutline；WATERCOLOR 倾角三叠卡）
        val isEnWidget = com.concept.music.util.AppLanguageManager.isEnglishUi(context)
        val displayTitle = snapshot.title.ifBlank {
            if (isEnWidget) "BreezeMusic" else BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_TITLE
        }
        val displayArtist = snapshot.artist.ifBlank {
            if (isEnWidget) "Tap to play" else BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE
        }
        val displayLyric = if (isEnWidget && !snapshot.hasActiveSong && snapshot.currentLyric.isBlank()) {
            ""
        } else {
            resolveDisplayLyric(snapshot)
        }
        val showQuality = config.showQualityBadge && snapshot.qualityBadge.isNotBlank()

        when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> {
                val coverBmp = if (isEditorial) {
                    BreezeWidgetRenderer.renderRgb565SquareCover(if (omitBackgroundBitmap) 96 else 128, artwork.primaryCover, effectivePalette)
                } else {
                    BreezeWidgetRenderer.renderCompactArtwork(config.style, artwork.primaryCover, effectivePalette, snapshot.isPlaying)
                }
                views.setImageViewBitmap(R.id.widget_artwork_stage, coverBmp)

                views.setTextViewText(R.id.widget_song_title, displayTitle)
                views.setTextColor(R.id.widget_song_title, effectivePalette.primaryTextArgb)

                val useLyricAsSubtitle = config.showLyric && snapshot.currentLyric.isNotBlank()
                views.setTextViewText(
                    R.id.widget_song_artist,
                    if (useLyricAsSubtitle) snapshot.currentLyric else displayArtist
                )
                views.setTextColor(
                    R.id.widget_song_artist,
                    if (useLyricAsSubtitle) effectivePalette.lyricActiveTextArgb else effectivePalette.secondaryTextArgb
                )

                val isNarrowCapsule = hostWidthDp in 1..NARROW_CAPSULE_HIDE_PREV_WIDTH_DP
                bindNativeQualityBadge(views, showQuality && !isNarrowCapsule, snapshot.qualityBadge, effectivePalette)
                views.setViewVisibility(R.id.widget_btn_prev, if (isNarrowCapsule) View.GONE else View.VISIBLE)

                bindVectorControl(views, R.id.widget_btn_prev, R.drawable.ic_widget_vec_prev, effectivePalette.controlIconTint.toArgb())
                bindVectorPlayButton(views, snapshot.isPlaying, effectivePalette)
                bindVectorControl(views, R.id.widget_btn_next, R.drawable.ic_widget_vec_next, effectivePalette.controlIconTint.toArgb())

                if (!forSystemPreview) {
                    bindBroadcastClick(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 11)
                    bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 12)
                    bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 13)
                }
            }

            BreezeWidgetSizeClass.SQUARE_2X2 -> {
                if (isEditorialPoster2x2) {
                    val posterPx = if (omitBackgroundBitmap) 180 else 256
                    val posterBmp = BreezeWidgetRenderer.renderRgb565SquareCover(posterPx, artwork.primaryCover, effectivePalette)
                    views.setImageViewBitmap(R.id.widget_artwork_stage, posterBmp)
                    views.setInt(R.id.widget_artwork_stage, "setImageAlpha", (bgAlpha * 255f).toInt().coerceIn(140, 255))

                    // 全出血暗幕上恒定纯白高对比文字与图标
                    views.setTextViewText(R.id.widget_song_title, displayTitle)
                    views.setTextColor(R.id.widget_song_title, 0xFFFFFFFF.toInt())
                    views.setTextViewText(R.id.widget_song_artist, displayArtist)
                    views.setTextColor(R.id.widget_song_artist, 0xE0E6F0FF.toInt())

                    bindNativeQualityBadge(views, showQuality, snapshot.qualityBadge, effectivePalette, forceDarkPill = true)
                    bindVectorFavorite(views, snapshot.isFavorite, 0xE6FFFFFF.toInt(), effectivePalette.favoriteActive.toArgb())
                    bindVectorPlayButton(
                        views = views,
                        isPlaying = snapshot.isPlaying,
                        bgColorArgb = 0xF5FFFFFF.toInt(),
                        iconColorArgb = 0xFF101829.toInt()
                    )
                    bindVectorControl(views, R.id.widget_btn_next, R.drawable.ic_widget_vec_next, 0xF2FFFFFF.toInt())
                    if (!forSystemPreview) {
                        bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 20)
                        bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 21)
                        bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 22)
                    }
                } else {
                    // 方向 C 水彩明信片 2×2
                    val stackBmp = BreezeWidgetRenderer.renderSquareOrStageArtwork(
                        widthPx = if (omitBackgroundBitmap) 164 else 232,
                        heightPx = if (omitBackgroundBitmap) 136 else 188,
                        style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
                        primaryCover = artwork.primaryCover,
                        nextCover1 = artwork.nextCover1,
                        nextCover2 = artwork.nextCover2,
                        palette = effectivePalette,
                        isPlaying = snapshot.isPlaying,
                        alignLeft = true
                    )
                    views.setImageViewBitmap(R.id.widget_artwork_stage, stackBmp)
                    views.setTextViewText(R.id.widget_song_title, displayTitle)
                    views.setTextColor(R.id.widget_song_title, effectivePalette.primaryTextArgb)
                    views.setTextViewText(R.id.widget_song_artist, displayArtist)
                    views.setTextColor(R.id.widget_song_artist, effectivePalette.secondaryTextArgb)
                    bindVectorFavorite(views, snapshot.isFavorite, effectivePalette.controlSecondaryTint.toArgb(), effectivePalette.favoriteActive.toArgb())
                    bindVectorPlayButton(views, snapshot.isPlaying, effectivePalette)
                    if (!forSystemPreview) {
                        bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 20)
                        bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 21)
                    }
                }
            }

            BreezeWidgetSizeClass.CARD_4X2 -> {
                val artBmp = if (isEditorial) {
                    BreezeWidgetRenderer.renderRgb565SquareCover(if (omitBackgroundBitmap) 144 else 212, artwork.primaryCover, effectivePalette)
                } else {
                    BreezeWidgetRenderer.renderSquareOrStageArtwork(
                        widthPx = if (omitBackgroundBitmap) 168 else 248,
                        heightPx = if (omitBackgroundBitmap) 144 else 210,
                        style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
                        primaryCover = artwork.primaryCover,
                        nextCover1 = artwork.nextCover1,
                        nextCover2 = artwork.nextCover2,
                        palette = effectivePalette,
                        isPlaying = snapshot.isPlaying,
                        alignLeft = false
                    )
                }
                views.setImageViewBitmap(R.id.widget_artwork_stage, artBmp)
                views.setTextViewText(R.id.widget_song_title, displayTitle)
                views.setTextColor(R.id.widget_song_title, effectivePalette.primaryTextArgb)
                views.setTextViewText(R.id.widget_song_artist, displayArtist)
                views.setTextColor(R.id.widget_song_artist, effectivePalette.secondaryTextArgb)

                bindNativeQualityBadge(views, showQuality && snapshot.hasActiveSong, snapshot.qualityBadge, effectivePalette)

                val compactHeight = hostHeightDp in 1..COMPACT_CARD_4X2_MAX_HEIGHT_DP
                val showLyricNow = config.showLyric && displayLyric.isNotBlank() && !compactHeight
                views.setViewVisibility(R.id.widget_lyric_line, if (showLyricNow) View.VISIBLE else View.GONE)
                if (showLyricNow) {
                    views.setTextViewText(R.id.widget_lyric_line, displayLyric)
                    views.setTextColor(R.id.widget_lyric_line, effectivePalette.lyricActiveTextArgb)
                }

                val isIdle = !snapshot.hasActiveSong
                views.setViewVisibility(R.id.widget_controls_row, if (isIdle) View.GONE else View.VISIBLE)
                views.setViewVisibility(R.id.widget_idle_shortcuts_row, if (isIdle) View.VISIBLE else View.GONE)
                if (isIdle) {
                    val chipBg = if (effectivePalette.isDarkSurface) R.drawable.bg_widget_idle_chip else R.drawable.bg_widget_idle_chip_light
                    views.setInt(R.id.widget_idle_resume, "setBackgroundResource", chipBg)
                    views.setTextColor(R.id.widget_idle_resume, effectivePalette.primaryTextArgb)
                    views.setInt(R.id.widget_idle_daily, "setBackgroundResource", chipBg)
                    views.setTextColor(R.id.widget_idle_daily, effectivePalette.secondaryTextArgb)
                    if (isEnWidget) {
                        views.setTextViewText(R.id.widget_idle_resume, "Resume")
                        views.setTextViewText(R.id.widget_idle_daily, "Daily Mix")
                    }
                    views.setViewVisibility(R.id.widget_btn_favorite, View.INVISIBLE)
                    if (!forSystemPreview) {
                        bindBroadcastClick(context, views, R.id.widget_idle_resume, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 35)
                        views.setOnClickPendingIntent(R.id.widget_idle_daily, buildOpenNowPlayingPendingIntent(context, appWidgetId, 36))
                    }
                } else {
                    views.setViewVisibility(R.id.widget_btn_favorite, View.VISIBLE)
                    bindVectorFavorite(views, snapshot.isFavorite, effectivePalette.controlSecondaryTint.toArgb(), effectivePalette.favoriteActive.toArgb())
                    bindVectorControl(views, R.id.widget_btn_prev, R.drawable.ic_widget_vec_prev, effectivePalette.controlIconTint.toArgb())
                    bindVectorPlayButton(views, snapshot.isPlaying, effectivePalette)
                    bindVectorControl(views, R.id.widget_btn_next, R.drawable.ic_widget_vec_next, effectivePalette.controlIconTint.toArgb())
                    if (!forSystemPreview) {
                        bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 30)
                        bindBroadcastClick(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 31)
                        bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 32)
                        bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 33)
                    }
                }
            }

            BreezeWidgetSizeClass.STAGE_4X4 -> {
                val isIdle = !snapshot.hasActiveSong
                val hasLyricToShow = config.showLyric && (snapshot.currentLyric.isNotBlank() || isIdle)
                val showHeroCenteredMode = !isIdle && !hasLyricToShow

                views.setViewVisibility(R.id.widget_stage_header_row, if (showHeroCenteredMode) View.GONE else View.VISIBLE)
                views.setViewVisibility(R.id.widget_stage_hero_box, if (showHeroCenteredMode) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.widget_lyric_flipper, if (showHeroCenteredMode) View.GONE else View.VISIBLE)
                if (!isEditorial) {
                    views.setViewVisibility(R.id.widget_watercolor_quote_mark, if (showHeroCenteredMode) View.GONE else View.VISIBLE)
                    views.setTextColor(
                        R.id.widget_watercolor_quote_mark,
                        effectivePalette.accentPrimary.copy(alpha = if (effectivePalette.isDarkSurface) 0.48f else 0.36f).toArgb()
                    )
                }

                if (showHeroCenteredMode) {
                    // 纯音乐 / 关闭歌词时居中超大封面艺术态，彻底消除中间黑洞！
                    val heroBmp = if (isEditorial) {
                        BreezeWidgetRenderer.renderRgb565SquareCover(if (omitBackgroundBitmap) 180 else 260, artwork.primaryCover, effectivePalette)
                    } else {
                        BreezeWidgetRenderer.renderSquareOrStageArtwork(
                            widthPx = if (omitBackgroundBitmap) 196 else 276,
                            heightPx = if (omitBackgroundBitmap) 160 else 224,
                            style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
                            primaryCover = artwork.primaryCover,
                            nextCover1 = artwork.nextCover1,
                            nextCover2 = artwork.nextCover2,
                            palette = effectivePalette,
                            isPlaying = snapshot.isPlaying,
                            alignLeft = false
                        )
                    }
                    views.setImageViewBitmap(R.id.widget_artwork_hero, heroBmp)
                    views.setTextViewText(R.id.widget_hero_title, displayTitle)
                    views.setTextColor(R.id.widget_hero_title, effectivePalette.primaryTextArgb)
                    views.setTextViewText(R.id.widget_hero_artist, displayArtist)
                    views.setTextColor(R.id.widget_hero_artist, effectivePalette.secondaryTextArgb)
                } else {
                    val headerArtBmp = if (isEditorial) {
                        BreezeWidgetRenderer.renderRgb565SquareCover(if (omitBackgroundBitmap) 128 else 196, artwork.primaryCover, effectivePalette)
                    } else {
                        BreezeWidgetRenderer.renderSquareOrStageArtwork(
                            widthPx = if (omitBackgroundBitmap) 156 else 230,
                            heightPx = if (omitBackgroundBitmap) 132 else 196,
                            style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
                            primaryCover = artwork.primaryCover,
                            nextCover1 = artwork.nextCover1,
                            nextCover2 = artwork.nextCover2,
                            palette = effectivePalette,
                            isPlaying = snapshot.isPlaying,
                            alignLeft = false
                        )
                    }
                    views.setImageViewBitmap(R.id.widget_artwork_stage, headerArtBmp)
                    views.setTextViewText(R.id.widget_song_title, displayTitle)
                    views.setTextColor(R.id.widget_song_title, effectivePalette.primaryTextArgb)
                    views.setTextViewText(R.id.widget_song_artist, displayArtist)
                    views.setTextColor(R.id.widget_song_artist, effectivePalette.secondaryTextArgb)
                    bindNativeQualityBadge(views, showQuality && snapshot.hasActiveSong, snapshot.qualityBadge, effectivePalette)

                    val albumText = snapshot.album.trim()
                    val showAlbum = albumText.isNotBlank() && albumText != displayTitle
                    views.setViewVisibility(R.id.widget_song_album, if (showAlbum) View.VISIBLE else View.GONE)
                    if (showAlbum) {
                        views.setTextViewText(R.id.widget_song_album, albumText)
                        views.setTextColor(R.id.widget_song_album, effectivePalette.lyricDimTextArgb)
                    }

                    val compactStageHeight = isCompactStageHeight(hostHeightDp)
                    val safeSlot = stageLyricSlotIndex and 1
                    bindStageLyricSlotV2(views, slot = 0, config = config, snapshot = snapshot, palette = effectivePalette, compactStageHeight = compactStageHeight)
                    bindStageLyricSlotV2(views, slot = 1, config = config, snapshot = snapshot, palette = effectivePalette, compactStageHeight = compactStageHeight)
                    views.setDisplayedChild(R.id.widget_lyric_flipper, safeSlot)
                }

                // 空态三大快捷胶囊
                views.setViewVisibility(R.id.widget_idle_shortcuts_row, if (isIdle) View.VISIBLE else View.GONE)
                if (isIdle) {
                    val chipBg = if (effectivePalette.isDarkSurface) R.drawable.bg_widget_idle_chip else R.drawable.bg_widget_idle_chip_light
                    listOf(R.id.widget_idle_resume, R.id.widget_idle_daily, R.id.widget_idle_fm).forEach { id ->
                        views.setInt(id, "setBackgroundResource", chipBg)
                    }
                    views.setTextColor(R.id.widget_idle_resume, effectivePalette.primaryTextArgb)
                    views.setTextColor(R.id.widget_idle_daily, effectivePalette.secondaryTextArgb)
                    views.setTextColor(R.id.widget_idle_fm, effectivePalette.secondaryTextArgb)
                    if (isEnWidget) {
                        views.setTextViewText(R.id.widget_idle_resume, "Resume")
                        views.setTextViewText(R.id.widget_idle_daily, "Daily Mix")
                        views.setTextViewText(R.id.widget_idle_fm, "FM")
                    }
                    if (!forSystemPreview) {
                        bindBroadcastClick(context, views, R.id.widget_idle_resume, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 46)
                        val openApp = buildOpenNowPlayingPendingIntent(context, appWidgetId, 47)
                        views.setOnClickPendingIntent(R.id.widget_idle_daily, openApp)
                        views.setOnClickPendingIntent(R.id.widget_idle_fm, openApp)
                    }
                }

                val modeDrawable = when (snapshot.playMode) {
                    PlayMode.REPEAT_ALL -> R.drawable.ic_widget_vec_mode_list
                    PlayMode.REPEAT_ONE -> R.drawable.ic_widget_vec_mode_single
                    PlayMode.SHUFFLE -> R.drawable.ic_widget_vec_mode_shuffle
                }
                bindVectorControl(views, R.id.widget_btn_play_mode, modeDrawable, effectivePalette.controlSecondaryTint.toArgb())
                bindVectorControl(views, R.id.widget_btn_prev, R.drawable.ic_widget_vec_prev, effectivePalette.controlIconTint.toArgb())
                bindVectorPlayButton(views, snapshot.isPlaying, effectivePalette)
                bindVectorControl(views, R.id.widget_btn_next, R.drawable.ic_widget_vec_next, effectivePalette.controlIconTint.toArgb())
                bindVectorFavorite(views, snapshot.isFavorite, effectivePalette.controlSecondaryTint.toArgb(), effectivePalette.favoriteActive.toArgb())

                if (!forSystemPreview) {
                    bindBroadcastClick(context, views, R.id.widget_btn_play_mode, providerClass, BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE, appWidgetId, 40)
                    bindBroadcastClick(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 41)
                    bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 42)
                    bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 43)
                    bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 44)
                }
            }
        }

        // 卡片主区域点击直达全屏沉浸播放页（保留 singleTask 栈与 Android 12+ Morph 动画）
        if (!forSystemPreview) {
            val openNowPlayingPending = buildOpenNowPlayingPendingIntent(context, appWidgetId, sizeClass.ordinal)
            views.setOnClickPendingIntent(android.R.id.background, openNowPlayingPending)
            views.setOnClickPendingIntent(R.id.widget_artwork_stage, openNowPlayingPending)
            if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4) {
                views.setOnClickPendingIntent(R.id.widget_artwork_hero, openNowPlayingPending)
            }
        }
        return views
    }

    fun buildLightweightFallback(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetId: Int,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        artwork: WidgetLoadedArtwork,
        widgetOptions: Bundle? = null,
        stageLyricSlotIndex: Int = 0
    ): RemoteViews = build(
        context = context,
        sizeClass = sizeClass,
        providerClass = providerClass,
        appWidgetId = appWidgetId,
        config = config,
        snapshot = snapshot,
        palette = palette,
        artwork = artwork,
        widgetOptions = widgetOptions,
        stageLyricSlotIndex = stageLyricSlotIndex,
        forSystemPreview = false,
        omitBackgroundBitmap = true
    )

    /**
     * 轻量局部歌词刷新（已修复存量 Bug：新增 `omitBackgroundBitmap` 判定，浅色降级暗底时自动切暗色高对比文字色盘）。
     */
    fun buildPartialLyricUpdate(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        widgetOptions: Bundle?,
        targetStageSlotIndex: Int,
        omitBackgroundBitmap: Boolean = false
    ): RemoteViews? {
        if (!config.showLyric) return null
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (_, hostHeightDp) = resolveExactHostDimensionsDp(widgetOptions, isLandscape)
        val effectivePalette = resolveEffectivePalette(config, palette, null, omitBackgroundBitmap)

        if (BuildConfig.IS_CAR_FLAVOR) {
            return if (sizeClass == BreezeWidgetSizeClass.CARD_4X2) {
                CarWidgetRemoteViewsBuilder.buildPartialLyric(context, snapshot, effectivePalette, hostHeightDp)
            } else null
        }

        val displayLyric = resolveDisplayLyric(snapshot)
        val layoutRes = resolvePhoneLayoutRes(sizeClass, config.style)
        return when (sizeClass) {
            BreezeWidgetSizeClass.STAGE_4X4 -> {
                if (snapshot.hasActiveSong && snapshot.currentLyric.isBlank()) {
                    return null // 从有词切无词应走全量刷新切居中大封面
                }
                val views = RemoteViews(context.packageName, layoutRes)
                val compactStageHeight = isCompactStageHeight(hostHeightDp)
                val nextSlot = targetStageSlotIndex and 1
                bindStageLyricSlotV2(
                    views = views,
                    slot = nextSlot,
                    config = config,
                    snapshot = snapshot,
                    palette = effectivePalette,
                    compactStageHeight = compactStageHeight
                )
                views.setDisplayedChild(R.id.widget_lyric_flipper, nextSlot)
                views
            }
            BreezeWidgetSizeClass.CARD_4X2 -> {
                val compactHeight = hostHeightDp in 1..COMPACT_CARD_4X2_MAX_HEIGHT_DP
                val views = RemoteViews(context.packageName, layoutRes)
                val showNow = displayLyric.isNotBlank() && !compactHeight
                views.setViewVisibility(R.id.widget_lyric_line, if (showNow) View.VISIBLE else View.GONE)
                if (showNow) {
                    views.setTextViewText(R.id.widget_lyric_line, displayLyric)
                    views.setTextColor(R.id.widget_lyric_line, effectivePalette.lyricActiveTextArgb)
                }
                views
            }
            BreezeWidgetSizeClass.CAPSULE_4X1 -> {
                val views = RemoteViews(context.packageName, layoutRes)
                val useLyric = snapshot.currentLyric.isNotBlank()
                val displayArtist = snapshot.artist.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE }
                views.setTextViewText(
                    R.id.widget_song_artist,
                    if (useLyric) snapshot.currentLyric else displayArtist
                )
                views.setTextColor(
                    R.id.widget_song_artist,
                    if (useLyric) effectivePalette.lyricActiveTextArgb else effectivePalette.secondaryTextArgb
                )
                views
            }
            BreezeWidgetSizeClass.SQUARE_2X2 -> null
        }
    }

    /**
     * 轻量局部控钮刷新（零 Bitmap 重传！纯 VectorDrawable + setColorFilter，IPC < 2 KB；并彻底消除旧版 `alignLeft` 封面跳位 Bug）。
     */
    fun buildPartialControlsUpdate(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        artwork: WidgetLoadedArtwork?,
        playChanged: Boolean,
        favChanged: Boolean,
        modeChanged: Boolean,
        omitBackgroundBitmap: Boolean = false
    ): RemoteViews? {
        val effectivePalette = resolveEffectivePalette(config, palette, artwork, omitBackgroundBitmap)
        if (BuildConfig.IS_CAR_FLAVOR) {
            return if (sizeClass == BreezeWidgetSizeClass.CARD_4X2) {
                CarWidgetRemoteViewsBuilder.buildPartialControls(context, snapshot, effectivePalette, playChanged, favChanged, omitBackgroundBitmap)
            } else null
        }
        val relevant = when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> playChanged
            BreezeWidgetSizeClass.SQUARE_2X2, BreezeWidgetSizeClass.CARD_4X2 -> playChanged || favChanged
            BreezeWidgetSizeClass.STAGE_4X4 -> playChanged || favChanged || modeChanged
        }
        if (!relevant) return null

        val layoutRes = resolvePhoneLayoutRes(sizeClass, config.style)
        val views = RemoteViews(context.packageName, layoutRes)
        val isEditorialPoster2x2 = config.style == BreezeWidgetStyle.LIQUID_EDITORIAL && sizeClass == BreezeWidgetSizeClass.SQUARE_2X2

        if (playChanged) {
            if (isEditorialPoster2x2) {
                bindVectorPlayButton(views, snapshot.isPlaying, bgColorArgb = 0xF5FFFFFF.toInt(), iconColorArgb = 0xFF101829.toInt())
            } else {
                bindVectorPlayButton(views, snapshot.isPlaying, effectivePalette)
            }
        }
        if (favChanged && sizeClass != BreezeWidgetSizeClass.CAPSULE_4X1) {
            val inactiveTint = if (isEditorialPoster2x2) 0xE6FFFFFF.toInt() else effectivePalette.controlSecondaryTint.toArgb()
            bindVectorFavorite(views, snapshot.isFavorite, inactiveTint, effectivePalette.favoriteActive.toArgb())
        }
        if (modeChanged && sizeClass == BreezeWidgetSizeClass.STAGE_4X4) {
            val modeDrawable = when (snapshot.playMode) {
                PlayMode.REPEAT_ALL -> R.drawable.ic_widget_vec_mode_list
                PlayMode.REPEAT_ONE -> R.drawable.ic_widget_vec_mode_single
                PlayMode.SHUFFLE -> R.drawable.ic_widget_vec_mode_shuffle
            }
            bindVectorControl(views, R.id.widget_btn_play_mode, modeDrawable, effectivePalette.controlSecondaryTint.toArgb())
        }
        return views
    }

    private fun bindVectorControl(views: RemoteViews, viewId: Int, drawableRes: Int, tintArgb: Int) {
        views.setImageViewResource(viewId, drawableRes)
        views.setInt(viewId, "setColorFilter", tintArgb)
    }

    private fun bindVectorFavorite(views: RemoteViews, isFavorite: Boolean, inactiveTintArgb: Int, activeTintArgb: Int) {
        views.setImageViewResource(
            R.id.widget_btn_favorite,
            if (isFavorite) R.drawable.ic_widget_vec_heart_on else R.drawable.ic_widget_vec_heart_off
        )
        views.setInt(R.id.widget_btn_favorite, "setColorFilter", if (isFavorite) activeTintArgb else inactiveTintArgb)
    }

    private fun bindVectorPlayButton(views: RemoteViews, isPlaying: Boolean, palette: BreezeWidgetPalette) {
        bindVectorPlayButton(
            views = views,
            isPlaying = isPlaying,
            bgColorArgb = palette.playButtonStart.toArgb(),
            iconColorArgb = palette.playButtonIcon.toArgb()
        )
    }

    private fun bindVectorPlayButton(views: RemoteViews, isPlaying: Boolean, bgColorArgb: Int, iconColorArgb: Int) {
        // Material 3 Expressive 形态变换：暂停态饱满圆卵 / 播放态圆润软方 Squircle，纯矢量零 Bitmap！
        views.setImageViewResource(
            R.id.widget_btn_play_bg,
            if (isPlaying) R.drawable.bg_widget_play_squircle else R.drawable.bg_widget_play_circle
        )
        views.setInt(R.id.widget_btn_play_bg, "setColorFilter", bgColorArgb)
        views.setImageViewResource(
            R.id.widget_btn_play_icon,
            if (isPlaying) R.drawable.ic_widget_vec_pause else R.drawable.ic_widget_vec_play
        )
        views.setInt(R.id.widget_btn_play_icon, "setColorFilter", iconColorArgb)
    }

    private fun bindNativeQualityBadge(
        views: RemoteViews,
        visible: Boolean,
        badgeText: String,
        palette: BreezeWidgetPalette,
        forceDarkPill: Boolean = false
    ) {
        views.setViewVisibility(R.id.widget_quality_badge_text, if (visible) View.VISIBLE else View.GONE)
        if (!visible) return
        views.setTextViewText(R.id.widget_quality_badge_text, badgeText.uppercase())
        val useDark = forceDarkPill || palette.isDarkSurface
        views.setInt(
            R.id.widget_quality_badge_text,
            "setBackgroundResource",
            if (useDark) R.drawable.bg_widget_quality_pill else R.drawable.bg_widget_quality_pill_light
        )
        val (_, fg) = resolveQualityBadgeColorPair(badgeText, palette)
        val textArgb = if (forceDarkPill && !palette.isDarkSurface) {
            if (badgeText.contains("HI-RES", ignoreCase = true)) 0xFFF6CE72.toInt() else 0xFFFFFFFF.toInt()
        } else {
            fg.toArgb()
        }
        views.setTextColor(R.id.widget_quality_badge_text, textArgb)
    }

    private fun resolveDisplayLyric(snapshot: BreezeWidgetPlaybackSnapshot): String = when {
        snapshot.currentLyric.isNotBlank() -> snapshot.currentLyric
        !snapshot.hasActiveSong -> BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_LYRIC
        else -> ""
    }

    private fun bindStageLyricSlotV2(
        views: RemoteViews,
        slot: Int,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        compactStageHeight: Boolean
    ) {
        val prevId = if (slot == 0) R.id.widget_lyric_prev_0 else R.id.widget_lyric_prev_1
        val curId = if (slot == 0) R.id.widget_lyric_line_0 else R.id.widget_lyric_line_1
        val transId = if (slot == 0) R.id.widget_lyric_trans_0 else R.id.widget_lyric_trans_1
        val nextId = if (slot == 0) R.id.widget_lyric_next_0 else R.id.widget_lyric_next_1

        val displayLyric = resolveDisplayLyric(snapshot)
        val trans = snapshot.lyricTranslation.trim()
        val showLyricsBlock = config.showLyric
        val showPrev = showLyricsBlock && !compactStageHeight && snapshot.prevLyric.isNotBlank() && trans.isBlank()
        val showCur = showLyricsBlock && displayLyric.isNotBlank()
        val showTrans = showLyricsBlock && trans.isNotBlank()
        val showNext = showLyricsBlock && !compactStageHeight && snapshot.nextLyric.isNotBlank()

        views.setViewVisibility(prevId, if (showPrev) View.VISIBLE else View.GONE)
        views.setViewVisibility(curId, if (showCur) View.VISIBLE else View.GONE)
        views.setViewVisibility(transId, if (showTrans) View.VISIBLE else View.GONE)
        views.setViewVisibility(nextId, if (showNext) View.VISIBLE else View.GONE)

        if (showPrev) {
            views.setTextViewText(prevId, snapshot.prevLyric)
            views.setTextColor(prevId, palette.lyricDimTextArgb)
        }
        if (showCur) {
            views.setTextViewText(curId, displayLyric)
            views.setTextColor(
                curId,
                if (config.style == BreezeWidgetStyle.WATERCOLOR_GALLERY) palette.primaryTextArgb else palette.lyricActiveTextArgb
            )
        }
        if (showTrans) {
            views.setTextViewText(transId, trans)
            views.setTextColor(transId, palette.secondaryTextArgb)
        }
        if (showNext) {
            views.setTextViewText(nextId, snapshot.nextLyric)
            views.setTextColor(nextId, palette.lyricDimTextArgb)
        }
    }

    private fun buildOpenNowPlayingPendingIntent(
        context: Context,
        appWidgetId: Int,
        slotOffset: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = BreezeWidgetActions.ACTION_OPEN_NOW_PLAYING
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(BreezeWidgetActions.EXTRA_OPEN_NOW_PLAYING, true)
            SecurityGuards.signInternalIntent(context, this)
        }
        val reqCode = 30_000 + (appWidgetId and 0x0FFF) * 8 + slotOffset
        return PendingIntent.getActivity(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun bindBroadcastClick(
        context: Context,
        views: RemoteViews,
        viewId: Int,
        providerClass: Class<*>,
        action: String,
        appWidgetId: Int,
        actionSlot: Int
    ) {
        val targetClass = if (providerClass == ConceptMusicWidgetProvider::class.java) {
            ConceptMusicWidgetProvider::class.java
        } else {
            providerClass
        }
        val intent = Intent(context, targetClass).apply {
            this.action = action
            setPackage(context.packageName)
            SecurityGuards.signInternalIntent(context, this)
        }
        val reqCode = 10_000 + (appWidgetId and 0x0FFF) * 64 + actionSlot
        val pending = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(viewId, pending)
    }
}
