# 360Cam

用 Jetpack Compose + COUI 实现的第三方 360 摄像机客户端（包名 `com.clearcam.app`），只保留查看自己的摄像机所需的功能：登录、设备列表、实时预览、云录像、卡录像、事件、语音对讲、常看位置（云台收藏）与护眼模式，不含广告、会员弹窗、商城与推荐流。

> 当前版本：**v1.8.10**（versionCode 83），目标 ABI `arm64-v8a`。

## 下载

安装包通过 GitHub Releases 发布：[最新版本](https://github.com/TCDTH/360Cam/releases/latest)

| 版本 | 安装包 | 大小 | SHA-256 |
| --- | --- | --- | --- |
| v1.8.10 | [360Cam-v1.8.10.apk](https://github.com/TCDTH/360Cam/releases/download/v1.8.10/360Cam-v1.8.10.apk) | 24.3 MB | `786c5501a9e684677a4c2270a81ad1a16c6144abde666a3b5267ed4d7b38ff25` |
| v1.8.9 | [360Cam-v1.8.9.apk](https://github.com/TCDTH/360Cam/releases/download/v1.8.9/360Cam-v1.8.9.apk) | 24.3 MB | `eaf736d419e5fd09a200e7740c22191d13f65ca789b7f177a95a67870b264a97` |
| v1.8.8 | [360Cam-v1.8.8.apk](https://github.com/TCDTH/360Cam/releases/download/v1.8.8/360Cam-v1.8.8.apk) | 25.5 MB | `b58c24676a7715c4dca01037a2f7947b812d15735151230c47e573ef53ecde76` |
| v1.8.7 | [360Cam-v1.8.7.apk](https://github.com/TCDTH/360Cam/releases/download/v1.8.7/360Cam-v1.8.7.apk) | 25.5 MB | `169c10dd2a5afbb86c66b08f52d371065b7e415e3942535983d1a69b9afdbbb5` |
| v1.8 | [360Cam-v1.8.apk](https://github.com/TCDTH/360Cam/releases/download/v1.8/360Cam-v1.8.apk) | 25.5 MB | `f9b9b43f74735059f39faaa14d75982dd12daba3704820853bd6aa864a2201c8` |

> APK 使用 debug keystore 签名，仅供个人学习研究使用。

## 重要说明：仓库不包含可构建所需的闭源文件

本项目依赖从官方客户端提取的第三方 SDK（GodSee / 智汇云 P2P 播放与 RTC 原生库、SDK jar、对讲追加 dex）。这些文件版权归原厂所有，**不随本仓库分发**，因此克隆后无法直接构建出可用的 APK。如需自行研究构建，请自备合法来源的以下文件并放回对应路径：

| 路径 | 需要的文件 |
| --- | --- |
| `ClearCam/app/libs/` | `qhvc_net_sdk.jar`、`qhvc_player_sdk.jar`、`qhvc_tools_sdk.jar` |
| `ClearCam/app/src/main/jniLibs/arm64-v8a/` | GodSee P2P / RTC 播放相关 `.so` |
| `ClearCam/tools/` | `add_rtc_dex.py`、`rtc_extra.dex`（对讲 dex 追加） |

## 目录结构

| 路径 | 说明 |
| --- | --- |
| `ClearCam/` | Android 工程（Kotlin / Gradle KTS） |
| `ClearCam/app/src/main/java/com/clearcam/app/data/` | 数据层：`api`（360 登录 / 回放 / IoT / 云台接口）、`sdcard`（GodSees P2P、对讲、卡录像）、`repository`、`store` |
| `ClearCam/app/src/main/java/com/clearcam/app/ui/` | Compose 界面：`screen`（登录、设备列表、详情、设置、关于）、`components`、`theme`（普通 / 护眼双色板） |
| `ClearCam/app/src/main/java/com/qihoo/`、`net/qihoo/` | 与官方 SDK 对接的兼容 Java 类 |
| `ClearCam/app/src/main/res/` | 图标、字符串、主题与网络安全配置 |

## 功能概览

- **账号登录**：复刻 360 passport 流程，支持账号密码、图形验证码、78502 二次验证自动转官方 H5 登录，Cookie 持久化与冷启动自动恢复
- **设备列表**：`/web/myList` 拉取设备并缓存，离线可看缓存
- **实时预览**：`/app/playV2` 取流 → GodSees P2P 会话 → `QHVCPlayer` 原生硬解（外部帧 `writeStream`）渲染；双击/双指缩放与拖动、全屏切换；单击画面唤出中心全屏按钮、左上返回、右上设置，再次单击或 2 秒后自动隐藏
- **播放常亮**：实时预览、云录像与卡录像播放期间保持屏幕常亮，暂停、播完或退出播放后恢复系统设置的息屏时间
- **卡录像**：官方 `liblocalserver.so` + GodSees P2P 回灌授权，24 小时时间轴拖动、录像片段列表与日期切换
- **事件（云录像）**：按天分页拉取云端事件，换预签名 URL 交系统播放器播放
- **语音对讲**：`QHVCRTCClient` 双向 RTC 对讲
- **常看位置**：云台收藏点位的加载、调用与预加载
- **设备设置**：设备信息（名称 / 设备 ID / 固件版本 / 型号）、摄像机开关、定时休眠与时间段、智能看护（开关 / 时间段 / 灵敏度 / 人形画框标识 / 哭声与异响侦测）、定时巡航、画面与声音（安装方向 / 夜视模式 / 清晰度 / 无声录制 / 提示音 / 音量）、设备分组；所有条目均按设备物模型实际上报的能力显示，不支持的功能不出现
- **设置 / 我的**：护眼模式（低亮度暖纸底色，覆盖全部界面与系统弹窗）、账号管理与关于

## 构建流程（自备闭源依赖后）

环境：JDK 17+（实测 JDK 21）、Android SDK Platform 37、build-tools 36.0.0。

```bash
cd ClearCam
./gradlew.bat assembleRelease --offline

# 1) 追加 RTC dex
python tools/add_rtc_dex.py app/build/outputs/apk/release/app-release-unsigned.apk \
  tools/rtc_extra.dex app/build/outputs/apk/release/withrtc.apk

# 2) 对齐
zipalign -p -f 4 app/build/outputs/apk/release/withrtc.apk app/build/outputs/apk/release/aligned.apk

# 3) 签名（示例使用本机 debug keystore）
apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out 360Cam-v1.8.10.apk app/build/outputs/apk/release/aligned.apk
```

- debug APK 不含 `rtc_extra.dex`，无法测试对讲；
- 版本号在 `ClearCam/app/build.gradle.kts` 的 `versionCode` / `versionName`。

## 合规声明

- 本项目仅用于个人学习研究，访问你自己的 360 账号与设备。请遵守 360 服务条款及当地法律法规。
- 请勿将本项目用于商业用途、批量控制他人设备或任何侵权、违法行为。
- 仓库源码按现状提供，不附带任何担保；因使用产生的账号、设备或法律风险由使用者自行承担。
