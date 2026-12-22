import { http } from '@kit.NetworkKit';
import { LivePlayInfo, Session } from '../model/Models';
import { parseCookiePairs, putAllAbsent } from './CookieUtil';
import { firstString, jsonInt, parseJsonObject } from './JsonUtil';

/**
 * 实时预览接口（对应 Android 版 data/sdcard/CardRecordApi.kt 中的 playV2 链路）。
 *
 * Android 版走智汇云 QHVC 原生 SDK 的 P2P 通道；鸿蒙 NEXT 无法加载 Android 的 .so / dex，
 * 但官方 `/app/playV2` 除了 relay 授权信息外还会返回 `flashUrl` 与 `playKey`：
 *  - `flashUrl` 是一条标准 HTTP-FLV 直播流（https://flv-live.jia.360.cn/live_jia_personal/xxx.flv）；
 *  - `playKey` 是 360 私密流（`_LC_RE_...`）的媒体解密密钥，H.264/AAC 负载用它加密。
 * 因此实时预览需要把 `flashUrl` + `playKey` 交给官方网页播放器 QhwwPlayer（WASM 解密）播放，
 * 见 ui/LivePreview.ets 与 resources/rawfile/live_player.html。
 */

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';

/** 官方 App 用 q5 域，失败回退网页域。 */
const RELAY_HOSTS: string[] = ['q5.jia.360.cn', 'my.jia.360.cn'];

/**
 * 组装 /app/* 接口 Cookie：保留网页登录原始 Cookie，并补 `sid` 别名。
 * 与 Android 版 CardRecordApi.buildCookie 保持一致。
 */
export function buildWebCookie(session: Session): string {
  const pairs = new Map<string, string>();
  putAllAbsent(pairs, parseCookiePairs(session.rawCookie));
  putAllAbsent(pairs, parseCookiePairs(session.cookieHeader()));
  let webSid = '';
  const existing = pairs.get('jia_web_sid');
  if (existing !== undefined && existing.length > 0) {
    webSid = existing;
  } else if (session.jiaWebSid.length > 0) {
    webSid = session.jiaWebSid;
  }
  if (webSid.length > 0) {
    if (!pairs.has('jia_web_sid')) {
      pairs.set('jia_web_sid', webSid);
    }
    const sid = pairs.get('sid');
    if (sid === undefined || sid.length === 0) {
      pairs.set('sid', webSid);
    }
  }
  const parts: string[] = [];
  pairs.forEach((value: string, key: string) => {
    parts.push(key + '=' + value);
  });
  return parts.join('; ');
}

/** 把 http 直播地址升级为 https（实测 https 同样可用，避免明文 HTTP 限制）。 */
function preferHttps(url: string): string {
  if (url.startsWith('http://')) {
    return 'https://' + url.substring('http://'.length);
  }
  if (url.startsWith('//')) {
    return 'https:' + url;
  }
  return url;
}

export class LiveApi {
  /** 调官方 playV2 获取实时预览的 HTTP-FLV 地址（flashUrl）与解密密钥（playKey）。 */
  async fetchPlayInfo(session: Session, sn: string): Promise<LivePlayInfo> {
    if (!session.isLoggedIn()) {
      throw new Error('缺少 360 登录凭据，请重新登录');
    }
    if (sn.trim().length === 0) {
      throw new Error('设备序列号为空');
    }
    const cookie = buildWebCookie(session);
    if (cookie.length === 0) {
      throw new Error('登录 Cookie 为空，请重新登录');
    }
    let lastErr = '';
    for (const host of RELAY_HOSTS) {
      try {
        const info = await this.requestPlayV2(host, cookie, sn);
        if (info.flashUrl.length > 0) {
          return info;
        }
      } catch (e) {
        const err = e as Error;
        lastErr = err.message !== undefined ? err.message : '获取直播地址失败';
      }
    }
    throw new Error('获取直播地址失败：' + (lastErr.length > 0 ? lastErr : '官方接口无返回'));
  }

  private async requestPlayV2(host: string, cookie: string, sn: string): Promise<LivePlayInfo> {
    const taskId = 'task_' + Date.now().toString();
    const url = 'https://' + host + '/app/playV2?sn=' + encodeURIComponent(sn) +
      '&mode=1&timePoint=0&taskid=' + taskId + '&from=mpc_smart_har';
    const req = http.createHttp();
    try {
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.POST,
        header: {
          'Cookie': cookie,
          'User-Agent': UA,
          'Accept': 'application/json, text/plain, */*',
          'Referer': 'https://my.jia.360.cn/web/myList',
        },
        extraData: '',
        expectDataType: http.HttpDataType.STRING,
        connectTimeout: 12000,
        readTimeout: 15000,
      };
      let resp: http.HttpResponse;
      try {
        resp = await req.request(url, options);
      } catch (e) {
        const err = e as Error;
        throw new Error(err.message !== undefined ? err.message : '网络请求失败');
      }
      const text: string = typeof resp.result === 'string' ? resp.result as string : '';
      if (resp.responseCode < 200 || resp.responseCode >= 300) {
        throw new Error('HTTP ' + resp.responseCode + '：' + text.substring(0, 120));
      }
      const obj = parseJsonObject(text);
      if (obj === null) {
        throw new Error('playV2 返回非 JSON：' + text.substring(0, 120));
      }
      const code = jsonInt(obj, 'errorCode', -1);
      if (code !== 0) {
        const msg = firstString(obj, ['errorMsg']);
        throw new Error(msg.length > 0 ? msg : 'errorCode=' + code);
      }
      let flashUrl = preferHttps(firstString(obj, ['flashUrl']));
      if (flashUrl.length === 0) {
        // 与官方网页控制台 mylist.js 一致：flashUrl 缺失时用 relayStream 拼直播地址
        const relayStream = firstString(obj, ['relayStream']);
        if (relayStream.length > 0) {
          flashUrl = 'https://flv-live.jia.360.cn/live_jia_personal/' + relayStream + '.flv';
        }
      }
      const playKey = firstString(obj, ['playKey']);
      return new LivePlayInfo(flashUrl, playKey);
    } finally {
      req.destroy();
    }
  }
}
