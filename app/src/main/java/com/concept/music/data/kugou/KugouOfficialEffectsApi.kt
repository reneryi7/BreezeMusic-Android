package com.concept.music.data.kugou

import com.concept.music.service.OfficialEarphoneBrand
import com.concept.music.service.OfficialEffectSourceCategory
import com.concept.music.service.OfficialSoundEffectItem
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Locale

private val HOT_EARPHONE_MODEL_KEYWORDS = listOf(
    "airpods pro",
    "airpods",
    "earpods",
    "freebuds 3",
    "freebuds pro",
    "freebuds 6i",
    "xiaomi buds",
    "redmi buds 6",
    "redmi buds 5",
    "vivo tws 4",
    "vivo tws 3",
    "oppo enco",
    "wh-1000xm",
    "wf-1000xm",
    "mdr 1000x",
    "oppo通用",
    "vivo通用",
    "ie80",
    "cx 300s",
    "qc35",
    "solo3"
)

private fun isNonEarphoneAccessoryName(name: String): Boolean {
    return name.contains("音箱") || name.contains("音响") || name.contains("平板")
}

private fun resolveHotEarphonePriority(name: String): Int {
    val lower = name.trim().lowercase(Locale.ROOT)
    val idx = HOT_EARPHONE_MODEL_KEYWORDS.indexOfFirst { lower.contains(it) }
    return if (idx >= 0) idx else 999
}

private val HOT_EARPHONE_BRAND_PRIORITY = mapOf(
    "apple" to 1,
    "华为" to 2,
    "小米" to 3,
    "oppo" to 4,
    "vivo" to 5,
    "sony" to 6,
    "森海塞尔" to 7,
    "拜亚动力" to 8,
    "铁三角" to 9,
    "bose" to 10,
    "jbl" to 11,
    "akg" to 12,
    "beats" to 13,
    "三星" to 14,
    "漫步者" to 15,
    "飞利浦" to 16,
    "天龙" to 17,
    "酷狗" to 18
)

private fun formatEffectUseCountText(count: Int): String = when {
    count >= 100_000_000 -> String.format(Locale.US, "%.1f亿人使用", count / 100_000_000.0)
    count >= 10_000 -> "${count / 10_000}万人使用"
    count > 0 -> "${count}人使用"
    else -> "官方精调"
}

private fun collectAssetUrlList(primary: String?, backups: JsonArray?): List<String> {
    val urls = LinkedHashSet<String>()
    fun addClean(raw: String?) {
        val clean = raw?.trim().orEmpty()
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            urls.add(clean)
        }
    }
    addClean(primary)
    backups?.forEach { el ->
        if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
            addClean(el.asString)
        }
    }
    return urls.toList()
}

private fun parseCommunityEffectItem(item: JsonObject): OfficialSoundEffectItem? {
    val id = item.text("id") ?: item.text("mode_id") ?: return null
    val name = (item.text("name") ?: item.text("mode_name") ?: "").trim()
    if (name.isBlank()) return null

    val irsUrls = collectAssetUrlList(item.text("sound"), item.arr("sound_bk"))
    val vpfUrls = collectAssetUrlList(item.text("vpf"), item.arr("vpf_bk"))
    if (irsUrls.isEmpty() && vpfUrls.isEmpty()) return null

    val rawIntro = (item.text("intro") ?: item.text("desc") ?: "").trim()
    val cleanIntro = rawIntro.replace("\r\n", " ").replace("\n", " ").replace(Regex("\\s+"), " ").trim()
    val userCount = item.number("user_count") ?: item.number("use_count") ?: 0
    val tagName = (item.text("tag_name") ?: "").trim().ifBlank { "其他" }
    val authorName = (item.text("author") ?: item.text("author_name") ?: "酷狗认证调音师").trim()
    val iconUrl = (item.text("icon_url") ?: item.text("playlist_v20_icon") ?: "").trim()
    val labels = buildList {
        item.arr("label")?.forEach { el ->
            if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                val t = el.asString.trim()
                if (t.isNotBlank()) add(t)
            }
        }
    }.take(3)

    return OfficialSoundEffectItem(
        effectId = "community_$id",
        name = name,
        description = cleanIntro.ifBlank { "酷狗官方认证社区调音 · $tagName" },
        authorName = authorName,
        userCount = userCount,
        usageText = formatEffectUseCountText(userCount),
        tagName = tagName,
        labels = labels,
        iconUrl = iconUrl,
        sourceCategory = OfficialEffectSourceCategory.COMMUNITY,
        brandName = "",
        irsUrls = irsUrls,
        vpfUrls = vpfUrls
    )
}

