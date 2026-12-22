import { http } from '@kit.NetworkKit';
import { LoginOutcome, Session } from '../model/Models';
import { cookieValue, parseCookiePairs, putAllAbsent } from './CookieUtil';
import { firstString, parseJsonObject } from './JsonUtil';
import { md5Hex } from './Md5';

/**
 * 360 账号密码登录（主登录方式，对应 Android 版 LoginApi.kt）。
 *
 * 流程：getToken → POST 登录（password=md5(明文)）→ 解析 JSONP 里的 s（登录 Cookie 串）
 * → 组装 Session（Q/T/jia_web_sid）并保存。
 */

const LOGIN_BASE = 'https://login.360.cn/';
const SRC = 'pcw_ipcam_live';
const QUC_SDK_VERSION = '7.3.10';
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';

class MemoryCookieJar {
  private store: Map<string, string> = new Map();

  /** 从 Set-Cookie 响应头里提取 name=value。 */
  saveFromSetCookie(header: string): void {
    const semi = header.indexOf(';');
    const first = semi >= 0 ? header.substring(0, semi) : header;
    const idx = first.indexOf('=');
    if (idx <= 0) {
      return;
    }
    const name = first.substring(0, idx).trim();
    const value = first.substring(idx + 1).trim();
    if (name.length > 0) {
      this.store.set(name, value);
    }
  }

  all(): Map<string, string> {
    return this.store;
  }

  header(): string {
    const parts: string[] = [];
    this.store.forEach((value: string, key: string) => {
      if (value.length > 0) {
        parts.push(`${key}=${value}`);
      }
    });
    return parts.join('; ');
  }
}

interface HttpResult {
  status: number;
  body: string;
  header: Object | null;
}

export class LoginApi {
  private jar: MemoryCookieJar = new MemoryCookieJar();

  /** 账号密码登录；图形验证码 / 二次验证信息通过 LoginOutcome 返回。 */
  async login(account: string, password: string, captcha: string = '', smDeviceId: string = ''): Promise<LoginOutcome> {
    const acc = account.trim();
    if (acc.length === 0 || password.length === 0) {
      const empty = new LoginOutcome();
      empty.message = '请输入 360 账号和密码';
      return empty;
    }
    try {
      let token = '';
      try {
        token = await this.getToken(acc);
      } catch (e) {
        token = '';
      }
      const cb = 'QiUserJsonp' + Date.now();
      let form = 'src=' + SRC + '&from=' + SRC
        + '&charset=UTF-8&requestScema=https'
        + '&o=sso&m=login&lm=0&captFlag=1&rtype=data'
        + '&validatelm=0&isKeepAlive=false&captchaApp=i360'
        + '&quc_sdk_name=jssdk&quc_sdk_version=' + QUC_SDK_VERSION
        + '&userName=' + encodeURIComponent(acc)
        + '&password=' + md5Hex(password)
        + '&token=' + encodeURIComponent(token);
      if (smDeviceId.trim().length > 0) {
        form += '&smDeviceId=' + encodeURIComponent(smDeviceId.trim());
      }
      if (captcha.trim().length > 0) {
        form += '&captcha=' + encodeURIComponent(captcha.trim());
      }
      form += '&callback=' + cb + '&func=' + cb;

      const body = await this.httpPost(form);
      const json = this.parseJsonp(body);
      if (json === null) {
        const bad = new LoginOutcome();
        bad.message = '登录服务返回异常：' + body.substring(0, 120);
        return bad;
      }
      const errno = firstString(json, ['errno']);
      if (errno === '0') {
        const session = await this.buildSession(json);
        if (session !== null && session.isLoggedIn()) {
          const ok = new LoginOutcome();
          ok.ok = true;
          ok.message = '登录成功';
          ok.session = session;
          return ok;
        }
        const noSession = new LoginOutcome();
        noSession.message = '登录成功但未取得有效登录凭据，请重试';
        return noSession;
      }
      if (errno === 'login_captcha_001') {
        const out = new LoginOutcome();
        out.message = firstString(json, ['errmsg']);
        if (out.message.length === 0) {
          out.message = '请输入图形验证码';
        }
        out.captchaUrl = firstString(json, ['capturl']);
        return out;
      }
      let captchaType = '';
      const errdetail = json['errdetail'];
      if (errdetail !== null && errdetail !== undefined && typeof errdetail === 'object' && !Array.isArray(errdetail)) {
        captchaType = firstString(errdetail as Record<string, Object>, ['captchaType']);
      }
      if (errno === '78502' || captchaType.length > 0) {
        const out = new LoginOutcome();
        out.message = firstString(json, ['errmsg']);
        if (out.message.length === 0) {
          out.message = '360 要求完成安全验证';
        }
        out.needWeb = true;
        return out;
      }
      const out = new LoginOutcome();
      out.message = firstString(json, ['errmsg']);
      if (out.message.length === 0) {
        out.message = '登录失败（errno=' + errno + '）';
      }
      return out;
    } catch (e) {
      const out = new LoginOutcome();
      const err = e as Error;
      out.message = '登录请求异常：' + (err.message !== undefined ? err.message : '未知错误');
      return out;
    }
  }

