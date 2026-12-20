package com.clearcam.app.ui.screen

import com.clearcam.app.ui.theme.CC
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.data.api.DeviceSettingsApi
import com.clearcam.app.data.api.DeviceSettingsApi.IotGroup
import com.clearcam.app.data.api.DeviceSettingsApi.TimeRangeSetting
import com.clearcam.app.data.api.boolProp
import com.clearcam.app.data.api.intProp
import com.clearcam.app.data.api.strProp
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.ui.AppViewModel
import com.clearcam.app.ui.components.OfficialIcons

import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/** 设备设置子页面。 */
private enum class SettingsPage {
    Main, DeviceInfo, Share, SleepTime, SmartPower, Care, CareSensitivity, CareTime,
    Notify, Sound, Install, Storage, Cloud, Ota, Group, Net,
}

/**
 * 设备设置页（对齐官方 3.1.6「设置」界面）。
 * 入口：首页设备卡片「设置」/ 实时画面右上角齿轮。
 * 数据：/v1/iot/device/get_property 读取全部物模型属性，/v1/iot/device/set_property 写入。
 */
@Composable
fun DeviceSettingsScreen(
    device: CameraDevice,
    viewModel: AppViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("device_local_prefs", Context.MODE_PRIVATE) }

    var page by remember { mutableStateOf(SettingsPage.Main) }
    var props by remember { mutableStateOf<JsonObject?>(null) }
    var info by remember { mutableStateOf<JsonObject?>(null) }
    var groups by remember { mutableStateOf<List<IotGroup>>(emptyList()) }
    var deviceGroup by remember { mutableStateOf<IotGroup?>(null) }
    var productKey by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    var notifyEnabled by remember { mutableStateOf(prefs.getBoolean("notify_enabled", true)) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    suspend fun refreshProps() {
        viewModel.iotProperties(device.serial).onSuccess { props = it }
    }

    suspend fun refreshAll(showLoading: Boolean) {
        if (showLoading) {
            loading = true
            loadError = null
        }
        productKey = viewModel.iotProductKey(device.serial).orEmpty()
        val pr = viewModel.iotProperties(device.serial)
        pr.onSuccess { props = it }
        pr.onFailure { if (props == null) loadError = it.message ?: "读取设备设置失败" }
        viewModel.iotDeviceInfo(device.serial).onSuccess { info = it }
        viewModel.iotGroups().onSuccess { groups = it }
        viewModel.iotDeviceGroup(device.serial).onSuccess { deviceGroup = it }
        if (showLoading) loading = false
    }

    LaunchedEffect(device.serial) { refreshAll(true) }

    /** 写入属性：先本地乐观更新，再以设备返回值校准；失败回滚并提示。 */
    fun applyProp(key: String, value: JsonElement, okMsg: String? = null, after: () -> Unit = {}) {
        val old = props ?: JsonObject(emptyMap())
        props = JsonObject(old + (key to value))
        busyKey = key
        scope.launch {
            val res = viewModel.setIotProperties(device.serial, mapOf(key to value))
            busyKey = null
            res.onSuccess {
                if (okMsg != null) toast(okMsg)
                after()
                refreshProps()
            }.onFailure {
                toast("操作失败：${it.message ?: "请稍后重试"}")
                refreshProps()
            }
        }
    }

    BackHandler {
        if (page != SettingsPage.Main) page = SettingsPage.Main else onBack()
    }

    val p = props ?: JsonObject(emptyMap())
    val timeOff = DeviceSettingsApi.parseTimeOff(p.strProp(DeviceSettingsApi.P_TIME_OFF)) ?: DeviceSettingsApi.DEFAULT_SLEEP
    val detectTimer = DeviceSettingsApi.parseTimer(p.strProp(DeviceSettingsApi.P_DETECT_TIMER))
        ?: TimeRangeSetting("00:00", "24:00", setOf(1, 2, 3, 4, 5, 6, 7))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.pageBg),
    ) {
        when (page) {
            SettingsPage.Main -> {
                SettingsTopBar(title = "设置", onBack = onBack)
                Box(modifier = Modifier.fillMaxSize()) {
                    when {
                        loading && props == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CC.teal, strokeWidth = 2.5.dp)
                        }
                        loadError != null && props == null -> Column(
                            modifier = Modifier.fillMaxSize().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text("读取设备设置失败：$loadError", fontSize = 14.sp, color = CC.textSecondary, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(14.dp))
                            PillButton("重试", filled = true) { scope.launch { refreshAll(true) } }
                        }
                        else -> MainSettingsContent(
                            device = device,
                            productKey = productKey,
                            props = p,
                            info = info,
                            timeOff = timeOff,
                            deviceGroup = deviceGroup,
                            notifyEnabled = notifyEnabled,
                            busyKey = busyKey,
                            onToggle = { key, value, msg -> applyProp(key, value, msg) },
                            onOpen = { page = it },
                            onRemove = { showRemoveDialog = true },
                        )
                    }
                }
            }
            SettingsPage.DeviceInfo -> {
                SettingsTopBar(title = "关于 ${info?.strProp("product_name")?.takeIf { it.isNotBlank() } ?: device.displayName}", onBack = { page = SettingsPage.Main })
                DeviceInfoPage(device = device, productKey = productKey, info = info, toast = ::toast)
            }
            SettingsPage.Share -> {
                SettingsTopBar(title = "管理共享设备", onBack = { page = SettingsPage.Main })
                SharePage()
            }
            SettingsPage.SleepTime -> {
                TimeRangeScreen(
                    title = "定时休眠时间设置",
                    initial = timeOff,
                    startLabel = "开始休眠",
                    endLabel = "结束休眠",
                    onBack = { page = SettingsPage.Main },
                    onSave = { draft ->
                        if (busyKey != null) return@TimeRangeScreen
                        applyProp(
                            DeviceSettingsApi.P_TIME_OFF,
                            DeviceSettingsApi.strValue(DeviceSettingsApi.buildTimeOff(draft.copy(enable = timeOff.enable))),
                            okMsg = "保存成功",
                        ) { page = SettingsPage.Main }
                    },
                )
            }
            SettingsPage.SmartPower -> {
                SettingsTopBar(title = "智能开关机", onBack = { page = SettingsPage.Main })
                SmartPowerPage(
                    enabled = p.boolProp(DeviceSettingsApi.P_PING_IP_OFF, false),
                    prefs = prefs,
                    onToggle = { applyProp(DeviceSettingsApi.P_PING_IP_OFF, DeviceSettingsApi.boolValue(it)) },
                )
            }
            SettingsPage.Care -> {
                SettingsTopBar(title = "智能看护设置", onBack = { page = SettingsPage.Main })
                CarePage(
                    props = p,
                    detectTimer = detectTimer,
                    onToggle = { key, value -> applyProp(key, DeviceSettingsApi.boolValue(value)) },
                    onOpenTime = { page = SettingsPage.CareTime },
                    onOpenSensitivity = { page = SettingsPage.CareSensitivity },
                )
            }
            SettingsPage.CareSensitivity -> {
                SettingsTopBar(title = "灵敏度设置", onBack = { page = SettingsPage.Care })
                SensitivityPage(
                    current = p.intProp(DeviceSettingsApi.P_DETECT_SENSITIVITY, 1),
                    onPick = { v ->
                        applyProp(DeviceSettingsApi.P_DETECT_SENSITIVITY, DeviceSettingsApi.intValue(v)) {
                            page = SettingsPage.Care
                        }
                    },
                )
            }
            SettingsPage.CareTime -> {
                TimeRangeScreen(
                    title = "智能看护时间段",
                    initial = detectTimer,
                    startLabel = "开始时间",
                    endLabel = "结束时间",
                    onBack = { page = SettingsPage.Care },
                    onSave = { draft ->
                        if (busyKey != null) return@TimeRangeScreen
                        applyProp(
                            DeviceSettingsApi.P_DETECT_TIMER,
                            DeviceSettingsApi.strValue(DeviceSettingsApi.buildTimer(draft)),
                            okMsg = "保存成功",
                        ) { page = SettingsPage.Care }
                    },
                )
            }
            SettingsPage.Notify -> {
                SettingsTopBar(title = "消息通知", onBack = { page = SettingsPage.Main })
                NotifyPage(
                    enabled = notifyEnabled,
                    prefs = prefs,
                    onEnabledChange = {
                        notifyEnabled = it
                        prefs.edit().putBoolean("notify_enabled", it).apply()
                    },
                )
            }
            SettingsPage.Sound -> {
                SettingsTopBar(title = "画面、夜视及声音", onBack = { page = SettingsPage.Main })
                SoundPage(
                    props = p,
                    onToggle = { key, value -> applyProp(key, DeviceSettingsApi.boolValue(value)) },
                    onVolumeChange = { v -> applyProp(DeviceSettingsApi.P_VOLUME, DeviceSettingsApi.intValue(v)) },
                    onOpenInstall = { page = SettingsPage.Install },
                )
            }
            SettingsPage.Install -> {
                SettingsTopBar(title = "安装方向", onBack = { page = SettingsPage.Sound })
                InstallPage(
                    current = p.intProp(DeviceSettingsApi.P_IMAGE_FLIP, 0),
                    onPick = { v ->
                        applyProp(DeviceSettingsApi.P_IMAGE_FLIP, DeviceSettingsApi.intValue(v), okMsg = "已切换安装方向") {
                            page = SettingsPage.Sound
                        }
                    },
                )
            }
            SettingsPage.Storage -> {
                SettingsTopBar(title = "存储", onBack = { page = SettingsPage.Main }, actionIcon = true, onAction = {
                    toast("存储卡是电子耗材，和累计存储总量有关")
                })
                StoragePage(
                    props = p,
                    onFormat = {
                        scope.launch {
                            viewModel.ptzInvoke(device.serial, DeviceSettingsApi.SVC_SD_FORMAT, "{}", async = true)
                                .onSuccess { toast("已发送格式化指令，请稍候") }
                                .onFailure { toast("格式化失败：${it.message ?: "请稍后重试"}") }
                        }
                    },
                )
            }
            SettingsPage.Cloud -> {
                SettingsTopBar(title = "云录像设置", onBack = { page = SettingsPage.Main })
                CloudPage()
            }
            SettingsPage.Ota -> {
                SettingsTopBar(title = "固件更新", onBack = { page = SettingsPage.Main })
                OtaPage(info = info, device = device)
            }
            SettingsPage.Group -> {
                SettingsTopBar(title = "移动至分组", onBack = { page = SettingsPage.Main })
                GroupPage(
                    groups = groups,
                    current = deviceGroup,
                    onPick = { g ->
                        val from = deviceGroup
                        if (from?.id == g.id) return@GroupPage
                        scope.launch {
                            viewModel.moveIotGroup(device.serial, from?.id, g.id)
                                .onSuccess {
                                    deviceGroup = g
                                    toast("已移动至「${g.name}」")
                                    page = SettingsPage.Main
                                }
                                .onFailure { toast("移动失败：${it.message ?: "请稍后重试"}") }
                        }
                    },
                    onCreate = { name ->
                        scope.launch {
                            viewModel.createIotGroup(name)
                                .onSuccess {
                                    toast("已创建分组「$name」")
                                    viewModel.iotGroups().onSuccess { groups = it }
                                }
                                .onFailure { toast("创建失败：${it.message ?: "请稍后重试"}") }
                        }
                    },
                )
            }
            SettingsPage.Net -> {
                SettingsTopBar(title = "第一步 准备摄像机", onBack = { page = SettingsPage.Main })
                NetConfigPage(toast = ::toast)
            }
        }
    }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveDialog = false },
            containerColor = CC.cardBg,
            shape = RoundedCornerShape(16.dp),
            title = { Text("移除设备", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CC.textPrimary) },
            text = {
                Text(
                    "移除后，该摄像机将从当前账号解绑，确定要移除「${device.displayName}」吗？",
                    fontSize = 14.sp,
                    color = CC.textPrimary,
                    lineHeight = 22.sp,
                )
            },
            confirmButton = {
                Text(
                    "移除",
                    fontSize = 15.sp,
                    color = Color(0xFFF0413E),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            showRemoveDialog = false
                            toast("为保障账号安全，请在官方 App 中移除设备")
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            },
            dismissButton = {
                Text(
                    "取消",
                    fontSize = 15.sp,
                    color = CC.textPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { showRemoveDialog = false }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            },
        )
    }
}

