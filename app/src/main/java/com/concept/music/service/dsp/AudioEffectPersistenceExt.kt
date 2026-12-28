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
 * 下车断开或进程重启冷启动自愈时，从上车前保存的日常快照 100% 还原手机音效与调音台状态。
 * 所有集合与字符串字段均执行运行时类型防御转换，避免历史混淆快照或泛型擦除导致 ClassCastException / NPE。
 */
internal fun AudioEffectManager.restoreFromEverydaySnapshotImpl(snapshot: PreCarEverydaySnapshot) {
    val rawPresetName = (snapshot.presetName as String?)?.trim().orEmpty()
    val rawReverbName = (snapshot.reverbName as String?)?.trim().orEmpty()
    val restoredPreset = runCatching { EffectPreset.valueOf(rawPresetName) }
        .getOrDefault(EffectPreset.OFF)
    val restoredReverb = runCatching { ReverbMode.valueOf(rawReverbName) }
        .getOrDefault(ReverbMode.NONE)

    val rawFilterTypes: List<*> = (snapshot.tenBandFilterTypeNames as List<*>?) ?: emptyList<Any>()
    val restoredTypes = if (rawFilterTypes.size == 10) {
        rawFilterTypes.map { item ->
            val name = item?.toString()?.trim().orEmpty()
            runCatching { PeqFilterType.valueOf(name) }.getOrDefault(PeqFilterType.PEAK)
        }
    } else {
        DEFAULT_TEN_BAND_TYPES
    }

    val rawBands: List<*> = (snapshot.bandLevels as List<*>?) ?: emptyList<Any>()
    val parsedBands = rawBands.mapNotNull { item ->
        when (item) {
            is Number -> item.toInt().coerceIn(-1000, 1000)
            is String -> item.trim().toDoubleOrNull()?.toInt()?.coerceIn(-1000, 1000)
            else -> null
        }
    }
    val restoredBands = if (parsedBands.size == 5) parsedBands else defaultBandsForPreset(restoredPreset)

    val rawTenBands: List<*> = (snapshot.tenBandLevels as List<*>?) ?: emptyList<Any>()
    val parsedTenBands = rawTenBands.mapNotNull { item ->
        when (item) {
            is Number -> item.toInt().coerceIn(-1000, 1000)
            is String -> item.trim().toDoubleOrNull()?.toInt()?.coerceIn(-1000, 1000)
            else -> null
        }
    }
    val restoredTenBands = if (parsedTenBands.size == 10) parsedTenBands else defaultTenBandsForPreset(restoredPreset)

    val rawQs: List<*> = (snapshot.tenBandQFactors as List<*>?) ?: emptyList<Any>()
    val parsedQs = rawQs.mapNotNull { item ->
        val v = when (item) {
            is Number -> item.toFloat()
            is String -> item.trim().toFloatOrNull()
            else -> null
        }
        v?.takeIf { it.isFinite() }?.coerceIn(0.30f, 8.00f)
    }
    val restoredQs = if (parsedQs.size == 10) parsedQs else DEFAULT_TEN_BAND_Q

    val rawHz: List<*> = (snapshot.tenBandCenterHz as List<*>?) ?: emptyList<Any>()
    val parsedHz = rawHz.mapNotNull { item ->
        val v = when (item) {
            is Number -> item.toFloat()
            is String -> item.trim().toFloatOrNull()
            else -> null
        }
        v?.takeIf { it.isFinite() }?.coerceIn(20f, 20000f)
    }
    val restoredHz = if (parsedHz.size == 10) parsedHz else DEFAULT_TEN_BAND_HZ

    val safePreampDb = if (snapshot.preampDb.isFinite()) snapshot.preampDb.coerceIn(-12f, 12f) else 0f
    val safeChannelBalance = if (snapshot.channelBalance.isFinite()) snapshot.channelBalance.coerceIn(-1f, 1f) else 0f

    val rawSourceName = (snapshot.activeSourceTypeName as String?)?.trim().orEmpty()
    val restoredOfficial = runCatching {
        val rawJson = (snapshot.activeOfficialEffectJson as String?)?.trim().orEmpty()
        if (rawJson.isNotEmpty()) sanitizeOfficialEffectItem(gson.fromJson(rawJson, OfficialSoundEffectItem::class.java)) else null
    }.getOrNull()
    val restoredSource = runCatching {
        if (rawSourceName.isNotEmpty()) SoundEffectSourceType.valueOf(rawSourceName) else null
    }.getOrNull() ?: when {
        restoredOfficial != null && restoredPreset == EffectPreset.CUSTOM -> SoundEffectSourceType.OFFICIAL_ONLINE
        restoredPreset == EffectPreset.CUSTOM -> SoundEffectSourceType.CUSTOM_EQ
        else -> SoundEffectSourceType.BUILTIN_PRESET
    }
    val effectiveSource = if (restoredSource == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficial == null) {
        SoundEffectSourceType.BUILTIN_PRESET
    } else restoredSource
    val restoredIrsWet = (snapshot.irsWetMix ?: DEFAULT_IRS_WET_MIX).coerceIn(0, 1000)
    val restoredCustomId = (snapshot.activeCustomEffectId as String?)?.trim()?.takeIf { it.isNotEmpty() }

    // 下车还原时先取消任何车内残留下载并清理车内可能切出的 `.irs` 卷积核，防止叠加污染日常预设
    cancelPendingOfficialAssetLoad(clearLoadingUi = false)
    val keepExistingIr = effectiveSource == SoundEffectSourceType.OFFICIAL_ONLINE &&
        restoredOfficial != null &&
        activeImpulseResponseId == restoredOfficial.effectId &&
        activeImpulseResponse != null
    if (!keepExistingIr) {
        clearActiveImpulseResponseInternal()
    }

    if (restoredPreset != EffectPreset.OFF || effectiveSource == SoundEffectSourceType.OFFICIAL_ONLINE) {
        lastActivePresetBeforeDisable = if (restoredPreset != EffectPreset.OFF) restoredPreset else EffectPreset.CUSTOM
        lastActiveSourceTypeBeforeDisable = effectiveSource
    }
    volumeNormModifiedBeforeInit = true

    _state.update { cur ->
        val nextEnabled = snapshot.effectEnabled && (
            restoredPreset != EffectPreset.OFF ||
                (effectiveSource == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficial != null)
            )
        val nextState = cur.copy(
            isEnabled = nextEnabled,
            currentPreset = if (nextEnabled) {
                if (restoredPreset != EffectPreset.OFF) restoredPreset else EffectPreset.CUSTOM
            } else EffectPreset.OFF,
            activeSourceType = effectiveSource,
            activeOfficialEffect = if (effectiveSource == SoundEffectSourceType.OFFICIAL_ONLINE) restoredOfficial else null,
            activeCustomEffectId = if (effectiveSource == SoundEffectSourceType.CUSTOM_EQ) restoredCustomId else null,
            irsWetMix = restoredIrsWet,
            loadingOfficialAssetId = null,
            activeIrsLoadedEffectId = if (keepExistingIr && restoredOfficial != null) restoredOfficial.effectId else "",
            isAbBypassActive = false,
            bassBoostStrength = snapshot.bassBoost.coerceIn(0, 1000),
            bassPunchStrength = snapshot.bassPunch.coerceIn(0, 1000),
            bassCutoffHz = snapshot.bassCutoffHz.coerceIn(40, 120),
            virtualizerStrength = snapshot.virt.coerceIn(0, 1000),
            soundstageDepthStrength = snapshot.depth.coerceIn(0, 1000),
            crossfeedStrength = snapshot.crossfeed.coerceIn(0, 1000),
            vocalClarityStrength = snapshot.clarity.coerceIn(0, 1000),
            deEsserStrength = snapshot.deEsser.coerceIn(0, 1000),
            trebleAirStrength = snapshot.air.coerceIn(0, 1000),
            analogWarmthStrength = snapshot.warmth.coerceIn(0, 1000),
            transientAttackStrength = snapshot.transientAttack.coerceIn(0, 1000),
            surroundRotationSpeed = snapshot.rotSpeed.coerceIn(0, 100),
            loudnessGainMb = snapshot.loudness.coerceIn(0, 1500),
            preampGainDb = safePreampDb,
            channelBalance = safeChannelBalance,
            antiClippingEnabled = snapshot.antiClip,
            equalLoudnessCompensation = snapshot.eqLoudness,
            volumeNormalizationEnabled = snapshot.volumeNormalization,
            reverbMode = restoredReverb,
            reverbWetMix = snapshot.reverbWet.coerceIn(0, 1000),
            reverbPreDelayMs = snapshot.reverbPreDelay.coerceIn(0, 80),
            reverbDamping = snapshot.reverbDamp.coerceIn(0, 1000),
            bandLevels = restoredBands,
            tenBandLevels = restoredTenBands,
            tenBandQFactors = restoredQs,
            tenBandCenterHz = restoredHz,
            tenBandFilterTypes = restoredTypes,
            highPassCutoffHz = snapshot.highPassCutoffHz.coerceIn(0, 120),
            lowPassCutoffHz = snapshot.lowPassCutoffHz.coerceIn(8000, 20000)
        )
        nextState.copy(isSoundFieldModified = computeSoundFieldModified(nextState))
    }
    applyCurrentState()
    saveToPrefs()

    if (snapshot.effectEnabled && effectiveSource == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficial != null && !keepExistingIr) {
        reloadPersistedOfficialEffectQuietly(restoredOfficial)
    }
}


