import { IotGroup, SdStorage, TimeRangeSetting } from '../model/Models';
import { firstString, jsonBool, jsonInt, parseJsonValue } from './JsonUtil';

/**
 * 设备设置协议常量与解析工具（对应 Android 版 DeviceSettingsApi.kt）。
 *
 * 官方接口：
 *  - GET  /v1/iot/device/get_property?product_key=&device_name=  → data.result 为 JSON 字符串（属性名→值）
 *  - POST /v1/iot/device/set_property  form: product_key / device_name / items
 *  - GET  /v1/iot/device/get_info
 *  - GET  /v1/iot/group/get_group_list / get_device_groups
 *  - POST /v1/iot/group/del_device / add_device
 */

// ---- 属性 identifier（对齐 get_dsl 物模型 Attributes） ----
export const P_SWITCH = 'Switch';
export const P_TIME_OFF = 'TimeOff';
export const P_PTZ_CRUISE_SWITCH = 'PtzCruiseSwitch';
export const P_DETECTION_SWITCH = 'DetectionSwitch';
export const P_DETECT_TIMER = 'DetecTimerSetting';
export const P_DETECT_SENSITIVITY = 'DetectSensitivity';
export const P_CRY_SWITCH = 'CryDetectSwitch';
export const P_DECIBEL_SWITCH = 'DecibelDetectSwitch';
export const P_IMAGE_FLIP = 'ImageFlip';
export const P_VOLUME = 'DeviceVolume';
export const P_VOICE_ONLINE = 'IpcVoiceOnline';
export const P_VOICE_OFFLINE = 'IpcVoiceOffline';
export const P_VOICE_WATCH = 'IpcVoiceWatch';
export const P_VOICE_UPGRADE = 'IpcVoiceUpgrade';
export const P_SD_STORAGE = 'SdStorage';
export const P_SD_FORMAT_STATE = 'SdFormatState';
export const P_NIGHTVISION = 'Nightvision';
export const P_CLARITY_MODE = 'ClarityMode';
export const P_MUTE_RECORD = 'IpcMuteRecord';
export const P_HUMAN_OUTLINE = 'HumanOutline';

// ---- 可选属性：部分固件不上报，仅当 get_property 返回对应字段时才展示入口 ----
export const P_PING_IP_OFF = 'PingIPOffSwitch';
export const P_PHONE_MAC_LIST = 'PhoneMacInfoList';
export const P_HUMANOID_FILTER = 'HumanoidFilter';
export const P_FACE_RECON = 'AiFaceReconSwitch';
export const P_PTZ_TRACKING = 'PtzMotionTracking';
export const P_DECIBEL_TRACKING = 'DecibelMotionTracking';
export const P_CRY_SENSITIVITY = 'CryDetectSensitivity';

// ---- 物模型服务 ----
export const SVC_CRUISE = 'PtzCruise';
export const SVC_CRUISE_STOP = 'PtzCruiseStop';
export const SVC_SD_FORMAT = 'SdFormat';

export const P_TIME_START = 'StartTime';
export const P_TIME_END = 'EndTime';
export const P_REPEAT = 'Repeat';

/** 默认定时休眠时段（官方默认 22:00-07:00 周一至周五）。 */
export function defaultSleep(): TimeRangeSetting {
  return new TimeRangeSetting('22:00', '07:00', [1, 2, 3, 4, 5], false);
}

function uniqueSortedDays(days: number[]): number[] {
  const seen: number[] = [];
  for (const d of days) {
    if (d >= 1 && d <= 7 && seen.indexOf(d) < 0) {
      seen.push(d);
    }
  }
  seen.sort((a: number, b: number) => a - b);
  return seen;
}

function parseTimeRange(raw: string, withEnable: boolean): TimeRangeSetting | null {
  if (raw.trim().length === 0) {
    return null;
  }
  const value = parseJsonValue(raw);
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    return null;
  }
  const o = value as Record<string, Object>;
  let start = firstString(o, [P_TIME_START]);
  let end = firstString(o, [P_TIME_END]);
  const repeatRaw = firstString(o, [P_REPEAT]);
  const repeat: number[] = [];
  if (repeatRaw.length > 0) {
    const parts = repeatRaw.split(',');
    for (const part of parts) {
      const n = Number(part.trim());
      if (!Number.isNaN(n) && n >= 1 && n <= 7) {
        repeat.push(Math.trunc(n));
      }
    }
  }
  const enable = withEnable ? jsonBool(o, 'Enable', false) : false;
  if (start.length === 0) {
    start = '22:00';
  }
  if (end.length === 0) {
    end = '07:00';
  }
  const days = repeat.length > 0 ? uniqueSortedDays(repeat) : [1, 2, 3, 4, 5];
  return new TimeRangeSetting(start, end, days, enable);
}

export function parseTimeOff(raw: string): TimeRangeSetting | null {
  return parseTimeRange(raw, true);
}

export function parseTimer(raw: string): TimeRangeSetting | null {
  return parseTimeRange(raw, false);
}

