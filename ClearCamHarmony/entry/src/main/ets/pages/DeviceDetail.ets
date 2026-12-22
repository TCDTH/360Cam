import { common } from '@kit.AbilityKit';
import { CameraDevice, FavoritePoint, Session } from '../data/model/Models';
import { IotClient } from '../data/api/IotClient';
import { SettingsStore } from '../data/store/SettingsStore';
import { NavBack } from '../data/NavBack';
import {
  boolProp,
  P_PTZ_CRUISE_SWITCH,
  P_SWITCH,
  SVC_CRUISE,
  SVC_CRUISE_STOP,
  strProp
} from '../data/api/DeviceSettingsApi';
import {
  ACTION_CONTINUOUS,
  ACTION_STEP,
  ACTION_STOP,
  actionInput,
  idInput,
  nameInput,
  parseFavorites,
  SVC_ACTION,
  SVC_CALIBRATION,
  SVC_FAVORITE_ADD,
  SVC_FAVORITE_DELETE,
  SVC_FAVORITE_GOTO,
  SVC_FAVORITES_GET
} from '../data/api/PtzApi';
import { CC } from '../ui/Theme';
import { LivePreview } from '../ui/LivePreview';
import { CloudEvents } from '../ui/CloudEvents';
import { DeviceSettings } from './DeviceSettings';

/**
 * 设备详情页（对应 Android 版 DeviceDetailScreen.kt 中不依赖 QHVC SDK 的部分）：
 *  - 「实时」页签：实时预览（playV2 flashUrl HTTP-FLV + 鸿蒙 Video）与云台控制；
 *  - 「云录像」页签：按天云录像列表与播放（预签名 MP4）；
 *  - 设备信息卡片 + 「设置」入口（DeviceSettings）；
 *  - 云台控制：方向键短按单步（Action=1）/ 长按 4Hz 脉冲持续转动（Action=0），松开停止（Action=2）；
 *  - 复位 = 云台校准（PtzCalibration，约 25 秒）；
 *  - 位置收藏：常看位置列表 / 转向 / 删除 / 添加当前位置；
 *  - 开始/结束休眠（Switch 属性）与巡航（PtzCruise / PtzCruiseStop）。
 * 卡录像 / 对讲依赖 QHVC Android SDK，鸿蒙版暂未接入。
 */

function sleep(ms: number): Promise<void> {
  return new Promise<void>((resolve: () => void) => {
    setTimeout(() => {
      resolve();
    }, ms);
  });
}

function newPtzSid(): string {
  let s = '';
  for (let i = 0; i < 16; i++) {
    s += Math.floor(Math.random() * 16).toString(16);
  }
  return s;
}

@Component
export struct DeviceDetail {
  device: CameraDevice = new CameraDevice();
  onBack: () => void = () => {
  };
  @State showSettings: boolean = false;
  @State tab: number = 0;
  @State session: Session | null = null;
  @State loading: boolean = true;
  @State message: string = '';
  @State productKey: string = '';
  @State props: Record<string, Object> = {};
  @State info: Record<string, Object> = {};
  @State cameraOn: boolean = true;
  @State cruising: boolean = false;
  @State moreBusy: boolean = false;
  @State favorites: FavoritePoint[] = [];
  @State favLoaded: boolean = false;
  @State favLoading: boolean = false;
  @State favName: string = '';
  @State calibratingUntil: number = 0;
  @State dialog: string = '';

  private iot: IotClient | null = null;
  private lastToastAt: number = 0;
  private holdTimer: number = -1;
  private holdDir: number = -1;
  private holdSid: string = '';
  private holdActive: boolean = false;
  private holdSeq: number = 0;
  private backHandler: () => boolean = (): boolean => this.handleBack();

  aboutToAppear(): void {
    NavBack.push(this.backHandler);
    this.init();
  }

  aboutToDisappear(): void {
    NavBack.remove(this.backHandler);
    this.cancelHoldOnExit();
  }

  private hostContext(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext;
  }

  private toast(msg: string): void {
    if (msg.length === 0) {
      return;
    }
    try {
      this.getUIContext().getPromptAction().showToast({ message: msg, duration: 1800 });
    } catch (e) {
      // 提示失败忽略
    }
  }

