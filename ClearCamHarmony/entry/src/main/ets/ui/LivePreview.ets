import { common } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { webview } from '@kit.ArkWeb';
import { CameraDevice, LivePlayInfo, Session } from '../data/model/Models';
import { LiveApi } from '../data/api/LiveApi';
import { CC } from './Theme';

/** 传给网页播放器的启动参数（JSON 序列化后经 runJavaScript 传入）。 */
class PlayerStartConfig {
  src: string = '';
  key: string = '';
  muted: boolean = true;

  constructor(src: string, key: string, muted: boolean) {
    this.src = src;
    this.key = key;
    this.muted = muted;
  }
}

/** 注入到网页里的桥接对象：网页播放器通过 window.ccBridge.onState(state, msg) 回传状态。 */
class PlayerBridge {
  private handler: (state: string, msg: string) => void = () => {
  };

  setHandler(handler: (state: string, msg: string) => void): void {
    this.handler = handler;
  }

  onState(state: string, msg: string): void {
    this.handler(state, msg);
  }
}

/**
 * 实时预览卡片：调 playV2 拿 HTTP-FLV 直播地址（flashUrl）与私密流密钥（playKey），
 * 用 ArkWeb 内嵌官方网页播放器 QhwwPlayer（WASM 解密 + Canvas 渲染）播放。
 * 支持加载态 / 错误重试 / 静音切换 / 手动刷新，播放期间保持屏幕常亮。
 */
@Component
export struct LivePreview {
  device: CameraDevice = new CameraDevice();
  session: Session = new Session();
  @State phase: string = 'loading';
  @State errorMsg: string = '';
  @State muted: boolean = true;
  private controller: webview.WebviewController = new webview.WebviewController();
  private bridge: PlayerBridge = new PlayerBridge();
  private api: LiveApi = new LiveApi();
  private seq: number = 0;
  private keepOn: boolean = false;
  private pageReady: boolean = false;
  private destroyed: boolean = false;
  private pendingInfo: LivePlayInfo | null = null;

  aboutToAppear(): void {
    this.bridge.setHandler((state: string, msg: string): void => {
      this.onPlayerState(state, msg);
    });
    this.load();
  }

  aboutToDisappear(): void {
    this.destroyed = true;
    this.seq++;
    this.stopPlayer();
    this.setKeepScreenOn(false);
  }

  private toast(msg: string): void {
    try {
      this.getUIContext().getPromptAction().showToast({ message: msg, duration: 1800 });
    } catch (e) {
      // 提示失败忽略
    }
  }

  private async setKeepScreenOn(on: boolean): Promise<void> {
    if (this.keepOn === on) {
      return;
    }
    this.keepOn = on;
    try {
      const ctx = this.getUIContext().getHostContext() as common.UIAbilityContext;
      const win = await window.getLastWindow(ctx);
      await win.setWindowKeepScreenOn(on);
    } catch (e) {
      // 设置失败忽略
    }
  }

  /** 在网页上下文执行脚本（页面未就绪或已销毁时静默忽略）。 */
  private execJs(script: string): void {
    if (!this.pageReady || this.destroyed) {
      return;
    }
    try {
      this.controller.runJavaScript(script).catch((e: Error) => {
        // 页面切换 / 销毁过程中执行失败，忽略
      });
    } catch (e) {
      // 控制器未就绪，忽略
    }
  }

  private stopPlayer(): void {
    this.execJs('window.ccStop()');
  }

  private onPlayerState(state: string, msg: string): void {
    if (this.destroyed) {
      return;
    }
    if (state === 'playing') {
      if (this.phase !== 'playing') {
        this.phase = 'playing';
        this.errorMsg = '';
        this.setKeepScreenOn(true);
      }
    } else if (state === 'error') {
      this.phase = 'error';
      this.errorMsg = msg.length > 0 ? msg : '实时画面加载失败';
      this.setKeepScreenOn(false);
    } else if (state === 'loading' && this.phase !== 'playing') {
      this.phase = 'loading';
    }
  }

  private async load(): Promise<void> {
    this.seq++;
    const seq = this.seq;
    this.phase = 'loading';
    this.errorMsg = '';
    this.pendingInfo = null;
    this.setKeepScreenOn(false);
    this.stopPlayer();
    try {
      const info = await this.api.fetchPlayInfo(this.session, this.device.serial);
      if (seq !== this.seq || this.destroyed) {
        return;
      }
      if (info.flashUrl.length === 0) {
        this.phase = 'error';
        this.errorMsg = '官方接口未返回直播地址';
        return;
      }
      this.pendingInfo = info;
      this.tryStart();
    } catch (e) {
      if (seq !== this.seq || this.destroyed) {
        return;
      }
      const err = e as Error;
      this.phase = 'error';
      this.errorMsg = err.message !== undefined ? err.message : '获取直播地址失败';
    }
  }

