package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import com.concept.music.data.kugou.fetchCommonEarphoneEffect
import com.concept.music.data.kugou.fetchCommunitySoundEffects
import com.concept.music.data.kugou.fetchEarphoneBrandModels
import com.concept.music.data.kugou.fetchHotEarphoneBrands
import com.concept.music.data.kugou.fetchHotOfficialEarphoneEffects
import com.concept.music.data.vip.VipManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt


/**
 * 结合酷狗官方音效接口异步拉取酷狗官方与社区音效详情数据（兼容旧入口）
 */
internal fun AudioEffectManager.refreshOnlineViperEffectsImpl() {
    if (_state.value.syncingOnlineEffects) return
    ioScope.launch {
        _state.update { it.copy(syncingOnlineEffects = true) }
        val fetched = runCatching { VipManager.music.fetchViperSoundEffects() }.getOrDefault(emptyMap())
        _state.update {
            it.copy(
                onlineEffectMeta = if (fetched.isNotEmpty()) fetched else it.onlineEffectMeta,
                syncingOnlineEffects = false
            )
        }
    }
}

/**
 * 分页加载酷狗官方社区热门/最新音效 (`/ocean/v6/sound/list`)
 */
internal fun AudioEffectManager.loadCommunityEffectsImpl(sort: Int = _state.value.communitySort, reset: Boolean = false) {
    val cur = _state.value
    val sortChanged = sort != cur.communitySort
    val shouldReset = reset || sortChanged || cur.communityPage <= 0
    if (cur.loadingCommunityEffects && !sortChanged) return
    if (!shouldReset && !cur.communityHasMore) return

    val nextPage = if (shouldReset) 1 else cur.communityPage + 1
    if (shouldReset) {
        communityLoadJob?.cancel()
    }
    val launched = ioScope.launch {
        _state.update {
            it.copy(
                communitySort = sort,
                loadingCommunityEffects = true,
                officialAssetError = null
            )
        }
        val (total, rawItems) = try {
            VipManager.music.fetchCommunitySoundEffects(page = nextPage, pageSize = 30, sort = sort)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            0 to emptyList()
        }
        val items = rawItems.distinctBy { it.effectId }

        _state.update { stateNow ->
            if (stateNow.communitySort != sort) {
                stateNow.copy(loadingCommunityEffects = false)
            } else {
                val merged = if (shouldReset) {
                    items
                } else {
                    val seen = stateNow.communityEffects.mapTo(HashSet()) { it.effectId }
                    stateNow.communityEffects + items.filter { seen.add(it.effectId) }
                }
                val hasMore = items.size >= 20 && (total == 0 || merged.size < total)
                stateNow.copy(
                    communityEffects = merged,
                    communityTotalCount = maxOf(total, merged.size),
                    communityPage = if (items.isNotEmpty()) nextPage else stateNow.communityPage,
                    communityHasMore = hasMore,
                    loadingCommunityEffects = false
                )
            }
        }
    }
    communityLoadJob = launched
}

/**
 * 并发加载官方「通用耳机」「热门耳机榜单」与「热门耳机品牌」目录，并预热首位品牌型号列表
 */
