package com.clearcam.app.ui.screen

import com.clearcam.app.ui.theme.CC
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.BuildConfig
import com.clearcam.app.ui.components.OfficialIcons

import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardDefaults
import io.github.suqi8.coui.kmp.basic.HorizontalDivider
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.SmallTitle
import io.github.suqi8.coui.kmp.basic.Text

/**
 * 「我的 → 关于 360Cam」独立页面。
 * 重新整理应用简介、功能特性、隐私与安全说明，并加入完整免责声明。
 */
@Composable
fun AboutScreen(
    onBack: () -> Unit,
) {
    // 系统返回键：回到「我的」设置页，而不是直接退出 App
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.pageBg),
    ) {
        // 顶部栏：返回 + 标题（对齐官方设置页）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(CC.cardBg)
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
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
                text = "关于 360Cam",
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = CC.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(40.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(20.dp))

            // 应用标识卡片
            Card(
                cornerRadius = 16.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.linearGradient(listOf(CC.teal, CC.tealDark)))
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0x33FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = OfficialIcons.Video,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "360Cam",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} · 无广告的 360 智能摄像机客户端",
                            fontSize = 12.sp,
                            color = Color(0xE6FFFFFF),
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            SmallTitle(text = "应用简介")
            Card(
                cornerRadius = CardDefaults.CornerRadius,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "360Cam 是一款第三方摄像机客户端，用于访问你本人 360 账号下的智能摄像机设备，" +
                        "提供实时画面预览、云录像与卡录像回放、语音对讲及设备设置等功能。界面对齐官方 3.1.6 版本布局与图标，不含任何广告或推广。",
                    fontSize = 13.sp,
                    color = CC.textPrimary,
                    modifier = Modifier.padding(16.dp),
                )
            }

            Spacer(Modifier.height(18.dp))
            SmallTitle(text = "功能特性")
            Card(
                cornerRadius = CardDefaults.CornerRadius,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    FeatureLine("实时画面", "官方 playV2 接口 + 硬解，支持双击缩放与云台控制")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    FeatureLine("录像回放", "云录像与卡录像回放，支持按日期与时间段检索")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    FeatureLine("语音对讲", "通话模式全双工对讲，点击中央电话键开始/挂断")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    FeatureLine("设备设置", "休眠与巡航开关、智能看护灵敏度、夜视与清晰度、提示音与音量等设置")
                }
            }

            Spacer(Modifier.height(18.dp))
            SmallTitle(text = "隐私与安全")
            Card(
                cornerRadius = CardDefaults.CornerRadius,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    FeatureLine("账号密码", "仅提交给 360 官方登录接口用于换取登录态，App 不保存密码，也不上传到任何其他服务器")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    FeatureLine("设备访问", "仅访问你本人账号下已绑定的设备")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    FeatureLine("无广告 SDK", "不含任何广告、推广或支付 SDK")
                }
            }

            Spacer(Modifier.height(18.dp))
            SmallTitle(text = "免责声明")
            Card(
                cornerRadius = CardDefaults.CornerRadius,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    DisclaimerLine("1. 非官方声明", "360Cam 由第三方开发者独立开发，是非官方客户端，与奇虎 360 科技有限公司及「360 智慧生活」官方产品不存在任何隶属、代理、合作或背书关系。")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    DisclaimerLine("2. 商标说明", "「360」「360 智慧生活」及相关标识归其权利人所有。本应用仅作功能性指代，不主张任何权利。")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    DisclaimerLine("3. 账号安全", "你的账号与密码仅提交给 360 官方登录接口用于换取登录态。本应用不保存密码，也不会上传至任何第三方服务器。")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    DisclaimerLine("4. 合规使用", "本应用仅供你访问本人账号下已绑定的设备。请遵守相关法律法规及 360 服务条款，勿用于任何非法用途。")
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    DisclaimerLine("5. 风险自负", "本应用按「现状」提供，不提供任何明示或默示担保。因下载、安装或使用本应用产生的任何直接或间接损失，由使用者自行承担。")
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                text = "360Cam v${BuildConfig.VERSION_NAME}",
                fontSize = 11.sp,
                color = CC.textSecondary,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "无广告 · 无推广 · 仅访问你本人账号下的设备",
                fontSize = 11.sp,
                color = CC.textSecondary,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun FeatureLine(title: String, desc: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = CC.teal,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = desc,
            fontSize = 13.sp,
            color = CC.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DisclaimerLine(title: String, desc: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = CC.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = desc,
            fontSize = 12.sp,
            color = CC.textSecondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