private fun parseEarphoneModelEffect(
    item: JsonObject,
    category: OfficialEffectSourceCategory,
    fallbackBrandName: String = ""
): OfficialSoundEffectItem? {
    val soundObj = item.obj("sound") ?: return null
    val modelId = item.text("model_id") ?: soundObj.text("id") ?: return null
    val modelName = (item.text("model") ?: soundObj.text("name") ?: "").trim()
    if (modelName.isBlank()) return null
    val brandName = (item.text("brand_name") ?: fallbackBrandName).trim()
    val irsUrls = collectAssetUrlList(soundObj.text("sound"), soundObj.arr("sound_bk"))
    val vpfUrls = collectAssetUrlList(soundObj.text("vpf"), soundObj.arr("vpf_bk"))
    if (irsUrls.isEmpty() && vpfUrls.isEmpty()) return null

    val commentCount = item.number("comment_count") ?: 0
    val availCount = item.number("available_sound_count") ?: 0
    val displayTitle = if (category == OfficialEffectSourceCategory.EARPHONE_COMMON) {
        "通用耳机声学优化"
    } else if (brandName.isNotBlank() && !modelName.contains(brandName, ignoreCase = true)) {
        "$brandName $modelName"
    } else {
        modelName
    }
    val desc = if (category == OfficialEffectSourceCategory.EARPHONE_COMMON) {
        "酷狗声学实验室通用耳机校准曲线 · 均衡拓宽声场与中高频解析"
    } else {
        "${brandName.ifBlank { "专属耳机" }} 官方定制频率校准 · 适配该型号声学腔体"
    }
    val iconUrl = (item.text("model_icon") ?: soundObj.text("playlist_on_icon") ?: "").trim()

    return OfficialSoundEffectItem(
        effectId = "earphone_$modelId",
        name = displayTitle,
        description = desc,
        authorName = "酷狗声学实验室",
        userCount = maxOf(commentCount, availCount),
        usageText = if (category == OfficialEffectSourceCategory.EARPHONE_COMMON) "官方通用适配" else "专属型号校准",
        tagName = if (category == OfficialEffectSourceCategory.EARPHONE_COMMON) "通用耳机" else brandName.ifBlank { "热门耳机" },
        labels = listOfNotNull(
            brandName.takeIf { it.isNotBlank() },
            if (irsUrls.isNotEmpty()) "原生卷积" else "专属调音"
        ),
        iconUrl = iconUrl,
        sourceCategory = category,
        brandName = brandName,
        irsUrls = irsUrls,
        vpfUrls = vpfUrls
    )
}

/**
 * 分页拉取酷狗官方社区音效库 (`/ocean/v6/sound/list`)：
 * - `sort = 3` 最热，`sort = 4` 最新，`sort = 2` 综合默认；
 * - 完整携带官方分类 `tag_name`（重低音/环绕/设备模拟/人声/趣味/其他）及 `.irs`/`.wav`/`.vpf` 下载直链。
 */
suspend fun MusicApiRepository.fetchCommunitySoundEffects(
    page: Int = 1,
    pageSize: Int = 30,
    sort: Int = 3
): Pair<Int, List<OfficialSoundEffectItem>> = withContext(Dispatchers.IO) {
    val session = accounts.context()?.session
    val resp = transport.call(
        path = "/ocean/v6/sound/list",
        method = "GET",
        session = session,
        query = linkedMapOf(
            "super_vip" to "1",
            "sound_ver" to "2",
            "page" to page.coerceAtLeast(1).toString(),
            "pagesize" to pageSize.coerceIn(1, 50).toString(),
            "apiver" to "3",
            "classify" to "2,3",
            "plat" to "2",
            "privilege" to "1",
            "sort" to sort.toString()
        ),
        idempotent = true
    )
    val total = resp.body.number("total") ?: resp.data.number("total") ?: 0
    val rawArray = resp.body.arr("data") ?: resp.data.arr("data") ?: resp.data.arr("list")
    val list = buildList {
        rawArray?.forEach { el ->
            if (el.isJsonObject) {
                parseCommunityEffectItem(el.asJsonObject)?.let(::add)
            }
        }
    }.distinctBy { it.effectId }
    maxOf(total, list.size) to list
}

/**
 * 拉取酷狗官方通用耳机音效 (`http://mobilecdngz.kugou.com/api/v5/earphone/match`)。
 * 公开无凭据接口，严格不携带用户 Cookie/Token。
 */
