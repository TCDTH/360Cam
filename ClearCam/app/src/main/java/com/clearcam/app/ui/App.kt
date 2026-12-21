package com.clearcam.app.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clearcam.app.R
import com.clearcam.app.data.model.AppConfig
import com.clearcam.app.data.model.CameraDevice
import com.clearcam.app.data.model.UiState
import com.clearcam.app.data.sdcard.GodSeesEngine
import com.clearcam.app.ui.components.LoadingBox
import com.clearcam.app.ui.components.OfficialIcons
import com.clearcam.app.ui.screen.AboutScreen
import com.clearcam.app.ui.screen.DeviceDetailScreen
import com.clearcam.app.ui.screen.DeviceListScreen
import com.clearcam.app.ui.screen.DeviceSettingsScreen
import com.clearcam.app.ui.screen.DeviceOpenTab
import com.clearcam.app.ui.screen.EventsScreen
import com.clearcam.app.ui.screen.LoginScreen
import com.clearcam.app.ui.screen.SettingsScreen
import com.clearcam.app.ui.screen.WebLoginScreen
import com.clearcam.app.ui.theme.ClearCamTheme

import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.basic.Text
import com.clearcam.app.ui.theme.CC
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 底栏三个入口，对齐官方：家庭 / 事件 / 我的（去掉卡录像）。 */
private enum class Tab { Home, Events, Profile }

/** 应用根组件：未登录先走账号登录，登录后进入「家庭 / 事件 / 我的」主框架。 */
@Composable
fun ClearCamApp(viewModel: AppViewModel = viewModel()) {
    val config by viewModel.config.collectAsState()
    val cookieChecked by viewModel.cookieChecked.collectAsState()
    val restoringSession by viewModel.restoringSession.collectAsState()
    var webLogin by remember { mutableStateOf(false) }
    // 原生登录触发官方安全验证时，把已输入的账号密码带入官方页面，避免用户再次输入
    var webPrefill by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 一旦会话建立（Web 登录成功 / 恢复会话），清理 Web 登录标记，避免退出登录后直接又跳回官方页
    LaunchedEffect(config.session.isLoggedIn) {
        if (config.session.isLoggedIn) {
            webLogin = false
            webPrefill = null
        }
    }

    ClearCamTheme(eyeCare = config.eyeCare) {
        when {
            // 冷启动先等本地会话与 WebView Cookie 恢复检查完成，避免已登录用户闪一下登录页
            !config.loaded || !cookieChecked || restoringSession -> Box(modifier = Modifier.fillMaxSize()) { LoadingBox() }
            !config.session.isLoggedIn && webLogin -> WebLoginScreen(
                prefillAccount = webPrefill?.first.orEmpty(),
                prefillPassword = webPrefill?.second.orEmpty(),
                onLoggedIn = { session ->
                    webLogin = false
                    webPrefill = null
                    viewModel.saveSession(session)
                },
                onBack = {
                    webLogin = false
                    webPrefill = null
                },
                onCapture = { url, body -> viewModel.onCaptured(url, body) },
                onRequestUrl = { url -> viewModel.onRequestUrl(url) },
            )
            !config.session.isLoggedIn -> LoginScreen(
                onLogin = { account, password, captcha, cb -> viewModel.login(account, password, captcha, cb) },
                onLoadCaptcha = { url -> viewModel.loadCaptcha(url) },
                onWebLogin = { account, password ->
                    webPrefill = if (account.isNotBlank()) account to password else null
                    webLogin = true
                },
            )
            else -> MainShell(viewModel = viewModel, config = config)
        }
    }
}

