package com.concept.music.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder

sealed class Screen(val route: String, val title: String, val icon: ImageVector, val englishTitle: String = title) {
    object Discover : Screen("discover", "发现", Icons.Rounded.Explore, "Discover")
    // 兼容别名
    val Recommend get() = Discover
    object Library : Screen("library", "我的", Icons.Rounded.AccountCircle, "Library")
}

val bottomNavScreens = listOf(
    Screen.Discover,
    Screen.Library
)

/**
 * 校验导航路由合法性：
 * - 路由非空；
 * - 若包含路径参数段（如 `artist_detail/{id}`、`album_detail/{id}`、`playlist_detail/{id}`、`rank_detail/{id}`、`radio_station/{id}`），
 *   则参数段及其解码值必须非空且不可为无效占位 `"0"`，防止跳入空白残缺详情页或触发 NavGraph 异常。
 */
internal fun isSafeNavRoute(route: String): Boolean {
    val trimmed = route.trim()
    if (trimmed.isBlank()) return false
    val pathOnly = trimmed.substringBefore('?')
    if (pathOnly.isBlank()) return false
    val slashIdx = pathOnly.indexOf('/')
    if (slashIdx >= 0) {
        val prefix = pathOnly.substring(0, slashIdx).trim()
        val segment = pathOnly.substring(slashIdx + 1).trim()
        if (prefix.isBlank() || segment.isBlank() || segment == "0") return false
        val decoded = runCatching { android.net.Uri.decode(segment) }.getOrNull()
        val effectiveSegment = (decoded ?: segment).trim()
        if (effectiveSegment.isBlank() || effectiveSegment == "0") return false
    }
    return true
}

/**
 * 统一防崩导航入口：前置校验路由与参数非空且非 `"0"`，并包裹 `runCatching` 避免高频点击或图未就绪崩溃。
 */
internal fun NavHostController.safeNavigate(
    route: String,
    builder: NavOptionsBuilder.() -> Unit = { launchSingleTop = true }
): Boolean {
    if (!isSafeNavRoute(route)) return false
    return runCatching {
        navigate(route, builder)
        true
    }.getOrDefault(false)
}
