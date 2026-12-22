import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { AppConfig, Session } from '../model/Models';

/**
 * 使用 Preferences 持久化账号会话与偏好设置（对应 Android 版 SettingsStore.kt）。
 */

const STORE_NAME = 'clearcam_settings';

const KEY_EYE_CARE = 'eye_care';
const KEY_COOKIE_Q = 'cookie_q';
const KEY_COOKIE_T = 'cookie_t';
const KEY_COOKIE_SID = 'cookie_sid';
const KEY_COOKIE_RAW = 'cookie_raw';
const KEY_LOGIN_TIME = 'login_time';
const KEY_CAPTURED_DEVICES = 'captured_devices';

export class SettingsStore {
  private store: preferences.Preferences;

  private constructor(store: preferences.Preferences) {
    this.store = store;
  }

  static async create(context: common.Context): Promise<SettingsStore> {
    try {
      const store = await preferences.getPreferences(context, STORE_NAME);
      return new SettingsStore(store);
    } catch (e) {
      const err = e as Error;
      throw new Error(err.message !== undefined ? err.message : '本地配置初始化失败');
    }
  }

  private async readString(key: string, fallback: string): Promise<string> {
    try {
      const value = await this.store.get(key, fallback);
      if (typeof value === 'string') {
        return value as string;
      }
      if (value !== null && value !== undefined) {
        return String(value);
      }
    } catch (e) {
      // 读取失败按默认值处理
    }
    return fallback;
  }

  private async readBool(key: string, fallback: boolean): Promise<boolean> {
    try {
      const value = await this.store.get(key, fallback);
      if (typeof value === 'boolean') {
        return value as boolean;
      }
    } catch (e) {
      // 读取失败按默认值处理
    }
    return fallback;
  }

  private async writeString(key: string, value: string): Promise<void> {
    try {
      await this.store.put(key, value);
    } catch (e) {
      // 写入失败忽略，下次再试
    }
  }

  private async writeBool(key: string, value: boolean): Promise<void> {
    try {
      await this.store.put(key, value);
    } catch (e) {
      // 写入失败忽略，下次再试
    }
  }

  private async flushSafe(): Promise<void> {
    try {
      await this.store.flush();
    } catch (e) {
      // 落盘失败忽略
    }
  }

  async loadConfig(): Promise<AppConfig> {
    const cfg = new AppConfig();
    cfg.loaded = true;
    cfg.eyeCare = await this.readBool(KEY_EYE_CARE, false);
    const session = new Session();
    session.q = await this.readString(KEY_COOKIE_Q, '');
    session.t = await this.readString(KEY_COOKIE_T, '');
    session.jiaWebSid = await this.readString(KEY_COOKIE_SID, '');
    session.rawCookie = await this.readString(KEY_COOKIE_RAW, '');
    const loginTime = await this.readString(KEY_LOGIN_TIME, '');
    const parsedTime = loginTime.length > 0 ? Number(loginTime) : 0;
    session.loginTime = Number.isNaN(parsedTime) ? 0 : parsedTime;
    cfg.session = session;
    cfg.capturedDeviceJson = await this.readString(KEY_CAPTURED_DEVICES, '');
    return cfg;
  }

  /** 保存会话；登录后清空旧的设备缓存，避免串号。 */
  async saveSession(session: Session): Promise<void> {
    await this.writeString(KEY_COOKIE_Q, session.q);
    await this.writeString(KEY_COOKIE_T, session.t);
    await this.writeString(KEY_COOKIE_SID, session.jiaWebSid);
    await this.writeString(KEY_COOKIE_RAW, session.rawCookie);
    await this.writeString(KEY_LOGIN_TIME, session.loginTime.toString());
    if (session.isLoggedIn()) {
      await this.writeString(KEY_CAPTURED_DEVICES, '');
    }
    await this.flushSafe();
  }

  async saveCapturedDevices(json: string): Promise<void> {
    await this.writeString(KEY_CAPTURED_DEVICES, json);
    await this.flushSafe();
  }

  async setEyeCare(enabled: boolean): Promise<void> {
    await this.writeBool(KEY_EYE_CARE, enabled);
    await this.flushSafe();
  }

  async signOut(): Promise<void> {
    await this.writeString(KEY_COOKIE_Q, '');
    await this.writeString(KEY_COOKIE_T, '');
    await this.writeString(KEY_COOKIE_SID, '');
    await this.writeString(KEY_COOKIE_RAW, '');
    await this.writeString(KEY_CAPTURED_DEVICES, '');
    await this.flushSafe();
  }
}
