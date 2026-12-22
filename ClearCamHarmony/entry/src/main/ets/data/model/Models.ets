/**
 * 鸿蒙版数据模型（对应 Android 版 data/model/Models.kt）。
 */

/** 摄像机设备（由官方 myList 的 window.__ipcs_data 解析而来）。 */
export class CameraDevice {
  serial: string = '';
  name: string = '';
  deviceName: string = '';
  model: string = '';
  online: boolean = false;
  coverUrl: string = '';
  firmwareVersion: string = '';
  support: string = '';

  displayName(): string {
    return this.deviceName.trim().length > 0 ? this.deviceName : this.name;
  }
}

/** 云端录像/事件片段。 */
export class CloudEvent {
  title: string = '';
  videoUrl: string = '';
  thumbUrl: string = '';
  eventTime: number = 0;
  durationSec: number = 0;

  typeLabel(): string {
    return this.title.trim().length > 0 ? this.title : '云录像';
  }
}

/** 360 账号会话（Q / T / jia_web_sid Cookie）。 */
export class Session {
  q: string = '';
  t: string = '';
  jiaWebSid: string = '';
  rawCookie: string = '';
  loginTime: number = 0;

  /** 账号密码登录只拿得到 Q/T/sid，不一定有 jia_web_sid，因此以 Q/T 为准。 */
  isLoggedIn(): boolean {
    return this.q.trim().length > 0 || this.t.trim().length > 0;
  }

  cookieHeader(): string {
    const parts: string[] = [];
    if (this.q.trim().length > 0) {
      parts.push(`Q=${this.q}`);
    }
    if (this.t.trim().length > 0) {
      parts.push(`T=${this.t}`);
    }
    if (this.jiaWebSid.trim().length > 0) {
      parts.push(`jia_web_sid=${this.jiaWebSid}`);
    }
    return parts.join('; ');
  }
}

/** 应用内持久化配置。 */
export class AppConfig {
  loaded: boolean = false;
  eyeCare: boolean = false;
  session: Session = new Session();
  capturedDeviceJson: string = '';
}

/** 账号密码登录结果。 */
export class LoginOutcome {
  ok: boolean = false;
  message: string = '';
  session: Session | null = null;
  /** 需要图形验证码时返回验证码图片地址。 */
  captchaUrl: string = '';
  /** 需要滑块/短信等二次验证 → 后续用官方网页完成。 */
  needWeb: boolean = false;
}

/** 回放/IoT 接口业务异常（对应 Android 版 ReplayException）。 */
export class ReplayException extends Error {
  code: number;

  constructor(code: number, message: string) {
    super(message);
    this.code = code;
  }
}

/** IoT 物模型服务（invoke_service）调用结果：errorNo=0 成功。 */
export class IotInvokeResult {
  errorNo: number = 0;
  dataJson: string = '';

  constructor(errorNo: number, dataJson: string) {
    this.errorNo = errorNo;
    this.dataJson = dataJson;
  }
}

/** 定时设置（定时休眠 TimeOff / 智能看护时间段 DetecTimerSetting）。Repeat 1=周一 … 7=周日。 */
export class TimeRangeSetting {
  start: string = '22:00';
  end: string = '07:00';
  repeat: number[] = [1, 2, 3, 4, 5];
  enable: boolean = false;

  constructor(start: string = '22:00', end: string = '07:00', repeat: number[] = [1, 2, 3, 4, 5], enable: boolean = false) {
    this.start = start;
    this.end = end;
    this.repeat = repeat;
    this.enable = enable;
  }
}

/** 账号下的设备分组。 */
export class IotGroup {
  id: string = '';
  name: string = '';
  count: number = 0;

  constructor(id: string, name: string, count: number = 0) {
    this.id = id;
    this.name = name;
    this.count = count;
  }
}

/** 云台收藏点。 */
export class FavoritePoint {
  id: string = '';
  name: string = '';

  constructor(id: string, name: string) {
    this.id = id;
    this.name = name;
  }
}

/** SD 卡存储容量（字节）。 */
export class SdStorage {
  total: number = 0;
  used: number = 0;
  free: number = 0;

  constructor(total: number, used: number, free: number) {
    this.total = total;
    this.used = used;
    this.free = free;
  }
}

/** 实时预览播放信息：playV2 返回的 HTTP-FLV 地址与私密流解密密钥。 */
export class LivePlayInfo {
  /** HTTP(S)-FLV 直播地址（flashUrl，缺省时由 relayStream 拼出）。 */
  flashUrl: string = '';
  /** 私密流解密密钥（playKey），对应网页播放器 keyType=0。 */
  playKey: string = '';

  constructor(flashUrl: string = '', playKey: string = '') {
    this.flashUrl = flashUrl;
    this.playKey = playKey;
  }
}
