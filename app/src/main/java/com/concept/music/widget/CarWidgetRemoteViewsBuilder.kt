package com.concept.music.widget

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import com.concept.music.R

/**
 * **车机 (`car` flavor) 4×2 桌面小组件物理隔离冻结构建器**：
 * - 专供 `app/src/car/res/layout/widget_concept_music.xml`（严格保持 11 个必需视图 ID 契约零改动）；
 * - 手机/平板多风格 `widget_v2_*.xml` 重构绝不波及车机大盲操 4×2 布局与 DiLink/嘟嘟桌面/CarWebGuru 兼容性。
 */
internal object CarWidgetRemoteViewsBuilder {

    fun build(
        context: Context,
        providerClass: Class<*>,
        appWidgetId: Int,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        artwork: WidgetLoadedArtwork,
        hostWidthDp: Int,
        hostHeightDp: Int,
        maxBgEdgeOverridePx: Int?,
        forSystemPreview: Boolean,
        omitBackgroundBitmap: Boolean,
        openNowPlayingFactory: (Context, Int, Int) -> PendingIntent,
        broadcastClickBinder: (Context, RemoteViews, Int, Class<*>, String, Int, Int) -> Unit
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_concept_music)
        val useSystemOutlineClip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val bgAlpha = config.sanitizedBackgroundAlpha

        if (omitBackgroundBitmap) {
            views.setImageViewResource(R.id.widget_bg_image, R.drawable.bg_widget_concept)
        } else {
            val rawBgSpec = resolveWidgetBackgroundSpec(
                sizeClass = BreezeWidgetSizeClass.CARD_4X2,
                hostWidthDp = hostWidthDp,
                hostHeightDp = hostHeightDp
            )
            val effectiveMaxBgEdge = maxBgEdgeOverridePx
                ?: if (useSystemOutlineClip) BreezeWidgetRemoteViewsBuilder.DEFAULT_SYSTEM_OUTLINE_MAX_BG_EDGE_PX
                else BreezeWidgetRemoteViewsBuilder.DEFAULT_LEGACY_MAX_BG_EDGE_PX
            val maxSide = maxOf(rawBgSpec.widthPx, rawBgSpec.heightPx).coerceAtLeast(1)
            val scale = if (maxSide > effectiveMaxBgEdge) effectiveMaxBgEdge.toFloat() / maxSide else 1f
            val bgBmp = BreezeWidgetRenderer.renderCardBackground(
                widthPx = (rawBgSpec.widthPx * scale).toInt().coerceAtLeast(64),
                heightPx = (rawBgSpec.heightPx * scale).toInt().coerceAtLeast(48),
                cornerRadiusPx = rawBgSpec.cornerRadiusPx * scale,
                style = config.style,
                palette = palette,
                coverBitmap = artwork.primaryCover,
                backgroundAlpha = bgAlpha,
                isStage4x4 = false,
                clipToSystemOutline = useSystemOutlineClip
            )
            views.setImageViewBitmap(R.id.widget_bg_image, bgBmp)
            if (useSystemOutlineClip) {
                views.setInt(R.id.widget_bg_image, "setImageAlpha", (bgAlpha * 255f).toInt().coerceIn(88, 255))
            }
        }

        val stageBmp = BreezeWidgetRenderer.renderSquareOrStageArtwork(
            widthPx = if (omitBackgroundBitmap) 160 else 264,
            heightPx = if (omitBackgroundBitmap) 136 else 224,
            style = config.style,
            primaryCover = artwork.primaryCover,
            nextCover1 = artwork.nextCover1,
            nextCover2 = artwork.nextCover2,
            palette = palette,
            isPlaying = snapshot.isPlaying,
            alignLeft = false
        )
        views.setImageViewBitmap(R.id.widget_artwork_stage, stageBmp)