internal fun AudioEffectManager.loadFromPrefs() {
    val p = prefs ?: return
    val enabled = p.getBoolean("effect_enabled_v2", false)
    val presetName = p.getString("preset_v2", EffectPreset.OFF.name) ?: EffectPreset.OFF.name
    val preset = runCatching { EffectPreset.valueOf(presetName) }.getOrDefault(EffectPreset.OFF)
    val savedLastActive = p.getString("last_active_preset_v3", null)?.let {
        runCatching { EffectPreset.valueOf(it) }.getOrNull()
    }?.takeIf { it != EffectPreset.OFF }
    lastActivePresetBeforeDisable = when {
        preset != EffectPreset.OFF -> preset
        savedLastActive != null -> savedLastActive
        else -> EffectPreset.VIPER_3D
    }
    val activePreset = if (enabled && preset != EffectPreset.OFF) preset else EffectPreset.OFF
    val defaultProf = profileForPreset(if (activePreset != EffectPreset.OFF) activePreset else lastActivePresetBeforeDisable)

    val bass = p.getInt("bass_v2", defaultProf.bass).coerceIn(0, 1000)
    val punch = p.getInt("bass_punch_v3", defaultProf.punch).coerceIn(0, 1000)
    val cutoffHz = p.getInt("bass_cutoff_v2", defaultProf.cutoffHz).coerceIn(40, 120)
    val virt = p.getInt("virt_v2", defaultProf.virt).coerceIn(0, 1000)
    val depth = p.getInt("depth_v3", defaultProf.depth).coerceIn(0, 1000)
    val crossfeed = p.getInt("crossfeed_v3", defaultProf.crossfeed).coerceIn(0, 1000)
    val clarity = p.getInt("clarity_v2", defaultProf.clarity).coerceIn(0, 1000)
    val deEsser = p.getInt("de_esser_v3", defaultProf.deEsser).coerceIn(0, 1000)
    val air = p.getInt("treble_air_v3", defaultProf.air).coerceIn(0, 1000)
    val warmth = p.getInt("warmth_v2", defaultProf.warmth).coerceIn(0, 1000)
    val transientAttack = p.getInt("transient_attack_v3", defaultProf.transientAttack).coerceIn(0, 1000)
    val rotSpeed = p.getInt("rot_speed_v2", defaultProf.rotationSpeed).coerceIn(0, 100)
    val loudness = p.getInt("loudness_v2", defaultProf.loudness).coerceIn(0, 1500)
    val preamp = p.getFloat("preamp_db_v2", 0f).let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f }
    val balance = p.getFloat("channel_balance_v2", 0f).let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f }
    val antiClip = p.getBoolean("anti_clip_v2", true)
    val eqLoudness = p.getBoolean("eq_loudness_comp_v2", false)
    val persistedVolNorm = p.getBoolean("vol_norm_v2", true)
    val reverbName = p.getString("reverb_v2", defaultProf.reverb.name) ?: defaultProf.reverb.name
    val reverb = runCatching { ReverbMode.valueOf(reverbName) }.getOrDefault(ReverbMode.NONE)
    val reverbWet = p.getInt("reverb_wet_v3", defaultProf.reverbWet).coerceIn(0, 1000)
    val reverbPreDelay = p.getInt("reverb_predelay_v3", defaultProf.reverbPreDelay).coerceIn(0, 80)
    val reverbDamp = p.getInt("reverb_damp_v3", defaultProf.reverbDamp).coerceIn(0, 1000)
    val hpfHz = p.getInt("peq_hpf_v3", 0).let { if (it < 20) 0 else it.coerceIn(20, 120) }
    val lpfHz = p.getInt("peq_lpf_v3", 20000).coerceIn(8000, 20000)

    val bandsRaw = p.getString("bands_v2", null)
    val bands = parseBandsString(bandsRaw, activePreset)
    val tenBandsRaw = p.getString("ten_bands_v3", null)
    val restoredTenBands = if (!tenBandsRaw.isNullOrBlank()) {
        val parsedTen = tenBandsRaw.split(",").mapNotNull { it.trim().toIntOrNull()?.coerceIn(-1000, 1000) }
        if (parsedTen.size == 10) parsedTen else defaultProf.tenBands
    } else {
        defaultProf.tenBands
    }

    val qsRaw = p.getString("ten_band_qs_v3", null)
    val restoredQs = if (!qsRaw.isNullOrBlank()) {
        val parsed = qsRaw.split(",").mapNotNull {
            it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(0.30f, 8.00f)
        }
        if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_Q
    } else DEFAULT_TEN_BAND_Q

    val hzRaw = p.getString("ten_band_hz_v3", null)
    val restoredHz = if (!hzRaw.isNullOrBlank()) {
        val parsed = hzRaw.split(",").mapNotNull {
            it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(20f, 20000f)
        }
        if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_HZ
    } else DEFAULT_TEN_BAND_HZ

    val typesRaw = p.getString("ten_band_types_v3", null)
    val restoredTypes = if (!typesRaw.isNullOrBlank()) {
        val parsed = typesRaw.split(",").map { name ->
            runCatching { PeqFilterType.valueOf(name.trim()) }.getOrDefault(PeqFilterType.PEAK)
        }
        if (parsed.size == 10) parsed else DEFAULT_TEN_BAND_TYPES
    } else DEFAULT_TEN_BAND_TYPES

    val slotsList = mutableListOf<CustomPeqSlot>()
    for (slotIdx in 0..2) {
        val slotRaw = p.getString("peq_custom_slot_$slotIdx", null) ?: continue
        val parts = slotRaw.split("|")
        if (parts.size >= 5) {
            val sName = parts[0]
            val sLevels = parts[1].split(",").mapNotNull { it.trim().toIntOrNull()?.coerceIn(-1000, 1000) }
            val sQs = parts[2].split(",").mapNotNull {
                it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(0.30f, 8.00f)
            }
            val sHz = parts[3].split(",").mapNotNull {
                it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(20f, 20000f)
            }
            val sTypes = parts[4].split(",").map { runCatching { PeqFilterType.valueOf(it.trim()) }.getOrDefault(PeqFilterType.PEAK) }
            val sPreamp = parts.getOrNull(5)?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f
            val sHpf = parts.getOrNull(6)?.trim()?.toIntOrNull()?.let { if (it < 20) 0 else it.coerceIn(20, 120) } ?: 0
            val sLpf = parts.getOrNull(7)?.trim()?.toIntOrNull()?.coerceIn(8000, 20000) ?: 20000
            if (sLevels.size == 10 && sQs.size == 10 && sHz.size == 10 && sTypes.size == 10) {
                slotsList.add(
                    CustomPeqSlot(
                        slotIndex = slotIdx,
                        name = sName,
                        tenBandLevels = sLevels,
                        tenBandQFactors = sQs,
                        tenBandCenterHz = sHz,
                        tenBandFilterTypes = sTypes,
                        preampGainDb = sPreamp,
                        highPassHz = sHpf,
                        lowPassHz = sLpf
                    )
                )
            }
        }
    }

    val savedCustomEffectsJson = p.getString("saved_custom_effects_v4", null)
    val restoredSavedCustom = runCatching {
        if (!savedCustomEffectsJson.isNullOrBlank()) {
            val type = object : TypeToken<List<SavedCustomSoundEffect>>() {}.type
            gson.fromJson<List<SavedCustomSoundEffect>>(savedCustomEffectsJson, type)
                ?.mapNotNull { sanitizeSavedCustomEffect(it) }
                ?.distinctBy { it.id }
                ?.take(MAX_SAVED_CUSTOM_EFFECTS)
                .orEmpty()
        } else emptyList()
    }.getOrDefault(emptyList()).ifEmpty {
        // 自动无损迁移旧版 A/B/C 槽位到「我的自制音效」
        slotsList.map { slot ->
            SavedCustomSoundEffect(
                id = "legacy_slot_${slot.slotIndex}",
                name = slot.name,
                tenBandLevels = slot.tenBandLevels,
                tenBandQFactors = slot.tenBandQFactors,
                tenBandCenterHz = slot.tenBandCenterHz,
                tenBandFilterTypes = slot.tenBandFilterTypes,
                preampGainDb = slot.preampGainDb,
                highPassHz = slot.highPassHz,
                lowPassHz = slot.lowPassHz,
                updatedAtMs = 0L
            )
        }
    }

    val favOfficialJson = p.getString("favorite_official_effects_v4", null)
    val restoredFavOfficial = runCatching {
        if (!favOfficialJson.isNullOrBlank()) {
            val type = object : TypeToken<List<OfficialSoundEffectItem>>() {}.type
            gson.fromJson<List<OfficialSoundEffectItem>>(favOfficialJson, type)
                ?.mapNotNull { sanitizeOfficialEffectItem(it) }
                ?.distinctBy { it.effectId }
                ?.take(MAX_FAVORITE_OFFICIAL_EFFECTS)
                .orEmpty()
        } else emptyList()
    }.getOrDefault(emptyList())

    val restoredOfficialItem = runCatching {
        val raw = p.getString("active_official_effect_v4", null)
        if (!raw.isNullOrBlank()) sanitizeOfficialEffectItem(gson.fromJson(raw, OfficialSoundEffectItem::class.java)) else null
    }.getOrNull()

    val restoredSourceRaw = p.getString("active_source_type_v4", null)
    val restoredSourceType = runCatching {
        if (!restoredSourceRaw.isNullOrBlank()) SoundEffectSourceType.valueOf(restoredSourceRaw) else null
    }.getOrNull() ?: when {
        restoredOfficialItem != null && activePreset == EffectPreset.CUSTOM -> SoundEffectSourceType.OFFICIAL_ONLINE
        activePreset == EffectPreset.CUSTOM -> SoundEffectSourceType.CUSTOM_EQ
        else -> SoundEffectSourceType.BUILTIN_PRESET
    }
    lastActiveSourceTypeBeforeDisable = restoredSourceType
    val restoredCustomId = p.getString("active_custom_effect_id_v4", null)
        ?.takeIf { id -> restoredSavedCustom.any { it.id == id } }
    val restoredIrsWetMix = p.getInt("irs_wet_mix_v4", DEFAULT_IRS_WET_MIX).coerceIn(0, 1000)

    _state.update { cur ->
        val resolvedVolNorm = if (volumeNormModifiedBeforeInit) {
            cur.volumeNormalizationEnabled
        } else {
            persistedVolNorm
        }
        val nextEnabled = enabled && (activePreset != EffectPreset.OFF || (restoredSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficialItem != null))
        val nextState = AudioEffectState(
            isEnabled = nextEnabled,
            currentPreset = if (nextEnabled && activePreset == EffectPreset.OFF) EffectPreset.CUSTOM else activePreset,
            bassBoostStrength = bass,
            bassPunchStrength = punch,
            bassCutoffHz = cutoffHz,
            virtualizerStrength = virt,
            soundstageDepthStrength = depth,
            crossfeedStrength = crossfeed,
            vocalClarityStrength = clarity,
            deEsserStrength = deEsser,
            trebleAirStrength = air,
            analogWarmthStrength = warmth,
            transientAttackStrength = transientAttack,
            surroundRotationSpeed = rotSpeed,
            loudnessGainMb = loudness,
            preampGainDb = preamp,
            channelBalance = balance,
            antiClippingEnabled = antiClip,
            equalLoudnessCompensation = eqLoudness,
            volumeNormalizationEnabled = resolvedVolNorm,
            reverbMode = reverb,
            reverbWetMix = reverbWet,
            reverbPreDelayMs = reverbPreDelay,
            reverbDamping = reverbDamp,
            bandLevels = bands,
            tenBandLevels = restoredTenBands,
            tenBandQFactors = restoredQs,
            tenBandCenterHz = restoredHz,
            tenBandFilterTypes = restoredTypes,
            highPassCutoffHz = hpfHz,
            lowPassCutoffHz = lpfHz,
            customPeqSlots = slotsList,
            onlineEffectMeta = cur.onlineEffectMeta,
            syncingOnlineEffects = cur.syncingOnlineEffects,
            activeSourceType = if (restoredSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && restoredOfficialItem == null) {
                SoundEffectSourceType.BUILTIN_PRESET
            } else restoredSourceType,
            activeOfficialEffect = restoredOfficialItem,
            activeCustomEffectId = restoredCustomId,
            irsWetMix = restoredIrsWetMix,
            savedCustomEffects = restoredSavedCustom,
            favoriteOfficialEffects = restoredFavOfficial,
            communityEffects = cur.communityEffects,
            communityTotalCount = cur.communityTotalCount,
            communitySort = cur.communitySort,
            communityPage = cur.communityPage,
            communityHasMore = cur.communityHasMore,
            commonEarphoneEffect = cur.commonEarphoneEffect,
            hotEarphoneEffects = cur.hotEarphoneEffects,
            hotEarphoneBrands = cur.hotEarphoneBrands,
            earphoneModelsByBrand = cur.earphoneModelsByBrand
        )
        nextState.copy(isSoundFieldModified = computeSoundFieldModified(nextState))
    }
    bumpDspConfigVersion()

    // 冷启动若上次启用的是官方在线 `.irs`/`.vpf` 音效，静默从 20MB 磁盘 LRU 缓存热加载并预计算频谱（不覆写用户的声场微调）
    val stNow = _state.value
    val activeOff = stNow.activeOfficialEffect
    if (stNow.isEnabled && stNow.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && activeOff != null) {
        reloadPersistedOfficialEffectQuietly(activeOff)
    }
}