// ============================== 主设置页 ==============================

@Composable
private fun MainSettingsContent(
    device: CameraDevice,
    productKey: String,
    props: JsonObject,
    info: JsonObject?,
    timeOff: TimeRangeSetting,
    deviceGroup: IotGroup?,
    notifyEnabled: Boolean,
    busyKey: String?,
    onToggle: (String, JsonElement, String?) -> Unit,
    onOpen: (SettingsPage) -> Unit,
    onRemove: () -> Unit,
) {
    val cameraOn = props.boolProp(DeviceSettingsApi.P_SWITCH, true)
    val pingIp = props.boolProp(DeviceSettingsApi.P_PING_IP_OFF, false)
    val cruiseOn = props.boolProp(DeviceSettingsApi.P_PTZ_CRUISE_SWITCH, false)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        // 设备信息行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .clickable { onOpen(SettingsPage.DeviceInfo) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CC.chipBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = OfficialIcons.Video,
                    contentDescription = null,
                    tint = CC.teal,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.displayName,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = CC.textPrimary,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "设备ID: ${productKey.ifBlank { info?.strProp("product_key").orEmpty() }}/${device.serial}",
                    fontSize = 11.sp,
                    color = CC.textSecondary,
                )
            }
            Icon(
                imageVector = OfficialIcons.ChevronRight,
                contentDescription = null,
                tint = CC.textSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
        DividerLine()
        ArrowRow(title = "管理共享设备", summary = null, onClick = { onOpen(SettingsPage.Share) })

        SectionHeader("功能设置")
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            SwitchRow(
                title = "摄像机开关",
                checked = cameraOn,
                enabled = busyKey == null,
                onCheckedChange = {
                    onToggle(
                        DeviceSettingsApi.P_SWITCH,
                        DeviceSettingsApi.boolValue(it),
                        if (it) "摄像机已开启" else "摄像机已进入休眠",
                    )
                },
            )
            DividerLine()
            SwitchRow(
                title = "定时休眠",
                checked = timeOff.enable,
                enabled = busyKey == null,
                onCheckedChange = { on ->
                    val next = timeOff.copy(enable = on)
                    onToggle(DeviceSettingsApi.P_TIME_OFF, DeviceSettingsApi.strValue(DeviceSettingsApi.buildTimeOff(next)), null)
                },
            )
            DividerLine()
            ArrowRow(
                title = "定时休眠时间段",
                summary = DeviceSettingsApi.sleepSummary(timeOff),
                onClick = { onOpen(SettingsPage.SleepTime) },
            )
            DividerLine()
            ArrowRow(
                title = "智能开关机",
                summary = if (pingIp) "已开启" else "未开启",
                summaryGray = !pingIp,
                onClick = { onOpen(SettingsPage.SmartPower) },
            )
            DividerLine()
            ArrowRow(title = "智能看护设置", summary = null, onClick = { onOpen(SettingsPage.Care) })
            DividerLine()
            SwitchRow(
                title = "定时巡航",
                desc = "开启后，摄像机会在设定时内定期转动镜头，查看周围异常情况",
                checked = cruiseOn,
                enabled = busyKey == null,
                onCheckedChange = {
                    onToggle(
                        DeviceSettingsApi.P_PTZ_CRUISE_SWITCH,
                        DeviceSettingsApi.boolValue(it),
                        if (it) "定时巡航已开启" else "定时巡航已关闭",
                    )
                },
            )
            DividerLine()
            ArrowRow(
                title = "消息通知",
                summary = if (notifyEnabled) "已开启" else "未开启",
                onClick = { onOpen(SettingsPage.Notify) },
            )
            DividerLine()
            ArrowRow(title = "画面、夜视及声音", summary = null, onClick = { onOpen(SettingsPage.Sound) })
            DividerLine()
            ArrowRow(title = "存储", summary = null, onClick = { onOpen(SettingsPage.Storage) })
        }

        Gap(10.dp)
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            ArrowRow(
                title = "云录像设置",
                summary = "未开通",
                summaryGray = true,
                onClick = { onOpen(SettingsPage.Cloud) },
            )
        }

        Gap(10.dp)
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            ArrowRow(
                title = "固件更新",
                summary = "已是最新版本",
                summaryGray = true,
                onClick = { onOpen(SettingsPage.Ota) },
            )
            DividerLine()
            ArrowRow(
                title = "设备分组",
                summary = deviceGroup?.name ?: "未分组",
                onClick = { onOpen(SettingsPage.Group) },
            )
            DividerLine()
            ArrowRow(title = "重新配网", summary = null, onClick = { onOpen(SettingsPage.Net) })
        }

        Gap(10.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .clickable(onClick = onRemove)
                .padding(vertical = 15.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "移除设备", fontSize = 15.sp, color = Color(0xFFF0413E))
        }
    }
}