internal fun AudioEffectManager.loadEarphoneCatalogImpl(force: Boolean = false) {
    val cur = _state.value
    if (cur.loadingEarphoneCatalog) return
    if (!force && cur.hotEarphoneBrands.isNotEmpty() && cur.hotEarphoneEffects.isNotEmpty() && cur.commonEarphoneEffect != null) return

    ioScope.launch {
        _state.update { it.copy(loadingEarphoneCatalog = true) }
        val (commonItem, hotModels, brands) = runCatching {
            coroutineScope {
                val commonDef = async { runCatching { VipManager.music.fetchCommonEarphoneEffect() }.getOrNull() }
                val hotModelsDef = async { runCatching { VipManager.music.fetchHotOfficialEarphoneEffects(limit = 32) }.getOrDefault(emptyList()) }
                val brandsDef = async { runCatching { VipManager.music.fetchHotEarphoneBrands(limit = 24) }.getOrDefault(emptyList()) }
                Triple(commonDef.await(), hotModelsDef.await(), brandsDef.await())
            }
        }.getOrDefault(Triple(null, emptyList(), emptyList()))

        _state.update { st ->
            val uniqueHot = hotModels.distinctBy { it.effectId }
            val uniqueBrands = brands.distinctBy { it.brandId }
            st.copy(
                commonEarphoneEffect = commonItem ?: st.commonEarphoneEffect,
                hotEarphoneEffects = if (uniqueHot.isNotEmpty()) uniqueHot else st.hotEarphoneEffects,
                hotEarphoneBrands = if (uniqueBrands.isNotEmpty()) uniqueBrands else st.hotEarphoneBrands,
                loadingEarphoneCatalog = false
            )
        }

        val firstBrand = brands.firstOrNull() ?: _state.value.hotEarphoneBrands.firstOrNull()
        if (firstBrand != null && _state.value.earphoneModelsByBrand[firstBrand.brandId].isNullOrEmpty()) {
            loadEarphoneBrandModels(firstBrand)
        }
    }
}

/**
 * 按品牌懒加载官方耳机型号专属音效（带内存缓存避免反复网络请求）
 */
internal fun AudioEffectManager.loadEarphoneBrandModelsImpl(brand: OfficialEarphoneBrand, force: Boolean = false) {
    if (brand.brandId <= 0) return
    val cur = _state.value
    if (!force && !cur.earphoneModelsByBrand[brand.brandId].isNullOrEmpty()) return
    if (cur.loadingEarphoneBrandId == brand.brandId) return

    ioScope.launch {
        _state.update { it.copy(loadingEarphoneBrandId = brand.brandId) }
        val models = runCatching {
            VipManager.music.fetchEarphoneBrandModels(
                brandId = brand.brandId,
                brandName = brand.brandName,
                page = 1,
                pageSize = 100
            )
        }.getOrDefault(emptyList())
        _state.update { st ->
            val updatedMap = if (models.isNotEmpty()) {
                st.earphoneModelsByBrand + (brand.brandId to models)
            } else st.earphoneModelsByBrand
            st.copy(
                earphoneModelsByBrand = updatedMap,
                loadingEarphoneBrandId = if (st.loadingEarphoneBrandId == brand.brandId) null else st.loadingEarphoneBrandId
            )
        }
    }
}

internal fun AudioEffectManager.clearActiveImpulseResponseInternal() {
    val hadIr: Boolean
    synchronized(irPrecomputeLock) {
        hadIr = activeIrBundle != null
        irPrecomputeJobs.values.forEach { it.cancel() }
        irPrecomputeJobs.clear()
        activeIrBundle = null
    }
    activeOfficialVpfBaseline = null
    if (hadIr) {
        irsAssetVersion.incrementAndGet()
    }
}

/**
 * 选中并启用酷狗官方在线音效（优先加载真实 `.irs`/`.wav` 分段 FFT 卷积；若型号仅提供 `.vpf` 则精准还原 18→10 段 EQ 与声学参数）
 */