/**
 * 对 Gson `UnsafeAllocator` 反序列化后的对象做全字段非空与长度清洗，防止历史或混淆脏数据在音频线程/UI 触发 NPE。
 */
internal fun AudioEffectManager.sanitizeSavedCustomEffectImpl(raw: SavedCustomSoundEffect?): SavedCustomSoundEffect? {
    if (raw == null) return null
    val id = (raw.id as String?)?.trim().orEmpty()
    val name = (raw.name as String?)?.trim().orEmpty()
    if (id.isEmpty() || name.isEmpty()) return null
    val rawLevels = (raw.tenBandLevels as List<*>?)?.mapNotNull { (it as? Number)?.toInt()?.coerceIn(-1000, 1000) }
    if (rawLevels == null || rawLevels.size != 10) return null
    val rawQs = (raw.tenBandQFactors as List<*>?)?.mapNotNull { (it as? Number)?.toFloat()?.takeIf { f -> f.isFinite() }?.coerceIn(0.30f, 8.00f) }
    val rawHz = (raw.tenBandCenterHz as List<*>?)?.mapNotNull { (it as? Number)?.toFloat()?.takeIf { f -> f.isFinite() }?.coerceIn(20f, 20000f) }
    val rawTypes = (raw.tenBandFilterTypes as List<*>?)?.map { item -> (item as? PeqFilterType) ?: PeqFilterType.PEAK }
    val safePreamp = if (raw.preampGainDb.isFinite()) raw.preampGainDb.coerceIn(-12f, 12f) else 0f
    return SavedCustomSoundEffect(
        id = id,
        name = name,
        tenBandLevels = rawLevels,
        tenBandQFactors = if (rawQs != null && rawQs.size == 10) rawQs else DEFAULT_TEN_BAND_Q,
        tenBandCenterHz = if (rawHz != null && rawHz.size == 10) rawHz else DEFAULT_TEN_BAND_HZ,
        tenBandFilterTypes = if (rawTypes != null && rawTypes.size == 10) rawTypes else DEFAULT_TEN_BAND_TYPES,
        preampGainDb = safePreamp,
        highPassHz = raw.highPassHz.coerceIn(0, 120),
        lowPassHz = raw.lowPassHz.coerceIn(8000, 20000),
        updatedAtMs = raw.updatedAtMs.coerceAtLeast(0L)
    )
}

