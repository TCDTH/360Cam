package com.clearcam.app.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.ui.theme.CC
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text

/** 页面顶栏：左侧标题 + 右侧刷新按钮（首页、事件页共用）。 */
@Composable
fun PageHeader(
    title: String,
    onRefresh: () -> Unit,
    refreshDescription: String = "刷新",
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = CC.textPrimary,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onRefresh, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = OfficialIcons.Reset,
                contentDescription = refreshDescription,
                tint = CC.textPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