export function buildTimeOff(s: TimeRangeSetting): string {
  const rec: Record<string, Object> = {};
  rec['StartTime'] = s.start;
  rec['EndTime'] = s.end;
  rec['Repeat'] = uniqueSortedDays(s.repeat).join(',');
  rec['Enable'] = s.enable;
  return JSON.stringify(rec);
}

export function buildTimer(s: TimeRangeSetting): string {
  const rec: Record<string, Object> = {};
  rec['StartTime'] = s.start;
  rec['EndTime'] = s.end;
  rec['Repeat'] = uniqueSortedDays(s.repeat).join(',');
  return JSON.stringify(rec);
}

/** 周几单字名：1→周一 … 7→周日。 */
export function weekdayName(n: number): string {
  const names = '一二三四五六日';
  if (n >= 1 && n <= 7) {
    return '周' + names.charAt(n - 1);
  }
  return '';
}

/** 重复日期摘要：每天 / 周一至周五 / 周一、周三。 */
export function repeatSummary(repeat: number[]): string {
  const days = uniqueSortedDays(repeat);
  if (days.length === 0) {
    return '未选择';
  }
  if (days.length === 7) {
    return '每天';
  }
  if (days.length === 5 && days[0] === 1 && days[1] === 2 && days[2] === 3 && days[3] === 4 && days[4] === 5) {
    return '周一至周五';
  }
  if (days.length === 2 && days[0] === 6 && days[1] === 7) {
    return '周六、周日';
  }
  const parts: string[] = [];
  for (const d of days) {
    parts.push(weekdayName(d));
  }
  return parts.join('、');
}

/** 智能看护时间段摘要：官方只显示起止时间（00:00-24:00）。 */
export function timeRangeSummary(s: TimeRangeSetting): string {
  return s.start + '-' + s.end;
}

/** 定时休眠时间段摘要（官方两行：22:00-07:00 / 周一至周五）。 */
export function sleepSummary(s: TimeRangeSetting): string {
  return s.start + '-' + s.end + '\n' + repeatSummary(s.repeat);
}

/** 解析分组列表：[{group_id, group_name, device_count}]。 */
export function parseGroups(arr: Object[] | null): IotGroup[] {
  const out: IotGroup[] = [];
  if (arr === null) {
    return out;
  }
  for (const el of arr) {
    if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
      continue;
    }
    const o = el as Record<string, Object>;
    const id = firstString(o, ['group_id']);
    if (id.length === 0) {
      continue;
    }
    const name = firstString(o, ['group_name']);
    const count = jsonInt(o, 'device_count', 0);
    out.push(new IotGroup(id, name, count));
  }
  return out;
}

/** 解析 PhoneMacInfoList：[{"ip":"","mac":"aa:bb:cc:dd:ee:ff","phone_mode":"","qid":""}]。 */
export function parsePhoneMacList(raw: string): string[] {
  const out: string[] = [];
  if (raw.trim().length === 0) {
    return out;
  }
  const value = parseJsonValue(raw);
  if (value === null || !Array.isArray(value)) {
    return out;
  }
  const arr = value as Object[];
  for (const el of arr) {
    if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
      continue;
    }
    const o = el as Record<string, Object>;
    const mac = firstString(o, ['mac']);
    if (mac.length > 0) {
      out.push(mac);
    }
  }
  return out;
}

/** 构造 PhoneMacInfoList（最多 5 个）。 */
export function buildPhoneMacList(macs: string[]): string {
  const arr: Record<string, Object>[] = [];
  const limit = Math.min(macs.length, 5);
  for (let i = 0; i < limit; i++) {
    const rec: Record<string, Object> = {};
    rec['ip'] = '';
    rec['mac'] = macs[i];
    rec['phone_mode'] = '';
    rec['qid'] = '';
    arr.push(rec);
  }
  return JSON.stringify(arr);
}

/** 解析 SdStorage："总容量,已使用,剩余"（字节），缺省返回 0,0,0。 */
export function parseSdStorage(raw: string): SdStorage {
  const parts = raw.split(',');
  const nums: number[] = [0, 0, 0];
  for (let i = 0; i < 3 && i < parts.length; i++) {
    const n = Number(parts[i].trim());
    if (!Number.isNaN(n) && n > 0) {
      nums[i] = Math.trunc(n);
    }
  }
  return new SdStorage(nums[0], nums[1], nums[2]);
}

export function formatBytes(bytes: number): string {
  if (bytes <= 0) {
    return '0.0B';
  }
  const units: string[] = ['B', 'KB', 'MB', 'GB', 'TB'];
  let v = bytes;
  let i = 0;
  while (v >= 1024 && i < units.length - 1) {
    v = v / 1024;
    i++;
  }
  return v.toFixed(1) + units[i];
}

/** 属性读取助手：缺失字段按默认值处理。 */
export function boolProp(obj: Record<string, Object>, key: string, fallback: boolean = false): boolean {
  return jsonBool(obj, key, fallback);
}

export function intProp(obj: Record<string, Object>, key: string, fallback: number = 0): number {
  return jsonInt(obj, key, fallback);
}

export function strProp(obj: Record<string, Object>, key: string): string {
  return firstString(obj, [key]);
}
