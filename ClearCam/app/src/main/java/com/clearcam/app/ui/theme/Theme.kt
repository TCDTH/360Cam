package com.clearcam.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme as materialLightColorScheme
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.lightColorScheme

/** 官方 360 智慧生活红色（通话/退出/删除）。 */
val OfficialCallRed = Color(0xFFF0413E)

/** 应用界面配色（普通模式 / 护眼模式共用同一套语义）。 */
data class ClearCamColors(
    val pageBg: Color,
    val cardBg: Color,
    val barBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textHint: Color,
    val divider: Color,
    val chipBg: Color,
    val teal: Color,
    val tealDark: Color,
    val online: Color,
)

private val LightColors = ClearCamColors(
    pageBg = Color(0xFFF5F6F7),
    cardBg = Color(0xFFFFFFFF),
    barBg = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF1F2329),
    textSecondary = Color(0xFF6B7280),
    textHint = Color(0xFF9AA0A6),
    divider = Color(0xFFEDEEF0),
    chipBg = Color(0xFFF2F3F5),
    teal = Color(0xFF00A896),
    tealDark = Color(0xFF008C7C),
    online = Color(0xFF21A675),
)

/** 护眼模式：低亮度暖纸底色 + 米色卡片 + 柔和深暖灰文字 + 低饱和青绿，整体压暗不刺眼。 */
private val EyeCareColors = ClearCamColors(
    pageBg = Color(0xFFE8E2CE),
    cardBg = Color(0xFFF2EDDA),
    barBg = Color(0xFFF2EDDA),
    textPrimary = Color(0xFF332F27),
    textSecondary = Color(0xFF6B6554),
    textHint = Color(0xFF98917B),
    divider = Color(0xFFDCD5BE),
    chipBg = Color(0xFFE4DDC7),
    teal = Color(0xFF33796C),
    tealDark = Color(0xFF28645A),
    online = Color(0xFF3E8A66),
)

private val LocalClearCamColors = staticCompositionLocalOf { LightColors }

/** 在任意 Composable 中读取当前配色（随护眼模式自动切换）。 */
object CC {
    val pageBg: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.pageBg
    val cardBg: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.cardBg
    val barBg: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.barBg
    val textPrimary: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.textPrimary
    val textSecondary: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.textSecondary
    val textHint: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.textHint
    val divider: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.divider
    val chipBg: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.chipBg
    val teal: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.teal
    val tealDark: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.tealDark
    val online: Color
        @Composable
        @ReadOnlyComposable
        get() = LocalClearCamColors.current.online
}

/** 全局主题：基于 COUI（ColorOS 风格），主色改为官方青绿，支持护眼模式。 */
@Composable
fun ClearCamTheme(
    eyeCare: Boolean,
    content: @Composable () -> Unit,
) {
    val palette = if (eyeCare) EyeCareColors else LightColors
    val colors = lightColorScheme(
        primary = palette.teal,
        background = palette.pageBg,
        surface = palette.pageBg,
        card = palette.cardBg,
        cardBackground = palette.cardBg,
        labelPrimary = palette.textPrimary,
        labelSecondary = palette.textSecondary,
        labelTertiary = palette.textHint,
        divider = palette.divider,
    )
    // 同步 Material3 配色：AlertDialog / DatePicker / 输入框 / 进度条等系统组件跟随护眼模式
    val md3 = materialLightColorScheme(
        primary = palette.teal,
        onPrimary = Color.White,
        secondary = palette.tealDark,
        onSecondary = Color.White,
        background = palette.pageBg,
        onBackground = palette.textPrimary,
        surface = palette.cardBg,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.chipBg,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainerLowest = palette.cardBg,
        surfaceContainerLow = palette.cardBg,
        surfaceContainer = palette.cardBg,
        surfaceContainerHigh = palette.cardBg,
        surfaceContainerHighest = palette.chipBg,
        outline = palette.divider,
        outlineVariant = palette.divider,
    )
    CompositionLocalProvider(LocalClearCamColors provides palette) {
        MaterialTheme(colorScheme = md3) {
            COUITheme(colors = colors, content = content)
        }
    }
}
