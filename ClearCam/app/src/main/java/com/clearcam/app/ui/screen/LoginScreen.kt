package com.clearcam.app.ui.screen

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clearcam.app.data.api.LoginApi
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardDefaults
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * 账号密码登录页（主登录方式）。
 *
 * 输入 360 手机号/邮箱/用户名与密码 → 调官方 login.360.cn 接口拿登录 Cookie；
 * 若 360 要求图形验证码则内联展示验证码图片；若要求滑块/短信等二次验证，
 * 自动交给「官方网页登录」完成（同一套 Cookie，进入后无需再次登录）。
 */
@Composable
fun LoginScreen(
    onLogin: (account: String, password: String, captcha: String, (LoginApi.Outcome) -> Unit) -> Unit,
    onLoadCaptcha: suspend (String) -> Bitmap?,
    onWebLogin: (account: String, password: String) -> Unit,
) {
    val context = LocalContext.current
    val colors = COUITheme.colorScheme
    val prefs = remember { context.getSharedPreferences("login_pref", Context.MODE_PRIVATE) }
    var account by remember { mutableStateOf(prefs.getString("last_account", "").orEmpty()) }
    var password by remember { mutableStateOf("") }
    var captcha by remember { mutableStateOf("") }
    var captchaEnabled by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var captchaUrl by remember { mutableStateOf<String?>(null) }
    var captchaBmp by remember { mutableStateOf<Bitmap?>(null) }
    var captchaReload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // 拉取图形验证码图片
    LaunchedEffect(captchaUrl, captchaReload) {
        val url = captchaUrl
        if (url.isNullOrBlank()) {
            captchaBmp = null
            return@LaunchedEffect
        }
        captchaBmp = onLoadCaptcha(url)
    }

    fun submit() {
        if (loading) return
        if (account.isBlank()) {
            error = "请输入 360 账号（手机号 / 邮箱 / 用户名）"
            return
        }
        if (password.isBlank()) {
            error = "请输入密码"
            return
        }
        if (captchaEnabled && captcha.isBlank()) {
            error = "请输入图形验证码"
            return
        }
        loading = true
        error = null
        onLogin(account.trim(), password, captcha.trim()) { out ->
            loading = false
            if (out.ok) {
                prefs.edit { putString("last_account", account.trim()) }
                return@onLogin
            }
            error = out.message.ifBlank { "登录失败，请稍后重试" }
            if (out.captchaUrl != null) {
                captchaEnabled = true
                captchaUrl = out.captchaUrl
                captchaReload++
                captcha = ""
            }
            if (out.needWeb) {
                // 官方要求滑块/安全验证：把刚输入的账号密码带入官方验证页自动填写，
                // 用户只需完成验证，无需在网页里重新输入账号密码。
                onWebLogin(account.trim(), password)
            }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.primary,
        unfocusedBorderColor = colors.divider,
        focusedLabelColor = colors.primary,
        unfocusedLabelColor = colors.labelSecondary,
        cursorColor = colors.primary,
        focusedTextColor = colors.labelPrimary,
        unfocusedTextColor = colors.labelPrimary,
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        colors.primary.copy(alpha = 0.16f),
                        colors.background,
                        colors.background,
                    ),
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(56.dp))
            Box(contentAlignment = Alignment.Center) {
                // 柔和光晕，让 Logo 更立体而不破坏简洁风格
                Box(
                    modifier = Modifier
                        .size(112.dp)
                        .clip(CircleShape)
                        .background(colors.primary.copy(alpha = 0.10f)),
                )
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(colors.primary.copy(alpha = 0.16f)),
                )
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(colors.primary, colors.primary.copy(alpha = 0.78f)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = colors.labelOnColor,
                        modifier = Modifier.size(42.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(text = "360Cam", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = colors.labelPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "无广告的 360 智能摄像机客户端",
                fontSize = 13.sp,
                color = colors.labelSecondary,
            )
            Spacer(Modifier.height(28.dp))

            Card(
                cornerRadius = CardDefaults.CornerRadius,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp)) {
                    Text(
                        text = "账号密码登录",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.labelPrimary,
                    )
                    Spacer(Modifier.height(18.dp))

                    OutlinedTextField(
                        value = account,
                        onValueChange = { account = it; error = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("360 账号") },
                        placeholder = { Text("手机号 / 邮箱 / 用户名", color = colors.labelTertiary) },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null, tint = colors.labelSecondary) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        colors = fieldColors,
                    )
                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("密码") },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null, tint = colors.labelSecondary) },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                    tint = colors.labelSecondary,
                                )
                            }
                        },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        colors = fieldColors,
                    )

                    if (captchaEnabled) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = captcha,
                                onValueChange = { captcha = it; error = null },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("图形验证码") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submit() }),
                                colors = fieldColors,
                            )
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .width(112.dp)
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.container8)
                                    .clickable { captchaReload++ },
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = captchaBmp
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "图形验证码，点击刷新",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize().padding(4.dp),
                                    )
                                } else {
                                    Text("点击加载", fontSize = 12.sp, color = colors.labelSecondary)
                                }
                            }
                        }
                    }

                    if (error != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = error.orEmpty(),
                            color = colors.error,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { submit() },
                        enabled = !loading,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                    ) {
                        if (loading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("正在登录…")
                        } else {
                            Text("登  录", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "使用官方网页登录 / 完成安全验证 ›",
                            color = colors.primary,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable {
                                prefs.edit { putString("last_account", account.trim()) }
                                onWebLogin(account.trim(), password)
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Text(
                text = "账号与密码仅提交给 360 官方登录接口用于换取登录态，\nApp 不保存密码，也不会上传到任何其他服务器。",
                fontSize = 11.sp,
                color = colors.labelTertiary,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
