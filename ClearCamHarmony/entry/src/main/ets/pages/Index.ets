import { common } from '@kit.AbilityKit';
import { LoginApi } from '../data/api/LoginApi';
import { SettingsStore } from '../data/store/SettingsStore';
import { NavBack } from '../data/NavBack';
import { CameraDevice } from '../data/model/Models';
import { DeviceList } from './DeviceList';
import { DeviceDetail } from './DeviceDetail';

/**
 * 鸿蒙原生版入口页。
 * 未登录：360 账号密码登录 + 会话持久化（Preferences）。
 * 已登录：设备列表（带 Cookie 拉取官方 myList，解析 window.__ipcs_data）→ 设备详情（设置 / 云台控制）。
 * 实时预览 / 卡录像 / 对讲待 QHVC 鸿蒙 SDK。
 */
@Entry
@Component
struct Index {
  @State account: string = '';
  @State password: string = '';
  @State message: string = '';
  @State busy: boolean = false;
  @State loggedIn: boolean = false;
  @State loginHint: string = '';
  @State currentDevice: CameraDevice | null = null;
  private api: LoginApi = new LoginApi();

  aboutToAppear(): void {
    this.restore();
  }

  /** 系统返回键：优先交给子页面（详情 / 设置 / 对话框），无人处理则退出。 */
  onBackPress(): boolean {
    return NavBack.handle();
  }

  private hostContext(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext;
  }

  private async restore(): Promise<void> {
    try {
      const store = await SettingsStore.create(this.hostContext());
      const cfg = await store.loadConfig();
      this.loggedIn = cfg.session.isLoggedIn();
      if (this.loggedIn) {
        this.loginHint = '已保存 360 登录会话';
      }
    } catch (e) {
      this.message = '读取本地配置失败';
    }
  }

  private async doLogin(): Promise<void> {
    if (this.busy) {
      return;
    }
    this.busy = true;
    this.message = '登录中…';
    try {
      const outcome = await this.api.login(this.account, this.password);
      if (outcome.ok && outcome.session !== null) {
        const store = await SettingsStore.create(this.hostContext());
        await store.saveSession(outcome.session);
        this.loggedIn = true;
        this.loginHint = '已保存 360 登录会话';
        this.message = '登录成功，会话已保存';
      } else {
        this.message = outcome.message;
        if (outcome.needWeb) {
          this.message = outcome.message + '（网页验证稍后接入）';
        }
      }
    } catch (e) {
      const err = e as Error;
      this.message = '登录异常：' + (err.message !== undefined ? err.message : '未知错误');
    } finally {
      this.busy = false;
    }
  }

  private onSignedOut(): void {
    this.loggedIn = false;
    this.currentDevice = null;
    this.loginHint = '';
    this.account = '';
    this.password = '';
    this.message = '已退出登录';
  }

  build() {
    Column() {
      if (this.loggedIn) {
        if (this.currentDevice !== null) {
          DeviceDetail({
            device: this.currentDevice,
            onBack: () => {
              this.currentDevice = null;
            },
          })
        } else {
          DeviceList({
            onSignedOut: () => {
              this.onSignedOut();
            },
            onOpenDevice: (device: CameraDevice) => {
              this.currentDevice = device;
            },
          })
        }
      } else {
        Column({ space: 14 }) {
          Text('ClearCam 鸿蒙版')
            .fontSize(26)
            .fontWeight(FontWeight.Bold)
            .fontColor('#1F2937')
          Text('360 摄像机客户端 · 原生鸿蒙')
            .fontSize(13)
            .fontColor('#888888')

          TextInput({ placeholder: '360 账号', text: this.account })
            .width('85%')
            .height(48)
            .onChange((value: string) => {
              this.account = value;
            })
          TextInput({ placeholder: '密码', text: this.password })
            .width('85%')
            .height(48)
            .type(InputType.Password)
            .onChange((value: string) => {
              this.password = value;
            })
          Button(this.busy ? '登录中…' : '登录')
            .width('85%')
            .height(48)
            .enabled(!this.busy)
            .onClick(() => {
              this.doLogin();
            })

          if (this.message.length > 0) {
            Text(this.message)
              .fontSize(13)
              .fontColor('#666666')
          }
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .padding(24)
        .backgroundColor('#FFFFFF')
      }
    }
    .width('100%')
    .height('100%')
  }
}
