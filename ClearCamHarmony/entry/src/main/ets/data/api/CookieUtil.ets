/**
 * Cookie / 查询串工具（对应 Android 版 data/api/CookieUtil.kt）。
 */

function splitByAny(raw: string, separators: string): string[] {
  const out: string[] = [];
  let start = 0;
  for (let i = 0; i < raw.length; i++) {
    if (separators.indexOf(raw.charAt(i)) >= 0) {
      out.push(raw.substring(start, i));
      start = i + 1;
    }
  }
  out.push(raw.substring(start));
  return out;
}

/**
 * 解析 `k=v` 形式的 Cookie / 查询串。
 * 同名键保留首次出现的值；空键或空值忽略。
 */
export function parseCookiePairs(raw: string, separators: string = ';'): Map<string, string> {
  const out = new Map<string, string>();
  if (raw.trim().length === 0) {
    return out;
  }
  const parts = splitByAny(raw, separators);
  for (const part of parts) {
    const kv = part.trim();
    const idx = kv.indexOf('=');
    if (idx <= 0) {
      continue;
    }
    const key = kv.substring(0, idx).trim();
    const value = kv.substring(idx + 1).trim();
    if (key.length > 0 && value.length > 0 && !out.has(key)) {
      out.set(key, value);
    }
  }
  return out;
}

/** 合并两组键值对，同名键保留先出现的值。 */
export function putAllAbsent(target: Map<string, string>, other: Map<string, string>): void {
  other.forEach((value: string, key: string) => {
    if (!target.has(key)) {
      target.set(key, value);
    }
  });
}

/** 按名称（忽略大小写）取 Cookie 值，取不到返回空串。 */
export function cookieValue(pairs: Map<string, string>, name: string): string {
  const lower = name.toLowerCase();
  let result = '';
  pairs.forEach((value: string, key: string) => {
    if (result.length === 0 && key.toLowerCase() === lower) {
      result = value;
    }
  });
  return result;
}