  private toastThrottled(msg: string): void {
    const now = Date.now();
    if (now - this.lastToastAt > 1200) {
      this.lastToastAt = now;
      this.toast(msg);
    }
  }

  private handleBack(): boolean {
    if (this.dialog.length > 0) {
      this.dialog = '';
      return true;
    }
    if (this.tab === 1) {
      this.tab = 0;
      return true;
    }
    this.onBack();
    return true;
  }

  private async init(): Promise<void> {
    try {
      const store = await SettingsStore.create(this.hostContext());
      const cfg = await store.loadConfig();
      if (!cfg.session.isLoggedIn()) {
        this.loading = false;
        this.message = '登录状态已失效，请重新登录';
        return;
      }
      const iot = new IotClient(cfg.session, this.device.serial);
      this.iot = iot;
      this.session = cfg.session;
      try {
        this.productKey = await iot.productKey();
      } catch (e) {
        const err = e as Error;
        this.message = err.message !== undefined ? err.message : '未获取到设备标识';
      }
      await this.refresh();
      // 进入详情页后后台静默预加载云台收藏点，点「常看位置」可立即弹出
      await this.fetchFavorites(true);
    } catch (e) {
      this.loading = false;
      this.message = '读取设备信息失败';
    }
  }

  private async refresh(): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      const p = await iot.properties();
      this.props = p;
      this.cameraOn = boolProp(p, P_SWITCH, true);
      this.cruising = boolProp(p, P_PTZ_CRUISE_SWITCH, false);
    } catch (e) {
      const err = e as Error;
      this.toast('读取设备属性失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
    }
    try {
      const inf = await iot.deviceInfo();
      this.info = inf;
      if (this.productKey.length === 0) {
        this.productKey = strProp(inf, 'product_key');
      }
    } catch (e) {
      // 设备信息非必需
    }
    this.loading = false;
  }

  // ====================== 云台控制 ======================

  private ptzErrorText(e: Object | null): string {
    let msg = '';
    if (e !== null && e !== undefined && e instanceof Error) {
      msg = (e as Error).message;
    }
    if (msg.indexOf('product_key') >= 0 || msg.indexOf('产品标识') >= 0) {
      return '未获取到设备标识，无法控制云台';
    }
    if (msg.indexOf('登录') >= 0) {
      return '登录已过期，请重新登录';
    }
    return '操作失败';
  }

  /** 方向键短按：单步转动（Action=1）。 */
  private async ptzStep(dir: number): Promise<void> {
    if (Date.now() < this.calibratingUntil) {
      this.toast('正在校准中，请稍候');
      return;
    }
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      await iot.invoke(SVC_ACTION, actionInput(dir, ACTION_STEP, newPtzSid(), Date.now()), true);
    } catch (e) {
      this.toastThrottled(this.ptzErrorText(e as Object));
    }
  }

  private onArrowDown(dir: number): void {
    if (Date.now() < this.calibratingUntil) {
      this.toast('正在校准中，请稍候');
      return;
    }
    if (this.holdTimer >= 0) {
      clearTimeout(this.holdTimer);
      this.holdTimer = -1;
    }
    this.holdDir = dir;
    this.holdTimer = setTimeout(() => {
      this.holdTimer = -1;
      this.startHold(dir);
    }, 220);
  }

  private onArrowUp(): void {
    if (this.holdTimer >= 0) {
      clearTimeout(this.holdTimer);
      this.holdTimer = -1;
    }
    const dir = this.holdDir;
    if (this.holdActive) {
      this.endHold(dir);
      return;
    }
    if (dir >= 0) {
      this.holdDir = -1;
      this.ptzStep(dir);
    }
  }

  private onArrowCancel(): void {
    if (this.holdTimer >= 0) {
      clearTimeout(this.holdTimer);
      this.holdTimer = -1;
    }
    if (this.holdActive) {
      this.endHold(this.holdDir);
    }
    this.holdDir = -1;
  }

  /** 长按：按官方协议每秒 4 次脉冲下发持续转动（Action=0），松开后发停止（Action=2）。 */
  private startHold(dir: number): void {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    const sid = newPtzSid();
    this.holdSid = sid;
    this.holdDir = dir;
    this.holdActive = true;
    this.holdSeq++;
    const seq = this.holdSeq;
    this.pulseLoop(iot, dir, sid, seq);
  }

  private async pulseLoop(iot: IotClient, dir: number, sid: string, seq: number): Promise<void> {
    while (this.holdActive && seq === this.holdSeq) {
      const tick = Date.now();
      try {
        await iot.invoke(SVC_ACTION, actionInput(dir, ACTION_CONTINUOUS, sid, tick), true);
      } catch (e) {
        this.toastThrottled(this.ptzErrorText(e as Object));
      }
      const cost = Date.now() - tick;
      const wait = 250 - cost;
      await sleep(wait > 40 ? wait : 40);
    }
  }

  private endHold(dir: number): void {
    this.holdActive = false;
    this.holdSeq++;
    this.holdDir = -1;
    const iot = this.iot;
    if (iot !== null) {
      this.stopAsync(iot, dir, this.holdSid);
    }
  }

  private async stopAsync(iot: IotClient, dir: number, sid: string): Promise<void> {
    try {
      await iot.invoke(SVC_ACTION, actionInput(dir, ACTION_STOP, sid, Date.now()), true);
    } catch (e) {
      // 停止指令失败忽略，避免打断页面操作
    }
  }

  /** 离开页面时若仍长按着方向键，补发停止指令，避免云台一直转动。 */
  private cancelHoldOnExit(): void {
    if (this.holdTimer >= 0) {
      clearTimeout(this.holdTimer);
      this.holdTimer = -1;
    }
    if (this.holdActive) {
      const iot = this.iot;
      const dir = this.holdDir;
      const sid = this.holdSid;
      this.holdActive = false;
      this.holdSeq++;
      this.holdDir = -1;
      if (iot !== null) {
        this.stopAsync(iot, dir, sid);
      }
    }
  }

  /** 复位 = 云台校准：设备转动一周并回到初始位置，约 25 秒。 */
  private async ptzCalibrate(): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      await iot.invoke(SVC_CALIBRATION, '{}', true);
      this.calibratingUntil = Date.now() + 25000;
      this.toast('正在校准中，大约需要25秒钟');
    } catch (e) {
      this.toast(this.ptzErrorText(e as Object));
    }
  }

  private async fetchFavorites(silent: boolean): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    this.favLoading = true;
    try {
      const res = await iot.invoke(SVC_FAVORITES_GET, '{}', false);
      if (res.errorNo === 0) {
        this.favorites = parseFavorites(res.dataJson);
        this.favLoaded = true;
      } else if (!silent) {
        this.toast('获取位置收藏失败');
      }
    } catch (e) {
      if (!silent) {
        this.toastThrottled(this.ptzErrorText(e as Object));
      }
    } finally {
      this.favLoading = false;
    }
  }

  private openFavorites(): void {
    if (this.favLoaded) {
      if (this.favorites.length === 0) {
        this.favName = '';
        this.dialog = 'favName';
      } else {
        this.dialog = 'favList';
      }
      this.fetchFavorites(true);
      return;
    }
    this.favLoading = true;
    this.dialog = 'favList';
    this.fetchFavorites(false).then(() => {
      if (this.dialog === 'favList' && this.favorites.length === 0) {
        this.favName = '';
        this.dialog = 'favName';
      }
    });
  }

  private favNameValid(): boolean {
    const n = this.favName.trim();
    return n.length >= 1 && n.length <= 6;
  }

  private async addFavorite(): Promise<void> {
    const name = this.favName.trim();
    if (name.length === 0 || name.length > 6) {
      this.toast('请输入1-6个字的位置名称');
      return;
    }
    this.dialog = '';
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      const res = await iot.invoke(SVC_FAVORITE_ADD, nameInput(name), false);
      if (res.errorNo === 0) {
        this.toast('收藏成功');
        await this.fetchFavorites(false);
      } else if (res.errorNo === 2) {
        this.toast('不需要重复收藏同一位置');
      } else if (res.errorNo === 3) {
        this.toast('最多可收藏6个位置');
      } else {
        this.toast('操作失败');
      }
    } catch (e) {
      this.toast('操作失败');
    }
  }

  private async gotoFavorite(fp: FavoritePoint): Promise<void> {
    this.dialog = '';
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      const res = await iot.invoke(SVC_FAVORITE_GOTO, idInput(fp.id), false);
      if (res.errorNo === 0) {
        this.toast('正在转向「' + fp.name + '」');
      } else if (res.errorNo === 2) {
        this.toast('该位置不存在');
        await this.fetchFavorites(false);
      } else {
        this.toast('操作失败');
      }
    } catch (e) {
      this.toast('操作失败');
    }
  }

  private async deleteFavorite(fp: FavoritePoint): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      const res = await iot.invoke(SVC_FAVORITE_DELETE, idInput(fp.id), false);
      if (res.errorNo === 0) {
        this.toast('已删除「' + fp.name + '」');
        await this.fetchFavorites(false);
      } else if (res.errorNo === 2) {
        this.toast('该位置不存在');
        await this.fetchFavorites(false);
      } else {
        this.toast('操作失败');
      }
    } catch (e) {
      this.toast('操作失败');
    }
  }

  // ====================== 休眠 / 巡航 ======================

  private async toggleSleep(): Promise<void> {
    if (this.moreBusy) {
      return;
    }
    this.moreBusy = true;
    const iot = this.iot;
    if (iot === null) {
      this.moreBusy = false;
      return;
    }
    const target = !this.cameraOn;
    try {
      await iot.setProperty(P_SWITCH, target);
      this.cameraOn = target;
      this.toast(target ? '摄像机已开启' : '已进入休眠');
    } catch (e) {
      const err = e as Error;
      this.toast('操作失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
    } finally {
      this.moreBusy = false;
    }
  }

  private async toggleCruise(): Promise<void> {
    if (this.moreBusy) {
      return;
    }
    this.moreBusy = true;
    const iot = this.iot;
    if (iot === null) {
      this.moreBusy = false;
      return;
    }
    const start = !this.cruising;
    try {
      await iot.invoke(start ? SVC_CRUISE : SVC_CRUISE_STOP, '{}', true);
      this.cruising = start;
      this.toast(start ? '开始巡航' : '已停止巡航');
    } catch (e) {
      const err = e as Error;
      this.toast('操作失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
    } finally {
      this.moreBusy = false;
    }
  }

  // ====================== UI ======================

  @Builder
  header() {
    Row() {
      Text('‹')
        .fontSize(30)
        .fontColor(CC.textPrimary)
        .width(46)
        .height(52)
        .textAlign(TextAlign.Center)
        .onClick(() => {
          this.onBack();
        })
      Text(this.device.displayName())
        .fontSize(18)
        .fontWeight(FontWeight.Bold)
        .fontColor(CC.textPrimary)
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .layoutWeight(1)
      Text('设置')
        .fontSize(14)
        .fontColor(CC.teal)
        .padding({ left: 12, right: 16, top: 12, bottom: 12 })
        .onClick(() => {
          this.showSettings = true;
        })
    }
    .width('100%')
    .height(52)
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
  }

  @Builder
  deviceCard() {
    Row() {
      if (this.device.coverUrl.length > 0) {
        Image(this.device.coverUrl)
          .width(104)
          .height(78)
          .objectFit(ImageFit.Cover)
          .borderRadius(8)
          .backgroundColor(CC.chipBg)
      } else {
        Column() {
          Text('无封面')
            .fontSize(11)
            .fontColor(CC.textHint)
        }
        .width(104)
        .height(78)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .borderRadius(8)
        .backgroundColor(CC.chipBg)
      }

      Column() {
        Row() {
          Text(this.device.displayName())
            .fontSize(16)
            .fontWeight(FontWeight.Medium)
            .fontColor(CC.textPrimary)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .layoutWeight(1)
          Text(this.device.online ? '在线' : '离线')
            .fontSize(11)
            .fontColor(this.device.online ? '#15803D' : CC.textHint)
            .backgroundColor(this.device.online ? '#DCFCE7' : CC.chipBg)
            .padding({ left: 6, right: 6, top: 2, bottom: 2 })
            .borderRadius(4)
            .margin({ left: 6 })
        }
        .width('100%')

        Text('SN：' + this.device.serial)
          .fontSize(12)
          .fontColor(CC.textSecondary)
          .margin({ top: 6 })
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        if (this.device.model.length > 0) {
          Text('型号：' + this.device.model)
            .fontSize(12)
            .fontColor(CC.textSecondary)
            .margin({ top: 3 })
        }
        if (this.productKey.length > 0) {
          Text('产品标识：' + this.productKey)
            .fontSize(12)
            .fontColor(CC.textSecondary)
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
    .backgroundColor(CC.cardBg)
    .borderRadius(12)
    .alignItems(VerticalAlign.Center)
  }

  @Builder
  sideButton(label: string, glyph: string, onTap: () => void) {
    Column() {
      Text(glyph)
        .fontSize(24)
        .fontColor(CC.textSecondary)
      Text(label)
        .fontSize(12)
        .fontWeight(FontWeight.Medium)
        .fontColor(CC.textSecondary)
        .margin({ top: 6 })
    }
    .padding({ left: 6, right: 6, top: 8, bottom: 8 })
    .borderRadius(10)
    .alignItems(HorizontalAlign.Center)
    .onClick(() => {
      onTap();
    })
  }

  @Builder
  ptzArrow(dir: number, label: string, x: number, y: number) {
    Column() {
      Text(label)
        .fontSize(14)
        .fontColor(CC.textSecondary)
    }
    .width(38)
    .height(38)
    .borderRadius(19)
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .position({ x: x, y: y })
    .onTouch((event: TouchEvent) => {
      if (event.type === TouchType.Down) {
        this.onArrowDown(dir);
      } else if (event.type === TouchType.Up) {
        this.onArrowUp();
      } else if (event.type === TouchType.Cancel) {
        this.onArrowCancel();
      }
    })
  }

  @Builder
  ptzPad() {
    Stack({ alignContent: Alignment.Center }) {
      Column()
        .width(56)
        .height(56)
        .borderRadius(28)
        .backgroundColor(CC.cardBg)
      this.ptzArrow(0, '▲', 60, 8)
      this.ptzArrow(4, '▼', 60, 112)
      this.ptzArrow(6, '◀', 8, 60)
      this.ptzArrow(2, '▶', 112, 60)
    }
    .width(158)
    .height(158)
    .borderRadius(79)
    .backgroundColor(CC.chipBg)
  }

  @Builder
  moreButton(label: string, glyph: string, onTap: () => void) {
    Column() {
      Text(glyph)
        .fontSize(20)
        .fontColor(CC.textSecondary)
      Text(label)
        .fontSize(12)
        .fontColor(CC.textSecondary)
        .margin({ top: 4 })
        .maxLines(1)
    }
    .layoutWeight(1)
    .padding({ top: 10, bottom: 10 })
    .backgroundColor(CC.cardBg)
    .borderRadius(10)
    .alignItems(HorizontalAlign.Center)
    .onClick(() => {
      onTap();
    })
  }

  @Builder
  ptzCard() {
    Column() {
      Row() {
        Text('云台控制')
          .fontSize(15)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        Blank()
        Text(this.loading ? '读取中…' : '刷新')
          .fontSize(12)
          .fontColor(CC.teal)
          .padding({ left: 8, top: 4, bottom: 4 })
          .onClick(() => {
            if (!this.loading) {
              this.refresh();
            }
          })
      }
      .width('100%')
      .alignItems(VerticalAlign.Center)

      Row() {
        this.sideButton('复位', '↺', () => {
          this.dialog = 'calibrate';
        })
        this.ptzPad()
        this.sideButton('位置收藏', '★', () => {
          this.openFavorites();
        })
      }
      .width('100%')
      .justifyContent(FlexAlign.SpaceBetween)
      .alignItems(VerticalAlign.Center)
      .margin({ top: 14 })

      Row({ space: 8 }) {
        this.moreButton(this.cameraOn ? '开始休眠' : '结束休眠', '☾', () => {
          this.toggleSleep();
        })
        this.moreButton(this.cruising ? '停止巡航' : '巡航', '⟳', () => {
          this.toggleCruise();
        })
        this.moreButton('常看位置', '★', () => {
          this.openFavorites();
        })
      }
      .width('100%')
      .margin({ top: 16 })
    }
    .width('100%')
    .padding(14)
    .backgroundColor(CC.cardBg)
    .borderRadius(12)
  }

  @Builder
  calibrateDialog() {
    Column() {
      Column() {
        Text('云台校准')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        Text('云台校准将修复摄像机在长期转动中造成的云台角度少量偏移的问题，确认后，摄像机将转动一周进行云台校准并自动回到初始位置')
          .fontSize(14)
          .fontColor(CC.textPrimary)
          .lineHeight(22)
          .margin({ top: 12 })
        Row() {
          Text('取消')
            .fontSize(15)
            .fontColor(CC.textPrimary)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.dialog = '';
            })
          Text('确定')
            .fontSize(15)
            .fontColor(CC.teal)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.dialog = '';
              this.ptzCalibrate();
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.End)
        .margin({ top: 16 })
      }
      .width('82%')
      .padding(20)
      .backgroundColor(CC.cardBg)
      .borderRadius(16)
      .alignItems(HorizontalAlign.Start)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#80000000')
    .justifyContent(FlexAlign.Center)
  }

  @Builder
  favListDialog() {
    Column() {
      Column() {
        Text('常看位置')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        Column() {
          if (this.favLoading && this.favorites.length === 0) {
            Row() {
              LoadingProgress()
                .width(20)
                .height(20)
                .color(CC.teal)
              Text('正在加载…')
                .fontSize(14)
                .fontColor(CC.textSecondary)
                .margin({ left: 10 })
            }
            .width('100%')
            .padding({ top: 12, bottom: 12 })
            .alignItems(VerticalAlign.Center)
          }
          ForEach(this.favorites, (fp: FavoritePoint) => {
            Column() {
              Row() {
                Text(fp.name)
                  .fontSize(15)
                  .fontColor(CC.textPrimary)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .layoutWeight(1)
                  .padding({ top: 10, bottom: 10 })
                  .onClick(() => {
                    this.gotoFavorite(fp);
                  })
                Text('删除')
                  .fontSize(13)
                  .fontColor(CC.callRed)
                  .padding({ left: 10, right: 4, top: 8, bottom: 8 })
                  .onClick(() => {
                    this.deleteFavorite(fp);
                  })
              }
              .width('100%')
              .alignItems(VerticalAlign.Center)
              Row()
                .width('100%')
                .height(0.5)
                .backgroundColor(CC.divider)
            }
            .width('100%')
          }, (fp: FavoritePoint) => fp.id)
        }
        .width('100%')
        .margin({ top: 8 })

        Row() {
          Text('关闭')
            .fontSize(15)
            .fontColor(CC.textPrimary)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.dialog = '';
            })
          Text('添加当前位置')
            .fontSize(15)
            .fontColor(CC.teal)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.favName = '';
              this.dialog = 'favName';
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.End)
        .margin({ top: 12 })
      }
      .width('82%')
      .padding(20)
      .backgroundColor(CC.cardBg)
      .borderRadius(16)
      .alignItems(HorizontalAlign.Start)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#80000000')
    .justifyContent(FlexAlign.Center)
  }

  @Builder
  favNameDialog() {
    Column() {
      Column() {
        Text('输入位置名称')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        TextInput({ text: this.favName, placeholder: '位置名称（1-6个字）' })
          .fontSize(14)
          .placeholderColor(CC.textHint)
          .height(44)
          .margin({ top: 12 })
          .onChange((value: string) => {
            if (value.length <= 12) {
              this.favName = value;
            }
          })
        Text('收藏位置后，点击对应位置名称可将摄像机快速转动到指定位置。')
          .fontSize(13)
          .fontColor(CC.textSecondary)
          .lineHeight(19)
          .margin({ top: 12 })
        Row() {
          Text('取消')
            .fontSize(15)
            .fontColor(CC.textPrimary)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.dialog = '';
            })
          Text('确定')
            .fontSize(15)
            .fontColor(this.favNameValid() ? CC.teal : CC.textHint)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              if (this.favNameValid()) {
                this.addFavorite();
              }
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.End)
        .margin({ top: 16 })
      }
      .width('82%')
      .padding(20)
      .backgroundColor(CC.cardBg)
      .borderRadius(16)
      .alignItems(HorizontalAlign.Start)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#80000000')
    .justifyContent(FlexAlign.Center)
  }

  @Builder
  tabBar() {
    Row() {
      Column() {
        Text('实时')
          .fontSize(15)
          .fontWeight(this.tab === 0 ? FontWeight.Bold : FontWeight.Normal)
          .fontColor(this.tab === 0 ? CC.teal : CC.textSecondary)
        Row()
          .width(28)
          .height(2.5)
          .borderRadius(2)
          .backgroundColor(this.tab === 0 ? CC.teal : '#00000000')
          .margin({ top: 6 })
      }
      .layoutWeight(1)
      .padding({ top: 12, bottom: 8 })
      .alignItems(HorizontalAlign.Center)
      .onClick(() => {
        this.tab = 0;
      })

      Column() {
        Text('云录像')
          .fontSize(15)
          .fontWeight(this.tab === 1 ? FontWeight.Bold : FontWeight.Normal)
          .fontColor(this.tab === 1 ? CC.teal : CC.textSecondary)
        Row()
          .width(28)
          .height(2.5)
          .borderRadius(2)
          .backgroundColor(this.tab === 1 ? CC.teal : '#00000000')
          .margin({ top: 6 })
      }
      .layoutWeight(1)
      .padding({ top: 12, bottom: 8 })
      .alignItems(HorizontalAlign.Center)
      .onClick(() => {
        this.tab = 1;
      })
    }
    .width('100%')
    .backgroundColor(CC.cardBg)
  }

  @Builder
  liveTab() {
    Scroll() {
      Column({ space: 12 }) {
        if (this.session !== null) {
          LivePreview({
            device: this.device,
            session: this.session as Session,
          })
        }

        if (this.message.length > 0) {
          Text(this.message)
            .fontSize(12)
            .fontColor(CC.textSecondary)
            .width('100%')
            .padding(12)
            .backgroundColor('#FEF3C7')
            .borderRadius(10)
        }

        this.ptzCard()
        this.deviceCard()

        Text('卡录像 / 对讲依赖智汇云 QHVC 原生 SDK，鸿蒙版暂未接入；实时预览（HTTP-FLV）、云录像、设备设置与云台控制已接入。')
          .fontSize(12)
          .fontColor(CC.textSecondary)
          .lineHeight(18)
          .width('100%')
          .padding(14)
          .backgroundColor(CC.chipBg)
          .borderRadius(10)
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 12, bottom: 24 })
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  @Builder
  content() {
    Column() {
      this.header()
      Row()
        .width('100%')
        .height(0.5)
        .backgroundColor(CC.divider)
      this.tabBar()

      if (this.tab === 0) {
        this.liveTab()
      } else {
        if (this.session !== null) {
          CloudEvents({
            device: this.device,
            session: this.session as Session,
          })
        } else {
          Column() {
            LoadingProgress()
              .width(36)
              .height(36)
              .color(CC.teal)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        }
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(CC.pageBg)
  }

  build() {
    Stack() {
      if (this.showSettings) {
        DeviceSettings({
          device: this.device,
          onBack: () => {
            this.showSettings = false;
            this.refresh();
          },
        })
      } else {
        this.content()
        if (this.dialog === 'calibrate') {
          this.calibrateDialog()
        }
        if (this.dialog === 'favList') {
          this.favListDialog()
        }
        if (this.dialog === 'favName') {
          this.favNameDialog()
        }
      }
    }
    .width('100%')
    .height('100%')
  }
}