internal fun AudioEffectManager.sanitizeOfficialEffectItemImpl(raw: OfficialSoundEffectItem?): OfficialSoundEffectItem? {
    if (raw == null) return null
    val id = (raw.effectId as String?)?.trim().orEmpty()
    val name = (raw.name as String?)?.trim().orEmpty()
    if (id.isEmpty() || name.isEmpty()) return null
    val safeIrs = (raw.irsUrls as List<*>?)?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty()
    val safeVpf = (raw.vpfUrls as List<*>?)?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty()
    val safeLabels = (raw.labels as List<*>?)?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty()
    val safeCategory = (raw.sourceCategory as OfficialEffectSourceCategory?) ?: OfficialEffectSourceCategory.COMMUNITY
    return OfficialSoundEffectItem(
        effectId = id,
        name = name,
        description = (raw.description as String?)?.trim().orEmpty(),
        authorName = (raw.authorName as String?)?.trim().orEmpty().ifBlank { "酷狗声学实验室" },
        userCount = raw.userCount.coerceAtLeast(0),
        usageText = (raw.usageText as String?)?.trim().orEmpty().ifBlank { "官方精调" },
        tagName = (raw.tagName as String?)?.trim().orEmpty().ifBlank { "其他" },
        labels = safeLabels,
        iconUrl = (raw.iconUrl as String?)?.trim().orEmpty(),
        sourceCategory = safeCategory,
        brandName = (raw.brandName as String?)?.trim().orEmpty(),
        irsUrls = safeIrs,
        vpfUrls = safeVpf
    )
}

