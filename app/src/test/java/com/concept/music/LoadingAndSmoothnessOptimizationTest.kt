package com.concept.music

import androidx.compose.runtime.mutableFloatStateOf
import com.concept.music.data.kugou.DeviceIdentity
import com.concept.music.data.kugou.DirectKugouTransport
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.ui.components.RoundedCoverMotionState
import com.concept.music.util.SecurityGuards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * 加载速度与 120Hz 动画流畅度深度优化专项回归测试：
 * 1. 验证安全域名校验零分配快路径语义 100% 准确且吞吐极高；
 * 2. 验证圆角封面 Draw-Phase 状态容器支持动态状态延迟读取与向后兼容静态构造；
 * 3. 验证传输层连接池/并发配置、图片管线、音频缓存懒加载、Baseline Profile 与 Stability 配置架构契约。
 */
class LoadingAndSmoothnessOptimizationTest {

    private fun resolveProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (File(dir, "app/src/main").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    @Test
    fun `isDisallowedNonPublicHost快路径保持严格SSRF防护语义且高频校验零抖动`() {
        // 合法公网域名应放行
        val publicHosts = listOf(
            "gateway.kugou.com",
            "imge.kugou.com",
            "fs.android.kugou.com",
            "p1.music.126.net",
            "cdn.example.org",
            "sub.a-b.kgimg.com"
        )
        for (h in publicHosts) {
            assertFalse("公网域名不应被误杀: $h", SecurityGuards.isDisallowedNonPublicHost(h))
        }

        // 私网、回环、本机、单标签、内网后缀、十进制/十六进制/八进制 IP 必须严格拦截
        val blockedHosts = listOf(
            "",
            "localhost",
            "api.localhost",
            "127.0.0.1",
            "10.0.0.1",
            "172.16.0.5",
            "192.168.1.1",
            "169.254.169.254",
            "0.0.0.0",
            "[::1]",
            "2130706433",
            "0x7f000001",
            "0177.0.0.1",
            "127.1",
            "router.local",
            "db.internal",
            "nas.home.arpa",
            "intranet"
        )
        for (h in blockedHosts) {
            assertTrue("非公网/风险主机必须被拦截: '$h'", SecurityGuards.isDisallowedNonPublicHost(h))
        }

        // 5 万次公网域名快路径吞吐基准（验证无正则/List 分配风暴）
        val startNs = System.nanoTime()
        var allowedCount = 0
        repeat(50_000) { idx ->
            if (!SecurityGuards.isDisallowedNonPublicHost(publicHosts[idx % publicHosts.size])) {
                allowedCount++
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        assertEquals(50_000, allowedCount)
        assertTrue("5 万次域名快路径校验应在 250ms 内完成 (实际=${String.format("%.2f", elapsedMs)}ms)", elapsedMs < 250.0)
    }

    @Test
    fun `RoundedCoverMotionState支持Draw-Phase动态读取且兼容静态构造`() {
        val phaseState = mutableFloatStateOf(1.25f)
        val breathState = mutableFloatStateOf((PI / 2.0).toFloat())
        val playTransState = mutableFloatStateOf(1.0f)
        val scaleState = mutableFloatStateOf(1.02f)

        val dynamicState = RoundedCoverMotionState(
            phaseState = phaseState,
            breathPhaseState = breathState,
            playTransitionState = playTransState,
            coverScaleState = scaleState
        )

        assertEquals(1.25f, dynamicState.dispersionPhase, 0.0001f)
        assertEquals(1.0f, dynamicState.playTransition, 0.0001f)
        assertEquals(1.02f, dynamicState.coverScale, 0.0001f)
        val expectedPulse = 0.94f + 1.0f * (0.065f + 0.055f * sin((PI / 2.0).toFloat()))
        assertEquals(expectedPulse, dynamicState.haloPulse, 0.0001f)

        // 更新底层 State，无需重新实例化 RoundedCoverMotionState 即可实时反映新值（0 Recomposition 基础）
        phaseState.floatValue = 2.75f
        playTransState.floatValue = 0.0f
        assertEquals(2.75f, dynamicState.dispersionPhase, 0.0001f)
        assertEquals(0.94f, dynamicState.haloPulse, 0.0001f)

        // 静态兼容构造器保持精确回传
        val staticState = RoundedCoverMotionState(0.5f, 1.03f, 0.8f, 0.99f)
        assertEquals(0.5f, staticState.dispersionPhase, 0.0001f)
        assertEquals(1.03f, staticState.haloPulse, 0.0001f)
        assertEquals(0.8f, staticState.playTransition, 0.0001f)
        assertEquals(0.99f, staticState.coverScale, 0.0001f)
    }

    @Test
    fun `网络并发池与Transport惰性构造配置满足防限流与冷启动零阻塞要求`() {
        assertEquals(64, NetworkClientProvider.sharedDispatcher.maxRequests)
        assertEquals(8, NetworkClientProvider.sharedDispatcher.maxRequestsPerHost)

        // 构造 DirectKugouTransport 不应抛出异常且可复用惰性客户端
        val transport: Any = DirectKugouTransport(
            identity = { DeviceIdentity("guid-test", "0", "Android") }
        )
        assertTrue(transport is com.concept.music.data.kugou.KugouTransport)
    }

    @Test
    fun `BaselineProfile与关键零卡顿渲染及加载架构契约校验`() {
        val root = resolveProjectRoot()

        // 1. ART Baseline Profile 与 profileinstaller 依赖校验
        val baselineProf = File(root, "app/src/main/baseline-prof.txt")
        assertTrue("app/src/main/baseline-prof.txt 必须存在", baselineProf.exists())
        val profText = baselineProf.readText(Charsets.UTF_8)
        assertTrue(profText.contains("Lcom/concept/music/ConceptMusicApp;"))
        assertTrue(profText.contains("Lcom/concept/music/MainActivity;"))
        assertTrue(profText.contains("Lcom/concept/music/ui/theme/"))
        assertTrue(profText.contains("Lcom/concept/music/ui/components/NowPlaying"))
        assertTrue(profText.contains("Lcoil/"))
        assertTrue(profText.contains("Lokhttp3/"))
        assertTrue(profText.contains("Landroidx/media3/"))

        val gradleText = File(root, "app/build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue("应接入 androidx.profileinstaller 支持安装期 AOT 预编译", gradleText.contains("androidx.profileinstaller:profileinstaller"))
        assertFalse("应移除未使用的 retrofit2 冗余依赖以缩减 DEX 与冷启类加载", gradleText.contains("com.squareup.retrofit2:retrofit"))

        // 2. Compose 稳定性配置覆盖核心不可变状态模型
        val stabilityConf = File(root, "app/compose_compiler_config.conf").readText(Charsets.UTF_8)
        assertTrue(stabilityConf.contains("com.concept.music.service.AudioEffectState"))
        assertTrue(stabilityConf.contains("com.concept.music.data.kugou.AccountState"))
        assertTrue(stabilityConf.contains("com.concept.music.ui.components.CoverExtractedPalette"))

        // 3. 音频缓存工厂懒初始化与独立流媒体 Dispatcher 契约
        val audioCacheCode = File(root, "app/src/main/java/com/concept/music/service/AudioCacheManager.kt").readText(Charsets.UTF_8)
        assertTrue("音频流应拥有独立 streamDispatcher 防止被业务 API 阻塞", audioCacheCode.contains("streamDispatcher"))
        assertTrue("切歌/Seek 关闭流时必须立即 abort 活跃 OkHttp Call", audioCacheCode.contains("callToCancel?.cancel()"))

        // 4. 量化模糊缓存、歌词逐字隔离与当前曲目色板预热契约
        val motionCode = File(root, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt").readText(Charsets.UTF_8)
        assertTrue("应提供 0.5px 量化 RenderEffect 复用缓存", motionCode.contains("applyQuantizedSymmetricalBlur"))

        val portraitCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingPortraitSections.kt").readText(Charsets.UTF_8)
        assertTrue("封面页逐字歌词应隔离高频采样范围至 IsolatedPreviewKaraokeFlowRow", portraitCode.contains("IsolatedPreviewKaraokeFlowRow"))

        val overlayHostCode = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt").readText(Charsets.UTF_8)
        assertTrue("全局宿主应预热当前歌曲高清封面与主色调色板", overlayHostCode.contains("ActiveSongCoverAndPalettePrewarmEffect"))
        assertTrue("评论浮层应独立切片避免后台进度刷新引发重组", overlayHostCode.contains("IsolatedCommentsScreenHost"))

        // 5. Android 14+ 保留 allowHardware(false) 防止 Gainmap 硬件纹理崩溃，Android 8-13 开启硬件位图加速
        val appCode = File(root, "app/src/main/java/com/concept/music/ConceptMusicApp.kt").readText(Charsets.UTF_8)
        assertTrue("图片管线应按 API < 34 分级启用硬件位图", appCode.contains("Build.VERSION.SDK_INT < 34"))

        // 6. 圆角封面 v1.5.6 原设计还原与零 SW Path Mask / 零每帧分配性能契约
        val coverCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingTurntableAndCover.kt").readText(Charsets.UTF_8)
        assertTrue(
            "圆角封面应通过离线单次烘焙纹理还原 7 层柔光色散与 4 层旋转圆角方框",
            coverCode.contains("bakeSoftDispersionHaloMask(") &&
                coverCode.contains("bakeRotatingPrismaticFrame(") &&
                coverCode.contains("nc.rotate(deg)")
        )
        assertTrue(
            "圆角封面应保留 45° 对称停靠与 Draw-Phase 零重组状态契约",
            coverCode.contains("computeRoundedCoverSymmetryStopTargetRad") &&
                coverCode.contains("ROUNDED_COVER_INITIAL_REST_PHASE_RAD")
        )
    }
}