  /** 下载图形验证码图片（返回原始字节，HTTPS 失败时回退 HTTP）。 */
  async loadCaptcha(url: string): Promise<ArrayBuffer | null> {
    const candidates: string[] = [url];
    const httpUrl = url.replace('https://', 'http://');
    if (httpUrl !== url) {
      candidates.push(httpUrl);
    }
    for (const u of candidates) {
      const req = http.createHttp();
      try {
        const header: Record<string, string> = {
          'User-Agent': UA,
          'Referer': 'https://my.jia.360.cn/',
        };
        const options: http.HttpRequestOptions = {
          method: http.RequestMethod.GET,
          header: header,
          expectDataType: http.HttpDataType.ARRAY_BUFFER,
          connectTimeout: 12000,
          readTimeout: 15000,
        };
        const resp = await req.request(u, options);
        if (resp.responseCode === 200 && resp.result !== null && resp.result !== undefined) {
          const buf = resp.result as ArrayBuffer;
          if (buf.byteLength > 0) {
            return buf;
          }
        }
      } catch (e) {
        // 尝试下一个候选地址
      } finally {
        req.destroy();
      }
    }
    return null;
  }

  private async getToken(account: string): Promise<string> {
    const url = LOGIN_BASE + '?o=sso&m=getToken'
      + '&userName=' + encodeURIComponent(account)
      + '&src=' + SRC + '&from=' + SRC
      + '&charset=UTF-8&requestScema=https'
      + '&quc_sdk_name=jssdk&quc_sdk_version=' + QUC_SDK_VERSION
      + '&func=cbToken';
    const res = await this.request(url, http.RequestMethod.GET, null, null);
    const json = this.parseJsonp(res.body);
    if (json === null) {
      return '';
    }
    return firstString(json, ['token']);
  }

  private async httpPost(form: string): Promise<string> {
    const header: Record<string, string> = {
      'User-Agent': UA,
      'Origin': 'https://my.jia.360.cn',
      'Referer': 'https://my.jia.360.cn/',
      'Accept': '*/*',
      'Content-Type': 'application/x-www-form-urlencoded',
    };
    const res = await this.request(LOGIN_BASE, http.RequestMethod.POST, form, header);
    return res.body;
  }

