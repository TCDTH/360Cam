import { http } from '@kit.NetworkKit';
import { util } from '@kit.ArkTS';
import {
  CloudEvent,
  IotInvokeResult,
  ReplayException,
  Session
} from '../model/Models';
import {
  firstString,
  jsonArray,
  jsonBool,
  jsonInt,
  jsonObject,
  parseJsonObject,
  walkJson
} from './JsonUtil';
import { md5Hex } from './Md5';

/**
 * 回放与 IoT 接口（对应 Android 版 ReplayApi.kt）。
 *
 * 复现微信小程序 app.home.360.cn 的登录与签名链路：
 * 网页 Q/T → jws(Q,T) 调 /v1/app/login 换 sid → jws(Q,T,sid) 调业务接口。
 * 签名：sign = MD5(appKey + m2 + sign_ts + sign_no + appSecret)。
 */

const BASE_URL = 'https://app.home.360.cn';
const APP_KEY = 'homewechat';
const APP_SECRET = 'qihu_wechat_e728347ecb65eadbfccea8cad3f1cc00_360';
const M2 = 'eb1049380a543894c8ef9cd015c34c75';
const APP_VER = '3.0.0';
const WEB_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';

/** 服务端判定 sid 失效（账号互踢/过期）的错误码。 */
const SID_EXPIRED_CODES: number[] = [100003, 102003, 102004, 101997, 101998, 101999, 102000, 102001];

class SidEntry {
  ts: number = 0;
  sid: string = '';

  constructor(ts: number, sid: string) {
    this.ts = ts;
    this.sid = sid;
  }
}

class RawResponse {
  status: number = 0;
  body: string = '';

  constructor(status: number, body: string) {
    this.status = status;
    this.body = body;
  }
}

function makeSign(ts: string, no: string): string {
  return md5Hex(APP_KEY + M2 + ts + no + APP_SECRET);
}

function makeJws(q: string, t: string, sid: string = ''): string {
  const json = sid.length === 0
    ? '{"Q":"' + q + '","T":"' + t + '"}'
    : '{"Q":"' + q + '","T":"' + t + '","sid":"' + sid + '"}';
  const bytes = new util.TextEncoder().encodeInto(json);
  return new util.Base64Helper().encodeToStringSync(bytes);
}

class TsNo {
  ts: string = '';
  no: string = '';

  constructor(ts: string, no: string) {
    this.ts = ts;
    this.no = no;
  }
}

function freshTsNo(): TsNo {
  const ts = Math.floor(Date.now() / 1000).toString();
  const no = Math.ceil(Math.random() * 99999999999).toString();
  return new TsNo(ts, no);
}

function commonParams(ts: string, no: string): string {
  const sign = makeSign(ts, no);
  return 'appkey=' + APP_KEY + '&sign_ts=' + ts + '&sign_no=' + no + '&appver=' + APP_VER + '&m2=' + M2 +
    '&sign=' + sign + '&ci_brand=microsoft&ci_model=microsoft' +
    '&ci_osver=' + encodeURIComponent('Windows 11 x64') +
    '&ci_lang=zh-CN&app_type_id=6';
}

function enc(v: string): string {
  return encodeURIComponent(v);
}

function replayError(code: number, rawMsg: string): ReplayException {
  let msg = rawMsg;
  if (code === 1000) {
    msg = '签名重放，请重试';
  } else if (code === 100003 || code === 102004 || code === 101997 || code === 101998 ||
    code === 101999 || code === 102000 || code === 102001) {
    msg = '360 登录已过期，请重新登录';
  } else if (code === 1009) {
    msg = '签名参数缺失';
  } else if (msg.length === 0) {
    msg = '接口错误';
  }
  return new ReplayException(code, msg + '（code=' + code + '）');
}

function toDashDate(date: string): string {
  if (date.length === 8 && /^\d{8}$/.test(date)) {
    return date.substring(0, 4) + '-' + date.substring(4, 6) + '-' + date.substring(6, 8);
  }
  return date;
}

function pad2(n: number): string {
  return n < 10 ? '0' + n.toString() : n.toString();
}

function formatYmd(ms: number): string {
  const d = new Date(ms);
  return d.getFullYear().toString() + pad2(d.getMonth() + 1) + pad2(d.getDate());
}

