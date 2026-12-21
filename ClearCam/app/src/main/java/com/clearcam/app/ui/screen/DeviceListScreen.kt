package com.clearcam.app.ui.screen

import com.clearcam.app.ui.theme.CC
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.UiState
import com.clearcam.app.ui.components.ErrorBox
import com.clearcam.app.ui.components.OfficialIcons
import com.clearcam.app.ui.components.rememberRemoteImage

import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text

/** 打开设备详情时默认停留的页签（对应官方「实时画面 / 云录像 / 卡录像」）。 */
enum class DeviceOpenTab { Live, Cloud, Card }

/**
 * 首页（家庭）：对齐官方 3.1.6「360智慧生活」主界面。
 * 顶部「智慧生活」标题 + 筛选标签行；下方为设备卡片：设备名、16:9 实时画面封面、
 * 「实时画面 / 云录像 / 设置」三个操作。
 */
@Composable
fun DeviceListScreen(
    state: UiState<List<CameraDevice>>,
    onRetry: () -> Unit,
    onOpenDevice: (CameraDevice, DeviceOpenTab) -> Unit,
    onRelogin: () -> Unit = {},
    onDeviceSettings: (CameraDevice) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.pageBg),
    ) {
        // 顶栏：官方首页标题
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "智慧生活",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = CC.textPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRetry, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = OfficialIcons.Reset,
                    contentDescription = "刷新设备",
                    tint = CC.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        when (state) {
            is UiState.Idle, is UiState.Loading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = CC.teal, strokeWidth = 2.5.dp) }

            is UiState.Error -> ErrorBox(
                message = state.message,
                onRetry = onRetry,
                secondaryText = "重新登录",
                onSecondary = onRelogin,
            )

            is UiState.Success -> HomeContent(
                devices = state.data,
                onRetry = onRetry,
                onOpenDevice = onOpenDevice,
                onDeviceSettings = onDeviceSettings,
            )
        }
    }
}

@Composable
private fun HomeContent(
    devices: List<CameraDevice>,
    onRetry: () -> Unit,
    onOpenDevice: (CameraDevice, DeviceOpenTab) -> Unit,
    onDeviceSettings: (CameraDevice) -> Unit,
) {
    var filter by remember { mutableIntStateOf(0) } // 0=全部 1=在线 2=离线
    val filters = listOf("全部", "在线", "离线")
    val shown = remember(devices, filter) {
        when (filter) {
            1 -> devices.filter { it.online }
            2 -> devices.filter { !it.online }
            else -> devices
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 筛选标签行（官方：全部 / 室内 / 门口 / 室外 / 行车）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            filters.forEachIndexed { index, label ->
                val selected = filter == index
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { filter = index }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) CC.textPrimary else CC.textSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (selected) CC.teal else Color.Transparent),
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
        }

        if (devices.isEmpty()) {
            EmptyDevices(onRetry = onRetry)
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shown.isEmpty()) {
                item(key = "filter-empty") {
                    Text(
                        text = if (filter == 1) "当前没有在线设备" else "当前没有离线设备",
                        color = CC.textSecondary,
                        modifier = Modifier.padding(vertical = 32.dp).fillMaxWidth(),
                    )
                }
            }
            items(items = shown, key = { it.serial }) { device ->
                DeviceCard(
                    device = device,
                    onLive = { onOpenDevice(device, DeviceOpenTab.Live) },
                    onCloud = { onOpenDevice(device, DeviceOpenTab.Cloud) },
                    onCard = { onOpenDevice(device, DeviceOpenTab.Card) },
                    onSettings = { onDeviceSettings(device) },
                )
            }
        }
    }
}

@Composable
private fun EmptyDevices(onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "还没有摄像机", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = CC.textPrimary)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "请先在 360 智慧生活官方 App 中绑定设备，然后点击上方刷新按钮。",
            color = CC.textSecondary,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(CC.teal)
                .clickable(onClick = onRetry)
                .padding(horizontal = 24.dp, vertical = 9.dp),
        ) {
            Text(text = "刷新", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 官方首页设备卡片：设备名 + 16:9 封面 + 「实时画面 / 云录像 / 设置」。 */
@Composable
private fun DeviceCard(
    device: CameraDevice,
    onLive: () -> Unit,
    onCloud: () -> Unit,
    onCard: () -> Unit,
    onSettings: () -> Unit,
) {
    Card(
        cornerRadius = 12.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.displayName,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = CC.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    device.model?.takeIf { it.isNotBlank() }?.let { model ->
                        Text(
                            text = model,
                            fontSize = 11.sp,
                            color = CC.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (device.online) CC.online.copy(alpha = 0.12f) else CC.chipBg,
                        )
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (device.online) CC.online else Color(0xFFBFBFBF)),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (device.online) "在线" else "离线",
                            fontSize = 11.sp,
                            color = if (device.online) CC.online else CC.textSecondary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            DeviceCover(
                device = device,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onLive),
            )

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CardAction(icon = OfficialIcons.Video, label = "实时画面", onClick = onLive, modifier = Modifier.weight(1f))
                CardAction(icon = OfficialIcons.Cloud, label = "云录像", onClick = onCloud, modifier = Modifier.weight(1f))
                CardAction(icon = OfficialIcons.Settings, label = "设置", onClick = onSettings, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CardAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(CC.teal.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = CC.teal,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = CC.textPrimary)
    }
}

@Composable
private fun DeviceCover(device: CameraDevice, modifier: Modifier = Modifier) {
    val bitmap = rememberRemoteImage(device.coverUrl)
    Box(
        modifier = modifier.background(Color(0xFF1F2225)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "${device.displayName} 封面",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // 底部轻微渐变遮罩，提升封面层次（不影响官方简洁风格）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color(0x66000000)),
                        ),
                    ),
            )
        } else {
            Icon(
                imageVector = OfficialIcons.Video,
                contentDescription = null,
                modifier = Modifier.size(38.dp),
                tint = if (device.online) CC.teal else CC.textSecondary,
            )
        }
        // 官方封面左下角/右上角无遮罩文字，这里保持干净；离线时给出提示
        if (!device.online) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(text = "设备离线", color = Color.White, fontSize = 12.sp)
            }
        }
    }
}
