package com.clearcam.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.ui.theme.CC
import io.github.suqi8.coui.kmp.basic.Text
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 后端按天查询用的日期键：yyyyMMdd。 */
val DayKeyFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)

/** 日期胶囊上的展示文案：MM-dd。 */
val MonthDayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd", Locale.US)

/** 近 7 天（今天 → 6 天前）。 */
fun recentDays(): List<LocalDate> = (0..6).map { LocalDate.now().minusDays(it.toLong()) }

/**
 * 近 7 天日期切换条：今天 / 昨天 / MM-dd。
 * 云录像页与事件页共用同一实现，避免两处重复绘制。
 */
@Composable
fun RecentDaysBar(
    days: List<LocalDate>,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 12.dp,
    unselectedBg: Color = CC.cardBg,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(days) { day ->
            val label = when (day) {
                days.first() -> "今天"
                days.getOrNull(1) -> "昨天"
                else -> day.format(MonthDayFormat)
            }
            val isSelected = day == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isSelected) CC.teal else unselectedBg)
                    .clickable { onSelect(day) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    color = if (isSelected) Color.White else CC.textPrimary,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                )
            }
        }
    }
}
