# ClearCam 鸿蒙原生版（HarmonyOS NEXT）

用 ArkTS / ArkUI 重写的 ClearCam 客户端，目标系统为 **HarmonyOS NEXT（5.0+，API 12+）**，与 Android 版（`../ClearCam`）共用同一套 360 官方账号接口。

> 当前状态：**阶段五（登录 + 设备列表 + 实时预览 + 云录像列表 + 设备详情 + 设备设置页 + 云台控制 UI）**。已用 DevEco Studio 26.0.1 / SDK API 26 / hvigor 6.26.22 命令行编译通过（0 error / 0 ArkTS warning），产物为未签名 HAP；接口层已用真实账号会话离线验证，UI 尚未在真机或模拟器上运行（本机无鸿蒙真机 / 模拟器镜像）。
>
> ⚠️ 已知风险：实时预览已改为 **ArkWeb 内嵌官方网页播放器 QhwwPlayer**（`live_player.html` + `playKey` 解密 WASM）。该链路已在桌面 Chromium 无头浏览器（与 ArkWeb 同内核）上离线验证可解密出画面；鸿蒙真机上仍需确认 WebAssembly / Worker / WebGL 与音频自动播放表现，且页面依赖官方 CDN（`s4.ssl.qhres2.com`）可达。卡录像 / 对讲仍受 QHVC 原生 SDK 阻塞，详见「后续阶段」。

## 目录结构

```
ClearCamHarmony/
├── AppScope/                         应用级配置与图标
├── entry/src/main/ets/
│   ├── entryability/EntryAbility.ets 入口 Ability
│   ├── pages/
│   │   ├── Index.ets                 登录页 / 已登录后承载设备列表与设备详情路由
│   │   ├── DeviceList.ets            设备列表组件（刷新、缓存、点击进入详情）
│   │   ├── DeviceDetail.ets          设备详情页 + 云台控制（方向盘 / 复位校准 / 位置收藏 / 休眠 / 巡航）
│   │   └── DeviceSettings.ets        设备设置页（主设置 + 13 个子页面，按设备上报属性门控）
│   ├── ui/
│   │   ├── Theme.ets                 全局配色（对齐 Android LightColors）
│   │   ├── LivePreview.ets           实时预览卡片（ArkWeb + 官方 QhwwPlayer，静音/刷新/重试/常亮）
│   │   └── CloudEvents.ets           云录像列表与播放（按天切换、预签名 MP4、上/下一条）
│   └── data/
│       ├── NavBack.ets               系统返回键处理栈（详情 / 设置 / 对话框逐级返回）
│       ├── model/Models.ets          Session / CameraDevice / CloudEvent 等模型
│       ├── api/
│       │   ├── LoginApi.ets          360 账号密码登录（getToken → login → 解析 Cookie）
│       │   ├── DeviceApi.ets         myList 拉取 + __ipcs_data 解析 + 设备缓存编解码
│       │   ├── ReplayApi.ets         小程序签名链路：换 sid / 回放列表 / 播放地址 / IoT 属性与分组
│       │   ├── LiveApi.ets           playV2 取实时预览 flashUrl + playKey（HTTP-FLV 地址与解密密钥）
│       │   ├── IotClient.ets         单设备 IoT 入口：product_key 缓存 + 请求串行队列
│       │   ├── DeviceSettingsApi.ets 设置属性常量、定时/分组/SD 存储解析
│       │   ├── PtzApi.ets            云台控制与收藏点（Base64 名称）
│       │   ├── CookieUtil.ets        Cookie 解析与合并
│       │   ├── JsonUtil.ets          宽松 JSON 遍历与取值
│       │   └── Md5.ets               纯 ArkTS MD5（登录密码摘要）
│       └── store/SettingsStore.ets   Preferences 会话/偏好持久化
├── entry/src/main/resources/rawfile/live_player.html  实时预览本地页（引入官方 QhwwPlayer，暴露 ccStart/ccSetMuted/ccStop）
├── build-profile.json5               compatibleSdkVersion / targetSdkVersion 5.0.0(12)
├── oh-package.json5
└── hvigor/hvigor-config.json5
```

## 已移植