function parseTime(raw: string): number {
  const t = raw.trim();
  if (t.length === 0) {
    return -1;
  }
  const numeric = Number(t);
  if (!Number.isNaN(numeric) && Number.isFinite(numeric)) {
    const v = Math.trunc(numeric);
    if (v <= 0) {
      return -1;
    }
    return v < 100000000000 ? v * 1000 : v;
  }
  const dash = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})$/.exec(t);
  if (dash !== null) {
    const ms = new Date(Number(dash[1]), Number(dash[2]) - 1, Number(dash[3]),
      Number(dash[4]), Number(dash[5]), Number(dash[6])).getTime();
    return Number.isNaN(ms) ? -1 : ms;
  }
  const slash = /^(\d{4})\/(\d{2})\/(\d{2})[ T](\d{2}):(\d{2}):(\d{2})$/.exec(t);
  if (slash !== null) {
    const ms = new Date(Number(slash[1]), Number(slash[2]) - 1, Number(slash[3]),
      Number(slash[4]), Number(slash[5]), Number(slash[6])).getTime();
    return Number.isNaN(ms) ? -1 : ms;
  }
  const compact = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})$/.exec(t);
  if (compact !== null) {
    const ms = new Date(Number(compact[1]), Number(compact[2]) - 1, Number(compact[3]),
      Number(compact[4]), Number(compact[5]), Number(compact[6])).getTime();
    return Number.isNaN(ms) ? -1 : ms;
  }
  return -1;
}

function isHttpUrl(url: string): boolean {
  return url.startsWith('http') || url.startsWith('//');
}

export class ReplayApi {
  /** 同一账号（Q/T）的 sid 复用，避免云台连续转动 4Hz 脉冲每次都重新登录。 */
  private sidCache: Map<string, SidEntry> = new Map();

  // ====================== 基础请求 ======================

  private async send(url: string, method: http.RequestMethod, body: string | null,
    session: Session, sid: string, form: boolean): Promise<RawResponse> {
    const req = http.createHttp();
    try {
      const header: Record<string, string> = {
        'Authorization': 'jws ' + makeJws(session.q, session.t, sid),
        'User-Agent': WEB_UA,
        'Accept': 'application/json, text/plain, */*',
      };
      if (form) {
        header['Content-Type'] = 'application/x-www-form-urlencoded';
      }
      const options: http.HttpRequestOptions = {
        method: method,
        header: header,
        expectDataType: http.HttpDataType.STRING,
        connectTimeout: 15000,
        readTimeout: 20000,
      };
      if (body !== null) {
        options.extraData = body;
      }
      let resp: http.HttpResponse;
      try {
        resp = await req.request(url, options);
      } catch (e) {
        const err = e as Error;
        throw new Error(err.message !== undefined ? err.message : '网络请求失败');
      }
      const text: string = typeof resp.result === 'string' ? resp.result as string : '';
      return new RawResponse(resp.responseCode, text);
    } finally {
      req.destroy();
    }
  }

  private async executeJson(url: string, method: http.RequestMethod, body: string | null,
    session: Session, sid: string, form: boolean, label: string, useDataError: boolean): Promise<Record<string, Object>> {
    const resp = await this.send(url, method, body, session, sid, form);
    if (resp.status < 200 || resp.status >= 300) {
      throw new ReplayException(resp.status,
        label + ' HTTP ' + resp.status + '：' + resp.body.substring(0, 120));
    }
    const obj = parseJsonObject(resp.body);
    if (obj === null) {
      throw new ReplayException(-1, label + '返回异常：' + resp.body.substring(0, 120));
    }
    const code = jsonInt(obj, 'code', 0);
    if (code !== 0) {
      if (useDataError) {
        const data = jsonObject(obj, 'data');
        const errno = jsonInt(data, 'errno', code);
        let errmsg = firstString(data, ['errmsg']);
        if (errmsg.length === 0) {
          errmsg = firstString(obj, ['msg']);
        }
        if (errmsg.length === 0) {
          errmsg = '设备操作失败';
        }
        throw new ReplayException(errno !== 0 ? errno : code, errmsg);
      }
      throw replayError(code, firstString(obj, ['msg']));
    }
    return obj;
  }

  private requireLogin(session: Session, message: string = '缺少 360 登录凭据，请重新登录'): void {
    if (session.q.trim().length === 0 || session.t.trim().length === 0) {
      throw new ReplayException(452, message);
    }
  }

