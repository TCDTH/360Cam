/**
 * 页面返回栈：@Entry 页（Index）的 onBackPress 统一交给栈顶处理，
 * 供设备详情 / 设备设置等子页面消费系统返回键。
 */
export type BackHandler = () => boolean;

export class NavBack {
  private static handlers: BackHandler[] = [];

  static push(handler: BackHandler): void {
    NavBack.handlers.push(handler);
  }

  static remove(handler: BackHandler): void {
    const idx = NavBack.handlers.indexOf(handler);
    if (idx >= 0) {
      NavBack.handlers.splice(idx, 1);
    }
  }

  static handle(): boolean {
    if (NavBack.handlers.length === 0) {
      return false;
    }
    const top = NavBack.handlers[NavBack.handlers.length - 1];
    return top();
  }
}
