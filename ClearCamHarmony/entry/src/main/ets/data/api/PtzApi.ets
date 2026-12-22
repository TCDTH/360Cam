import { util } from '@kit.ArkTS';
import { FavoritePoint } from '../model/Models';
import { firstString, jsonArray, parseJsonValue } from './JsonUtil';

/**
 * 云台物模型（TSL）协议封装（对应 Android 版 PtzApi.kt）。
 *
 * 通过 app.home.360.cn /v1/iot/device/invoke_service[_async] 下发：
 *  - PTZActionControlV2：Action 0=持续转动(4Hz 脉冲，停止 Action=2) 1=单步 2=停止；
 *    Direction 0=上 1=右上 2=右 3=右下 4=下 5=左下 6=左 7=左上。
 *  - PtzCalibration：云台校准（复位）。
 *  - PtzMemoryPointsGet / Add / Goto / Delete：收藏点（名称 UTF-8 + Base64）。
 */

export const SVC_ACTION = 'PTZActionControlV2';
export const SVC_CALIBRATION = 'PtzCalibration';
export const SVC_FAVORITES_GET = 'PtzMemoryPointsGet';
export const SVC_FAVORITE_ADD = 'PtzMemoryPointAdd';
export const SVC_FAVORITE_GOTO = 'PtzMemoryPointGoto';
export const SVC_FAVORITE_DELETE = 'PtzMemoryPointDelete';

export const ACTION_CONTINUOUS = 0;
export const ACTION_STEP = 1;
export const ACTION_STOP = 2;

export function actionInput(direction: number, action: number, sid: string, msgId: number): string {
  const rec: Record<string, Object> = {};
  rec['SID'] = sid;
  rec['Action'] = action.toString();
  rec['Direction'] = direction.toString();
  rec['MsgID'] = msgId.toString();
  return JSON.stringify(rec);
}

export function nameInput(name: string): string {
  const rec: Record<string, Object> = {};
  rec['name'] = encodeName(name);
  return JSON.stringify(rec);
}

export function idInput(id: string): string {
  const rec: Record<string, Object> = {};
  rec['id'] = id;
  return JSON.stringify(rec);
}

/** 收藏点名称：UTF-8 + Base64（官方协议要求，最长 32 字节）。 */
export function encodeName(name: string): string {
  const bytes = new util.TextEncoder().encodeInto(name);
  return new util.Base64Helper().encodeToStringSync(bytes);
}

export function decodeName(raw: string): string {
  const text = raw.trim();
  if (text.length === 0) {
    return '';
  }
  try {
    const bytes = new util.Base64Helper().decodeSync(text);
    return new util.TextDecoder().decodeToString(bytes).trim();
  } catch (e) {
    return text;
  }
}

/** 解析 PtzMemoryPointsGet 返回的 Data：{"data":[{"id":13,"name":"MA=="}]}。 */
export function parseFavorites(dataJson: string): FavoritePoint[] {
  const out: FavoritePoint[] = [];
  if (dataJson.trim().length === 0) {
    return out;
  }
  const value = parseJsonValue(dataJson);
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    return out;
  }
  const root = value as Record<string, Object>;
  const arr = jsonArray(root, 'data');
  if (arr === null) {
    return out;
  }
  for (const el of arr) {
    if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
      continue;
    }
    const o = el as Record<string, Object>;
    const id = firstString(o, ['id']);
    if (id.length === 0) {
      continue;
    }
    const nameRaw = firstString(o, ['name']);
    out.push(new FavoritePoint(id, decodeName(nameRaw)));
  }
  return out;
}
