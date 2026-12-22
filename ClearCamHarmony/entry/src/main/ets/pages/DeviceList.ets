import { common } from '@kit.AbilityKit';
import { CameraDevice, Session } from '../data/model/Models';
import { decodeDevices, DeviceApi, encodeDevices } from '../data/api/DeviceApi';
import { SettingsStore } from '../data/store/SettingsStore';

/**
 * 设备列表页：带 Cookie 拉取官方 myList → 解析 __ipcs_data → 展示设备卡片。
 * 支持按钮刷新、本地缓存兜底、退出登录；点击设备进入设备详情页。
 */
@Component
export struct DeviceList {
  @State devices: CameraDevice[] = [];
  @State loading: boolean = false;
  @State message: string = '';
  onSignedOut: () => void = () => {
  };
  onOpenDevice: (device: CameraDevice) => void = () => {
  };
  private api: DeviceApi = new DeviceApi();
  private store: SettingsStore | null = null;
  private session: Session | null = null;

  aboutToAppear(): void {
    this.init();
  }

  private hostContext(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext;
  }

  private async init(): Promise<void> {
    try {
      const store = await SettingsStore.create(this.hostContext());
      this.store = store;
      const cfg = await store.loadConfig();
      if (!cfg.session.isLoggedIn()) {
        this.onSignedOut();
        return;
      }
      this.session = cfg.session;
      // 先展示上次缓存，再后台刷新
      if (cfg.capturedDeviceJson.length > 0) {
        this.devices = decodeDevices(cfg.capturedDeviceJson);
        if (this.devices.length > 0) {
          this.message = '已加载缓存，正在刷新…';
        }
      }
      await this.refresh();
    } catch (e) {
      this.message = '读取本地配置失败';
    }
  }

  private async refresh(): Promise<void> {
    if (this.loading) {
      return;
    }
    const session = this.session;
    if (session === null) {
      this.message = '登录状态已失效，请重新登录';
      return;
    }
    this.loading = true;
    this.message = '正在读取设备列表…';
    try {
      const result = await this.api.fetchDevices(session);
      if (result.ok) {
        this.devices = result.devices;
        this.message = result.message;
        const store = this.store;
        if (store !== null) {
          await store.saveCapturedDevices(encodeDevices(result.devices));
        }
      } else {
        this.message = result.message;
      }
    } catch (e) {
      const err = e as Error;
      this.message = '刷新异常：' + (err.message !== undefined ? err.message : '未知错误');
    } finally {
      this.loading = false;
    }
  }

  private async signOut(): Promise<void> {
    try {
      const store = this.store !== null ? this.store : await SettingsStore.create(this.hostContext());
      await store.signOut();
    } catch (e) {
      // 忽略本地清理失败，仍然回到登录页
    }
    this.onSignedOut();
  }

  @Builder
  listView() {
    Column() {
      Row() {
        Text('我的摄像机')
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
          .fontColor('#1F2937')
          .layoutWeight(1)
        Button(this.loading ? '刷新中…' : '刷新')
          .fontSize(13)
          .height(34)
          .enabled(!this.loading)
          .onClick(() => {
            this.refresh();
          })
        Button('退出')
          .fontSize(13)
          .height(34)
          .backgroundColor('#E5E7EB')
          .fontColor('#374151')
          .margin({ left: 8 })
          .onClick(() => {
            this.signOut();
          })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 14, bottom: 8 })

      if (this.message.length > 0) {
        Text(this.message)
          .fontSize(12)
          .fontColor('#6B7280')
          .width('100%')
          .padding({ left: 16, right: 16, bottom: 8 })
      }

      if (this.loading && this.devices.length === 0) {
        Column() {
          LoadingProgress()
            .width(42)
            .height(42)
            .color('#2563EB')
          Text('正在读取设备列表…')
            .fontSize(13)
            .fontColor('#6B7280')
            .margin({ top: 10 })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.devices.length === 0) {
        Column() {
          Text('暂无设备')
            .fontSize(16)
            .fontColor('#374151')
          Text('请确认账号已绑定摄像机，或点击右上角刷新重试')
            .fontSize(12)
            .fontColor('#9CA3AF')
            .margin({ top: 8 })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
        .padding(24)
      } else {
        List({ space: 10 }) {
          ForEach(this.devices, (item: CameraDevice) => {
            ListItem() {
              Row() {
                if (item.coverUrl.length > 0) {
                  Image(item.coverUrl)
                    .width(104)
                    .height(78)
                    .objectFit(ImageFit.Cover)
                    .borderRadius(8)
                    .backgroundColor('#E5E7EB')
                } else {
                  Column() {
                    Text('无封面')
                      .fontSize(11)
                      .fontColor('#9CA3AF')
                  }
                  .width(104)
                  .height(78)
                  .justifyContent(FlexAlign.Center)
                  .borderRadius(8)
                  .backgroundColor('#E5E7EB')
                }

                Column() {
                  Row() {
                    Text(item.displayName())
                      .fontSize(16)
                      .fontWeight(FontWeight.Medium)
                      .fontColor('#111827')
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .layoutWeight(1)
                    Text(item.online ? '在线' : '离线')
                      .fontSize(11)
                      .fontColor(item.online ? '#15803D' : '#9CA3AF')
                      .backgroundColor(item.online ? '#DCFCE7' : '#F3F4F6')
                      .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                      .borderRadius(4)
                      .margin({ left: 6 })
                  }
                  .width('100%')

                  Text('SN：' + item.serial)
                    .fontSize(12)
                    .fontColor('#6B7280')
                    .margin({ top: 6 })
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  if (item.model.length > 0) {
                    Text('型号：' + item.model)
                      .fontSize(12)
                      .fontColor('#6B7280')
                      .margin({ top: 3 })
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                  }
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)
                .margin({ left: 12 })
              }
              .width('100%')
              .padding(12)
              .backgroundColor('#FFFFFF')
              .borderRadius(12)
              .onClick(() => {
                this.onOpenDevice(item);
              })
            }
          }, (item: CameraDevice) => item.serial)
        }
        .width('100%')
        .layoutWeight(1)
        .padding({ left: 16, right: 16, bottom: 16 })
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
  }

  build() {
    Column() {
      this.listView()
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F5F6F8')
  }
}