  private async request(url: string, method: http.RequestMethod, body: string | null,
    baseHeader: Record<string, string> | null): Promise<HttpResult> {
    const req = http.createHttp();
    try {
      const header: Record<string, string> = {};
      header['User-Agent'] = UA;
      if (baseHeader !== null) {
        const keys = Object.keys(baseHeader);
        for (const key of keys) {
          header[key] = baseHeader[key];
        }
      }
      const cookie = this.jar.header();
      if (cookie.length > 0) {
        header['Cookie'] = cookie;
      }
      let resp: http.HttpResponse;
      try {
        if (body !== null) {
          const options: http.HttpRequestOptions = {
            method: method,
            header: header,
            extraData: body,
            expectDataType: http.HttpDataType.STRING,
            connectTimeout: 12000,
            readTimeout: 15000,
          };
          resp = await req.request(url, options);
        } else {
          const options: http.HttpRequestOptions = {
            method: method,
            header: header,
            expectDataType: http.HttpDataType.STRING,
            connectTimeout: 12000,
            readTimeout: 15000,
          };
          resp = await req.request(url, options);
        }
      } catch (e) {
        const err = e as Error;
        throw new Error(err.message !== undefined ? err.message : '网络请求失败');
      }
      const bodyText: string = typeof resp.result === 'string' ? resp.result as string : '';
      const result: HttpResult = {
        status: resp.responseCode,
        body: bodyText,
        header: resp.header !== undefined ? resp.header as Object : null,
      };
      this.saveSetCookies(result.header);
      return result;
    } finally {
      req.destroy();
    }
  }

  private saveSetCookies(header: Object | null): void {
    if (header === null || header === undefined) {
      return;
    }
    const rec = header as Record<string, Object>;
    const keys = Object.keys(rec);
    for (const key of keys) {
      if (key.toLowerCase() !== 'set-cookie') {
        continue;
      }
      const value = rec[key];
      if (Array.isArray(value)) {
        const list = value as string[];
        for (const item of list) {
          this.jar.saveFromSetCookie(item);
        }
      } else if (typeof value === 'string') {
        this.jar.saveFromSetCookie(value as string);
      }
    }
  }

  /** 从 JSONP（func({...})）或裸 JSON 中提取 JSON 对象。 */
  private parseJsonp(body: string): Record<string, Object> | null {
    const start = body.indexOf('{');
    const end = body.lastIndexOf('}');
    if (start < 0 || end <= start) {
      return null;
    }
    return parseJsonObject(body.substring(start, end + 1));
  }

  /** errno=0 时：解析 s 中的登录 Cookie，组装 Session。 */
  private async buildSession(json: Record<string, Object>): Promise<Session | null> {
    const rawS = firstString(json, ['s']);
    const pairs = new Map<string, string>();
    if (rawS.length > 0) {
      let decoded = rawS;
      try {
        decoded = decodeURIComponent(rawS);
      } catch (e) {
        decoded = rawS;
      }
      putAllAbsent(pairs, parseCookiePairs(decoded, ';&'));
      // 顺手调用官方 setcookie 接口（如服务端通过 Set-Cookie 下发则进入 cookieJar）
      const setUrl = LOGIN_BASE + '?o=sso&m=setcookie'
        + '&s=' + encodeURIComponent(decoded)
        + '&src=' + SRC + '&from=' + SRC
        + '&charset=UTF-8&requestScema=https&func=cbSet';
      try {
        await this.request(setUrl, http.RequestMethod.GET, null, null);
      } catch (e) {
        // 忽略 setcookie 失败，Cookie 已从 s 解析
      }
    }
    const jarMap = this.jar.all();
    jarMap.forEach((value: string, key: string) => {
      if (value.length > 0 && !pairs.has(key)) {
        pairs.set(key, value);
      }
    });
    const qid = firstString(json, ['qid']);
    if (qid.length > 0 && !pairs.has('qid')) {
      pairs.set('qid', qid);
    }

    const q = cookieValue(pairs, 'Q');
    const t = cookieValue(pairs, 'T');
    let sid = cookieValue(pairs, 'jia_web_sid');
    if (sid.length === 0) {
      sid = cookieValue(pairs, 'sid');
    }
    if (q.length === 0 && t.length === 0) {
      return null;
    }
    if (sid.length > 0) {
      if (!pairs.has('jia_web_sid')) {
        pairs.set('jia_web_sid', sid);
      }
      if (!pairs.has('sid')) {
        pairs.set('sid', sid);
      }
    }
    const parts: string[] = [];
    pairs.forEach((value: string, key: string) => {
      parts.push(key + '=' + value);
    });
    const session = new Session();
    session.q = q;
    session.t = t;
    session.jiaWebSid = sid;
    session.rawCookie = parts.join('; ');
    session.loginTime = Date.now();
    return session;
  }
}
