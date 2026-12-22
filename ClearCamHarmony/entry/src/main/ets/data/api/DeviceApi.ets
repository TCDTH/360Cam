import { http } from '@kit.NetworkKit';
import { CameraDevice, Session } from '../model/Models';
import { firstString, parseJsonValue, walkJson } from './JsonUtil';

/**
 * 设备列表接口（对应 Android 版 WebReplayClient + CaptureStore）。
 *
 * 带已保存的 360 登录 Cookie 请求官方「我的摄像机」页面，
 * 优先解析页面内嵌的 window.__ipcs_data 数组（最准确），
 * 失败时退化为 JSON 启发式遍历与 HTML 中的 SN 模式扫描。
 */

const MY_LIST_URL = 'https://my.jia.360.cn/web/myList';
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';

/** 拉取设备列表的结果。 */
export class DeviceFetchResult {
  ok: boolean = false;
  message: string = '';
  html: string = '';
  devices: CameraDevice[] = [];
}

export class DeviceApi {
  /** 请求 myList 页面并解析设备。 */
  async fetchDevices(session: Session): Promise<DeviceFetchResult> {
    const result = new DeviceFetchResult();
    if (!session.isLoggedIn()) {
      result.message = '登录状态已失效，请重新登录';
      return result;
    }
    const cookie = session.rawCookie.trim().length > 0 ? session.rawCookie : session.cookieHeader();
    const req = http.createHttp();
    try {
      const header: Record<string, string> = {
        'User-Agent': UA,
        'Referer': 'https://my.jia.360.cn/web/myList',
        'Accept-Language': 'zh-CN,zh;q=0.9',
        'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      };
      if (cookie.length > 0) {
        header['Cookie'] = cookie;
      }
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: header,
        expectDataType: http.HttpDataType.STRING,
        connectTimeout: 15000,
        readTimeout: 20000,
      };
      const resp = await req.request(MY_LIST_URL, options);
      const html: string = typeof resp.result === 'string' ? resp.result as string : '';
      if (resp.responseCode !== 200 || html.length === 0) {
        result.message = '读取设备列表失败（HTTP ' + resp.responseCode + '）';
        return result;
      }
      result.html = html;
      const devices = parseDevices(html);
      if (devices.length === 0) {
        result.message = '未能解析到设备。可能是 360 登录状态已失效，或账号下尚未绑定摄像机。';
        return result;
      }
      result.ok = true;
      result.devices = devices;
      result.message = '共 ' + devices.length + ' 台设备';
      return result;
    } catch (e) {
      const err = e as Error;
      result.message = '请求设备列表异常：' + (err.message !== undefined ? err.message : '未知错误');
      return result;
    } finally {
      req.destroy();
    }
  }
}

/** 从 myList 页面文本解析设备列表（按 SN 去重保序）。 */
export function parseDevices(raw: string): CameraDevice[] {
  const found = new Map<string, CameraDevice>();
  if (raw.length === 0) {
    return [];
  }

  // 最高优先级：window.__ipcs_data 内嵌 JSON 数组
  const ipcDevices = parseIpcData(raw);
  for (const device of ipcDevices) {
    if (!found.has(device.serial)) {
      found.set(device.serial, device);
    }
  }

  // 其次：纯 JSON / JSONP 响应，递归找含 sn 字段的对象
  const trimmed = raw.trim();
  if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
    const value = parseJsonValue(trimmed);
    if (value !== null) {
      walkJson(value, (obj: Record<string, Object>) => {
        const sn = firstString(obj, ['sn', 'serial', 'device_sn', 'deviceSn', 'deviceSerial', 'device_serial', 'sn_code', 'camera_sn']);
        if (sn.length < 4 || found.has(sn)) {
          return;
        }
        const lower = sn.toLowerCase();
        if (lower === 'true' || lower === 'false') {
          return;
        }
        const name = firstString(obj, ['name', 'device_name', 'deviceName', 'alias', 'nickname', 'camera_name', 'cameraName']);
        const online = readOnline(obj['online']);
        const cover = firstString(obj, ['cover_url', 'coverUrl', 'img_url', 'imgUrl', 'pic_url', 'picUrl', 'thumb_url', 'thumbnail']);
        const model = firstString(obj, ['model', 'device_model', 'deviceModel', 'product_name']);
        const support = firstString(obj, ['support']);
        found.set(sn, makeDevice(sn, name.length > 0 ? name : sn, model, cover, online, support));
      });
    }
  }

  // 最后：HTML 页面里的播放链接 / 裸 SN 模式扫描
  if (raw.indexOf('<') >= 0) {
    for (const device of parseHtmlDevices(raw)) {
      if (!found.has(device.serial)) {
        found.set(device.serial, device);
      }
    }
  }

  const list: CameraDevice[] = [];
  found.forEach((device: CameraDevice) => {
    list.push(device);
  });
  return list;
}