- `Md5.ets`：纯 ArkTS 实现，已用 Node 对 `hello` / `123456` / 空串 / 中文 四组向量校验通过。
- `LoginApi.ets`：`@kit.NetworkKit` HTTP 请求，复刻官方 passport 账号密码登录流程；处理 `login_captcha_001`（图形验证码）与 `78502`（二次验证 → needWeb）。
- `SettingsStore.ets`：`@kit.ArkData` Preferences 保存 Q/T/sid/rawCookie/loginTime/eyeCare/设备缓存；所有读写异常已兜底。
- `DeviceApi.ets`：带 Session Cookie 请求 `https://my.jia.360.cn/web/myList`，优先解析 `window.__ipcs_data` 数组，其次 JSON 启发式遍历，最后 HTML 播放链接 / SN 模式扫描；设备列表编解码用于本地缓存。
- `Index.ets` / `DeviceList.ets`：登录、会话恢复、退出登录；设备卡片列表（封面/名称/在线态/SN/型号）、刷新、缓存兜底、点击进入设备详情；`onBackPress` 交给 `NavBack` 逐级处理。
- `DeviceDetail.ets`：设备信息卡片 + 「设置」入口；「实时 / 云录像」页签；云台控制——方向键短按单步（Action=1）、长按 220ms 后 4Hz 脉冲持续转动（Action=0）、松开 / 取消 / 离页补发停止（Action=2）；复位 = 云台校准（确认框 + 25 秒冷却）；位置收藏（常看位置列表 / 转向 / 删除 / 添加当前位置，进入页面后台预加载）；开始/结束休眠（`Switch` 属性）与巡航（`PtzCruise` / `PtzCruiseStop`）。
- `LivePreview.ets` / `LiveApi.ets` / `resources/rawfile/live_player.html`：实时预览——`buildWebCookie` 组装网页登录 Cookie（`jia_web_sid` → `sid` 别名），POST `q5.jia.360.cn/app/playV2?sn=...&mode=1&timePoint=0&taskid=...`（失败回退 `my.jia.360.cn`）取 `flashUrl` 与 `playKey`（`fetchPlayInfo`，`flashUrl` 缺失时用 `relayStream` 按官方网页规则拼地址）；`LivePreview` 用 ArkWeb 加载本地 `live_player.html`，页面引入官方播放器脚本 `s4.ssl.qhres2.com/static/878ef34244c2b1d0.js`，经 `javaScriptProxy` 桥接状态，`runJavaScript` 调 `ccStart({src,key,muted})` 以 `keyType=0` + `playKey` 解密播放（低延迟参数与官方 `mylist.js` 一致），`ccSetMuted` 切换音量、`ccStop` 销毁；原生侧负责加载态 / 错误重试 / 静音切换 / 手动刷新 / 渲染进程异常重建，播放期间保持屏幕常亮。
- `CloudEvents.ets`：云录像列表——近 7 天日期条，按天调 `getPlaybackEvents` + `parseEvents` 展示封面/标题/时间/时长；点击事件用 `resolvePlayUrl` 换 AWS4 预签名 MP4 地址后全屏 `Video` 播放（带播放控件），支持上一条 / 下一条、失败重试与系统返回键关闭。
- `DeviceSettings.ets`：对齐 Android 版设置页——设备信息、摄像机开关、定时休眠（开关 + 时间段编辑 + 周几多选 + TimePicker）、智能开关机（WIFI 开关 + 手机 MAC 自动补冒号/校验/保存）、智能看护（开关 / 时间段 / 灵敏度 / 可选的人形画框、人形过滤、AI 人脸识别、自动追踪）、哭声与异响侦测、画面/夜视/清晰度/安装方向/音量滑块与提示音、存储（容量环、格式化确认）、设备分组（移动 / 新建）；可选属性按 `props` 是否存在门控显示，写入采用本地乐观更新 + 失败回读。
- `IotClient.ets`：`product_key` 缓存、IoT 请求串行队列（避免同账号并发触发 102003 互踢），统一封装属性读写、设备信息、分组与物模型服务调用（已用 Node 转译后验证串行性、缓存与入参 JSON）。
- `ReplayApi.ets`：`jws(Q,T[,sid])` 认证、`MD5(appKey+m2+sign_ts+sign_no+appSecret)` 签名、`/v1/app/login` 换 sid（10 分钟缓存 + sid 失效重试）、`/v2/message/list` 按天翻页、`/v1/oss/get_play_url` 换预签名播放地址、`parseEvents` 递归解析事件、IoT 设备列表/属性读写/设备信息/分组增删与移动、`invoke_service[_async]`。
- `DeviceSettingsApi.ets`：TSL 属性 identifier 常量、定时休眠/看护时间段解析与构造、重复日期摘要、分组解析、PhoneMacInfoList 编解码、SdStorage 解析与字节格式化、属性读取助手。
- `PtzApi.ets`：云台动作/校准/收藏点服务常量与入参构造，收藏点名称 UTF-8+Base64 编解码与列表解析。

### 接口层实测（真实账号会话）

