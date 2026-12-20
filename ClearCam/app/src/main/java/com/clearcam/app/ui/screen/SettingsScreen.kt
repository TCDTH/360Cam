package com.clearcam.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.BuildConfig
import com.clearcam.app.data.model.AppConfig
import com.clearcam.app.ui.components.OfficialIcons
import com.clearcam.app.ui.theme.CC
import com.clearcam.app.ui.theme.OfficialCallRed
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Switch
import io.github.suqi8.coui.kmp.basic.Text

/** 「我的」页：账号、外观（护眼模式）、关于，底部版权居中靠近底栏。 */
@Composable
fun SettingsScreen(
    config: AppConfig,
    onEyeCareChange: (Boolean) -> Unit,
    onAccountClick: () -> Unit,
    onAboutClick: () -> Unit,
    onSignOut: () -> Unit,
) {
    val session = config.session
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CC.pageBg),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = "我的",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = CC.textPrimary,
                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 12.dp),
            )

            SectionLabel("账号")
            GroupCard {
                SettingRow(
                    icon = OfficialIcons.Person,
                    iconTint = CC.teal,
                    iconBg = CC.teal.copy(alpha = 0.12f),
                    title = "360 账号",
                    summary = if (session.isLoggedIn) "已登录 · 点击查看账号信息" else "未登录",
                    onClick = onAccountClick,
                )
                RowDivider()
                SettingRow(
                    icon = OfficialIcons.Logout,
                    iconTint = OfficialCallRed,
                    iconBg = OfficialCallRed.copy(alpha = 0.10f),
                    title = "退出登录",
                    summary = "清除会话并重新登录",
                    onClick = onSignOut,
                )
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("外观")
            GroupCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CC.teal.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = OfficialIcons.Eye,
                            contentDescription = null,
                            tint = CC.teal,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "护眼模式",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = CC.textPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "低亮度暖纸底色，降低页面亮度与蓝光",
                            fontSize = 12.sp,
                            color = CC.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = config.eyeCare,
                        onCheckedChange = onEyeCareChange,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("关于")
            GroupCard {
                SettingRow(
                    icon = OfficialIcons.Info,
                    iconTint = CC.teal,
                    iconBg = CC.teal.copy(alpha = 0.12f),
                    title = "关于 360Cam",
                    summary = "版本 v${BuildConfig.VERSION_NAME} · 应用简介 / 隐私安全 / 免责声明",
                    onClick = onAboutClick,
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        // 底部版权：居中显示，紧贴底栏上方
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "360Cam v${BuildConfig.VERSION_NAME}",
                fontSize = 11.sp,
                color = CC.textSecondary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "无广告 · 无推广 · 仅访问你本人账号下的设备",
                fontSize = 11.sp,
                color = CC.textSecondary,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = CC.textSecondary,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CC.cardBg),
        content = content,
    )
}

@Composable
private fun RowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 62.dp, end = 14.dp)
            .height(0.5.dp)
            .background(CC.divider),
    )
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = CC.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary,
                fontSize = 12.sp,
                color = CC.textSecondary,
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = OfficialIcons.ChevronRight,
            contentDescription = null,
            tint = CC.textSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
}