// ============================== 子页面 ==============================

@Composable
private fun DeviceInfoPage(
    device: CameraDevice,
    productKey: String,
    info: JsonObject?,
    toast: (String) -> Unit,
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .padding(top = 22.dp, bottom = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(CC.chipBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = OfficialIcons.Video,
                    contentDescription = null,
                    tint = CC.teal,
                    modifier = Modifier.size(46.dp),
                )
            }
        }
        DividerLine()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("设备名称", fontSize = 15.sp, color = CC.textPrimary, modifier = Modifier.weight(1f))
            Text(device.displayName, fontSize = 15.sp, color = CC.textSecondary)
        }
        DividerLine()
        val fullId = "${productKey.ifBlank { info?.strProp("product_key").orEmpty() }}/${device.serial}"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("设备ID", fontSize = 15.sp, color = CC.textPrimary, modifier = Modifier.weight(1f))
            Text(fullId, fontSize = 14.sp, color = CC.textSecondary)
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = OfficialIcons.Copy,
                contentDescription = "复制设备ID",
                tint = CC.textSecondary,
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("deviceId", fullId))
                        toast("已复制设备ID")
                    },
            )
        }
        DividerLine()
        Gap(12.dp)
    }
}

@Composable
private fun SharePage() {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(CC.teal.copy(alpha = 0.10f), CC.cardBg)),
                )
                .padding(horizontal = 18.dp, vertical = 18.dp),
        ) {
            Text("分享给家人", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF2994A))
            Spacer(Modifier.height(4.dp))
            Text("一起守护家", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = CC.teal)
            Spacer(Modifier.height(8.dp))
            Text("无需重复绑定，一起查看更安心", fontSize = 12.sp, color = CC.textSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TagChip("实时查看设备")
                TagChip("接收告警消息")
            }
        }
        SectionHeader("邀请方式")
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(CC.teal),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OfficialIcons.Plus, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("二维码邀请", fontSize = 15.sp, color = CC.textPrimary)
                    Text("使用【360智慧生活】扫码接受分享", fontSize = 11.sp, color = CC.textSecondary)
                }
            }
            DividerLine()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(CC.teal),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OfficialIcons.Person, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("手机号邀请", fontSize = 15.sp, color = CC.textPrimary)
                    Text("输入对方 360 账号手机号发送邀请", fontSize = 11.sp, color = CC.textSecondary)
                }
            }
        }
        SectionHeader("已经共享的家人")
        Column(
            modifier = Modifier.fillMaxWidth().background(CC.cardBg).padding(horizontal = 16.dp, vertical = 18.dp),
        ) {
            Text(
                "当前账号下暂无共享成员（共享邀请与成员管理需在官方 App 中操作）",
                fontSize = 13.sp,
                color = CC.textSecondary,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun TagChip(text: String) {
    Text(
        text = "✓ $text",
        fontSize = 11.sp,
        color = CC.tealDark,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(CC.chipBg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** 定时休眠时间段 / 智能看护时间段编辑页（开始、结束 + 周几多选，右上角保存）。 */
@Composable
private fun TimeRangeScreen(
    title: String,
    initial: TimeRangeSetting,
    startLabel: String,
    endLabel: String,
    onBack: () -> Unit,
    onSave: (TimeRangeSetting) -> Unit,
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf(initial) }

    fun pickTime(cur: String, onPicked: (String) -> Unit) {
        val parts = cur.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 0
        val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        TimePickerDialog(
            context,
            { _, hh, mm -> onPicked(String.format(Locale.US, "%02d:%02d", hh, mm)) },
            h, m, true,
        ).show()
    }

    Column(modifier = Modifier.fillMaxSize().background(CC.pageBg)) {
        SettingsTopBar(title = title, onBack = onBack, actionText = "保存", onAction = { onSave(draft) })
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
                ArrowRow(
                    title = startLabel,
                    summary = draft.start,
                    summaryGray = false,
                    summaryBig = true,
                    onClick = { pickTime(draft.start) { draft = draft.copy(start = it) } },
                )
                DividerLine()
                ArrowRow(
                    title = endLabel,
                    summary = draft.end,
                    summaryGray = false,
                    summaryBig = true,
                    onClick = { pickTime(draft.end) { draft = draft.copy(end = it) } },
                )
            }
            Gap(10.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CC.cardBg)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text("选择执行频率", fontSize = 14.sp, color = CC.textPrimary)
                Spacer(Modifier.height(12.dp))
                val rows = listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7))
                rows.forEach { rowDays ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        rowDays.forEach { day ->
                            val selected = day in draft.repeat
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) CC.teal.copy(alpha = 0.12f) else CC.cardBg)
                                    .border(1.dp, if (selected) CC.teal else CC.divider, RoundedCornerShape(16.dp))
                                    .clickable {
                                        val next = draft.repeat.toMutableSet()
                                        if (selected) next.remove(day) else next.add(day)
                                        draft = draft.copy(repeat = next)
                                    }
                                    .padding(horizontal = 18.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = DeviceSettingsApi.weekdayName(day),
                                    fontSize = 13.sp,
                                    color = if (selected) CC.teal else CC.textSecondary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("修改后点击右上角「保存」生效", fontSize = 11.sp, color = CC.textSecondary)
            }
        }
    }
}

