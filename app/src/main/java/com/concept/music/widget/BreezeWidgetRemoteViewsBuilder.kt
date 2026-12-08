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
import com.concept.music.MainActivity
import com.concept.music.R
import com.concept.music.service.ConceptMusicWidgetProvider
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.util.SecurityGuards

internal object BreezeWidgetRemoteViewsBuilder {

    internal const val DEFAULT_SYSTEM_OUTLINE_MAX_BG_EDGE_PX = 208
    internal const val DEFAULT_LEGACY_MAX_BG_EDGE_PX = 264
    internal const val DEFAULT_LEGACY_STAGE_4X4_MAX_BG_EDGE_PX = 200
    internal const val COMPACT_CARD_4X2_MAX_HEIGHT_DP = 95
    internal const val COMPACT_STAGE_4X4_MAX_HEIGHT_DP = 255

    internal fun isCompactStageHeight(hostHeightDp: Int): Boolean =
        hostHeightDp in 1..COMPACT_STAGE_4X4_MAX_HEIGHT_DP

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
        val bgAlpha = config.sanitizedBackgroundAlpha
        val effectivePalette = if (omitBackgroundBitmap && !palette.isDarkSurface) {
            resolveBreezeWidgetPalette(
                config = config.copy(themeMode = BreezeWidgetThemeMode.DARK_ABYSS),
                isAppDark = true,
                coverSeedColor = artwork.extractedPalette?.dominantAccent,
                coverSecondaryColor = artwork.extractedPalette?.secondaryAccent,
                coverTertiaryColor = artwork.extractedPalette?.tertiaryAccent,
                isSystemDark = true
            )
        } else {
            palette
        }