        val displayTitle = snapshot.title.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_TITLE }
        val displayArtist = snapshot.artist.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE }
        val displayLyric = when {
            snapshot.currentLyric.isNotBlank() -> snapshot.currentLyric
            !snapshot.hasActiveSong -> BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_LYRIC
            else -> ""
        }
        views.setTextViewText(R.id.widget_song_title, displayTitle)
        views.setTextColor(R.id.widget_song_title, palette.primaryTextArgb)
        views.setTextViewText(R.id.widget_song_artist, displayArtist)
        views.setTextColor(R.id.widget_song_artist, palette.secondaryTextArgb)

        val showQuality = config.showQualityBadge && snapshot.qualityBadge.isNotBlank()
        views.setViewVisibility(R.id.widget_quality_badge_img, if (showQuality) View.VISIBLE else View.GONE)
        if (showQuality) {
            views.setImageViewBitmap(
                R.id.widget_quality_badge_img,
                BreezeWidgetRenderer.renderQualityBadge(snapshot.qualityBadge, palette, heightPx = 32)
            )
        }

        val showLyricNow = config.showLyric && displayLyric.isNotBlank() &&
            hostHeightDp !in 1..BreezeWidgetRemoteViewsBuilder.COMPACT_CARD_4X2_MAX_HEIGHT_DP
        views.setViewVisibility(R.id.widget_lyric_line, if (showLyricNow) View.VISIBLE else View.GONE)
        if (showLyricNow) {
            views.setTextViewText(R.id.widget_lyric_line, displayLyric)
            views.setTextColor(R.id.widget_lyric_line, palette.lyricActiveTextArgb)
        }

        val favIcon = if (snapshot.isFavorite) BreezeWidgetControlIcon.FAVORITE_ON else BreezeWidgetControlIcon.FAVORITE_OFF
        val auxSize = if (omitBackgroundBitmap) 66 else 92
        val playSize = if (omitBackgroundBitmap) 84 else 120
        views.setImageViewBitmap(R.id.widget_btn_favorite, BreezeWidgetRenderer.renderControlButton(favIcon, auxSize, palette))
        views.setImageViewBitmap(R.id.widget_btn_prev, BreezeWidgetRenderer.renderControlButton(BreezeWidgetControlIcon.PREV, auxSize, palette))
        views.setImageViewBitmap(R.id.widget_btn_play, BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, palette))
        views.setImageViewBitmap(R.id.widget_btn_next, BreezeWidgetRenderer.renderControlButton(BreezeWidgetControlIcon.NEXT, auxSize, palette))

        if (!forSystemPreview) {
            broadcastClickBinder(context, views, R.id.widget_btn_favorite, providerClass, BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, appWidgetId, 30)
            broadcastClickBinder(context, views, R.id.widget_btn_prev, providerClass, BreezeWidgetActions.ACTION_PREV, appWidgetId, 31)
            broadcastClickBinder(context, views, R.id.widget_btn_play, providerClass, BreezeWidgetActions.ACTION_TOGGLE_PLAY, appWidgetId, 32)
            broadcastClickBinder(context, views, R.id.widget_btn_next, providerClass, BreezeWidgetActions.ACTION_NEXT, appWidgetId, 33)
            val openPending = openNowPlayingFactory(context, appWidgetId, BreezeWidgetSizeClass.CARD_4X2.ordinal)
            views.setOnClickPendingIntent(android.R.id.background, openPending)
            views.setOnClickPendingIntent(R.id.widget_artwork_stage, openPending)
        }
        return views
    }

    fun buildPartialLyric(
        context: Context,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        hostHeightDp: Int
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_concept_music)
        val displayLyric = when {
            snapshot.currentLyric.isNotBlank() -> snapshot.currentLyric
            !snapshot.hasActiveSong -> BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_LYRIC
            else -> ""
        }
        val showNow = displayLyric.isNotBlank() &&
            hostHeightDp !in 1..BreezeWidgetRemoteViewsBuilder.COMPACT_CARD_4X2_MAX_HEIGHT_DP
        views.setViewVisibility(R.id.widget_lyric_line, if (showNow) View.VISIBLE else View.GONE)
        if (showNow) {
            views.setTextViewText(R.id.widget_lyric_line, displayLyric)
            views.setTextColor(R.id.widget_lyric_line, palette.lyricActiveTextArgb)
        }
        return views
    }

    fun buildPartialControls(
        context: Context,
        snapshot: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        playChanged: Boolean,
        favChanged: Boolean,
        omitBackgroundBitmap: Boolean
    ): RemoteViews? {
        if (!playChanged && !favChanged) return null
        val views = RemoteViews(context.packageName, R.layout.widget_concept_music)
        if (playChanged) {
            val playSize = if (omitBackgroundBitmap) 84 else 120
            views.setImageViewBitmap(
                R.id.widget_btn_play,
                BreezeWidgetRenderer.renderPlayButton(playSize, snapshot.isPlaying, palette)
            )
        }
        if (favChanged) {
            val auxSize = if (omitBackgroundBitmap) 66 else 92
            val favIcon = if (snapshot.isFavorite) BreezeWidgetControlIcon.FAVORITE_ON else BreezeWidgetControlIcon.FAVORITE_OFF
            views.setImageViewBitmap(
                R.id.widget_btn_favorite,
                BreezeWidgetRenderer.renderControlButton(favIcon, auxSize, palette)
            )
        }
        return views
    }
}
