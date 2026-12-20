package com.clearcam.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 与官方 3.1.6「360智慧生活」一致的线性/面性图标（vector 自绘，24x24 网格）。
 * 避免使用 Material 默认图标，统一按官方截图中的线条风格绘制。
 */
private fun svgIcon(name: String, pathData: String): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(pathData),
        fill = SolidColor(Color.Black),
    ).build()

object OfficialIcons {
    /** 返回箭头（官方左上角 < 形）。 */
    val Back: ImageVector = svgIcon(
        "OfficialBack",
        "M15.41 7.41 14 6l-6 6 6 6 1.41-1.41L10.83 12z",
    )

    /** 底部「我的」人像轮廓。 */
    val Person: ImageVector = svgIcon(
        "OfficialPerson",
        "M12 5.9c1.16 0 2.1.94 2.1 2.1s-.94 2.1-2.1 2.1S9.9 9.16 9.9 8s.94-2.1 2.1-2.1m0 9c2.97 0 6.1 " +
            "1.46 6.1 2.1v1.1H5.9V17c0-.64 3.13-2.1 6.1-2.1M12 4C9.79 4 8 5.79 8 8s1.79 4 4 4 4-1.79 " +
            "4-4-1.79-4-4-4zm0 9c-2.67 0-8 1.34-8 4v3h16v-3c0-2.66-5.33-4-8-4z",
    )

    /** 首页卡片「实时画面」摄像机图标。 */
    val Video: ImageVector = svgIcon(
        "OfficialVideo",
        "M17 10.5V7c0-.55-.45-1-1-1H4c-.55 0-1 .45-1 1v10c0 .55.45 1 1 1h12c.55 0 1-.45 1-1v-3.5l4 " +
            "4v-11l-4 4z",
    )

    /** 首页卡片「云录像」云朵图标。 */
    val Cloud: ImageVector = svgIcon(
        "OfficialCloud",
        "M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 " +
            "3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96zM19 18H6c-2.21 0-4-1.79-4-4 " +
            "0-2.05 1.53-3.76 3.56-3.97l1.07-.11.5-.95C8.08 7.14 9.94 6 12 6c2.62 0 4.88 1.86 5.39 4.43l.3 " +
            "1.5 1.53.11c1.56.1 2.78 1.41 2.78 2.96 0 1.65-1.35 3-3 3z",
    )

    /** 首页卡片「设置」齿轮图标。 */
    val Settings: ImageVector = svgIcon(
        "OfficialSettings",
        "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z",
    )

    /** 位置收藏（星形轮廓）。 */
    val Star: ImageVector = svgIcon(
        "OfficialStar",
        "M22 9.24l-7.19-.62L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27 18.18 21l-1.63-7.03L22 " +
            "9.24zM12 15.4l-3.76 2.27 1-4.28-3.32-2.88 4.38-.38L12 6.1l1.71 4.04 4.38.38-3.32 2.88 1 4.28L12 " +
            "15.4z",
    )

    /** 云台复位（环形箭头）。 */
    val Reset: ImageVector = svgIcon(
        "OfficialReset",
        "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 " +
            "7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 " +
            "11h7V4l-2.35 2.35z",
    )

    /** 全屏。 */
    val Fullscreen: ImageVector = svgIcon(
        "OfficialFullscreen",
        "M7 14H5v5h5v-2H7v-3zm-2-4h2V7h3V5H5v5zm12 7h-3v2h5v-5h-2v3zM14 5v2h3v3h2V5h-5z",
    )

    /** 退出全屏。 */
    val FullscreenExit: ImageVector = svgIcon(
        "OfficialFullscreenExit",
        "M5 16h3v3h2v-5H5v2zm3-8H5v2h5V5H8v3zm6 11h2v-3h3v-2h-5v5zm2-11V5h-2v5h5V8h-3z",
    )

    /** 加号。 */
    val Plus: ImageVector = svgIcon("OfficialPlus", "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")

    /** 减号。 */
    val Minus: ImageVector = svgIcon("OfficialMinus", "M19 13H5v-2h14v2z")

    /** 关闭。 */
    val Close: ImageVector = svgIcon(
        "OfficialClose",
        "M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 " +
            "17.59 13.41 12z",
    )

    /** 消息（顶栏装饰 / 事件空态）。 */
    val Mail: ImageVector = svgIcon(
        "OfficialMail",
        "M20 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 " +
            "4-8 5-8-5V6l8 5 8-5v2z",
    )

    /** 右箭头（设置列表 chevron）。 */
    val ChevronRight: ImageVector = svgIcon(
        "OfficialChevronRight",
        "M10 6 8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z",
    )

    /** 休眠/电源（直播页更多菜单「开始休眠」）。 */
    val Power: ImageVector = svgIcon(
        "OfficialPower",
        "M13 3h-2v10h2V3zm4.83 2.17-1.42 1.42C17.99 7.86 19 9.81 19 12c0 3.87-3.13 7-7 7s-7-3.13-7-7c0-2.19 " +
            "1.01-4.14 2.58-5.42L6.17 5.17C4.23 6.82 3 9.26 3 12c0 4.97 4.03 9 9 9s9-4.03 9-9c0-2.74-1.23-5.18-3.17-6.83z",
    )

    /** 巡航（循环箭头）。 */
    val Cruise: ImageVector = svgIcon(
        "OfficialCruise",
        "M12 6v3l4-4-4-4v3c-4.42 0-8 3.58-8 8 0 1.57.46 3.03 1.24 4.26L6.7 14.8c-.45-.83-.7-1.79-.7-2.8 " +
            "0-3.31 2.69-6 6-6zm6.76 1.74L17.3 9.2c.44.84.7 1.79.7 2.8 0 3.31-2.69 6-6 6v-3l-4 4 4 4v-3c4.42 0 " +
            "8-3.58 8-8 0-1.57-.46-3.03-1.24-4.26z",
    )

    /** 复制。 */
    val Copy: ImageVector = svgIcon(
        "OfficialCopy",
        "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 " +
            "2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
    )

    /** 对勾（选中态）。 */
    val Check: ImageVector = svgIcon(
        "OfficialCheck",
        "M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z",
    )

    /** 问号（帮助）。 */
    val Question: ImageVector = svgIcon(
        "OfficialQuestion",
        "M11 18h2v-2h-2v2zm1-16C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.41 " +
            "0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8zm0-14c-2.21 0-4 1.79-4 4h2c0-1.1.9-2 2-2s2 .9 2 " +
            "2c0 2-3 1.75-3 5h2c0-2.25 3-2.5 3-5 0-2.21-1.79-4-4-4z",
    )

    /** 护眼模式（眼睛）。 */
    val Eye: ImageVector = svgIcon(
        "OfficialEye",
        "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 " +
            "17c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5zm0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 " +
            "3-3-1.34-3-3-3z",
    )

    /** 退出登录。 */
    val Logout: ImageVector = svgIcon(
        "OfficialLogout",
        "M17 7l-1.41 1.41L18.17 11H8v2h10.17l-2.58 2.58L17 17l5-5zM4 5h8V3H4c-1.1 0-2 .9-2 2v14c0 1.1.9 " +
            "2 2 2h8v-2H4V5z",
    )

    /** 信息说明（关于）。 */
    val Info: ImageVector = svgIcon(
        "OfficialInfo",
        "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z",
    )

    /** 音量（摄像机音量滑杆）。 */
    val Volume: ImageVector = svgIcon(
        "OfficialVolume",
        "M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 " +
            "3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z",
    )
}