function makeDevice(sn: string, name: string, model: string, cover: string, online: boolean, support: string): CameraDevice {
  const d = new CameraDevice();
  d.serial = sn;
  d.name = name;
  d.deviceName = name;
  d.model = model;
  d.coverUrl = cover;
  d.online = online;
  d.support = support;
  return d;
}

function readOnline(value: Object | null | undefined): boolean {
  if (value === null || value === undefined) {
    return false;
  }
  const text = String(value).trim();
  return text === '1' || text === 'true' || text === 'online' || text === 'ONLINE' || text === '2';
}

/** 解析 window.__ipcs_data = [ {...}, ... ]；括号配对截取，避免误截断。 */
function parseIpcData(raw: string): CameraDevice[] {
  const marker = '__ipcs_data';
  const assign = raw.indexOf(marker);
  if (assign < 0) {
    return [];
  }
  const bracket = raw.indexOf('[', assign);
  if (bracket < 0) {
    return [];
  }
  let depth = 0;
  let inString = false;
  let escaped = false;
  let end = -1;
  for (let i = bracket; i < raw.length; i++) {
    const c = raw.charAt(i);
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (c === '\\') {
        escaped = true;
      } else if (c === '"') {
        inString = false;
      }
      continue;
    }
    if (c === '"') {
      inString = true;
    } else if (c === '[') {
      depth++;
    } else if (c === ']') {
      depth--;
      if (depth === 0) {
        end = i + 1;
        break;
      }
    }
  }
  if (end < 0) {
    return [];
  }
  const value = parseJsonValue(raw.substring(bracket, end));
  if (value === null || !Array.isArray(value)) {
    return [];
  }
  const arr = value as Object[];
  const out: CameraDevice[] = [];
  for (const el of arr) {
    if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
      continue;
    }
    const obj = el as Record<string, Object>;
    const sn = firstString(obj, ['sn', 'serial', 'device_sn', 'deviceSn']);
    if (sn.length < 4) {
      continue;
    }
    const title = firstString(obj, ['title', 'name', 'deviceName', 'alias', 'remark']);
    const model = firstString(obj, ['model', 'device_model', 'deviceModel', 'product_model']);
    const cover = firstString(obj, ['thumbnail', 'cover_url', 'coverUrl', 'img_url', 'pic_url']);
    const support = firstString(obj, ['support']);
    // __ipcs_data 的 status 是设备状态码（0=正常）不是在线态；只有显式 online 才作离线依据
    let online = true;
    const onlineValue = obj['online'];
    if (onlineValue !== null && onlineValue !== undefined) {
      const text = String(onlineValue).trim().toLowerCase();
      online = text !== '0' && text !== 'false' && text !== 'offline';
    }
    out.push(makeDevice(sn, title.length > 0 ? title : sn, model, cover, online, support));
  }
  return out;
}