suspend fun MusicApiRepository.fetchCommonEarphoneEffect(): OfficialSoundEffectItem? = withContext(Dispatchers.IO) {
    val resp = transport.callAdvanced(
        path = "/api/v5/earphone/match",
        host = "http://mobilecdngz.kugou.com",
        method = "GET",
        session = null,
        query = linkedMapOf(
            "plat" to "2",
            "version" to "12460"
        ),
        sign = false,
        includeDefaultParams = false,
        idempotent = true
    )
    val commonObj = resp.data.obj("common") ?: resp.body.obj("data")?.obj("common") ?: return@withContext null
    parseEarphoneModelEffect(commonObj, OfficialEffectSourceCategory.EARPHONE_COMMON, fallbackBrandName = "通用耳机")
}

/**
 * 拉取酷狗官方热门耳机音效榜单 (`/ocean/v6/sound/list?classify=6`)：
 * - 并发融合「热度排行 `sort=3`」（含 AirPods / AirPods Pro / EarPods / FREEBUDS 3 / OPPO通用 / VIVO通用 等千万级热门型号）
 *   与「最新旗舰 `sort=4`」（含 Xiaomi Buds 5 / REDMI Buds 6 Pro / vivo TWS 4 / HUAWEI FreeBuds 6i / OPPO Enco R4 等）；
 * - 自动过滤无 `.irs`/`.vpf` 的空壳条目及非耳机音箱/平板条目，清晰标注原生 FFT 卷积与官方型号校准。
 */
suspend fun MusicApiRepository.fetchHotOfficialEarphoneEffects(
    limit: Int = 32
): List<OfficialSoundEffectItem> = withContext(Dispatchers.IO) {
    val session = accounts.context()?.session
    suspend fun queryClassify6(sort: Int, pageSize: Int): List<OfficialSoundEffectItem> {
        val resp = transport.call(
            path = "/ocean/v6/sound/list",
            method = "GET",
            session = session,
            query = linkedMapOf(
                "super_vip" to "1",
                "sound_ver" to "2",
                "page" to "1",
                "pagesize" to pageSize.coerceIn(1, 50).toString(),
                "apiver" to "3",
                "classify" to "6",
                "plat" to "2",
                "privilege" to "1",
                "sort" to sort.toString()
            ),
            idempotent = true
        )
        val rawArray = resp.body.arr("data") ?: resp.data.arr("data") ?: resp.data.arr("list")
        return buildList {
            rawArray?.forEach { el ->
                if (!el.isJsonObject) return@forEach
                val obj = el.asJsonObject
                val id = obj.text("id") ?: obj.text("mode_id") ?: return@forEach
                val name = (obj.text("name") ?: obj.text("mode_name") ?: "").trim()
                if (name.isBlank() || name == "通用耳机" || isNonEarphoneAccessoryName(name)) return@forEach

                val irsUrls = collectAssetUrlList(obj.text("sound"), obj.arr("sound_bk"))
                val vpfUrls = collectAssetUrlList(obj.text("vpf"), obj.arr("vpf_bk"))
                if (irsUrls.isEmpty() && vpfUrls.isEmpty()) return@forEach

                val userCount = obj.number("user_count") ?: obj.number("use_count") ?: 0
                val rawIntro = (obj.text("intro") ?: obj.text("desc") ?: "").trim()
                    .takeIf { it.isNotBlank() && it != "0" }.orEmpty()
                val iconUrl = (obj.text("icon_url") ?: obj.text("playlist_v20_icon") ?: "").trim()
                val usage = if (userCount > 0) formatEffectUseCountText(userCount) else "官方新款适配"
                val desc = rawIntro.ifBlank {
                    if (irsUrls.isNotEmpty()) "官方原生 FFT 卷积校准 · $usage"
                    else "官方专属频率校准 · $usage"
                }

                add(
                    OfficialSoundEffectItem(
                        effectId = "hot_earphone_$id",
                        name = name,
                        description = desc,
                        authorName = "酷狗声学实验室",
                        userCount = userCount,
                        usageText = usage,
                        tagName = if (irsUrls.isNotEmpty()) "FFT 卷积" else "热门耳机",
                        labels = listOf(if (irsUrls.isNotEmpty()) "FFT 卷积" else "专属调音"),
                        iconUrl = iconUrl,
                        sourceCategory = OfficialEffectSourceCategory.EARPHONE_BRAND,
                        brandName = "热门耳机",
                        irsUrls = irsUrls,
                        vpfUrls = vpfUrls
                    )
                )
            }
        }
    }

    val (hotList, latestList) = coroutineScope {
        val hotDef = async { runCatching { queryClassify6(sort = 3, pageSize = 40) }.getOrDefault(emptyList()) }
        val latestDef = async { runCatching { queryClassify6(sort = 4, pageSize = 24) }.getOrDefault(emptyList()) }
        hotDef.await() to latestDef.await()
    }

    val mergedByName = LinkedHashMap<String, OfficialSoundEffectItem>()
    for (item in hotList + latestList) {
        val key = item.name.trim().lowercase(Locale.ROOT)
        val existing = mergedByName[key]
        if (existing == null || (existing.irsUrls.isEmpty() && item.irsUrls.isNotEmpty())) {
            mergedByName[key] = item
        }
    }

    mergedByName.values
        .sortedWith(
            compareBy<OfficialSoundEffectItem> { resolveHotEarphonePriority(it.name) }
                .thenByDescending { it.userCount }
                .thenByDescending { if (it.irsUrls.isNotEmpty()) 1 else 0 }
        )
        .take(limit.coerceIn(1, 50))
}