  private async exchangeSid(url: string, session: Session): Promise<string> {
    const obj = await this.executeJson(url, http.RequestMethod.POST, '', session, '', true, '登录接口', false);
    const data = jsonObject(obj, 'data');
    let sid = firstString(data, ['sid']);
    if (sid.length === 0) {
      sid = firstString(data, ['home_sid']);
    }
    return sid;
  }

  /** 用网页 Q/T 换取一次全新的 sid（不走缓存）。 */
  private async loginSid(session: Session): Promise<string> {
    const tsNo = freshTsNo();
    const sid = await this.exchangeSid(BASE_URL + '/v1/app/login?' + commonParams(tsNo.ts, tsNo.no), session);
    if (sid.length === 0) {
      throw new ReplayException(100003, '换取回放登录态失败（sid 为空）');
    }
    return sid;
  }

  private async iotSid(session: Session): Promise<string> {
    const key = session.q + '|' + session.t;
    const now = Date.now();
    const cached = this.sidCache.get(key);
    if (cached !== undefined && now - cached.ts < 10 * 60 * 1000 && cached.sid.length > 0) {
      return cached.sid;
    }
    const tsNo = freshTsNo();
    const sid = await this.exchangeSid(BASE_URL + '/v1/app/login?' + commonParams(tsNo.ts, tsNo.no), session);
    if (sid.length > 0) {
      this.sidCache.set(key, new SidEntry(now, sid));
    }
    return sid;
  }

  private async requireIotSid(session: Session): Promise<string> {
    const sid = await this.iotSid(session);
    if (sid.length === 0) {
      throw new ReplayException(100003, '换取登录态失败（sid 为空）');
    }
    return sid;
  }

  private async withSidRetry<T>(session: Session, block: () => Promise<T>): Promise<T> {
    try {
      return await block();
    } catch (e) {
      if (e instanceof ReplayException) {
        const err = e as ReplayException;
        if (SID_EXPIRED_CODES.indexOf(err.code) >= 0) {
          this.sidCache.delete(session.q + '|' + session.t);
          return await block();
        }
      }
      if (e instanceof Error) {
        throw e as Error;
      }
      throw new Error('请求失败');
    }
  }

  // ====================== 回放 / 播放地址 ======================

  /**
   * 把 message/list 返回的 sign= 地址换成可直接 GET 的 AWS4 预签名地址。
   * 已是预签名地址时原样返回。
   */
  async resolvePlayUrl(session: Session, sn: string, rawUrl: string): Promise<string> {
    if (rawUrl.length === 0) {
      return '';
    }
    if (rawUrl.indexOf('X-Amz-Signature=') >= 0 || rawUrl.indexOf('X-Amz-Algorithm=') >= 0) {
      return rawUrl;
    }
    this.requireLogin(session);
    const sid = await this.loginSid(session);
    const tsNo = freshTsNo();
    const url = BASE_URL + '/v1/oss/get_play_url?' + commonParams(tsNo.ts, tsNo.no) + '&url=' + enc(rawUrl);
    const obj = await this.executeJson(url, http.RequestMethod.GET, null, session, sid, false, '播放地址接口', false);
    const data = jsonObject(obj, 'data');
    let playUrl = firstString(data, ['url']);
    if (playUrl.length === 0) {
      throw new ReplayException(-1, '播放地址为空');
    }
    if (playUrl.startsWith('//')) {
      playUrl = 'https:' + playUrl;
    }
    return playUrl;
  }

  /** 拉取某设备某天（yyyyMMdd）的回放列表，自动翻页并按日期过滤。 */
  async getPlaybackEvents(session: Session, sn: string, date: string): Promise<Record<string, Object>> {
    this.requireLogin(session, '缺少 360 登录凭据，请重新登录');
    const sid = await this.loginSid(session);
    const dateParam = toDashDate(date);
    const allItems: Object[] = [];
    let nextid = '';
    let pages = 0;
    while (true) {
      const page = await this.fetchListPage(session, sid, sn, dateParam, nextid);
      const data = jsonObject(page, 'data');
      const items = jsonArray(data, 'items');
      if (items !== null) {
        for (const item of items) {
          allItems.push(item);
        }
      }
      const next = firstString(data, ['nextid']);
      nextid = next.length > 0 && next !== '0' ? next : '';
      pages++;
      if (nextid.length === 0 || pages >= 6) {
        break;
      }
    }
    const dataObj: Record<string, Object> = {};
    dataObj['items'] = filterItems(allItems, date);
    const root: Record<string, Object> = {};
    root['code'] = 0;
    root['data'] = dataObj;
    return root;
  }

