package com.concept.music

import com.concept.music.service.*
import com.concept.music.ui.components.resolveNowPlayingBackgroundLyricDimState
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

/**
 * 专项回归单测：
 * 1. 纯 Kotlin UPOLS 分段 FFT 卷积引擎（冲激恒等精度、延迟响应、长信号与直接时域卷积数学一致性、重采样、NaN 免疫）；
 * 2. `.irs`/`.wav`（32-bit Float / 16-bit PCM）与 814 字节 `ViPER4WindowsX` `.vpf` 解析与域名/体积安全拦截；
 * 3. 音效源互斥切换、声场二次微调不覆盖当前音效名称与一键还原默认、横屏背景清晰度纯函数判定。
 */
class OfficialSoundEffectsAndConvolverTest {

    private fun buildWaveBytes(
        sampleRate: Int,
        channels: Int,
        isFloat32: Boolean,
        left: FloatArray,
        right: FloatArray = left
    ): ByteArray {
        val frames = left.size
        val bitsPerSample = if (isFloat32) 32 else 16
        val bytesPerSample = bitsPerSample / 8
        val dataSize = frames * channels * bytesPerSample
        val out = ByteArrayOutputStream(44 + dataSize)
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(36 + dataSize)
        hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
        hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16)
        hdr.putShort(if (isFloat32) 3 else 1)
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRate)
        hdr.putInt(sampleRate * channels * bytesPerSample)
        hdr.putShort((channels * bytesPerSample).toShort())
        hdr.putShort(bitsPerSample.toShort())
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(dataSize)
        out.write(hdr.array())

        val payload = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            if (isFloat32) {
                payload.putFloat(left[i])
                if (channels == 2) payload.putFloat(right[i])
            } else {
                payload.putShort((left[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                if (channels == 2) {
                    payload.putShort((right[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                }
            }
        }
        out.write(payload.array())
        return out.toByteArray()
    }

    private fun buildValidVpfBytes(): ByteArray {
        val bytes = ByteArray(814)
        "ViPER4WindowsX".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(550, 1) // bassEnabled
        bb.putInt(558, 60) // bassFreqHz
        bb.putFloat(562, 2.0f) // bassGain
        bb.putInt(566, 1) // clarityEnabled
        bb.putFloat(574, 1.5f) // clarityGain
        bb.putInt(578, 1) // surroundEnabled
        bb.putFloat(586, 2.5f) // surroundWidth
        bb.putFloat(590, 2.0f) // surroundDepth
        bb.putInt(638, 1) // eqEnabled
        // 18 段线性增益：低频 +6dB (~2.0x), 中频 0dB (1.0x), 高频 -3dB (~0.708x)
        for (i in 0 until 18) {
            val mult = when {
                i < 4 -> 2.0f
                i < 12 -> 1.0f
                else -> 0.708f
            }
            bb.putFloat(642 + i * 4, mult)
        }
        bb.putInt(718, 1) // reverbEnabled
        bb.putFloat(754, 0.55f) // room
        bb.putFloat(766, 0.40f) // wet
        bb.putFloat(810, 1.0f) // outputGain
        return bytes
    }

    @Test
    fun testPartitionedFftConvolver_MatchesDirectTimeDomainConvolutionAcrossMultipleBlocks() {
        val sampleRate = 48_000
        // 构造跨分块（> 512 帧）的已知冲激响应，RMS 恰好在 0.8（autoGainScale == 1.0）
        val irLen = 700
        val irL = FloatArray(irLen)
        val irR = FloatArray(irLen)
        irL[0] = 0.60f
        irL[37] = 0.30f
        irL[600] = -0.25f
        irR[0] = 0.50f
        irR[120] = 0.40f
        irR[650] = 0.20f

        val ir = ParsedImpulseResponse(
            sampleRateHz = sampleRate,
            leftTaps = irL,
            rightTaps = irR,
            autoGainScale = PartitionedFftConvolver.computeAutoGainScale(irL, irR)
        )
        assertEquals(1.0f, ir.autoGainScale, 1e-5f)

        val convolver = PartitionedFftConvolver()
        assertTrue(convolver.configure("test_ir", ir, sampleRate))

        // 生成 6 个块（3072 帧）的确定性混合正弦信号，以非整块步长（每次 250 帧）喂入验证任意块切分
        val totalFrames = PartitionedFftConvolver.BLOCK_SIZE * 6
        val inL = DoubleArray(totalFrames) { i -> 0.45 * sin(2.0 * Math.PI * 440.0 * i / sampleRate) + 0.25 * sin(2.0 * Math.PI * 1900.0 * i / sampleRate) }
        val inR = DoubleArray(totalFrames) { i -> 0.40 * sin(2.0 * Math.PI * 330.0 * i / sampleRate) - 0.20 * sin(2.0 * Math.PI * 2400.0 * i / sampleRate) }

        val actualL = DoubleArray(totalFrames)
        val actualR = DoubleArray(totalFrames)
        val chunkL = DoubleArray(250)
        val chunkR = DoubleArray(250)
        var pos = 0
        while (pos < totalFrames) {
            val n = minOf(250, totalFrames - pos)
            System.arraycopy(inL, pos, chunkL, 0, n)
            System.arraycopy(inR, pos, chunkR, 0, n)
            convolver.processBlockStereo(chunkL, chunkR, n, wetMix = 1.0)
            System.arraycopy(chunkL, 0, actualL, pos, n)
            System.arraycopy(chunkR, 0, actualR, pos, n)
            pos += n
        }

        // UPOLS 固有 512 帧（1 个分块）输出对齐延迟：actual[t + 512] 应严格等于直接时域卷积 y[t]
        val latency = PartitionedFftConvolver.BLOCK_SIZE
        var maxErr = 0.0
        for (t in 0 until (totalFrames - latency)) {
            var expectedL = 0.0
            var expectedR = 0.0
            for (k in 0 until irLen) {
                if (t - k >= 0) {
                    expectedL += inL[t - k] * irL[k].toDouble()
                    expectedR += inR[t - k] * irR[k].toDouble()
                }
            }
            val errL = abs(actualL[t + latency] - expectedL)
            val errR = abs(actualR[t + latency] - expectedR)
            if (errL > maxErr) maxErr = errL
            if (errR > maxErr) maxErr = errR
        }
        assertTrue("分段 FFT 卷积与直接时域卷积最大误差应 < 1e-5，实际=$maxErr", maxErr < 1e-5)

        // NaN 免疫与自动重采样校验
        val resampled = PartitionedFftConvolver.resampleLinear(irL, 44_100, 48_000, 48_000)
        assertTrue(resampled.size > irL.size)
        assertTrue(resampled.all { it.isFinite() })

        val nanL = DoubleArray(64) { if (it == 5) Double.NaN else 0.1 }
        val nanR = DoubleArray(64) { if (it == 7) Double.POSITIVE_INFINITY else -0.1 }
        convolver.processBlockStereo(nanL, nanR, 64, wetMix = 0.5)
        assertTrue(nanL.all { it.isFinite() })
        assertTrue(nanR.all { it.isFinite() })
    }

    @Test
    fun testOfficialEffectAssetStore_WaveVpfParsingAndSecurityGuards() {
        // 1. 32-bit IEEE Float RIFF WAVE 解析
        val floatWave = buildWaveBytes(
            sampleRate = 44_100,
            channels = 2,
            isFloat32 = true,
            left = floatArrayOf(0.8f, 0.2f, -0.1f, 0.05f),
            right = floatArrayOf(0.75f, 0.15f, -0.05f, 0.02f)
        )
        val parsedFloat = OfficialEffectAssetStore.parseRiffWaveImpulseResponse(floatWave)
        assertNotNull(parsedFloat)
        assertEquals(44_100, parsedFloat!!.sampleRateHz)
        assertEquals(4, parsedFloat.frameCount)
        assertEquals(0.8f, parsedFloat.leftTaps[0], 1e-5f)
        assertEquals(0.75f, parsedFloat.rightTaps[0], 1e-5f)

        // 2. 16-bit PCM 单声道自动扩展立体声解析
        val pcm16Mono = buildWaveBytes(
            sampleRate = 48_000,
            channels = 1,
            isFloat32 = false,
            left = floatArrayOf(0.5f, -0.25f, 0.125f, 0f)
        )
        val parsedMono = OfficialEffectAssetStore.parseRiffWaveImpulseResponse(pcm16Mono)
        assertNotNull(parsedMono)
        assertEquals(48_000, parsedMono!!.sampleRateHz)
        assertEquals(parsedMono.leftTaps[0], parsedMono.rightTaps[0], 1e-4f)

        // 3. 814 字节 ViPER4WindowsX .vpf 解析
        val vpf = OfficialEffectAssetStore.parseViperVpfProfile(buildValidVpfBytes())
        assertNotNull(vpf)
        assertTrue(vpf!!.bassEnabled)
        assertEquals(60, vpf.bassCutoffHz)
        assertTrue(vpf.bassBoostStrength > 300)
        assertTrue(vpf.vocalClarityStrength > 300)
        assertTrue(vpf.virtualizerStrength > 100)
        assertEquals(10, vpf.tenBandLevelsMb.size)
        assertTrue("低频段增益应显著为正 (+6dB -> ~600mB)", vpf.tenBandLevelsMb[0] > 400)
        assertTrue("高频段增益应为负 (-3dB -> ~-300mB)", vpf.tenBandLevelsMb[9] < -200)
        assertEquals(ReverbMode.MEDIUM_ROOM, vpf.reverbMode)

        // 4. 域名白名单安全校检（仅允许 kugou.com 及其子域）
        assertTrue(OfficialEffectAssetStore.isAllowedOfficialAssetUrl("http://fxdown.kugou.com/sound/demo.irs"))
        assertTrue(OfficialEffectAssetStore.isAllowedOfficialAssetUrl("https://down.kugou.com/earphone/airpods.vpf"))
        assertFalse(OfficialEffectAssetStore.isAllowedOfficialAssetUrl("https://evil-kugou.com/fake.irs"))
        assertFalse(OfficialEffectAssetStore.isAllowedOfficialAssetUrl("https://attacker.example/kugou.com/fake.irs"))
        assertFalse(OfficialEffectAssetStore.isAllowedOfficialAssetUrl("file:///etc/passwd"))
    }

    @Test
    fun testAudioEffectStateBoundaries_SoundFieldPreservesSourceAndPeqCreatesCustom() {
        AudioEffectManager.resetForTest()
        try {
            val officialItem = OfficialSoundEffectItem(
                effectId = "community_888",
                name = "麒麟音效·官方测试",
                description = "官方原生脉冲响应",
                tagName = "设备模拟",
                irsUrls = listOf("http://fxdown.kugou.com/test.irs")
            )
            val ir = ParsedImpulseResponse(
                sampleRateHz = 48_000,
                leftTaps = floatArrayOf(1f, 0f, 0f, 0f),
                rightTaps = floatArrayOf(1f, 0f, 0f, 0f),
                autoGainScale = 1f
            )
            AudioEffectManager.applyLoadedOfficialEffectForTest(
                item = officialItem,
                asset = LoadedOfficialEffectAsset(effectId = officialItem.effectId, impulseResponse = ir)
            )

            // 启用官方 .irs 音效后
            var st = AudioEffectManager.state.value
            assertEquals(SoundEffectSourceType.OFFICIAL_ONLINE, st.activeSourceType)
            assertEquals("麒麟音效·官方测试", st.activeDisplayName)
            assertTrue(st.isOfficialIrsActive)
            assertFalse(st.isSoundFieldModified)

            // 在「声场调音」调节低音力度、音效浓度与冷暖：绝不篡改当前音效名称和源类型，仅标记已微调
            AudioEffectManager.setBassBoostStrength(420)
            AudioEffectManager.setIrsWetMix(700)
            AudioEffectManager.setToneWarmthBalance(50)
            st = AudioEffectManager.state.value
            assertEquals(SoundEffectSourceType.OFFICIAL_ONLINE, st.activeSourceType)
            assertEquals("麒麟音效·官方测试", st.activeDisplayName)
            assertTrue(st.isOfficialIrsActive)
            assertTrue(st.isSoundFieldModified)
            assertEquals(700, st.irsWetMix)
            assertTrue(st.analogWarmthStrength > 0)

            // 一键「还原默认」仅恢复声场参数，保留官方 .irs 本体
            AudioEffectManager.resetSoundFieldToCurrentBaseline()
            st = AudioEffectManager.state.value
            assertEquals(SoundEffectSourceType.OFFICIAL_ONLINE, st.activeSourceType)
            assertEquals("麒麟音效·官方测试", st.activeDisplayName)
            assertTrue(st.isOfficialIrsActive)
            assertFalse(st.isSoundFieldModified)
            assertEquals(850, st.irsWetMix)
            assertEquals(0, st.bassBoostStrength)

            // 切到「参数均衡」工坊拖动 10 段推杆：自动切换为独立互斥 CUSTOM_EQ 并卸下 .irs 防双重染色
            AudioEffectManager.setTenBandLevel(0, 450)
            st = AudioEffectManager.state.value
            assertEquals(SoundEffectSourceType.CUSTOM_EQ, st.activeSourceType)
            assertNull(st.activeOfficialEffect)
            assertNull(AudioEffectManager.activeImpulseResponse)
            assertEquals(450, st.tenBandLevels[0])

            // 命名保存为「我的自制音效」，切走预设后再切回可完整恢复
            val saved = AudioEffectManager.saveNamedCustomEffect("深夜女声定制")
            assertEquals("深夜女声定制", AudioEffectManager.state.value.activeDisplayName)
            AudioEffectManager.setPreset(EffectPreset.VIPER_BASS)
            assertEquals(SoundEffectSourceType.BUILTIN_PRESET, AudioEffectManager.state.value.activeSourceType)
            assertTrue(AudioEffectManager.loadSavedCustomEffect(saved.id))
            assertEquals(SoundEffectSourceType.CUSTOM_EQ, AudioEffectManager.state.value.activeSourceType)
            assertEquals("深夜女声定制", AudioEffectManager.state.value.activeDisplayName)
            assertEquals(450, AudioEffectManager.state.value.tenBandLevels[0])
        } finally {
            AudioEffectManager.resetForTest()
        }
    }

    @Test
    fun testLandscapeBackgroundLyricDimResolution() {
        // 竖屏封面页：不压暗
        val portraitCover = resolveNowPlayingBackgroundLyricDimState(
            showLyricView = false,
            effectiveLandscape = false,
            lyricBackgroundDim = 0.65f
        )
        assertFalse(portraitCover.applyLyricDimOverlay)
        assertEquals(0.78f, portraitCover.dimAlpha, 1e-4f)

        // 竖屏歌词页：保留原有压暗系数
        val portraitLyric = resolveNowPlayingBackgroundLyricDimState(
            showLyricView = true,
            effectiveLandscape = false,
            lyricBackgroundDim = 0.65f
        )
        assertTrue(portraitLyric.applyLyricDimOverlay)
        assertEquals(0.65f, portraitLyric.dimAlpha, 1e-4f)

        // 横屏播放页（无论 showLyricView 为真或假）：均不触发整屏歌词压暗，清晰度与封面页完全一致
        val landscapeWithLyric = resolveNowPlayingBackgroundLyricDimState(
            showLyricView = true,
            effectiveLandscape = true,
            lyricBackgroundDim = 0.50f
        )
        assertFalse(landscapeWithLyric.applyLyricDimOverlay)
        assertEquals(0.78f, landscapeWithLyric.dimAlpha, 1e-4f)
    }
}