        val layoutRes = when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> R.layout.widget_breeze_compact
            BreezeWidgetSizeClass.SQUARE_2X2 -> R.layout.widget_breeze_square
            BreezeWidgetSizeClass.CARD_4X2 -> R.layout.widget_concept_music
            BreezeWidgetSizeClass.STAGE_4X4 -> R.layout.widget_breeze_stage
        }
        val views = RemoteViews(context.packageName, layoutRes)

        val useSystemOutlineClip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val useLegacyCompactPayload = !useSystemOutlineClip && sizeClass == BreezeWidgetSizeClass.STAGE_4X4

        // 1. 离屏精绘等比背景底图 + Binder IPC 内存红线保护：
        //    - 异常降级模式（omitBackgroundBitmap = true）直接使用零位图载荷的 XML 矢量圆角底衬，彻底规避 TransactionTooLargeException；
        //    - Android 12+ 启用系统硬件 Outline 实时圆角裁切，底图压紧至 208px 边长；
        //    - Android 8–11 4×4 压缩至 200px 边长（配合舞台与控钮像素预算压低至 < 450 KB），远离 1MB Binder 事务上限。
        if (omitBackgroundBitmap) {
            val fallbackBgRes = if (sizeClass == BreezeWidgetSizeClass.CAPSULE_4X1) {
                R.drawable.bg_widget_capsule_preview
            } else {
                R.drawable.bg_widget_concept
            }
            views.setImageViewResource(R.id.widget_bg_image, fallbackBgRes)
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
        }

        // 2. 离屏精绘核心舞台图（黑胶封套 / 菱形光晕封面 / 水彩队列叠卡）
        val stageBitmap = when {
            omitBackgroundBitmap && sizeClass != BreezeWidgetSizeClass.CAPSULE_4X1 -> {
                BreezeWidgetRenderer.renderSquareOrStageArtwork(
                    widthPx = 160,
                    heightPx = 128,
                    style = config.style,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = effectivePalette,
                    isPlaying = snapshot.isPlaying,
                    alignLeft = sizeClass == BreezeWidgetSizeClass.SQUARE_2X2
                )
            }
            useLegacyCompactPayload -> {
                BreezeWidgetRenderer.renderSquareOrStageArtwork(
                    widthPx = 200,
                    heightPx = 160,
                    style = config.style,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = effectivePalette,
                    isPlaying = snapshot.isPlaying,
                    alignLeft = false
                )
            }
            else -> {
                BreezeWidgetRenderer.renderArtworkStage(
                    sizeClass = sizeClass,
                    style = config.style,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = effectivePalette,
                    isPlaying = snapshot.isPlaying
                )
            }
        }
        views.setImageViewBitmap(R.id.widget_artwork_stage, stageBitmap)

        // 3. 文本内容与主题对比度着色
        val displayTitle = snapshot.title.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_TITLE }
        val displayArtist = snapshot.artist.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE }
        val displayLyric = resolveDisplayLyric(snapshot)

        views.setTextViewText(R.id.widget_song_title, displayTitle)
        views.setTextColor(R.id.widget_song_title, effectivePalette.primaryTextArgb)

        views.setTextViewText(R.id.widget_song_artist, displayArtist)
        views.setTextColor(R.id.widget_song_artist, effectivePalette.secondaryTextArgb)

        // 4. 分尺寸填充专属元素与纯粹无框圆润饱满控钮（彻底移除卡顿条形进度条与按钮外框）
        val showQuality = config.showQualityBadge && snapshot.qualityBadge.isNotBlank()
        val favIcon = if (snapshot.isFavorite) {
            BreezeWidgetControlIcon.FAVORITE_ON
        } else {
            BreezeWidgetControlIcon.FAVORITE_OFF
        }

        when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> {
                val useLyricAsSubtitle = config.showLyric && snapshot.currentLyric.isNotBlank()
                views.setTextViewText(
                    R.id.widget_song_artist,
                    if (useLyricAsSubtitle) snapshot.currentLyric else displayArtist
                )
                views.setTextColor(
                    R.id.widget_song_artist,
                    if (useLyricAsSubtitle) effectivePalette.lyricActiveTextArgb else effectivePalette.secondaryTextArgb
                )

                bindQualityBadge(views, showQuality && hostWidthDp !in 1..220, snapshot.qualityBadge, effectivePalette)

                val playSize = if (omitBackgroundBitmap) 76 else 108
                val auxSize = if (omitBackgroundBitmap) 64 else 88
                val playBmp = BreezeWidgetRenderer.renderPlayButton(
                    sizePx = playSize,
                    isPlaying = snapshot.isPlaying,
                    palette = effectivePalette
                )
                val prevBmp = BreezeWidgetRenderer.renderControlButton(
                    icon = BreezeWidgetControlIcon.PREV,
                    sizePx = auxSize,
                    palette = effectivePalette
                )
                val nextBmp = BreezeWidgetRenderer.renderControlButton(
                    icon = BreezeWidgetControlIcon.NEXT,
                    sizePx = auxSize,
                    palette = effectivePalette
                )
                views.setImageViewBitmap(R.id.widget_btn_play, playBmp)
                views.setImageViewBitmap(R.id.widget_btn_prev, prevBmp)
                views.setImageViewBitmap(R.id.widget_btn_next, nextBmp)

                if (!forSystemPreview) {
                    bindBroadcastClick(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 11)
                    bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 12)
                    bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 13)
                }
            }

            BreezeWidgetSizeClass.SQUARE_2X2 -> {
                val playSize = if (omitBackgroundBitmap) 80 else 114
                val favSize = if (omitBackgroundBitmap) 64 else 84
                val playBmp = BreezeWidgetRenderer.renderPlayButton(
                    sizePx = playSize,
                    isPlaying = snapshot.isPlaying,
                    palette = effectivePalette
                )
                val favBmp = BreezeWidgetRenderer.renderControlButton(
                    icon = favIcon,
                    sizePx = favSize,
                    palette = effectivePalette
                )
                views.setImageViewBitmap(R.id.widget_btn_play, playBmp)
                views.setImageViewBitmap(R.id.widget_btn_favorite, favBmp)
                if (!forSystemPreview) {
                    bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 20)
                    bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 21)
                }
            }

            BreezeWidgetSizeClass.CARD_4X2 -> {
                bindQualityBadge(views, showQuality, snapshot.qualityBadge, effectivePalette)

                val compactHeight = hostHeightDp in 1..COMPACT_CARD_4X2_MAX_HEIGHT_DP
                val showLyricNow = config.showLyric && displayLyric.isNotBlank() && !compactHeight
                views.setViewVisibility(R.id.widget_lyric_line, if (showLyricNow) View.VISIBLE else View.GONE)
                if (showLyricNow) {
                    views.setTextViewText(R.id.widget_lyric_line, displayLyric)
                    views.setTextColor(R.id.widget_lyric_line, effectivePalette.lyricActiveTextArgb)
                }

                val auxSize = if (omitBackgroundBitmap) 66 else 92
                val playSize = if (omitBackgroundBitmap) 84 else 120
                views.setImageViewBitmap(
                    R.id.widget_btn_favorite,
                    BreezeWidgetRenderer.renderControlButton(favIcon, auxSize, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_prev,
                    BreezeWidgetRenderer.renderControlButton(BreezeWidgetControlIcon.PREV, auxSize, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_play,
                    BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_next,
                    BreezeWidgetRenderer.renderControlButton(BreezeWidgetControlIcon.NEXT, auxSize, effectivePalette)
                )

                if (!forSystemPreview) {
                    bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 30)
                    bindBroadcastClick(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 31)
                    bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 32)
                    bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 33)
                }
            }

            BreezeWidgetSizeClass.STAGE_4X4 -> {
                val badgeHeightPx = when {
                    omitBackgroundBitmap -> 26
                    useLegacyCompactPayload -> 28
                    else -> 34
                }
                bindQualityBadge(views, showQuality, snapshot.qualityBadge, effectivePalette, heightPx = badgeHeightPx)

                // 上排右侧专辑副标题（有专辑信息时展示，清爽不堆砌）
                val albumText = snapshot.album.trim()
                val showAlbum = albumText.isNotBlank() && albumText != displayTitle
                views.setViewVisibility(R.id.widget_song_album, if (showAlbum) View.VISIBLE else View.GONE)
                if (showAlbum) {
                    views.setTextViewText(R.id.widget_song_album, albumText)
                    views.setTextColor(R.id.widget_song_album, effectivePalette.lyricDimTextArgb)
                }

                // 中央双槽 ViewFlipper 沉浸歌词舞台：全量刷新时静默同步当前双槽，与局部更新共享同一高度阈值
                val compactStageHeight = isCompactStageHeight(hostHeightDp)
                val safeSlot = stageLyricSlotIndex and 1
                bindStageLyricSlot(views, slot = 0, config = config, snapshot = snapshot, palette = effectivePalette, compactStageHeight = compactStageHeight)
                bindStageLyricSlot(views, slot = 1, config = config, snapshot = snapshot, palette = effectivePalette, compactStageHeight = compactStageHeight)
                views.setDisplayedChild(R.id.widget_lyric_flipper, safeSlot)

                val modeIcon = when (snapshot.playMode) {
                    PlayMode.REPEAT_ALL -> BreezeWidgetControlIcon.PLAY_MODE_LIST
                    PlayMode.REPEAT_ONE -> BreezeWidgetControlIcon.PLAY_MODE_SINGLE
                    PlayMode.SHUFFLE -> BreezeWidgetControlIcon.PLAY_MODE_SHUFFLE
                }
                val modeFavSize = when {
                    omitBackgroundBitmap -> 60
                    useLegacyCompactPayload -> 66
                    else -> 96
                }
                val skipSize = when {
                    omitBackgroundBitmap -> 64
                    useLegacyCompactPayload -> 72
                    else -> 102
                }
                val playSize = when {
                    omitBackgroundBitmap -> 80
                    useLegacyCompactPayload -> 92
                    else -> 136
                }
                views.setImageViewBitmap(
                    R.id.widget_btn_play_mode,
                    BreezeWidgetRenderer.renderControlButton(modeIcon, modeFavSize, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_prev,
                    BreezeWidgetRenderer.renderControlButton(BreezeWidgetControlIcon.PREV, skipSize, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_play,
                    BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_next,
                    BreezeWidgetRenderer.renderControlButton(BreezeWidgetControlIcon.NEXT, skipSize, effectivePalette)
                )
                views.setImageViewBitmap(
                    R.id.widget_btn_favorite,
                    BreezeWidgetRenderer.renderControlButton(favIcon, modeFavSize, effectivePalette)
                )

                if (!forSystemPreview) {
                    bindBroadcastClick(context, views, R.id.widget_btn_play_mode, providerClass, BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE, appWidgetId, 40)
                    bindBroadcastClick(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 41)
                    bindBroadcastClick(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 42)
                    bindBroadcastClick(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 43)
                    bindBroadcastClick(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 44)
                }
            }
        }

        // 5. 卡片主区域点击直达全屏沉浸播放页（附 256-bit 内部 IPC 能力令牌；系统选择器静态预览跳过无用 PendingIntent）
        if (!forSystemPreview) {
            val openNowPlayingPending = buildOpenNowPlayingPendingIntent(context, appWidgetId, sizeClass.ordinal)
            views.setOnClickPendingIntent(android.R.id.background, openNowPlayingPending)
            views.setOnClickPendingIntent(R.id.widget_artwork_stage, openNowPlayingPending)
        }

        return views
    }

    /**
     * 轻量异常兜底构建（省略全幅背景大图并精简舞台/控钮位图尺寸，单次 Binder 载荷 < 150 KB），
     * 专供 `updateAppWidget` 发生 `TransactionTooLargeException` 或 OEM 内存限制失败时降级推送。
     */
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
     * 轻量局部歌词刷新 RemoteViews（专供 AppWidgetManager.partiallyUpdateAppWidget 使用）：
     * - 4×4 仅写入非活跃缓冲槽并切换 ViewFlipper，触发原生 GPU 平滑上推滚动动效，背景/封面/按钮零闪烁、~0.5ms 完成；
     * - 4×2 / 4×1 仅替换单行歌词文本，极大降低高频换行功耗；
     * - 与全量 build() 共享完全一致的宿主高度解析（含 OPTION_APPWIDGET_SIZES）与 compactStageHeight 阈值，消除换行闪烁显隐。
     */
    fun buildPartialLyricUpdate(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        widgetOptions: Bundle?,
        targetStageSlotIndex: Int
    ): RemoteViews? {
        if (!config.showLyric) return null
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (_, hostHeightDp) = resolveExactHostDimensionsDp(widgetOptions, isLandscape)
        val displayLyric = resolveDisplayLyric(snapshot)

        return when (sizeClass) {
            BreezeWidgetSizeClass.STAGE_4X4 -> {
                val views = RemoteViews(context.packageName, R.layout.widget_breeze_stage)
                val compactStageHeight = isCompactStageHeight(hostHeightDp)
                val nextSlot = targetStageSlotIndex and 1
                bindStageLyricSlot(
                    views = views,
                    slot = nextSlot,
                    config = config,
                    snapshot = snapshot,
                    palette = palette,
                    compactStageHeight = compactStageHeight,
                    includeAccentBar = false
                )
                views.setDisplayedChild(R.id.widget_lyric_flipper, nextSlot)
                views
            }
            BreezeWidgetSizeClass.CARD_4X2 -> {
                val compactHeight = hostHeightDp in 1..COMPACT_CARD_4X2_MAX_HEIGHT_DP
                val views = RemoteViews(context.packageName, R.layout.widget_concept_music)
                val showNow = displayLyric.isNotBlank() && !compactHeight
                views.setViewVisibility(R.id.widget_lyric_line, if (showNow) View.VISIBLE else View.GONE)
                if (showNow) {
                    views.setTextViewText(R.id.widget_lyric_line, displayLyric)
                    views.setTextColor(R.id.widget_lyric_line, palette.lyricActiveTextArgb)
                }
                views
            }
            BreezeWidgetSizeClass.CAPSULE_4X1 -> {
                val views = RemoteViews(context.packageName, R.layout.widget_breeze_compact)
                val useLyric = snapshot.currentLyric.isNotBlank()
                val displayArtist = snapshot.artist.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE }
                views.setTextViewText(
                    R.id.widget_song_artist,
                    if (useLyric) snapshot.currentLyric else displayArtist
                )
                views.setTextColor(
                    R.id.widget_song_artist,
                    if (useLyric) palette.lyricActiveTextArgb else palette.secondaryTextArgb
                )
                views
            }
            BreezeWidgetSizeClass.SQUARE_2X2 -> null
        }
    }

    /**
     * 轻量局部控钮刷新 RemoteViews（专供播放/暂停、收藏、循环模式单态切换走 `partiallyUpdateAppWidget`）：
     * - 仅替换发生变更的图标位图（播放态切换同步更新 `artworkStage` 保持 100% 原始微光视觉），免除 ~500KB 背景底图与文本/PendingIntent 重建传输。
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
        val layoutRes = when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> if (playChanged) R.layout.widget_breeze_compact else return null
            BreezeWidgetSizeClass.SQUARE_2X2 -> if (playChanged || favChanged) R.layout.widget_breeze_square else return null
            BreezeWidgetSizeClass.CARD_4X2 -> if (playChanged || favChanged) R.layout.widget_concept_music else return null
            BreezeWidgetSizeClass.STAGE_4X4 -> if (playChanged || favChanged || modeChanged) R.layout.widget_breeze_stage else return null
        }
        val effectivePalette = if (omitBackgroundBitmap && !palette.isDarkSurface) {
            resolveBreezeWidgetPalette(
                config = config.copy(themeMode = BreezeWidgetThemeMode.DARK_ABYSS),
                isAppDark = true,
                coverSeedColor = artwork?.extractedPalette?.dominantAccent,
                coverSecondaryColor = artwork?.extractedPalette?.secondaryAccent,
                coverTertiaryColor = artwork?.extractedPalette?.tertiaryAccent,
                isSystemDark = true
            )
        } else {
            palette
        }
        val views = RemoteViews(context.packageName, layoutRes)
        val useLegacyCompactPayload = Build.VERSION.SDK_INT < Build.VERSION_CODES.S && sizeClass == BreezeWidgetSizeClass.STAGE_4X4
        val favIcon = if (snapshot.isFavorite) {
            BreezeWidgetControlIcon.FAVORITE_ON
        } else {
            BreezeWidgetControlIcon.FAVORITE_OFF
        }

        if (playChanged && artwork != null) {
            val stageBitmap = when {
                omitBackgroundBitmap -> BreezeWidgetRenderer.renderSquareOrStageArtwork(
                    widthPx = if (sizeClass == BreezeWidgetSizeClass.CAPSULE_4X1) 120 else 168,
                    heightPx = if (sizeClass == BreezeWidgetSizeClass.CAPSULE_4X1) 120 else 140,
                    style = config.style,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = effectivePalette,
                    isPlaying = snapshot.isPlaying,
                    alignLeft = sizeClass != BreezeWidgetSizeClass.STAGE_4X4
                )
                useLegacyCompactPayload -> BreezeWidgetRenderer.renderSquareOrStageArtwork(
                    widthPx = 200,
                    heightPx = 160,
                    style = config.style,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = effectivePalette,
                    isPlaying = snapshot.isPlaying,
                    alignLeft = false
                )
                else -> BreezeWidgetRenderer.renderArtworkStage(
                    sizeClass = sizeClass,
                    style = config.style,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = effectivePalette,
                    isPlaying = snapshot.isPlaying
                )
            }
            views.setImageViewBitmap(R.id.widget_artwork_stage, stageBitmap)
        }

        when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> {
                if (playChanged) {
                    val playSize = if (omitBackgroundBitmap) 76 else 108
                    views.setImageViewBitmap(
                        R.id.widget_btn_play,
                        BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, effectivePalette)
                    )
                }
            }
            BreezeWidgetSizeClass.SQUARE_2X2 -> {
                if (playChanged) {
                    val playSize = if (omitBackgroundBitmap) 80 else 114
                    views.setImageViewBitmap(
                        R.id.widget_btn_play,
                        BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, effectivePalette)
                    )
                }
                if (favChanged) {
                    val favSize = if (omitBackgroundBitmap) 64 else 84
                    views.setImageViewBitmap(
                        R.id.widget_btn_favorite,
                        BreezeWidgetRenderer.renderControlButton(favIcon, favSize, effectivePalette)
                    )
                }
            }
            BreezeWidgetSizeClass.CARD_4X2 -> {
                if (playChanged) {
                    val playSize = if (omitBackgroundBitmap) 84 else 120
                    views.setImageViewBitmap(
                        R.id.widget_btn_play,
                        BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, effectivePalette)
                    )
                }
                if (favChanged) {
                    val auxSize = if (omitBackgroundBitmap) 66 else 92
                    views.setImageViewBitmap(
                        R.id.widget_btn_favorite,
                        BreezeWidgetRenderer.renderControlButton(favIcon, auxSize, effectivePalette)
                    )
                }
            }
            BreezeWidgetSizeClass.STAGE_4X4 -> {
                val modeFavSize = when {
                    omitBackgroundBitmap -> 60
                    useLegacyCompactPayload -> 66
                    else -> 96
                }
                if (playChanged) {
                    val playSize = when {
                        omitBackgroundBitmap -> 80
                        useLegacyCompactPayload -> 92
                        else -> 136
                    }
                    views.setImageViewBitmap(
                        R.id.widget_btn_play,
                        BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, effectivePalette)
                    )
                }
                if (favChanged) {
                    views.setImageViewBitmap(
                        R.id.widget_btn_favorite,
                        BreezeWidgetRenderer.renderControlButton(favIcon, modeFavSize, effectivePalette)
                    )
                }
                if (modeChanged) {
                    val modeIcon = when (snapshot.playMode) {
                        PlayMode.REPEAT_ALL -> BreezeWidgetControlIcon.PLAY_MODE_LIST
                        PlayMode.REPEAT_ONE -> BreezeWidgetControlIcon.PLAY_MODE_SINGLE
                        PlayMode.SHUFFLE -> BreezeWidgetControlIcon.PLAY_MODE_SHUFFLE
                    }
                    views.setImageViewBitmap(
                        R.id.widget_btn_play_mode,
                        BreezeWidgetRenderer.renderControlButton(modeIcon, modeFavSize, effectivePalette)
                    )
                }
            }
        }
        return views
    }

    private fun resolveDisplayLyric(snapshot: BreezeWidgetPlaybackSnapshot): String = when {
        snapshot.currentLyric.isNotBlank() -> snapshot.currentLyric
        !snapshot.hasActiveSong -> BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_LYRIC
        else -> ""
    }

    private fun bindStageLyricSlot(
        views: RemoteViews,
        slot: Int,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        compactStageHeight: Boolean,
        includeAccentBar: Boolean = true
    ) {
        val prevId = if (slot == 0) R.id.widget_lyric_prev_0 else R.id.widget_lyric_prev_1
        val activeRowId = if (slot == 0) R.id.widget_lyric_active_row_0 else R.id.widget_lyric_active_row_1
        val barId = if (slot == 0) R.id.widget_lyric_accent_bar_0 else R.id.widget_lyric_accent_bar_1
        val curId = if (slot == 0) R.id.widget_lyric_line_0 else R.id.widget_lyric_line_1
        val nextId = if (slot == 0) R.id.widget_lyric_next_0 else R.id.widget_lyric_next_1

        val displayLyric = resolveDisplayLyric(snapshot)
        val showLyricsBlock = config.showLyric
        val showPrev = showLyricsBlock && !compactStageHeight && snapshot.prevLyric.isNotBlank()
        val showCur = showLyricsBlock && displayLyric.isNotBlank()
        val showNext = showLyricsBlock && !compactStageHeight && snapshot.nextLyric.isNotBlank()

        views.setViewVisibility(prevId, if (showPrev) View.VISIBLE else View.GONE)
        views.setViewVisibility(activeRowId, if (showCur) View.VISIBLE else View.GONE)
        views.setViewVisibility(nextId, if (showNext) View.VISIBLE else View.GONE)

        if (includeAccentBar && showLyricsBlock) {
            views.setImageViewBitmap(barId, BreezeWidgetRenderer.renderLyricAccentBar(palette))
        }
        if (showPrev) {
            views.setTextViewText(prevId, snapshot.prevLyric)
            views.setTextColor(prevId, palette.lyricDimTextArgb)
        }
        if (showCur) {
            views.setTextViewText(curId, displayLyric)
            views.setTextColor(curId, palette.lyricActiveTextArgb)
        }
        if (showNext) {
            views.setTextViewText(nextId, snapshot.nextLyric)
            views.setTextColor(nextId, palette.lyricDimTextArgb)
        }
    }

    private fun bindQualityBadge(
        views: RemoteViews,
        visible: Boolean,
        badgeText: String,
        palette: BreezeWidgetPalette,
        heightPx: Int = 32
    ) {
        views.setViewVisibility(R.id.widget_quality_badge_img, if (visible) View.VISIBLE else View.GONE)
        if (visible) {
            views.setImageViewBitmap(
                R.id.widget_quality_badge_img,
                BreezeWidgetRenderer.renderQualityBadge(badgeText, palette, heightPx = heightPx)
            )
        }
    }

    private fun buildOpenNowPlayingPendingIntent(
        context: Context,
        appWidgetId: Int,
        slotOffset: Int
    ): PendingIntent {
        // 配合 MainActivity 的 singleTask 启动模式：仅唤醒已有任务栈并走 onNewIntent，
        // 去掉 FLAG_ACTIVITY_CLEAR_TOP，彻底避免 ColorOS / Android 14+ 清理栈或按返回直退桌面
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
