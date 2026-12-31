package com.concept.music.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.amr.AmrExtractor
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ogg.OggExtractor
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.extractor.wav.WavExtractor
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 纯音频精简 Media3 容器提取器工厂：
 * - 显式只实例化音频格式所需的 8 款提取器（MP3 启用索引/CBR 精确定位、FLAC、M4A/MP4、fMP4、OGG/Opus、WAV、ADTS AAC、AMR）；
 * - 彻底断开对 `DefaultExtractorsFactory` 与 `DefaultSubtitleParserFactory` 的强引用，
 *   让 R8 在 Release 包中完整裁剪视频/字幕/图片解析器（MKV、TS/PS、FLV、AVI、Subtitle、JPEG/HEIF/BMP），
 *   同时加速每首曲目起播时的容器嗅探并保持 100% 音频格式兼容与 Seek 精度。
 */
@OptIn(UnstableApi::class)
internal class AudioOnlyExtractorsFactory : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = arrayOf(
        Mp3Extractor(
            Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING or
                Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING
        ),
        FlacExtractor(),
        Mp4Extractor(
            SubtitleParser.Factory.UNSUPPORTED,
            Mp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA
        ),
        FragmentedMp4Extractor(
            SubtitleParser.Factory.UNSUPPORTED,
            FragmentedMp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA
        ),
        OggExtractor(),
        WavExtractor(),
        AdtsExtractor(),
        AmrExtractor(),
        // 轻量支持酷狗官方 magic_acappella 双音轨 .mkv 伴奏流（显式禁用字幕解析器，包体增量极小）
        MatroskaExtractor(
            SubtitleParser.Factory.UNSUPPORTED,
            MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA
        )
    )
}

@OptIn(UnstableApi::class)
internal fun createAudioOnlyMediaSourceFactory(
    dataSourceFactory: DataSource.Factory
): MediaSource.Factory {
    return ProgressiveMediaSource.Factory(dataSourceFactory, AudioOnlyExtractorsFactory())
}

/**
 * 复用全局 Coil 内存/磁盘缓存、OkHttp 连接池与 `publicOnlyDns` 安全策略的 Media3 封面加载器：
 * 彻底消除默认 `DataSourceBitmapLoader` 每次切歌绕过缓存二次下载通知栏封面与独立线程开销。
 */
@OptIn(UnstableApi::class)
internal class CoilMediaBitmapLoader(
    context: Context,
    private val scope: CoroutineScope
) : BitmapLoader {
    private val appCtx = context.applicationContext ?: context

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/", ignoreCase = true)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<android.graphics.Bitmap> {
        val future = SettableFuture.create<android.graphics.Bitmap>()
        val job = scope.launch {
            try {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sampleSize = 1
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxDim > 0 && (maxDim / sampleSize) > 512) {
                    sampleSize = sampleSize shl 1
                }
                val opts = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                }
                val bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                    ?: throw IllegalArgumentException("无法解码通知栏内嵌封面")
                if (Build.VERSION.SDK_INT >= 34 && bmp.hasGainmap()) {
                    runCatching { bmp.gainmap = null }
                }
                future.set(bmp)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw ce
            } catch (t: Throwable) {
                future.setException(t)
            }
        }
        future.addListener(
            { if (future.isCancelled) job.cancel() },
            MoreExecutors.directExecutor()
        )
        return future
    }

    override fun loadBitmap(uri: android.net.Uri): ListenableFuture<android.graphics.Bitmap> {
        val future = SettableFuture.create<android.graphics.Bitmap>()
        val job = scope.launch {
            try {
                val raw = uri.toString().trim()
                val isHttp = raw.startsWith("http://", ignoreCase = true) ||
                    raw.startsWith("https://", ignoreCase = true)
                val normalizedUrl = if (isHttp) {
                    com.concept.music.ui.components.normalizeKugouThumbUrl(raw, "400").ifBlank { raw }
                } else {
                    raw
                }
                val managedLocal = if (isHttp) {
                    com.concept.music.data.repository.PlaylistCoverOverrideRepository
                        .resolveVerifiedManagedCoverFile(appCtx, normalizedUrl)
                } else null
                val requestBuilder = ImageRequest.Builder(appCtx)
                    .data(managedLocal ?: if (isHttp) normalizedUrl else uri)
                    .size(384, 384)
                    .precision(coil.size.Precision.INEXACT)
                    .allowHardware(false)
                    .crossfade(false)
                if (isHttp && managedLocal == null) {
                    requestBuilder.diskCacheKey(normalizedUrl)
                }
                val result = appCtx.imageLoader.execute(requestBuilder.build())
                val drawable = (result as? SuccessResult)?.drawable
                    ?: throw java.io.IOException("通知栏封面加载失败")
                val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
                    ?: run {
                        val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(384) ?: 256
                        val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(384) ?: 256
                        val rendered = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(rendered)
                        drawable.setBounds(0, 0, w, h)
                        drawable.draw(canvas)
                        rendered
                    }
                if (Build.VERSION.SDK_INT >= 34 && bitmap.hasGainmap()) {
                    runCatching { bitmap.gainmap = null }
                }
                future.set(bitmap)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                future.cancel(false)
                throw ce
            } catch (t: Throwable) {
                future.setException(t)
            }
        }
        future.addListener(
            { if (future.isCancelled) job.cancel() },
            MoreExecutors.directExecutor()
        )
        return future
    }
}