internal fun AudioEffectManager.reloadPersistedOfficialEffectQuietly(activeOff: OfficialSoundEffectItem) {
    val ctx = appContext
    val myGen = officialAssetLoadGen.incrementAndGet()
    officialAssetLoadJob?.cancel()
    officialAssetLoadJob = ioScope.launch {
        val loaded = try {
            OfficialEffectAssetStore.loadOfficialAsset(
                context = ctx,
                effectId = activeOff.effectId,
                irsUrls = activeOff.irsUrls,
                vpfUrls = activeOff.vpfUrls
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        if (!isActive || officialAssetLoadGen.get() != myGen) return@launch
        val curSt = _state.value
        if (!curSt.isEnabled || curSt.activeSourceType != SoundEffectSourceType.OFFICIAL_ONLINE || curSt.activeOfficialEffect?.effectId != activeOff.effectId) {
            return@launch
        }
        if (loaded != null) {
            val ir = loaded.impulseResponse
            if (ir != null) {
                val spectra = runCatching {
                    val sr = lastKnownOutputSampleRateHz
                    PartitionedFftConvolver.precompute(
                        irId = activeOff.effectId,
                        ir = ir,
                        targetSampleRateHz = sr,
                        preallocateWorkspaces = resolvePreallocateWorkspaceCount(ir, sr)
                    )
                }.getOrNull()
                if (!isActive || officialAssetLoadGen.get() != myGen) return@launch
                synchronized(irPrecomputeLock) {
                    irPrecomputeJobs.values.forEach { it.cancel() }
                    irPrecomputeJobs.clear()
                    activeIrBundle = AudioEffectManager.ActiveIrBundle(
                        effectId = activeOff.effectId,
                        impulseResponse = ir,
                        spectraByRate = if (spectra != null) mapOf(spectra.sampleRateHz to spectra) else emptyMap()
                    )
                }
                activeOfficialVpfBaseline = null
                _state.update { st ->
                    if (st.activeOfficialEffect?.effectId == activeOff.effectId) {
                        st.copy(
                            activeIrsLoadedEffectId = activeOff.effectId,
                            isSoundFieldModified = computeSoundFieldModified(st)
                        )
                    } else st
                }
                irsAssetVersion.incrementAndGet()
                bumpDspConfigVersion()
            } else if (loaded.vpfProfile != null) {
                activeOfficialVpfBaseline = loaded.vpfProfile
                _state.update { st ->
                    if (st.activeOfficialEffect?.effectId == activeOff.effectId) {
                        st.copy(isSoundFieldModified = computeSoundFieldModified(st))
                    } else st
                }
            }
        }
    }
}

@Volatile
private var prefsSaveDebounceJob: Job? = null

private fun appendFixed2(sb: StringBuilder, value: Float) {
    val safe = if (value.isFinite()) value.coerceIn(-100_000f, 100_000f) else 0f
    val scaled = (safe * 100f).roundToInt()
    val absScaled = if (scaled < 0) {
        sb.append('-')
        -scaled
    } else scaled
    sb.append(absScaled / 100)
    sb.append('.')
    val frac = absScaled % 100
    if (frac < 10) sb.append('0')
    sb.append(frac)
}

private fun appendFixed1(sb: StringBuilder, value: Float) {
    val safe = if (value.isFinite()) value.coerceIn(-100_000f, 100_000f) else 0f
    val scaled = (safe * 10f).roundToInt()
    val absScaled = if (scaled < 0) {
        sb.append('-')
        -scaled
    } else scaled
    sb.append(absScaled / 10)
    sb.append('.')
    sb.append(absScaled % 10)
}

internal fun AudioEffectManager.saveToPrefs(immediate: Boolean = false) {
    if (prefs == null) return
    val seq = persistSeq.incrementAndGet()
    if (immediate) {
        prefsSaveDebounceJob?.cancel()
        prefsSaveDebounceJob = null
        // 下沉至专用单线程执行器串行执行 Gson 序列化与 SharedPreferences.apply()，彻底消除主线程 30-60KB JSON 阻塞
        prefsPersistExecutor.execute {
            if (persistSeq.get() == seq) {
                runCatching { commitStateToPrefsNow() }
            }
        }
        return
    }
    prefsSaveDebounceJob?.cancel()
    prefsSaveDebounceJob = ioScope.launch {
        delay(250L)
        if (persistSeq.get() == seq) {
            prefsPersistExecutor.execute {
                if (persistSeq.get() == seq) {
                    runCatching { commitStateToPrefsNow() }
                }
            }
        }
    }
}

internal fun AudioEffectManager.commitStateToPrefsNow() {
    val p = prefs ?: return
    val s = _state.value
    val tenBandsSb = StringBuilder(64)
    val qsSb = StringBuilder(64)
    val hzSb = StringBuilder(64)
    val typesSb = StringBuilder(96)
    for (idx in 0 until 10) {
        if (idx > 0) {
            tenBandsSb.append(',')
            qsSb.append(',')
            hzSb.append(',')
            typesSb.append(',')
        }
        tenBandsSb.append((s.tenBandLevels.getOrNull(idx) ?: 0).coerceIn(-1000, 1000))
        val qVal = s.tenBandQFactors.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(0.30f, 8.00f) ?: 1.20f
        val hzVal = s.tenBandCenterHz.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(20f, 20000f) ?: DEFAULT_TEN_BAND_HZ[idx]
        appendFixed2(qsSb, qVal)
        appendFixed1(hzSb, hzVal)
        typesSb.append((s.tenBandFilterTypes.getOrNull(idx) ?: PeqFilterType.PEAK).name)
    }
    val editor = p.edit()
        .putBoolean("effect_enabled_v2", s.isEnabled)
        .putString("preset_v2", s.currentPreset.name)
        .putString("last_active_preset_v3", lastActivePresetBeforeDisable.name)
        .putInt("bass_v2", s.bassBoostStrength)
        .putInt("bass_punch_v3", s.bassPunchStrength)
        .putInt("bass_cutoff_v2", s.bassCutoffHz)
        .putInt("virt_v2", s.virtualizerStrength)
        .putInt("depth_v3", s.soundstageDepthStrength)
        .putInt("crossfeed_v3", s.crossfeedStrength)
        .putInt("clarity_v2", s.vocalClarityStrength)
        .putInt("de_esser_v3", s.deEsserStrength)
        .putInt("treble_air_v3", s.trebleAirStrength)
        .putInt("warmth_v2", s.analogWarmthStrength)
        .putInt("transient_attack_v3", s.transientAttackStrength)
        .putInt("rot_speed_v2", s.surroundRotationSpeed)
        .putInt("loudness_v2", s.loudnessGainMb)
        .putFloat("preamp_db_v2", if (s.preampGainDb.isFinite()) s.preampGainDb.coerceIn(-12f, 12f) else 0f)
        .putFloat("channel_balance_v2", if (s.channelBalance.isFinite()) s.channelBalance.coerceIn(-1f, 1f) else 0f)
        .putBoolean("anti_clip_v2", s.antiClippingEnabled)
        .putBoolean("eq_loudness_comp_v2", s.equalLoudnessCompensation)
        .putBoolean("vol_norm_v2", s.volumeNormalizationEnabled)
        .putString("reverb_v2", s.reverbMode.name)
        .putInt("reverb_wet_v3", s.reverbWetMix)
        .putInt("reverb_predelay_v3", s.reverbPreDelayMs)
        .putInt("reverb_damp_v3", s.reverbDamping)
        .putInt("peq_hpf_v3", s.highPassCutoffHz)
        .putInt("peq_lpf_v3", s.lowPassCutoffHz)
        .putString("bands_v2", serializeBands(s.bandLevels))
        .putString("ten_bands_v3", tenBandsSb.toString())
        .putString("ten_band_qs_v3", qsSb.toString())
        .putString("ten_band_hz_v3", hzSb.toString())
        .putString("ten_band_types_v3", typesSb.toString())
        .putString("active_source_type_v4", s.activeSourceType.name)
        .putInt("irs_wet_mix_v4", s.irsWetMix)
        .apply {
            if (s.activeOfficialEffect != null) {
                putString("active_official_effect_v4", runCatching { gson.toJson(s.activeOfficialEffect) }.getOrNull())
            } else {
                remove("active_official_effect_v4")
            }
            if (s.activeCustomEffectId != null) {
                putString("active_custom_effect_id_v4", s.activeCustomEffectId)
            } else {
                remove("active_custom_effect_id_v4")
            }
            putString("saved_custom_effects_v4", runCatching { gson.toJson(s.savedCustomEffects) }.getOrNull() ?: "[]")
            putString("favorite_official_effects_v4", runCatching { gson.toJson(s.favoriteOfficialEffects) }.getOrNull() ?: "[]")
        }

    val slotSb = StringBuilder(256)
    for (slotIdx in 0..2) {
        val slot = s.customPeqSlots.firstOrNull { it.slotIndex == slotIdx }
        if (slot != null) {
            slotSb.setLength(0)
            slotSb.append(slot.name.replace('|', ' ')).append('|')
            for (i in slot.tenBandLevels.indices) {
                if (i > 0) slotSb.append(',')
                slotSb.append(slot.tenBandLevels[i])
            }
            slotSb.append('|')
            for (i in slot.tenBandQFactors.indices) {
                if (i > 0) slotSb.append(',')
                appendFixed2(slotSb, slot.tenBandQFactors[i])
            }
            slotSb.append('|')
            for (i in slot.tenBandCenterHz.indices) {
                if (i > 0) slotSb.append(',')
                appendFixed1(slotSb, slot.tenBandCenterHz[i])
            }
            slotSb.append('|')
            for (i in slot.tenBandFilterTypes.indices) {
                if (i > 0) slotSb.append(',')
                slotSb.append(slot.tenBandFilterTypes[i].name)
            }
            slotSb.append('|').append(if (slot.preampGainDb.isFinite()) slot.preampGainDb.coerceIn(-12f, 12f) else 0f)
                .append('|').append(slot.highPassHz)
                .append('|').append(slot.lowPassHz)
            editor.putString("peq_custom_slot_$slotIdx", slotSb.toString())
        } else {
            editor.remove("peq_custom_slot_$slotIdx")
        }
    }
    editor.apply()
}