  /** 页面就绪且已拿到播放信息时，启动网页播放器。 */
  private tryStart(): void {
    if (!this.pageReady || this.pendingInfo === null || this.destroyed) {
      return;
    }
    const info = this.pendingInfo;
    const cfg = new PlayerStartConfig(info.flashUrl, info.playKey, this.muted);
    const script = 'window.ccStart(' + JSON.stringify(cfg) + ')';
    this.execJs(script);
  }

  private retry(): void {
    if (!this.pageReady) {
      // 本地播放页异常时重新加载页面，onPageEnd 会再次尝试启动
      this.phase = 'loading';
      this.errorMsg = '';
      try {
        this.controller.refresh();
      } catch (e) {
        // 忽略
      }
    }
    this.load();
  }

  private toggleMute(): void {
    this.muted = !this.muted;
    this.execJs('window.ccSetMuted(' + (this.muted ? 'true' : 'false') + ')');
  }

  @Builder
  statusOverlay() {
    if (this.phase === 'loading') {
      Column() {
        LoadingProgress()
          .width(36)
          .height(36)
          .color('#FFFFFF')
        Text('正在连接实时画面…')
          .fontSize(13)
          .fontColor('#FFFFFF')
          .margin({ top: 10 })
      }
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
      .backgroundColor('#CC000000')
    } else if (this.phase === 'error') {
      Column() {
        Text('实时画面加载失败')
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .fontColor('#FFFFFF')
        if (this.errorMsg.length > 0) {
          Text(this.errorMsg)
            .fontSize(12)
            .fontColor('#E5E7EB')
            .margin({ top: 6 })
            .maxLines(2)
            .textAlign(TextAlign.Center)
            .padding({ left: 16, right: 16 })
        }
        Text('重试')
          .fontSize(14)
          .fontColor('#FFFFFF')
          .backgroundColor(CC.teal)
          .padding({ left: 20, right: 20, top: 8, bottom: 8 })
          .borderRadius(18)
          .margin({ top: 14 })
          .onClick(() => {
            this.retry();
          })
      }
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
      .backgroundColor('#CC000000')
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopEnd }) {
      Web({ src: $rawfile('live_player.html'), controller: this.controller })
        .width('100%')
        .height('100%')
        .backgroundColor('#000000')
        .javaScriptAccess(true)
        .domStorageAccess(true)
        .fileAccess(false)
        .mediaPlayGestureAccess(false)
        .zoomAccess(false)
        .overviewModeAccess(false)
        .verticalScrollBarAccess(false)
        .horizontalScrollBarAccess(false)
        .javaScriptProxy({
          object: this.bridge,
          name: 'ccBridge',
          methodList: ['onState'],
          controller: this.controller,
        })
        .onPageBegin(() => {
          this.pageReady = false;
        })
        .onPageEnd(() => {
          this.pageReady = true;
          this.tryStart();
        })
        .onRenderExited(() => {
          // 渲染进程异常退出（如内存不足）：重新加载本地播放页，onPageEnd 会再次启动播放器
          this.pageReady = false;
          if (!this.destroyed) {
            this.phase = 'loading';
            this.errorMsg = '';
            this.setKeepScreenOn(false);
            try {
              this.controller.refresh();
            } catch (e) {
              // 忽略
            }
          }
        })

      this.statusOverlay()

      if (this.phase === 'playing') {
        Row() {
          Text('实时预览')
            .fontSize(12)
            .fontColor('#FFFFFF')
            .backgroundColor('#99000000')
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(14)
          Blank()
          Text(this.muted ? '静音' : '有声')
            .fontSize(12)
            .fontColor('#FFFFFF')
            .backgroundColor('#99000000')
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(14)
            .onClick(() => {
              this.toggleMute();
            })
          Text('刷新')
            .fontSize(12)
            .fontColor('#FFFFFF')
            .backgroundColor('#99000000')
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(14)
            .margin({ left: 8 })
            .onClick(() => {
              this.load();
            })
        }
        .width('100%')
        .padding({ left: 10, right: 10, top: 10 })
      }
    }
    .width('100%')
    .aspectRatio(16 / 9)
    .borderRadius(12)
    .clip(true)
    .backgroundColor('#000000')
  }
}
