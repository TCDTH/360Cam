/**
 * 宽松 JSON 工具（对应 Android 版 data/api/JsonUtil.kt）。
 * ArkTS 里 JSON.parse 的结果按 Record<string, Object> 访问。
 */

/** 解析 JSON 文本；失败返回 null。 */
export function parseJsonValue(text: string): Object | null {
  try {
    return JSON.parse(text) as Object;
  } catch (e) {
    return null;
  }
}

/** 解析 JSON 对象文本；不是对象或失败返回 null。 */
export function parseJsonObject(text: string): Record<string, Object> | null {
  const value = parseJsonValue(text);
  if (value === null || value === undefined) {
    return null;
  }
  if (Array.isArray(value)) {
    return null;
  }
  if (typeof value !== 'object') {
    return null;
  }
  return value as Record<string, Object>;
}

/** 按候选键依次取值，返回首个非空字符串（字段名在不同接口里常有多种写法）。 */
export function firstString(obj: Record<string, Object> | null | undefined, keys: string[]): string {
  if (obj === null || obj === undefined) {
    return '';
  }
  for (const key of keys) {
    const value = obj[key];
    if (value === null || value === undefined) {
      continue;
    }
    const type = typeof value;
    if (type === 'string') {
      const text = (value as string).trim();
      if (text.length > 0) {
        return text;
      }
    } else if (type === 'number' || type === 'boolean') {
      const text = String(value).trim();
      if (text.length > 0) {
        return text;
      }
    }
  }
  return '';
}

export function optString(obj: Record<string, Object> | null | undefined, key: string): string {
  return firstString(obj, [key]);
}

/** 取对象字段里的 JSON 对象；不是对象返回 null。 */
export function jsonObject(obj: Record<string, Object> | null | undefined, key: string): Record<string, Object> | null {
  if (obj === null || obj === undefined) {
    return null;
  }
  const value = obj[key];
  if (value === null || value === undefined || typeof value !== 'object' || Array.isArray(value)) {
    return null;
  }
  return value as Record<string, Object>;
}

/** 取对象字段里的 JSON 数组；不是数组返回 null。 */
export function jsonArray(obj: Record<string, Object> | null | undefined, key: string): Object[] | null {
  if (obj === null || obj === undefined) {
    return null;
  }
  const value = obj[key];
  if (value === null || value === undefined || !Array.isArray(value)) {
    return null;
  }
  return value as Object[];
}

/** 取对象字段里的整数，缺失或非法返回默认值。 */
export function jsonInt(obj: Record<string, Object> | null | undefined, key: string, fallback: number = 0): number {
  if (obj === null || obj === undefined) {
    return fallback;
  }
  const value = obj[key];
  if (value === null || value === undefined) {
    return fallback;
  }
  const n = Number(value);
  if (Number.isNaN(n) || !Number.isFinite(n)) {
    return fallback;
  }
  return Math.trunc(n);
}

/** 取对象字段里的布尔值，兼容 true/false/1/0/"true"/"false" 字符串。 */
export function jsonBool(obj: Record<string, Object> | null | undefined, key: string, fallback: boolean = false): boolean {
  if (obj === null || obj === undefined) {
    return fallback;
  }
  const value = obj[key];
  if (value === null || value === undefined) {
    return fallback;
  }
  if (typeof value === 'boolean') {
    return value as boolean;
  }
  if (typeof value === 'number') {
    return (value as number) !== 0;
  }
  const text = String(value).trim().toLowerCase();
  if (text === 'true' || text === '1') {
    return true;
  }
  if (text === 'false' || text === '0') {
    return false;
  }
  return fallback;
}

/** 递归遍历 JSON 对象树（含数组中的对象），对每个对象回调一次。 */
export function walkJson(value: Object | null | undefined, visit: (obj: Record<string, Object>) => void): void {
  if (value === null || value === undefined) {
    return;
  }
  if (Array.isArray(value)) {
    const arr = value as Object[];
    for (const item of arr) {
      walkJson(item, visit);
    }
    return;
  }
  if (typeof value === 'object') {
    const rec = value as Record<string, Object>;
    visit(rec);
    const keys = Object.keys(rec);
    for (const key of keys) {
      walkJson(rec[key], visit);
    }
  }
}