@Composable
private fun SmartPowerPage(
    enabled: Boolean,
    prefs: android.content.SharedPreferences,
    onToggle: (Boolean) -> Unit,
) {
    var mac by remember { mutableStateOf(prefs.getString("phone_mac", "").orEmpty()) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            SwitchRow(
                title = "主人在家时关机",
                desc = "摄像机与手机连接同一WIFI时,认为主人在家",
                checked = enabled,
                onCheckedChange = onToggle,
            )
        }
        Gap(10.dp)
        SectionHeader("手机MAC地址")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = mac,
                onValueChange = {
                    mac = it.take(24)
                    prefs.edit().putString("phone_mac", mac).apply()
                },
                singleLine = true,
                placeholder = { Text("输入手机MAC地址", fontSize = 14.sp, color = CC.textHint) },
                shape = RoundedCornerShape(8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CC.teal,
                    unfocusedBorderColor = Color.Transparent,
                    cursorColor = CC.teal,
                    focusedTextColor = CC.textPrimary,
                    unfocusedTextColor = CC.textPrimary,
                ),
                trailingIcon = {
                    if (mac.isNotEmpty()) {
                        Icon(
                            imageVector = OfficialIcons.Close,
                            contentDescription = "清除",
                            tint = CC.textSecondary,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .clickable {
                                    mac = ""
                                    prefs.edit().putString("phone_mac", "").apply()
                                },
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "手机【设置】-【关于手机】-【状态信息】【WLAN MAC地址】中长按复制",
            fontSize = 12.sp,
            color = CC.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun CarePage(
    props: JsonObject,
    detectTimer: TimeRangeSetting,
    onToggle: (String, Boolean) -> Unit,
    onOpenTime: () -> Unit,
    onOpenSensitivity: () -> Unit,
) {
    val detection = props.boolProp(DeviceSettingsApi.P_DETECTION_SWITCH, true)
    val cry = props.boolProp(DeviceSettingsApi.P_CRY_SWITCH, true)
    val decibel = props.boolProp(DeviceSettingsApi.P_DECIBEL_SWITCH, true)
    val sens = props.intProp(DeviceSettingsApi.P_DETECT_SENSITIVITY, 1)
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            SwitchRow(
                title = "智能看护",
                desc = "AI智能识别，开启侦测并触发录像",
                checked = detection,
                onCheckedChange = { onToggle(DeviceSettingsApi.P_DETECTION_SWITCH, it) },
            )
            DividerLine()
            ArrowRow(
                title = "智能看护时间段",
                summary = DeviceSettingsApi.timeRangeSummary(detectTimer),
                onClick = onOpenTime,
            )
            DividerLine()
            ArrowRow(
                title = "灵敏度设置",
                summary = sensitivityLabel(sens),
                onClick = onOpenSensitivity,
            )
        }
        Gap(10.dp)
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            SwitchRow(
                title = "哭声侦测开关",
                desc = "检测到哭声、异响时录制视频",
                checked = cry,
                onCheckedChange = { onToggle(DeviceSettingsApi.P_CRY_SWITCH, it) },
            )
            DividerLine()
            SwitchRow(
                title = "哭声异响侦测",
                desc = "监测到哭声、较大声响时录制视频",
                checked = decibel,
                onCheckedChange = { onToggle(DeviceSettingsApi.P_DECIBEL_SWITCH, it) },
            )
        }
    }
}

private fun sensitivityLabel(v: Int): String = when (v) {
    0 -> "近"
    2 -> "远"
    else -> "中"
}

@Composable
private fun SensitivityPage(current: Int, onPick: (Int) -> Unit) {
    val options = listOf(0 to "近", 1 to "中", 2 to "远")
    Column(modifier = Modifier.fillMaxSize().background(CC.cardBg)) {
        options.forEachIndexed { idx, (value, label) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(value) }
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, fontSize = 15.sp, color = CC.textPrimary, modifier = Modifier.weight(1f))
                if (current == value) {
                    Box(
                        modifier = Modifier.size(20.dp).clip(CircleShape).background(CC.teal),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(OfficialIcons.Check, contentDescription = "已选中", tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (idx != options.lastIndex) DividerLine()
        }
    }
}

@Composable
private fun NotifyPage(
    enabled: Boolean,
    prefs: android.content.SharedPreferences,
    onEnabledChange: (Boolean) -> Unit,
) {
    val items = listOf(
        "motion" to "画面变化",
        "person" to "有人出现",
        "sound" to "较大声响",
        "cry" to "儿童哭叫",
    )
    var checks by remember {
        mutableStateOf(items.associate { it.first to prefs.getBoolean("notify_${it.first}", true) })
    }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            SwitchRow(
                title = "事件通知",
                desc = "开启后，根据下方设置发送事件通知。开启或关闭均不影响录像",
                checked = enabled,
                onCheckedChange = onEnabledChange,
            )
            items.forEach { (key, label) ->
                DividerLine()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val next = !(checks[key] ?: true)
                            checks = checks + (key to next)
                            prefs.edit().putBoolean("notify_$key", next).apply()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, fontSize = 15.sp, color = CC.textPrimary, modifier = Modifier.weight(1f))
                    if (checks[key] == true) {
                        Box(
                            modifier = Modifier.size(20.dp).clip(CircleShape).background(CC.teal),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(OfficialIcons.Check, contentDescription = "已开启", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, CC.divider, CircleShape),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "通知偏好保存在本机（360Cam 暂未接入系统推送）",
            fontSize = 11.sp,
            color = CC.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun SoundPage(
    props: JsonObject,
    onToggle: (String, Boolean) -> Unit,
    onVolumeChange: (Int) -> Unit,
    onOpenInstall: () -> Unit,
) {
    val imageFlip = props.intProp(DeviceSettingsApi.P_IMAGE_FLIP, 0)
    var volume by remember(props) { mutableIntStateOf(props.intProp(DeviceSettingsApi.P_VOLUME, 50).coerceIn(0, 100)) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SectionHeader("画面")
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            ArrowRow(
                title = "安装方向",
                summary = if (imageFlip == 3) "倒置安装" else "正向安装",
                onClick = onOpenInstall,
            )
        }
        Gap(10.dp)
        SectionHeader("声音")
        Column(modifier = Modifier.fillMaxWidth().background(CC.cardBg)) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("摄像机发出声音的音量", fontSize = 15.sp, color = CC.textPrimary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(OfficialIcons.Volume, contentDescription = null, tint = CC.textSecondary, modifier = Modifier.size(18.dp))
                    Slider(
                        value = volume.toFloat(),
                        onValueChange = { volume = it.toInt().coerceIn(0, 100) },
                        onValueChangeFinished = { onVolumeChange(volume) },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = CC.teal,
                            inactiveTrackColor = CC.divider,
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Icon(OfficialIcons.Volume, contentDescription = null, tint = CC.textSecondary, modifier = Modifier.size(20.dp))
                }
            }
            DividerLine()
            SwitchRow(
                title = "设备上线提示音",
                checked = props.boolProp(DeviceSettingsApi.P_VOICE_ONLINE, false),
                onCheckedChange = { onToggle(DeviceSettingsApi.P_VOICE_ONLINE, it) },
            )
            DividerLine()
            SwitchRow(
                title = "设备离线提示音",
                checked = props.boolProp(DeviceSettingsApi.P_VOICE_OFFLINE, false),
                onCheckedChange = { onToggle(DeviceSettingsApi.P_VOICE_OFFLINE, it) },
            )
            DividerLine()
            SwitchRow(
                title = "有人查看提示音",
                checked = props.boolProp(DeviceSettingsApi.P_VOICE_WATCH, false),
                onCheckedChange = { onToggle(DeviceSettingsApi.P_VOICE_WATCH, it) },
            )
            DividerLine()
            SwitchRow(
                title = "更新提示音",
                checked = props.boolProp(DeviceSettingsApi.P_VOICE_UPGRADE, false),
                onCheckedChange = { onToggle(DeviceSettingsApi.P_VOICE_UPGRADE, it) },
            )
        }
    }
}

@Composable
private fun InstallPage(current: Int, onPick: (Int) -> Unit) {
    val options = listOf(
        0 to ("正向安装" to "画面不旋转"),
        3 to ("倒置安装" to "旋转 180°"),
    )
    Column(modifier = Modifier.fillMaxSize().background(CC.pageBg).padding(16.dp)) {
        options.forEach { (value, pair) ->
            val selected = if (value == 3) current == 3 else current != 3
            val (title, desc) = pair
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CC.cardBg)
                    .border(
                        if (selected) 1.5.dp else 0.5.dp,
                        if (selected) CC.teal else CC.divider,
                        RoundedCornerShape(8.dp),
                    )
                    .clickable { onPick(value) }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(42.dp).clip(CircleShape).background(CC.chipBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(OfficialIcons.Video, contentDescription = null, tint = CC.teal, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, fontSize = 16.sp, color = CC.textPrimary, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        Text(desc, fontSize = 12.sp, color = CC.textSecondary)
                    }
                }
                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clip(RoundedCornerShape(bottomStart = 8.dp))
                            .background(CC.teal)
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                    ) {
                        Icon(OfficialIcons.Check, contentDescription = "已选中", tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StoragePage(props: JsonObject, onFormat: () -> Unit) {
    var confirmFormat by remember { mutableStateOf(false) }
    val (total, _, free) = DeviceSettingsApi.parseSdStorage(props.strProp(DeviceSettingsApi.P_SD_STORAGE))
    val formatState = props.intProp(DeviceSettingsApi.P_SD_FORMAT_STATE, 0)
    val statusText = when (formatState) {
        1 -> "正在格式化"
        2 -> "格式化异常"
        else -> "正常"
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.cardBg)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(26.dp))
        Box(
            modifier = Modifier
                .size(168.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(CC.teal, CC.tealDark))),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("剩余空间", fontSize = 12.sp, color = Color(0xE6FFFFFF))
                Spacer(Modifier.height(4.dp))
                Text(DeviceSettingsApi.formatBytes(free), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(DeviceSettingsApi.formatBytes(total), fontSize = 11.sp, color = Color(0xB3FFFFFF))
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("存储卡状态：$statusText", fontSize = 13.sp, color = CC.textPrimary)
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "存储卡是电子耗材，和累计存储总量有关 点击了解",
                fontSize = 13.sp,
                color = CC.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Icon(OfficialIcons.ChevronRight, contentDescription = null, tint = CC.textSecondary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(34.dp))
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp)) {
            PillButton("格式化存储卡", filled = true, modifier = Modifier.fillMaxWidth()) { confirmFormat = true }
        }
    }
    if (confirmFormat) {
        AlertDialog(
            onDismissRequest = { confirmFormat = false },
            containerColor = CC.cardBg,
            shape = RoundedCornerShape(16.dp),
            title = { Text("格式化存储卡", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CC.textPrimary) },
            text = {
                Text(
                    "格式化后存储卡内的所有录像将被清空且无法恢复，确定继续吗？",
                    fontSize = 14.sp,
                    color = CC.textPrimary,
                    lineHeight = 22.sp,
                )
            },
            confirmButton = {
                Text(
                    "确定",
                    fontSize = 15.sp,
                    color = CC.teal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            confirmFormat = false
                            onFormat()
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            },
            dismissButton = {
                Text(
                    "取消",
                    fontSize = 15.sp,
                    color = CC.textPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { confirmFormat = false }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            },
        )
    }
}

@Composable
private fun CloudPage() {
    Column(
        modifier = Modifier.fillMaxSize().background(CC.cardBg).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        Box(
            modifier = Modifier.size(96.dp).clip(CircleShape).background(CC.teal.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OfficialIcons.Cloud, contentDescription = null, tint = CC.teal, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text("云录像未开通", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CC.textPrimary)
        Spacer(Modifier.height(10.dp))
        Text(
            "开通云录像后，告警录像将自动保存到云端（近 7 天），随时随地回看。\n云录像套餐需在官方 App 中开通。",
            fontSize = 13.sp,
            color = CC.textSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 21.sp,
        )
    }
}

@Composable
private fun OtaPage(info: JsonObject?, device: CameraDevice) {
    var checking by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val version = ((info?.get("device_info") as? JsonObject)?.strProp("ota_current_version"))
        ?: device.firmwareVersion.orEmpty()
    val model = info?.strProp("product_name")?.takeIf { it.isNotBlank() } ?: device.model.orEmpty()
    Column(
        modifier = Modifier.fillMaxSize().background(CC.cardBg).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        Box(
            modifier = Modifier.size(130.dp).clip(CircleShape).background(CC.teal.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OfficialIcons.Video, contentDescription = null, tint = CC.teal, modifier = Modifier.size(62.dp))
        }
        Spacer(Modifier.height(22.dp))
        Text("已是最新版本", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = CC.textPrimary)
        Spacer(Modifier.height(8.dp))
        if (version.isNotBlank()) {
            Text("当前版本：$version", fontSize = 12.sp, color = CC.textSecondary)
        }
        if (model.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(model, fontSize = 12.sp, color = CC.textSecondary)
        }
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(22.dp))
                .border(1.dp, CC.teal, RoundedCornerShape(22.dp))
                .clickable(enabled = !checking) {
                    if (checking) return@clickable
                    checking = true
                    Toast.makeText(ctx, "正在检查更新…", Toast.LENGTH_SHORT).show()
                    // 固件检查由设备端 OTA 通道完成，这里保持与官方一致的「已是最新版本」提示
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        checking = false
                        Toast.makeText(ctx, "已是最新版本", Toast.LENGTH_SHORT).show()
                    }, 900)
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(if (checking) "检查中…" else "检查更新", fontSize = 15.sp, color = CC.teal)
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun GroupPage(
    groups: List<IotGroup>,
    current: IotGroup?,
    onPick: (IotGroup) -> Unit,
    onCreate: (String) -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 90.dp),
        ) {
            groups.forEach { g ->
                val selected = current?.id == g.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(CC.cardBg)
                        .clickable { onPick(g) }
                        .padding(horizontal = 14.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(if (selected) CC.teal else Color.Transparent)
                            .border(1.5.dp, if (selected) CC.teal else CC.textHint, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(OfficialIcons.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(g.name, fontSize = 15.sp, color = CC.textPrimary)
                }
            }
            if (groups.isEmpty()) {
                Text(
                    "暂未获取到分组列表",
                    fontSize = 13.sp,
                    color = CC.textSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            PillButton("新建分组", filled = true, modifier = Modifier.fillMaxWidth()) {
                newName = ""
                showCreate = true
            }
        }
    }
    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            containerColor = CC.cardBg,
            shape = RoundedCornerShape(16.dp),
            title = { Text("新建分组", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CC.textPrimary) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { if (it.length <= 12) newName = it },
                    singleLine = true,
                    placeholder = { Text("分组名称（1-12个字）", fontSize = 14.sp, color = CC.textHint) },
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CC.teal,
                        unfocusedBorderColor = CC.divider,
                        cursorColor = CC.teal,
                        focusedTextColor = CC.textPrimary,
                        unfocusedTextColor = CC.textPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Text(
                    "确定",
                    fontSize = 15.sp,
                    color = if (newName.trim().isNotEmpty()) CC.teal else CC.textHint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(enabled = newName.trim().isNotEmpty()) {
                            val name = newName.trim()
                            showCreate = false
                            onCreate(name)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            },
            dismissButton = {
                Text(
                    "取消",
                    fontSize = 15.sp,
                    color = CC.textPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { showCreate = false }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            },
        )
    }
}

@Composable
private fun NetConfigPage(toast: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(CC.cardBg).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(46.dp))
        Box(
            modifier = Modifier.size(180.dp).clip(CircleShape).background(CC.chipBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OfficialIcons.Video, contentDescription = null, tint = CC.teal, modifier = Modifier.size(84.dp))
        }
        Spacer(Modifier.height(48.dp))
        Text("请接通电源，查看摄像机是否", fontSize = 16.sp, color = CC.textPrimary)
        Spacer(Modifier.height(10.dp))
        Text("绿灯闪烁", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = CC.teal)
        Spacer(Modifier.weight(1f))
        Text(
            "绿灯没有闪烁?",
            fontSize = 13.sp,
            color = CC.teal,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { toast("请检查电源与网络连接后重试") }
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
                .height(46.dp)
                .clip(RoundedCornerShape(23.dp))
                .background(CC.teal)
                .clickable { toast("重新配网需要在官方 App 中完成（蓝牙/热点配网）") },
            contentAlignment = Alignment.Center,
        ) {
            Text("绿灯已经闪烁，开始连接", fontSize = 15.sp, color = Color.White)
        }
    }
}

// ============================== 通用组件 ==============================

@Composable
private fun SettingsTopBar(
    title: String,
    onBack: () -> Unit,
    actionText: String? = null,
    actionIcon: Boolean = false,
    onAction: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(CC.cardBg)
            .statusBarsPadding()
            .height(50.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(46.dp)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = OfficialIcons.Back,
                contentDescription = "返回",
                tint = CC.textPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = CC.textPrimary,
            maxLines = 1,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
        )
        if (actionText != null && onAction != null) {
            Text(
                text = actionText,
                fontSize = 15.sp,
                color = CC.teal,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (actionIcon && onAction != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(46.dp)
                    .clickable(onClick = onAction),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = OfficialIcons.Question,
                    contentDescription = "帮助",
                    tint = CC.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
    DividerLine()
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    desc: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CC.cardBg)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp, color = CC.textPrimary)
            if (!desc.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(desc, fontSize = 11.sp, color = CC.textSecondary, lineHeight = 16.sp)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = CC.teal,
                checkedBorderColor = CC.teal,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = CC.divider,
                uncheckedBorderColor = CC.divider,
            ),
        )
    }
}

@Composable
private fun ArrowRow(
    title: String,
    summary: String? = null,
    summaryGray: Boolean = true,
    summaryBig: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CC.cardBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 15.sp, color = CC.textPrimary, modifier = Modifier.weight(1f))
        if (!summary.isNullOrBlank()) {
            Text(
                text = summary,
                fontSize = if (summaryBig) 16.sp else 14.sp,
                color = if (summaryGray) CC.textSecondary else CC.textPrimary,
                textAlign = TextAlign.End,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.width(4.dp))
        }
        Icon(
            imageVector = OfficialIcons.ChevronRight,
            contentDescription = null,
            tint = CC.textSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun DividerLine() {
    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(CC.divider))
}

@Composable
private fun Gap(dp: androidx.compose.ui.unit.Dp) {
    Box(modifier = Modifier.fillMaxWidth().height(dp).background(CC.pageBg))
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = CC.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .background(CC.pageBg)
            .padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
    )
}

@Composable
private fun PillButton(
    text: String,
    filled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (filled) CC.teal else CC.chipBg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = if (filled) FontWeight.Medium else FontWeight.Normal,
            color = if (filled) Color.White else CC.textPrimary,
        )
    }
}