/**
 * 拉取热门耳机品牌列表 (`http://mobilecdngz.kugou.com/api/v5/earphone/get_brand`)，按主流常用品牌精选排序。
 */
suspend fun MusicApiRepository.fetchHotEarphoneBrands(limit: Int = 24): List<OfficialEarphoneBrand> = withContext(Dispatchers.IO) {
    val resp = transport.callAdvanced(
        path = "/api/v5/earphone/get_brand",
        host = "http://mobilecdngz.kugou.com",
        method = "GET",
        session = null,
        query = linkedMapOf(
            "sort" to "1",
            "page" to "1",
            "pagesize" to "100"
        ),
        sign = false,
        includeDefaultParams = false,
        idempotent = true
    )
    val arr = resp.data.arr("list") ?: resp.body.obj("data")?.arr("list") ?: return@withContext emptyList()
    val parsed = buildList {
        arr.forEach { el ->
            if (!el.isJsonObject) return@forEach
            val obj = el.asJsonObject
            val id = obj.number("brand_id") ?: return@forEach
            val name = (obj.text("brand") ?: "").trim()
            val count = obj.number("model_count") ?: 0
            if (name.isBlank() || count <= 0) return@forEach
            add(
                OfficialEarphoneBrand(
                    brandId = id,
                    brandName = name,
                    logoUrl = (obj.text("logo") ?: "").trim(),
                    modelCount = count
                )
            )
        }
    }
    parsed.distinctBy { it.brandId }.sortedWith(
        compareBy<OfficialEarphoneBrand> {
            HOT_EARPHONE_BRAND_PRIORITY[it.brandName.lowercase(Locale.ROOT)] ?: 999
        }.thenByDescending { it.modelCount }
    ).take(limit.coerceIn(1, 40))
}

/**
 * 拉取指定耳机品牌的型号专属音效列表 (`http://mobilecdngz.kugou.com/api/v5/earphone/get_model`)，按主流旗舰与热度优先排序。
 */
suspend fun MusicApiRepository.fetchEarphoneBrandModels(
    brandId: Int,
    brandName: String = "",
    page: Int = 1,
    pageSize: Int = 100
): List<OfficialSoundEffectItem> = withContext(Dispatchers.IO) {
    if (brandId <= 0) return@withContext emptyList()
    val resp = transport.callAdvanced(
        path = "/api/v5/earphone/get_model",
        host = "http://mobilecdngz.kugou.com",
        method = "GET",
        session = null,
        query = linkedMapOf(
            "brand_id" to brandId.toString(),
            "page" to page.coerceAtLeast(1).toString(),
            "pagesize" to pageSize.coerceIn(1, 150).toString()
        ),
        sign = false,
        includeDefaultParams = false,
        idempotent = true
    )
    val arr = resp.data.arr("list") ?: resp.body.obj("data")?.arr("list") ?: return@withContext emptyList()
    buildList {
        arr.forEach { el ->
            if (el.isJsonObject) {
                parseEarphoneModelEffect(
                    el.asJsonObject,
                    OfficialEffectSourceCategory.EARPHONE_BRAND,
                    fallbackBrandName = brandName
                )?.let(::add)
            }
        }
    }.distinctBy { it.effectId }.sortedWith(
        compareBy<OfficialSoundEffectItem> { resolveHotEarphonePriority(it.name) }
            .thenByDescending { if (it.irsUrls.isNotEmpty()) 1 else 0 }
            .thenByDescending { it.userCount }
    )
}