  private async fetchListPage(session: Session, sid: string, sn: string, dateParam: string,
    nextid: string): Promise<Record<string, Object>> {
    let lastErr: ReplayException | null = null;
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        const tsNo = freshTsNo();
        let url = BASE_URL + '/v2/message/list?' + commonParams(tsNo.ts, tsNo.no);
        url += '&device_name=' + enc(sn);
        url += '&date=' + dateParam;
        url += '&is_rollover=2&limit=200';
        if (nextid.length > 0) {
          url += '&nextid=' + enc(nextid);
        }
        return await this.fetchList(url, session, sid);
      } catch (e) {
        if (e instanceof ReplayException) {
          const err = e as ReplayException;
          lastErr = err;
          if (err.code !== 1000 || attempt === 1) {
            throw err;
          }
        } else {
          throw e as Error;
        }
      }
    }
    if (lastErr !== null) {
      throw lastErr;
    }
    throw new ReplayException(-1, '回放接口请求失败');
  }

  private async fetchList(url: string, session: Session, sid: string): Promise<Record<string, Object>> {
    return this.executeJson(url, http.RequestMethod.GET, null, session, sid, false, '回放接口', false);
  }

  /** 宽松递归解析事件，兼容老接口字段与小程序 tdata.video.url 格式。 */
  parseEvents(root: Object): CloudEvent[] {
    const out = new Map<string, CloudEvent>();
    walkJson(root, (obj: Record<string, Object>) => {
      const td = jsonObject(obj, 'tdata');
      let vObj = jsonObject(td, 'video');
      if (vObj === null) {
        vObj = jsonObject(obj, 'video');
      }

      let video = firstString(obj, ['videoUrl', 'video_url', 'playUrl', 'play_url', 'mp4Url', 'url']);
      if (!isHttpUrl(video)) {
        video = vObj !== null ? firstString(vObj, ['url']) : '';
      }
      if (!isHttpUrl(video)) {
        return;
      }

      let imgObj = jsonObject(td, 'image');
      if (imgObj === null) {
        imgObj = jsonObject(obj, 'image');
      }
      let thumb = firstString(obj, ['thumbUrl', 'thumb_url', 'imgUrl', 'img_url', 'picUrl', 'pic_url', 'coverUrl', 'cover_url', 'thumbnail']);
      if (!isHttpUrl(thumb)) {
        thumb = imgObj !== null ? firstString(imgObj, ['url']) : '';
      }

      let timeRaw = firstString(obj, ['eventTime', 'event_time', 'startTime', 'beginTime', 'time', 'date']);
      if (timeRaw.length === 0 && td !== null) {
        timeRaw = firstString(td, ['ctime', 'ctime_ms']);
      }
      const ms = parseTime(timeRaw);
      if (ms < 0) {
        return;
      }

      let title = firstString(obj, ['eventName', 'title', 'content', 'desc']);
      if (title.length === 0 && td !== null) {
        title = firstString(td, ['title']);
      }
      if (title.length === 0) {
        title = '云录像';
      }

      let duration = jsonInt(vObj, 'duration', 0);
      if (duration === 0) {
        const rawDuration = firstString(obj, ['duration', 'length']);
        if (rawDuration.length > 0) {
          const parsed = Number(rawDuration);
          if (!Number.isNaN(parsed)) {
            duration = Math.trunc(parsed);
          }
        }
      }
      if (duration > 1000) {
        duration = Math.floor(duration / 1000);
      }
      if (duration < 0) {
        duration = 0;
      }

      if (!out.has(video)) {
        const ev = new CloudEvent();
        ev.title = title;
        ev.videoUrl = video;
        ev.thumbUrl = thumb;
        ev.eventTime = ms;
        ev.durationSec = duration;
        out.set(video, ev);
      }
    });

    const list: CloudEvent[] = [];
    out.forEach((ev: CloudEvent) => {
      list.push(ev);
    });
    list.sort((a: CloudEvent, b: CloudEvent) => b.eventTime - a.eventTime);
    return list;
  }

  // ====================== IoT 设备 / 属性 / 分组 ======================

  /** 官方 IoT 设备列表：返回 device_name(sn) → product_key。 */
  async getIotProductKeys(session: Session): Promise<Map<string, string>> {
    this.requireLogin(session);
    const sid = await this.requireIotSid(session);
    const tsNo = freshTsNo();
    const url = BASE_URL + '/v1/iot/device/list?bind_type=0&' + commonParams(tsNo.ts, tsNo.no);
    const obj = await this.executeJson(url, http.RequestMethod.GET, null, session, sid, false, '设备列表接口', false);
    const devices = jsonArray(jsonObject(obj, 'data'), 'devices');
    const map = new Map<string, string>();
    if (devices === null) {
      return map;
    }
    for (const el of devices) {
      if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
        continue;
      }
      const d = el as Record<string, Object>;
      const sn = firstString(d, ['device_name']);
      const pk = firstString(d, ['product_key']);
      if (sn.length > 0 && pk.length > 0) {
        map.set(sn, pk);
      }
    }
    return map;
  }

  /** 调用 IoT 物模型服务（TSL service invoke）。 */
  async invokeIotService(session: Session, productKey: string, deviceName: string, identifier: string,
    inputJson: string, async: boolean = false, timeoutSec: number = 7): Promise<IotInvokeResult> {
    return this.withSidRetry<IotInvokeResult>(session, async () => {
      return this.invokeIotServiceOnce(session, productKey, deviceName, identifier, inputJson, async, timeoutSec);
    });
  }

  private async invokeIotServiceOnce(session: Session, productKey: string, deviceName: string, identifier: string,
    inputJson: string, async: boolean, timeoutSec: number): Promise<IotInvokeResult> {
    this.requireLogin(session);
    const sid = await this.requireIotSid(session);
    const tsNo = freshTsNo();
    const path = async ? '/v1/iot/device/invoke_service_async' : '/v1/iot/device/invoke_service';
    const url = BASE_URL + path + '?' + commonParams(tsNo.ts, tsNo.no);
    const form = 'product_key=' + enc(productKey) + '&device_name=' + enc(deviceName) +
      '&identifier=' + enc(identifier) + '&input=' + enc(inputJson) + '&timeout=' + timeoutSec.toString();
    const obj = await this.executeJson(url, http.RequestMethod.POST, form, session, sid, true, '设备服务接口', true);
    const data = jsonObject(obj, 'data');
    if (async) {
      const errno = jsonInt(data, 'errno', 0);
      if (errno !== 0) {
        throw new ReplayException(errno, '设备操作失败（errno=' + errno + '）');
      }
      return new IotInvokeResult(0, '');
    }
    const resultStr = firstString(data, ['result']);
    const resultObj = parseJsonObject(resultStr);
    const errorNo = jsonInt(resultObj, 'ErrorNO', 0);
    let dataStr = '';
    if (resultObj !== null) {
      const dataEl = resultObj['Data'];
      if (dataEl !== null && dataEl !== undefined) {
        if (typeof dataEl === 'string') {
          dataStr = dataEl as string;
        } else if (typeof dataEl === 'number' || typeof dataEl === 'boolean') {
          dataStr = String(dataEl);
        } else {
          dataStr = JSON.stringify(dataEl);
        }
      }
    }
    return new IotInvokeResult(errorNo, dataStr);
  }

  /** 带 jws 认证的 IoT GET 请求。 */
  private async iotGet(session: Session, path: string, query: string = ''): Promise<Record<string, Object>> {
    return this.withSidRetry<Record<string, Object>>(session, async () => {
      const sid = await this.requireIotSid(session);
      const tsNo = freshTsNo();
      let url = BASE_URL + path + '?' + commonParams(tsNo.ts, tsNo.no);
      if (query.length > 0) {
        url += '&' + query;
      }
      return this.executeJson(url, http.RequestMethod.GET, null, session, sid, false, '接口', false);
    });
  }

  /** 带 jws 认证的 IoT POST form 请求。 */
  private async iotPostForm(session: Session, path: string, form: string): Promise<Record<string, Object>> {
    return this.withSidRetry<Record<string, Object>>(session, async () => {
      const sid = await this.requireIotSid(session);
      const tsNo = freshTsNo();
      const url = BASE_URL + path + '?' + commonParams(tsNo.ts, tsNo.no);
      return this.executeJson(url, http.RequestMethod.POST, form, session, sid, true, '接口', true);
    });
  }

  /** 读取设备物模型属性（get_property）：返回 identifier → 值。 */
  async getIotProperty(session: Session, productKey: string, deviceName: string): Promise<Record<string, Object>> {
    const obj = await this.iotGet(session, '/v1/iot/device/get_property',
      'product_key=' + enc(productKey) + '&device_name=' + enc(deviceName));
    const resultStr = firstString(jsonObject(obj, 'data'), ['result']);
    const parsed = parseJsonObject(resultStr);
    if (parsed === null) {
      const empty: Record<string, Object> = {};
      return empty;
    }
    return parsed;
  }

  /** 写入设备物模型属性（set_property）。 */
  async setIotProperty(session: Session, productKey: string, deviceName: string, itemsJson: string): Promise<string> {
    const obj = await this.iotPostForm(session, '/v1/iot/device/set_property',
      'product_key=' + enc(productKey) + '&device_name=' + enc(deviceName) + '&items=' + enc(itemsJson));
    return firstString(jsonObject(obj, 'data'), ['result']);
  }

  /** 设备基础信息（get_info）：设备名称/产品名/型号/固件版本/角色等。 */
  async getIotDeviceInfo(session: Session, productKey: string, deviceName: string): Promise<Record<string, Object>> {
    const obj = await this.iotGet(session, '/v1/iot/device/get_info',
      'product_key=' + enc(productKey) + '&device_name=' + enc(deviceName));
    const data = jsonObject(obj, 'data');
    if (data === null) {
      const empty: Record<string, Object> = {};
      return empty;
    }
    return data;
  }

  /** 账号下全部分组（get_group_list）。 */
  async getIotGroupList(session: Session): Promise<Object[]> {
    const obj = await this.iotGet(session, '/v1/iot/group/get_group_list');
    const list = jsonArray(jsonObject(obj, 'data'), 'list');
    return list !== null ? list : [];
  }

  /** 设备当前所属分组（get_device_groups）。 */
  async getIotDeviceGroups(session: Session, productKey: string, deviceName: string): Promise<Object[]> {
    const obj = await this.iotGet(session, '/v1/iot/group/get_device_groups',
      'product_key=' + enc(productKey) + '&device_name=' + enc(deviceName));
    const list = jsonArray(jsonObject(obj, 'data'), 'list');
    return list !== null ? list : [];
  }

  /** 把设备移动到新分组：先从旧分组移除（若已知），再加入新分组。 */
  async moveIotDeviceGroup(session: Session, productKey: string, deviceName: string,
    fromGroupId: string, toGroupId: string): Promise<void> {
    const safeName = deviceName.replace(/"/g, '');
    const safeKey = productKey.replace(/"/g, '');
    const devices = '[{"device_name":"' + safeName + '","product_key":"' + safeKey + '"}]';
    if (fromGroupId.length > 0 && fromGroupId !== toGroupId) {
      try {
        await this.iotPostForm(session, '/v1/iot/group/del_device',
          'product_key=' + enc(productKey) + '&group_id=' + enc(fromGroupId) + '&devices=' + enc(devices));
      } catch (e) {
        // 旧分组移除失败不阻塞加入新分组
      }
    }
    await this.iotPostForm(session, '/v1/iot/group/add_device',
      'product_key=' + enc(productKey) + '&group_id=' + enc(toGroupId) + '&devices=' + enc(devices));
  }

  /** 新建分组，返回 group_id。 */
  async createIotGroup(session: Session, name: string): Promise<string> {
    const obj = await this.iotPostForm(session, '/v1/iot/group/create_group', 'group_name=' + enc(name));
    return firstString(jsonObject(obj, 'data'), ['group_id']);
  }
}

/** 按 yyyyMMdd 过滤 items，保持结构供 parseEvents 复用。 */
function filterItems(items: Object[], date: string): Object[] {
  const out: Object[] = [];
  for (const el of items) {
    if (el === null || el === undefined || typeof el !== 'object' || Array.isArray(el)) {
      continue;
    }
    const obj = el as Record<string, Object>;
    const td = jsonObject(obj, 'tdata');
    const ctimeRaw = firstString(td, ['ctime']);
    if (ctimeRaw.length === 0) {
      continue;
    }
    const ctime = Number(ctimeRaw);
    if (Number.isNaN(ctime)) {
      continue;
    }
    if (formatYmd(ctime * 1000) === date) {
      out.push(el);
    }
  }
  return out;
}

// 兼容保留：供外部读取布尔/数字属性的小工具
export function eventBool(obj: Record<string, Object>, key: string, fallback: boolean = false): boolean {
  return jsonBool(obj, key, fallback);
}