@Composable
private fun MainShell(viewModel: AppViewModel, config: AppConfig) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(Tab.Home) }
    var devices by remember { mutableStateOf<List<CameraDevice>>(emptyList()) }
    var deviceState by remember { mutableStateOf<UiState<List<CameraDevice>>>(UiState.Idle) }
    var selectedDevice by remember { mutableStateOf<CameraDevice?>(null) }
    var detailTab by remember { mutableStateOf(DeviceOpenTab.Live) }
    var deviceRefreshKey by remember { mutableIntStateOf(0) }

    var showAccount by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var settingsDevice by remember { mutableStateOf<CameraDevice?>(null) }
    val loginTimeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    /** 退出登录并回到首页 Tab。 */
    fun signOutHome() {
        viewModel.signOut()
        selectedDevice = null
        tab = Tab.Home
    }

    LaunchedEffect(deviceRefreshKey) {
        viewModel.loadDevices { state ->
            deviceState = state
            if (state is UiState.Success) {
                devices = state.data
                // 详情页打开时同步最新设备信息
                selectedDevice = selectedDevice?.let { cur -> state.data.firstOrNull { it.serial == cur.serial } ?: cur }
            }
        }
    }

    // 预热：设备列表就绪后，提前初始化 GodSees SDK 并预取首台在线设备的通道参数
    // （AppViewModel 缓存 10 分钟），首次进入实时画面时省去 SDK 初始化 + 两次网络请求的等待。
    LaunchedEffect(deviceState) {
        if (deviceState !is UiState.Success) return@LaunchedEffect
        val warm = devices.firstOrNull { it.online } ?: return@LaunchedEffect
        delay(200)
        runCatching { GodSeesEngine.ensureStarted(context) { _, _ -> } }
        viewModel.prepareCardRecord(warm.serial) {}
    }

    if (showAccount) {
        AlertDialog(
            onDismissRequest = { showAccount = false },
            containerColor = CC.cardBg,
            titleContentColor = CC.textPrimary,
            textContentColor = CC.textPrimary,
            title = { Text("360 账号", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (config.session.isLoggedIn) {
                        "已登录 360 账号。\n登录时间: " +
                            loginTimeFmt.format(Date(config.session.loginTime))
                    } else {
                        "会话已失效，请退出登录后重新登录。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { showAccount = false },
                    colors = ButtonDefaults.textButtonColors(contentColor = CC.teal),
                ) { Text("知道了", fontWeight = FontWeight.Medium) }
            },
        )
    }
    // 「我的 → 关于 360Cam」独立页面：重新整理应用简介/功能/隐私，并含免责声明
    if (showAbout) {
        AboutScreen(onBack = { showAbout = false })
        return
    }

    // 首页卡片「设置」→ 设备设置页（对齐官方「设置」界面）
    val sDevice = settingsDevice
    if (sDevice != null) {
        DeviceSettingsScreen(
            device = sDevice,
            viewModel = viewModel,
            onBack = { settingsDevice = null },
        )
        return
    }

    val current = selectedDevice
    if (current != null) {
        DeviceDetailScreen(
            device = current,
            viewModel = viewModel,
            initialTab = detailTab,
            onBack = { selectedDevice = null; deviceRefreshKey++ },
        )
        return
    }

    Scaffold(
        bottomBar = {
            OfficialBottomBar(tab = tab, onSelect = { tab = it })
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.Home -> DeviceListScreen(
                    state = deviceState,
                    onRetry = { deviceRefreshKey++ },
                    onOpenDevice = { device, openTab ->
                        selectedDevice = device
                        detailTab = openTab
                    },
                    onRelogin = { signOutHome() },
                    onDeviceSettings = { settingsDevice = it },
                )
                Tab.Events -> EventsScreen(
                    devices = devices,
                    viewModel = viewModel,
                    onRelogin = { signOutHome() },
                )
                Tab.Profile -> SettingsScreen(
                    config = config,
                    onEyeCareChange = { viewModel.setEyeCare(it) },
                    onAccountClick = { showAccount = true },
                    onAboutClick = { showAbout = true },
                    onSignOut = { signOutHome() },
                )
            }
        }
    }
}

/** 官方风格底栏：白色背景 + 顶部细分割线 + 官方图标（青绿选中 / 灰色未选中）。 */
@Composable
private fun OfficialBottomBar(tab: Tab, onSelect: (Tab) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CC.barBg),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(CC.divider),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomTabItem(
                label = "家庭",
                selected = tab == Tab.Home,
                onClick = { onSelect(Tab.Home) },
                modifier = Modifier.weight(1f),
                painterRes = R.drawable.official_tab_home,
            )
            BottomTabItem(
                label = "事件",
                selected = tab == Tab.Events,
                onClick = { onSelect(Tab.Events) },
                modifier = Modifier.weight(1f),
                painterRes = R.drawable.official_tab_event,
            )
            BottomTabItem(
                label = "我的",
                selected = tab == Tab.Profile,
                onClick = { onSelect(Tab.Profile) },
                modifier = Modifier.weight(1f),
                vector = OfficialIcons.Person,
            )
        }
    }
}

@Composable
private fun BottomTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    painterRes: Int? = null,
    vector: ImageVector? = null,
) {
    val tint = if (selected) CC.tealDark else CC.textSecondary
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            vector != null -> Icon(
                imageVector = vector,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(25.dp),
            )
            painterRes != null -> Image(
                painter = painterResource(painterRes),
                contentDescription = label,
                colorFilter = ColorFilter.tint(tint),
                modifier = Modifier.size(25.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = tint,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