- `getIotProductKeys` → `3600V0700126336 → 0190b52371e6`
- `getIotDeviceInfo` 返回设备基础信息；`getIotProperty` 返回 18 项属性；`getIotGroupList` 返回 4 个分组
- `getPlaybackEvents(20261222)` → 59 条；`parseEvents` → 59 条事件（标题/时间/时长/封面齐全）
- `resolvePlayUrl` → 388 字符 AWS4 预签名地址（含 `X-Amz-Signature=`），已预签名地址原样返回
- `invokeIotService(PtzMemoryPointsGet)` → `ErrorNO=0`，收藏点解析为 `{id:22, name:"常用"}`
- `buildWebCookie` 组装结果与手工请求 Cookie 完全一致；`fetchPlayInfo` → `flashUrl=https://flv-live.jia.360.cn/live_jia_personal/_LC_RE_non_3600V0700126336...flv`（约 0.4 秒）+ `playKey`（64 位十六进制）。该流为 360 私密流：响应头 `Access-Control-Allow-Origin: *`；用无头 Chromium 加载 `live_player.html` 并传 `{src, key, muted}` 实测状态 `loading → ready → playing`，生成 1920×1080 canvas 并渲染出真实监控画面（`keyType=0` 解密有效，播放器自带控制条已隐藏）。

## 后续阶段

1. **实时预览真机验证**：ArkWeb 内嵌 QhwwPlayer 方案已落地并在桌面 Chromium 验证通过；待在有鸿蒙真机 / 模拟器时确认 WebAssembly / Worker / WebGL、音频自动播放与官方 CDN 可达性。若真机 ArkWeb 对 `file://` 页面跨域取流有限制，可改为把页面放到本地 `resource://` 或用 `WebResourceRequest` 拦截代理。
2. **卡录像 / 对讲（阻塞项）**：
   - 卡录像：`getIpcList` 只提供 `p2pInfo.playKey/ukey`；时间轴、`record_seek`、录像流全部走 GodSees P2P 原生 SDK（`liblocalserver.so` 等）。实测 `playV2` 无论 `mode=0~3`、`timePoint` 传过去时间还是 0，返回的 `flashUrl` 都是同一条实时 relay 流，无法切到卡录像。
   - 对讲：`OfficialRtcTalk` 依赖 GodSees `startTalk/sendAudio` + `QHVCRTCClient`（WebRTC 经 P2P 通道），没有可替代的 HTTP 接口。
   - 结论：需厂商提供 HarmonyOS 原生 SDK（360 已有 HarmonyOS 版「360智慧生活」），否则原生版无法实现；在鸿蒙 NEXT 上想用完整功能可暂时用卓易通运行 Android 版 APK。
3. **真机验证**：本机无鸿蒙真机 / 模拟器镜像，实时预览 / 云录像播放与 `@kit.NetworkKit` 请求链路待在真机上跑一遍（需先在 DevEco 配置签名）。

## 声明

- 本项目是**非官方第三方客户端**，与 360 官方无关联；仅用于登录本人 360 账号、管理自有设备，请勿用于未授权访问。
- 当前为**开发预览状态**：仅完成 DevEco 命令行编译（未签名 HAP）与接口层真实账号会话的离线验证，**尚未在鸿蒙真机 / 模拟器上运行过**，UI 交互、云录像播放、设置写入等实际表现可能与设备固件存在差异。
- 实时预览依赖官方网页播放器脚本及其 CDN（`s4.ssl.qhres2.com`）与 WebAssembly / Worker / WebGL，仅在桌面 Chromium（与 ArkWeb 同内核）验证通过，**鸿蒙 ArkWeb 真机表现未验证**。
- **卡录像与对讲未实现**：两者依赖智汇云 QHVC / GodSees 闭源原生 SDK（P2P 通道、WebRTC 对讲），HarmonyOS NEXT 无法加载，官方也未提供可替代的 HTTP 接口。
- 账号密码仅在登录请求中使用，会话 Cookie 仅保存在本机 Preferences，不上传任何第三方服务器。

## 构建

1. 安装 **DevEco Studio 5.0 及以上**（含 HarmonyOS SDK API 12+，并登录华为开发者账号）。
2. 打开 `ClearCamHarmony` 目录，等待 hvigor 同步；若提示 SDK 版本不匹配，按 IDE 提示修改 `build-profile.json5` 的 `compatibleSdkVersion`。
3. 连接 HarmonyOS NEXT 真机或模拟器，`Run entry`。
4. 签名：调试可用 IDE 自动签名（需登录华为账号）；发布需在 AppGallery Connect 建应用并配置签名证书。

命令行编译（Git Bash）：

```bash
cd ClearCamHarmony
export DEVECO_SDK_HOME="D:\\Program Files\\Huawei\\DevEco Studio\\sdk"
export JAVA_HOME="/d/Program Files/Huawei/DevEco Studio/jbr"
export NODE_HOME="/d/Program Files/Huawei/DevEco Studio/tools/node"
export PATH="$NODE_HOME:$JAVA_HOME/bin:$PATH"
"/d/Program Files/Huawei/DevEco Studio/tools/hvigor/bin/hvigorw" assembleHap \
  --mode module -p product=default -p module=entry@default -p buildMode=debug --no-daemon
```

产物：`entry/build/default/outputs/default/entry-default-unsigned.hap`。
