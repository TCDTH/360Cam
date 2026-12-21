package com.clearcam.app.ui.screen

import com.clearcam.app.ui.theme.CC
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.CloudEvent
import com.clearcam.app.data.model.UiState
import com.clearcam.app.ui.AppViewModel
import com.clearcam.app.ui.components.ErrorBox
import com.clearcam.app.ui.components.OfficialIcons
import com.clearcam.app.ui.components.ReplayPlayerDialog
import com.clearcam.app.ui.components.canLoadThumbUrl
import com.clearcam.app.ui.components.rememberRemoteImage

import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private data class EventItem(val device: CameraDevice, val event: CloudEvent)

private sealed interface EventsState {
    data object Loading : EventsState
    data class Error(val message: String) : EventsState
    data class Success(val items: List<EventItem>) : EventsState
}

/**
 * 底栏「事件」页：聚合账号下所有设备当天的云端事件（对应官方底栏「动态」位置）。
 * 支持近 7 天切换；点击事件直接解析地址并进入回放播放器，上/下一条可连续查看。
 */
@Composable
fun EventsScreen(
    devices: List<CameraDevice>,
    viewModel: AppViewModel,
    onRelogin: () -> Unit = {},
) {
    val dayFmt = remember { DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US) }
    val monthFmt = remember { DateTimeFormatter.ofPattern("MM-dd", Locale.US) }
    val days = remember { (0..6).map { LocalDate.now().minusDays(it.toLong()) } }
    var selectedDate by remember { mutableStateOf(days.first()) }
    var state by remember { mutableStateOf<EventsState>(EventsState.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(devices, selectedDate, reloadKey) {
        if (devices.isEmpty()) {
            state = EventsState.Success(emptyList())
            return@LaunchedEffect
        }
        state = EventsState.Loading
        val date = dayFmt.format(selectedDate)
        val results = coroutineScope {
            devices.map { d -> async { d to viewModel.fetchPlaybackEvents(d, date) } }.map { it.await() }
        }
        val items = results.flatMap { (d, s) ->
            if (s is UiState.Success) s.data.map { EventItem(d, it) } else emptyList()
        }.sortedByDescending { it.event.eventTime }
        val errors = results.mapNotNull { (_, s) -> (s as? UiState.Error)?.message }
        state = if (items.isEmpty() && errors.isNotEmpty() && errors.size == results.size) {
            EventsState.Error(errors.first())
        } else {
            EventsState.Success(items)
        }
    }

    // 播放状态
    var playing by remember { mutableStateOf<EventItem?>(null) }
    var playingIndex by remember { mutableIntStateOf(-1) }
    var resolvedUrl by remember { mutableStateOf<String?>(null) }
    var playSeq by remember { mutableIntStateOf(0) }
    val context = LocalContext.current

    fun startPlay(list: List<EventItem>, index: Int) {
        val item = list.getOrNull(index) ?: return
        if (item.event.videoUrl.isBlank()) {
            Toast.makeText(context, "该事件没有可播放的录像", Toast.LENGTH_SHORT).show()
            return
        }
        val seq = playSeq + 1
        playSeq = seq
        playing = item
        playingIndex = index
        resolvedUrl = null
        viewModel.resolveReplayUrl(item.device, item.event.videoUrl) { result ->
            if (seq == playSeq) {
                result.fold(
                    onSuccess = { resolvedUrl = it },
                    onFailure = {
                        resolvedUrl = ""
                        Toast.makeText(
                            context, "解析播放地址失败：${it.message ?: "请重试"}",
                            Toast.LENGTH_LONG,
                        ).show()
                    },
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.pageBg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "事件",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = CC.textPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { reloadKey++ },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = OfficialIcons.Reset,
                    contentDescription = "刷新事件",
                    tint = CC.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 日期切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            days.forEach { day ->
                val label = when (day) {
                    days.first() -> "今天"
                    days.getOrNull(1) -> "昨天"
                    else -> day.format(monthFmt)
                }
                val selected = day == selectedDate
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) CC.teal else CC.chipBg)
                        .clickable { selectedDate = day }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        color = if (selected) Color.White else CC.textPrimary,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }

        when (val s = state) {
            is EventsState.Loading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = CC.teal, strokeWidth = 2.5.dp) }

            is EventsState.Error -> ErrorBox(
                message = s.message,
                onRetry = { reloadKey++ },
                secondaryText = "重新登录",
                onSecondary = onRelogin,
            )

            is EventsState.Success -> {
                if (s.items.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .clip(RoundedCornerShape(48.dp))
                                .background(CC.teal.copy(alpha = 0.10f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(32.dp))
                                    .background(CC.teal.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = OfficialIcons.Mail,
                                    contentDescription = null,
                                    tint = CC.teal,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(text = "这一天没有事件", fontSize = 16.sp, color = CC.textPrimary, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "事件录像由设备侦测触发并上传云端（近 7 天），\n可切换上方其他日期查看。",
                            color = CC.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(s.items.size) { idx ->
                            val item = s.items[idx]
                            EventCard(
                                item = item,
                                timeText = timeFmt.format(Date(item.event.eventTime)),
                                onClick = { startPlay(s.items, idx) },
                            )
                        }
                    }
                }
            }
        }
    }

    val evItem = playing
    if (evItem != null) {
        val list = (state as? EventsState.Success)?.items.orEmpty()
        val idx = playingIndex
        ReplayPlayerDialog(
            title = "${evItem.device.displayName} · ${evItem.event.typeLabel} " +
                timeFmt.format(Date(evItem.event.eventTime)),
            url = resolvedUrl ?: "",
            resolving = resolvedUrl == null,
            onPrev = if (idx > 0 && list.getOrNull(idx - 1)?.event?.videoUrl?.isNotBlank() == true) {
                { startPlay(list, idx - 1) }
            } else null,
            onNext = if (idx >= 0 && idx < list.lastIndex && list.getOrNull(idx + 1)?.event?.videoUrl?.isNotBlank() == true) {
                { startPlay(list, idx + 1) }
            } else null,
            indexText = if (list.isNotEmpty() && idx in list.indices) "${idx + 1}/${list.size}" else null,
            onDismiss = { playing = null; playingIndex = -1; resolvedUrl = null; playSeq++ },
        )
    }
}

@Composable
private fun EventCard(item: EventItem, timeText: String, onClick: () -> Unit) {
    val ev = item.event
    val thumb = rememberRemoteImage(ev.thumbUrl.takeIf(::canLoadThumbUrl))
    Card(
        cornerRadius = 12.dp,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(110.dp)
                    .height(66.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2D30)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = "事件缩略图",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = OfficialIcons.Video,
                        contentDescription = null,
                        tint = Color(0xCCFFFFFF),
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ev.typeLabel,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    color = CC.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.device.displayName,
                    color = CC.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append(timeText)
                        if (ev.durationSec > 0) append(" · ${ev.durationSec} 秒")
                    },
                    color = CC.textSecondary,
                    fontSize = 12.sp,
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(CC.teal.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = OfficialIcons.Video,
                    contentDescription = "播放事件",
                    tint = CC.teal,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