internal fun AudioEffectManager.selectOfficialEffectImpl(context: Context?, item: OfficialSoundEffectItem) {
    val resolvedCtx = context?.applicationContext ?: appContext
    val myGen = officialAssetLoadGen.incrementAndGet()
    officialAssetLoadJob?.cancel()
    _state.update {
        it.copy(
            loadingOfficialAssetId = item.effectId,
            officialAssetError = null
        )
    }
    officialAssetLoadJob = ioScope.launch {
        val loaded = try {
            OfficialEffectAssetStore.loadOfficialAsset(
                context = resolvedCtx,
                effectId = item.effectId,
                irsUrls = item.irsUrls,
                vpfUrls = item.vpfUrls
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        // 严格代际与取消守卫：若加载期间用户关闭总开关或切至其它音效/自制 EQ，彻底丢弃过期结果杜绝“幽灵回跳”
        if (!isActive || officialAssetLoadGen.get() != myGen || _state.value.loadingOfficialAssetId != item.effectId) {
            return@launch
        }
        if (loaded == null || !loaded.hasPlayablePayload) {
            _state.update { st ->
                if (officialAssetLoadGen.get() != myGen) st
                else st.copy(
                    loadingOfficialAssetId = if (st.loadingOfficialAssetId == item.effectId) null else st.loadingOfficialAssetId,
                    officialAssetError = "音效「${item.name}」加载失败，请检查网络后重试"
                )
            }
            return@launch
        }
        // 在后台线程预先完成主采样率半谱预计算，避免阻塞主线程并在原子发布前就绪
        val precomputed = loaded.impulseResponse?.let { ir ->
            val sr = lastKnownOutputSampleRateHz
            runCatching {
                PartitionedFftConvolver.precompute(
                    irId = item.effectId,
                    ir = ir,
                    targetSampleRateHz = sr,
                    preallocateWorkspaces = resolvePreallocateWorkspaceCount(ir, sr)
                )
            }.getOrNull()
        }
        if (!isActive || officialAssetLoadGen.get() != myGen || _state.value.loadingOfficialAssetId != item.effectId) {
            return@launch
        }
        applyLoadedOfficialEffectInternal(item, loaded, persist = true, precomputedSpectra = precomputed)
    }
}

internal fun AudioEffectManager.applyLoadedOfficialEffectForTestImpl(
    item: OfficialSoundEffectItem,
    asset: LoadedOfficialEffectAsset
) {
    val precomputed = asset.impulseResponse?.let { ir ->
        runCatching { PartitionedFftConvolver.precompute(item.effectId, ir, lastKnownOutputSampleRateHz) }.getOrNull()
    }
    applyLoadedOfficialEffectInternal(item, asset, persist = false, precomputedSpectra = precomputed)
}

internal fun AudioEffectManager.applyLoadedOfficialEffectInternal(
    item: OfficialSoundEffectItem,
    asset: LoadedOfficialEffectAsset,
    persist: Boolean,
    precomputedSpectra: PrecomputedIrSpectra? = null
) {
    val ir = asset.impulseResponse
    val vpf = asset.vpfProfile
    val spectraReady = if (ir != null) {
        precomputedSpectra ?: runCatching {
            val sr = lastKnownOutputSampleRateHz
            PartitionedFftConvolver.precompute(
                irId = item.effectId,
                ir = ir,
                targetSampleRateHz = sr,
                preallocateWorkspaces = resolvePreallocateWorkspaceCount(ir, sr)
            )
        }.getOrNull()
    } else null

    lastActivePresetBeforeDisable = EffectPreset.CUSTOM
    lastActiveSourceTypeBeforeDisable = SoundEffectSourceType.OFFICIAL_ONLINE
    hasPreservedStateBeforeDisable = false

    // 1. 先原子更新不可变 IR 包（尚未递增版本号），紧接着更新 _state，最后统一递增版本哨兵，
    //    确保音频线程读取到的 (activeIrBundle, _state) 始终 100% 同源匹配、绝不出现中间撕裂态销毁卷积器。
    synchronized(irPrecomputeLock) {
        irPrecomputeJobs.values.forEach { it.cancel() }
        irPrecomputeJobs.clear()
        activeIrBundle = if (ir != null) {
            AudioEffectManager.ActiveIrBundle(
                effectId = item.effectId,
                impulseResponse = ir,
                spectraByRate = if (spectraReady != null) mapOf(spectraReady.sampleRateHz to spectraReady) else emptyMap()
            )
        } else null
    }
    activeOfficialVpfBaseline = if (ir == null) vpf else null

    _state.update { cur ->
        if (ir != null) {
            val flatTen = List(10) { 0 }
            cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                activeSourceType = SoundEffectSourceType.OFFICIAL_ONLINE,
                activeOfficialEffect = item,
                activeCustomEffectId = null,
                irsWetMix = DEFAULT_IRS_WET_MIX,
                isSoundFieldModified = false,
                isAbBypassActive = false,
                bassBoostStrength = 0,
                bassPunchStrength = 0,
                bassCutoffHz = 60,
                virtualizerStrength = 0,
                soundstageDepthStrength = 0,
                crossfeedStrength = 0,
                vocalClarityStrength = 0,
                deEsserStrength = 150,
                trebleAirStrength = 0,
                analogWarmthStrength = 0,
                transientAttackStrength = 0,
                surroundRotationSpeed = 0,
                loudnessGainMb = 0,
                preampGainDb = 0f,
                reverbMode = ReverbMode.NONE,
                reverbWetMix = 0,
                reverbPreDelayMs = 15,
                reverbDamping = 300,
                bandLevels = List(5) { 0 },
                tenBandLevels = flatTen,
                tenBandQFactors = DEFAULT_TEN_BAND_Q,
                tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
                highPassCutoffHz = 0,
                lowPassCutoffHz = 20000,
                loadingOfficialAssetId = if (cur.loadingOfficialAssetId == item.effectId) null else cur.loadingOfficialAssetId,
                officialAssetError = null,
                activeIrsLoadedEffectId = item.effectId
            )
        } else {
            val p = vpf!!
            val ten = if (p.tenBandLevelsMb.size == 10) p.tenBandLevelsMb else List(10) { 0 }
            cur.copy(
                isEnabled = true,
                currentPreset = EffectPreset.CUSTOM,
                activeSourceType = SoundEffectSourceType.OFFICIAL_ONLINE,
                activeOfficialEffect = item,
                activeCustomEffectId = null,
                irsWetMix = DEFAULT_IRS_WET_MIX,
                isSoundFieldModified = false,
                isAbBypassActive = false,
                bassBoostStrength = p.bassBoostStrength,
                bassPunchStrength = (p.bassBoostStrength * 0.45f).roundToInt().coerceIn(0, 500),
                bassCutoffHz = p.bassCutoffHz,
                virtualizerStrength = p.virtualizerStrength,
                soundstageDepthStrength = p.soundstageDepthStrength,
                crossfeedStrength = 0,
                vocalClarityStrength = p.vocalClarityStrength,
                deEsserStrength = 180,
                trebleAirStrength = 0,
                analogWarmthStrength = 0,
                transientAttackStrength = 0,
                surroundRotationSpeed = 0,
                loudnessGainMb = 0,
                preampGainDb = p.preampGainDb,
                reverbMode = p.reverbMode,
                reverbWetMix = p.reverbWetMix,
                reverbPreDelayMs = 18,
                reverbDamping = 320,
                bandLevels = compressTenToFiveBands(ten),
                tenBandLevels = ten,
                tenBandQFactors = DEFAULT_TEN_BAND_Q,
                tenBandCenterHz = DEFAULT_TEN_BAND_HZ,
                tenBandFilterTypes = DEFAULT_TEN_BAND_TYPES,
                highPassCutoffHz = 0,
                lowPassCutoffHz = 20000,
                loadingOfficialAssetId = if (cur.loadingOfficialAssetId == item.effectId) null else cur.loadingOfficialAssetId,
                officialAssetError = null,
                activeIrsLoadedEffectId = ""
            )
        }
    }
    irsAssetVersion.incrementAndGet()
    applyCurrentState()
    if (persist) {
        saveToPrefs(immediate = true)
    }
}

internal fun AudioEffectManager.clearOfficialAssetErrorImpl() {
    _state.update { it.copy(officialAssetError = null) }
}

internal fun AudioEffectManager.toggleFavoriteOfficialEffectImpl(item: OfficialSoundEffectItem) {
    _state.update { cur ->
        val exists = cur.favoriteOfficialEffects.any { it.effectId == item.effectId }
        val nextFavs = if (exists) {
            cur.favoriteOfficialEffects.filterNot { it.effectId == item.effectId }
        } else {
            (listOf(item) + cur.favoriteOfficialEffects).take(MAX_FAVORITE_OFFICIAL_EFFECTS)
        }
        cur.copy(favoriteOfficialEffects = nextFavs)
    }
    saveToPrefs(immediate = true)
}