/** 从 HTML 中按 SN 模式与播放链接提取设备（兜底）。 */
function parseHtmlDevices(html: string): CameraDevice[] {
  const found = new Map<string, CameraDevice>();

  // 第一优先：播放链接里的 sn= 参数
  const linkRegex = /(?:sn|serial|deviceSn)[=:]\s*["']?([0-9]{3,4}[A-Z][0-9A-Z]{8,16})/gi;
  let linkMatch = linkRegex.exec(html);
  while (linkMatch !== null) {
    const sn = linkMatch[1];
    if (!found.has(sn)) {
      const from = Math.max(0, linkMatch.index - 400);
      const to = Math.min(html.length, linkMatch.index + linkMatch[0].length + 400);
      const ctx = html.substring(from, to);
      const name = findNameInContext(ctx, sn);
      found.set(sn, makeDevice(sn, name, '', '', true, ''));
    }
    linkMatch = linkRegex.exec(html);
  }

  // 第二优先：裸 SN 模式扫描
  const snRegex = /\b[0-9]{3,4}[A-Z][0-9A-Z]{8,16}\b/g;
  let snMatch = snRegex.exec(html);
  while (snMatch !== null) {
    const sn = snMatch[0];
    if (!found.has(sn)) {
      const from = Math.max(0, snMatch.index - 600);
      const to = Math.min(html.length, snMatch.index + sn.length + 600);
      const ctx = html.substring(from, to);
      const name = findNameInContext(ctx, sn);
      const cover = findCoverInContext(ctx);
      const offline = ctx.indexOf('不在线') >= 0 || ctx.indexOf('离线') >= 0;
      found.set(sn, makeDevice(sn, name, '', cover, !offline, ''));
    }
    snMatch = snRegex.exec(html);
  }

  const list: CameraDevice[] = [];
  found.forEach((device: CameraDevice) => {
    list.push(device);
  });
  return list;
}

function findNameInContext(ctx: string, sn: string): string {
  const attrRegex = /(?:data-name|data-title|data-device-name|data-alias|title|alt|name)\s*=\s*["']([^"']{1,40})["']/gi;
  let m = attrRegex.exec(ctx);
  while (m !== null) {
    const candidate = m[1].trim();
    if (candidate.length > 0 && candidate.toLowerCase() !== sn.toLowerCase() && candidate.indexOf('http') < 0) {
      return candidate;
    }
    m = attrRegex.exec(ctx);
  }
  const classRegex = /class\s*=\s*["'][^"']*(?:name|title|alias|remark)[^"']*["'][^>]*>\s*([^<>{}\s][^<]{0,30})</gi;
  m = classRegex.exec(ctx);
  if (m !== null) {
    const candidate = m[1].trim();
    if (candidate.length > 0 && candidate.toLowerCase() !== sn.toLowerCase()) {
      return candidate;
    }
  }
  const labelRegex = /(?:名称|备注|别名)\s*[:：]\s*([^\s<>"]{1,30})/g;
  m = labelRegex.exec(ctx);
  if (m !== null) {
    const candidate = m[1].trim();
    if (candidate.length > 0 && candidate.toLowerCase() !== sn.toLowerCase()) {
      return candidate;
    }
  }
  return sn;
}

function findCoverInContext(ctx: string): string {
  const imgRegex = /<img[^>]+src\s*=\s*["']([^"']+)["']/gi;
  let first = '';
  let m = imgRegex.exec(ctx);
  while (m !== null) {
    const src = m[1];
    if (first.length === 0) {
      first = src;
    }
    const lower = src.toLowerCase();
    if (lower.indexOf('snap') >= 0 || lower.indexOf('cover') >= 0 || lower.indexOf('pic') >= 0 ||
      lower.indexOf('qhimg') >= 0 || lower.indexOf('qhmsg') >= 0) {
      return src;
    }
    m = imgRegex.exec(ctx);
  }
  return first;
}

/** 把设备列表编码成缓存 JSON（对应 Android 版 CaptureStore.encodeDevices）。 */
export function encodeDevices(devices: CameraDevice[]): string {
  const arr: Record<string, Object>[] = [];
  for (const d of devices) {
    const rec: Record<string, Object> = {};
    rec['sn'] = d.serial;
    rec['name'] = d.displayName();
    rec['model'] = d.model;
    rec['online'] = d.online ? 1 : 0;
    rec['cover_url'] = d.coverUrl;
    rec['support'] = d.support;
    arr.push(rec);
  }
  return JSON.stringify(arr);
}

/** 从缓存 JSON 恢复设备列表。 */
export function decodeDevices(json: string): CameraDevice[] {
  const out: CameraDevice[] = [];
  if (json.trim().length === 0) {
    return out;
  }
  const value = parseJsonValue(json);
  if (value === null || !Array.isArray(value)) {
    return out;
  }
  const arr = value as Object[];
  for (const el of arr) {
    if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
      continue;
    }
    const obj = el as Record<string, Object>;
    const sn = firstString(obj, ['sn']);
    if (sn.length === 0) {
      continue;
    }
    const name = firstString(obj, ['name']);
    const model = firstString(obj, ['model']);
    const cover = firstString(obj, ['cover_url']);
    const support = firstString(obj, ['support']);
    const online = readOnline(obj['online']);
    out.push(makeDevice(sn, name.length > 0 ? name : sn, model, cover, online, support));
  }
  return out;
}
