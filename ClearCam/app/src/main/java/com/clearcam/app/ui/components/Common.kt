package com.clearcam.app.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.ui.theme.CC
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text

/** 找到 View 所在 Activity（屏幕方向、全屏沉浸控制需要）。 */
fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** 加载中占位。 */
@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/**
 * 播放期间保持屏幕常亮：enabled=true 时给宿主窗口加 FLAG_KEEP_SCREEN_ON，
 * 暂停 / 播完 / 退出播放或离开组合时清除该标志，恢复系统设置的息屏时间。
 */
@Composable
fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        if (enabled) view.keepScreenOn = true
        onDispose { if (enabled) view.keepScreenOn = false }
    }
}

/**
 * 输入框统一配色：青色描边、光标与主题文字色。
 * @param unfocusedBorderColor 未聚焦描边色（默认分隔线色，部分输入框用透明描边）
 */
@Composable
fun ccFieldColors(unfocusedBorderColor: Color = CC.divider): TextFieldColors =
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = CC.teal,
        unfocusedBorderColor = unfocusedBorderColor,
        cursorColor = CC.teal,
        focusedTextColor = CC.textPrimary,
        unfocusedTextColor = CC.textPrimary,
    )

/** 错误占位，带重试按钮；可选第二个操作按钮（如「重新登录」）。 */
@Composable
fun ErrorBox(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "加载失败", fontSize = 18.sp)
        Text(
            text = message,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRetry) { Text("重试") }
            if (secondaryText != null && onSecondary != null) {
                Button(onClick = onSecondary) { Text(secondaryText) }
            }
        }
    }
}
