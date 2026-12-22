import { common } from '@kit.AbilityKit';
import { pasteboard } from '@kit.BasicServicesKit';
import { CameraDevice, IotGroup, SdStorage, TimeRangeSetting } from '../data/model/Models';
import { IotClient } from '../data/api/IotClient';
import { SettingsStore } from '../data/store/SettingsStore';
import { NavBack } from '../data/NavBack';
import { jsonObject } from '../data/api/JsonUtil';
import {
  boolProp,
  buildPhoneMacList,
  buildTimeOff,
  buildTimer,
  defaultSleep,
  formatBytes,
  intProp,
  parsePhoneMacList,
  parseSdStorage,
  parseTimeOff,
  parseTimer,
  sleepSummary,
  strProp,
  timeRangeSummary,
  weekdayName,
  P_CLARITY_MODE,
  P_CRY_SENSITIVITY,
  P_CRY_SWITCH,
  P_DECIBEL_SWITCH,
  P_DECIBEL_TRACKING,
  P_DETECTION_SWITCH,
  P_DETECT_SENSITIVITY,
  P_DETECT_TIMER,
  P_FACE_RECON,
  P_HUMAN_OUTLINE,
  P_HUMANOID_FILTER,
  P_IMAGE_FLIP,
  P_MUTE_RECORD,
  P_NIGHTVISION,
  P_PHONE_MAC_LIST,
  P_PING_IP_OFF,
  P_PTZ_CRUISE_SWITCH,
  P_PTZ_TRACKING,
  P_SD_FORMAT_STATE,
  P_SD_STORAGE,
  P_SWITCH,
  P_TIME_OFF,
  P_VOICE_OFFLINE,
  P_VOICE_ONLINE,
  P_VOICE_UPGRADE,
  P_VOICE_WATCH,
  P_VOLUME,
  SVC_SD_FORMAT
} from '../data/api/DeviceSettingsApi';
import { CC } from '../ui/Theme';

/**
 * 设备设置页（对应 Android 版 DeviceSettingsScreen.kt）。
 * 入口：设备详情页「设置」。
 * 数据：/v1/iot/device/get_property 读取全部物模型属性，/v1/iot/device/set_property 写入。
 * 部分固件不上报的可选属性（智能开关机 / 存储 / 人脸识别 / 自动追踪等）按 props 是否存在门控显示。
 */

const PHONE_MAC_REGEX: RegExp = /^([0-9A-F]{2}:){5}[0-9A-F]{2}$/;
const WEEK_ROW_1: number[] = [1, 2, 3, 4];
const WEEK_ROW_2: number[] = [5, 6, 7];
const CLARITY_LABELS: string[] = ['流畅', '高清', '超清', '超高清', '自适应', '2.5K高清', '3K高清', '3.5K高清', '4K极清'];

class OptionItem {
  value: number;
  label: string;

  constructor(value: number, label: string) {
    this.value = value;
    this.label = label;
  }
}

const SENSITIVITY_OPTIONS: OptionItem[] = [
  new OptionItem(0, '低灵敏度'),
  new OptionItem(1, '中灵敏度'),
  new OptionItem(2, '高灵敏度')
];
const NIGHT_OPTIONS: OptionItem[] = [
  new OptionItem(0, '关'),
  new OptionItem(1, '开'),
  new OptionItem(2, '自动')
];
const CLARITY_OPTIONS: OptionItem[] = [
  new OptionItem(0, '流畅'),
  new OptionItem(1, '高清'),
  new OptionItem(2, '超清'),
  new OptionItem(3, '超高清'),
  new OptionItem(4, '自适应'),
  new OptionItem(5, '2.5K高清'),
  new OptionItem(6, '3K高清'),
  new OptionItem(7, '3.5K高清'),
  new OptionItem(8, '4K极清')
];

function pad2(n: number): string {
  return n < 10 ? '0' + n.toString() : n.toString();
}

function clampInt(v: number, min: number, max: number): number {
  if (v < min) {
    return min;
  }
  if (v > max) {
    return max;
  }
  return v;
}

function sensitivityLabel(v: number): string {
  if (v === 0) {
    return '低灵敏度';
  }
  if (v === 2) {
    return '高灵敏度';
  }
  return '中灵敏度';
}

function imageFlipLabel(v: number): string {
  if (v === 1) {
    return '水平翻转';
  }
  if (v === 2) {
    return '垂直翻转';
  }
  if (v === 3) {
    return '倒置安装';
  }
  return '正向安装';
}

function nightvisionLabel(v: number): string {
  if (v === 0) {
    return '关';
  }
  if (v === 1) {
    return '开';
  }
  return '自动';
}

function clarityLabel(v: number): string {
  if (v >= 0 && v < CLARITY_LABELS.length) {
    return CLARITY_LABELS[v];
  }
  return '超清';
}

@Component
export struct DeviceSettings {
  device: CameraDevice = new CameraDevice();
  onBack: () => void = () => {
  };
  @State page: string = 'main';
  @State props: Record<string, Object> = {};
  @State hasProps: boolean = false;
  @State info: Record<string, Object> = {};
  @State groups: IotGroup[] = [];
  @State deviceGroupId: string = '';
  @State deviceGroupName: string = '';
  @State productKey: string = '';
  @State loading: boolean = true;
  @State loadError: string = '';
  @State busyKey: string = '';

  // 时间段编辑草稿
  @State draftStart: string = '22:00';
  @State draftEnd: string = '07:00';
  @State draftRepeat: number[] = [1, 2, 3, 4, 5];
  @State pickerVisible: boolean = false;
  @State pickerTarget: string = 'start';
  @State pickerHour: number = 0;
  @State pickerMinute: number = 0;
  @State pickerDate: Date = new Date();

  // 手机 MAC 输入
  @State mac: string = '';
  // 音量滑块
  @State volume: number = 50;
  // 对话框
  @State confirmFormat: boolean = false;
  @State showCreateGroup: boolean = false;
  @State newGroupName: string = '';

  private iot: IotClient | null = null;
  private backHandler: () => boolean = (): boolean => this.handleBack();

  aboutToAppear(): void {
    NavBack.push(this.backHandler);
    this.init();
  }

  aboutToDisappear(): void {
    NavBack.remove(this.backHandler);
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

  private handleBack(): boolean {
    if (this.pickerVisible) {
      this.pickerVisible = false;
      return true;
    }
    if (this.confirmFormat) {
      this.confirmFormat = false;
      return true;
    }
    if (this.showCreateGroup) {
      this.showCreateGroup = false;
      return true;
    }
    if (this.page !== 'main') {
      this.page = 'main';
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
        this.loadError = '登录状态已失效，请重新登录';
        return;
      }
      this.iot = new IotClient(cfg.session, this.device.serial);
    } catch (e) {
      this.loading = false;
      this.loadError = '读取本地配置失败';
      return;
    }
    await this.refreshAll(true);
  }

  private async refreshAll(showLoading: boolean): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    if (showLoading) {
      this.loading = true;
      this.loadError = '';
    }
    try {
      this.productKey = await iot.productKey();
    } catch (e) {
      if (this.productKey.length === 0) {
        this.productKey = strProp(this.info, 'product_key');
      }
    }
    await this.refreshProps();
    try {
      this.info = await iot.deviceInfo();
    } catch (e) {
      // 设备信息读取失败不影响设置项
    }
    try {
      this.groups = await iot.groups();
    } catch (e) {
      // 分组读取失败保留空列表
    }
    try {
      const g = await iot.deviceGroup();
      if (g !== null) {
        this.deviceGroupId = g.id;
        this.deviceGroupName = g.name;
      } else {
        this.deviceGroupId = '';
        this.deviceGroupName = '';
      }
    } catch (e) {
      // 设备分组读取失败按未分组显示
    }
    if (showLoading) {
      this.loading = false;
    }
  }

  private async refreshProps(): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      const p = await iot.properties();
      this.props = p;
      this.hasProps = true;
      this.volume = clampInt(intProp(p, P_VOLUME, 50), 0, 100);
    } catch (e) {
      const err = e as Error;
      if (!this.hasProps) {
        this.loadError = err.message !== undefined ? err.message : '读取设备设置失败';
      }
    }
  }

  /** 写入属性：先本地乐观更新，再以设备返回值校准；失败提示并回读。 */
  private applyProp(key: string, value: Object, okMsg: string = '', afterPage: string = ''): void {
    const old = this.props;
    const next: Record<string, Object> = {};
    const keys = Object.keys(old);
    for (const k of keys) {
      next[k] = old[k];
    }
    next[key] = value;
    this.props = next;
    this.busyKey = key;
    this.writeProp(key, value, okMsg, afterPage);
  }

  private async writeProp(key: string, value: Object, okMsg: string, afterPage: string): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      this.busyKey = '';
      return;
    }
    try {
      await iot.setProperty(key, value);
      this.busyKey = '';
      this.toast(okMsg);
      if (afterPage.length > 0) {
        this.page = afterPage;
      }
      await this.refreshProps();
    } catch (e) {
      this.busyKey = '';
      const err = e as Error;
      this.toast('操作失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
      await this.refreshProps();
    }
  }

  // ====================== 数据读取助手 ======================

  private hasKey(key: string): boolean {
    const v = this.props[key];
    return v !== undefined && v !== null;
  }

  private timeOff(): TimeRangeSetting {
    const parsed = parseTimeOff(strProp(this.props, P_TIME_OFF));
    return parsed !== null ? parsed : defaultSleep();
  }

  private detectTimer(): TimeRangeSetting {
    const parsed = parseTimer(strProp(this.props, P_DETECT_TIMER));
    return parsed !== null ? parsed : new TimeRangeSetting('00:00', '24:00', [1, 2, 3, 4, 5, 6, 7], false);
  }

  private productName(): string {
    return strProp(this.info, 'product_name');
  }

  private firmwareVersion(): string {
    const di = jsonObject(this.info, 'device_info');
    if (di !== null) {
      const v = strProp(di, 'ota_current_version');
      if (v.length > 0) {
        return v;
      }
    }
    return this.device.firmwareVersion;
  }

  private fullDeviceId(): string {
    let pk = this.productKey;
    if (pk.length === 0) {
      pk = strProp(this.info, 'product_key');
    }
    return pk + '/' + this.device.serial;
  }

  private sd(): SdStorage {
    return parseSdStorage(strProp(this.props, P_SD_STORAGE));
  }

  private storageHas(): boolean {
    return this.sd().total > 0;
  }

  private storageStatusText(): string {
    if (!this.hasKey(P_SD_FORMAT_STATE)) {
      return '摄像机尚未上报存储卡容量信息';
    }
    const state = intProp(this.props, P_SD_FORMAT_STATE, 0);
    let text = '正常';
    if (state === 1) {
      text = '正在格式化';
    } else if (state === 2) {
      text = '格式化异常';
    }
    return '存储卡状态：' + text;
  }

  private savedMac(): string {
    const list = parsePhoneMacList(strProp(this.props, P_PHONE_MAC_LIST));
    return list.length > 0 ? list[0] : '';
  }

  private macInvalid(): boolean {
    return this.mac.length > 0 && !PHONE_MAC_REGEX.test(this.mac);
  }

  private macHint(): string {
    if (this.macInvalid()) {
      return 'MAC 地址格式应为 AA:BB:CC:DD:EE:FF';
    }
    return '手机【设置】-【关于手机】-【状态信息】【WLAN MAC地址】中长按复制，输入完整后自动保存到设备';
  }

  private installSelected(value: number): boolean {
    const current = intProp(this.props, P_IMAGE_FLIP, 0);
    if (value === 3) {
      return current === 3;
    }
    return current !== 3;
  }

  private isDaySelected(day: number): boolean {
    return this.draftRepeat.indexOf(day) >= 0;
  }

  // ====================== 页面动作 ======================

  private openPage(target: string): void {
    if (target === 'smartPower') {
      this.mac = this.savedMac();
    } else if (target === 'sleepTime') {
      const t = this.timeOff();
      this.draftStart = t.start;
      this.draftEnd = t.end;
      this.draftRepeat = t.repeat.slice();
    } else if (target === 'careTime') {
      const t = this.detectTimer();
      this.draftStart = t.start;
      this.draftEnd = t.end;
      this.draftRepeat = t.repeat.slice();
    }
    this.page = target;
  }

  private onTopAction(action: string): void {
    if (action === 'saveTime') {
      this.saveTimeRange();
    } else if (action === 'storageTip') {
      this.toast('存储卡是电子耗材，和累计存储总量有关');
    }
  }

  private setTimeOffEnable(enable: boolean): void {
    const cur = this.timeOff();
    const next = new TimeRangeSetting(cur.start, cur.end, cur.repeat, enable);
    this.applyProp(P_TIME_OFF, buildTimeOff(next), '');
  }

  private toggleTimeOff(): void {
    if (this.busyKey.length > 0) {
      return;
    }
    this.setTimeOffEnable(!this.timeOff().enable);
  }

  private toggleDay(day: number): void {
    const next: number[] = [];
    let exists = false;
    for (const d of this.draftRepeat) {
      if (d === day) {
        exists = true;
      } else {
        next.push(d);
      }
    }
    if (!exists) {
      next.push(day);
    }
    next.sort((a: number, b: number) => a - b);
    this.draftRepeat = next;
  }

  private saveTimeRange(): void {
    if (this.busyKey.length > 0) {
      return;
    }
    const repeat = this.draftRepeat.slice();
    repeat.sort((a: number, b: number) => a - b);
    if (this.page === 'sleepTime') {
      const cur = this.timeOff();
      const s = new TimeRangeSetting(this.draftStart, this.draftEnd, repeat, cur.enable);
      this.applyProp(P_TIME_OFF, buildTimeOff(s), '保存成功', 'main');
    } else if (this.page === 'careTime') {
      const s = new TimeRangeSetting(this.draftStart, this.draftEnd, repeat, false);
      this.applyProp(P_DETECT_TIMER, buildTimer(s), '保存成功', 'care');
    }
  }

  private openPicker(target: string): void {
    const cur = target === 'start' ? this.draftStart : this.draftEnd;
    const parts = cur.split(':');
    let h = 0;
    let m = 0;
    if (parts.length >= 2) {
      const hh = Number(parts[0]);
      const mm = Number(parts[1]);
      if (!Number.isNaN(hh)) {
        h = clampInt(Math.trunc(hh), 0, 23);
      }
      if (!Number.isNaN(mm)) {
        m = clampInt(Math.trunc(mm), 0, 59);
      }
    }
    this.pickerHour = h;
    this.pickerMinute = m;
    const d = new Date();
    d.setHours(h, m, 0, 0);
    this.pickerDate = d;
    this.pickerTarget = target;
    this.pickerVisible = true;
  }

  private confirmPicker(): void {
    const text = pad2(this.pickerHour) + ':' + pad2(this.pickerMinute);
    if (this.pickerTarget === 'start') {
      this.draftStart = text;
    } else {
      this.draftEnd = text;
    }
    this.pickerVisible = false;
  }

  private onMacInput(raw: string): void {
    const upper = raw.toUpperCase();
    let hex = '';
    for (let i = 0; i < upper.length; i++) {
      const c = upper.charAt(i);
      if ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')) {
        hex += c;
      }
    }
    if (hex.length > 12) {
      hex = hex.substring(0, 12);
    }
    let formatted = '';
    for (let i = 0; i < hex.length; i += 2) {
      if (formatted.length > 0) {
        formatted += ':';
      }
      formatted += hex.substring(i, i + 2);
    }
    this.mac = formatted;
    const saved = this.savedMac();
    if (formatted.length === 0) {
      if (saved.length > 0) {
        this.applyProp(P_PHONE_MAC_LIST, buildPhoneMacList([]), '已清除手机MAC地址');
      }
    } else if (PHONE_MAC_REGEX.test(formatted) && formatted !== saved) {
      this.applyProp(P_PHONE_MAC_LIST, buildPhoneMacList([formatted]), '手机MAC地址已保存');
    }
  }

  private clearMac(): void {
    this.mac = '';
    if (this.savedMac().length > 0) {
      this.applyProp(P_PHONE_MAC_LIST, buildPhoneMacList([]), '已清除手机MAC地址');
    }
  }

  private async copyDeviceId(): Promise<void> {
    try {
      const data = pasteboard.createData(pasteboard.MIMETYPE_TEXT_PLAIN, this.fullDeviceId());
      await pasteboard.getSystemPasteboard().setData(data);
      this.toast('已复制设备ID');
    } catch (e) {
      this.toast('复制失败');
    }
  }

  private async formatSd(): Promise<void> {
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      await iot.invoke(SVC_SD_FORMAT, '{}', true);
      this.toast('已发送格式化指令，请稍候');
      await this.refreshProps();
    } catch (e) {
      const err = e as Error;
      this.toast('格式化失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
    }
  }

  private async pickGroup(g: IotGroup): Promise<void> {
    if (g.id === this.deviceGroupId) {
      return;
    }
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      await iot.moveGroup(this.deviceGroupId, g.id);
      this.deviceGroupId = g.id;
      this.deviceGroupName = g.name;
      this.toast('已移动至「' + g.name + '」');
      this.page = 'main';
    } catch (e) {
      const err = e as Error;
      this.toast('移动失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
    }
  }

  private async createGroup(): Promise<void> {
    const name = this.newGroupName.trim();
    if (name.length === 0) {
      return;
    }
    this.showCreateGroup = false;
    const iot = this.iot;
    if (iot === null) {
      return;
    }
    try {
      await iot.createGroup(name);
      this.toast('已创建分组「' + name + '」');
      this.groups = await iot.groups();
    } catch (e) {
      const err = e as Error;
      this.toast('创建失败：' + (err.message !== undefined ? err.message : '请稍后重试'));
    }
  }

  // ====================== 通用组件 ======================

  @Builder
  dividerLine() {
    Row()
      .width('100%')
      .height(0.5)
      .backgroundColor(CC.divider)
  }

  @Builder
  gap(height: number) {
    Row()
      .width('100%')
      .height(height)
      .backgroundColor(CC.pageBg)
  }

  @Builder
  sectionHeader(text: string) {
    Text(text)
      .fontSize(12)
      .fontColor(CC.textSecondary)
      .width('100%')
      .padding({ left: 16, top: 12, bottom: 8 })
  }

  @Builder
  topBar(title: string, backPage: string, actionText: string, action: string) {
    Row() {
      Text('‹')
        .fontSize(30)
        .fontColor(CC.textPrimary)
        .width(46)
        .height(50)
        .textAlign(TextAlign.Center)
        .onClick(() => {
          if (backPage.length === 0) {
            this.onBack();
          } else {
            this.page = backPage;
          }
        })
      Text(title)
        .fontSize(17)
        .fontWeight(FontWeight.Bold)
        .fontColor(CC.textPrimary)
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .layoutWeight(1)
        .textAlign(TextAlign.Center)
      if (actionText.length > 0) {
        Text(actionText)
          .fontSize(15)
          .fontColor(CC.teal)
          .width(56)
          .height(50)
          .textAlign(TextAlign.Center)
          .onClick(() => {
            this.onTopAction(action);
          })
      } else {
        Text('')
          .width(46)
          .height(50)
      }
    }
    .width('100%')
    .height(50)
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
    this.dividerLine()
  }

  @Builder
  switchRow(key: string, title: string, desc: string, fallback: boolean, okOn: string, okOff: string) {
    Row() {
      Column() {
        Text(title)
          .fontSize(15)
          .fontColor(CC.textPrimary)
        if (desc.length > 0) {
          Text(desc)
            .fontSize(11)
            .fontColor(CC.textSecondary)
            .lineHeight(16)
            .margin({ top: 4 })
        }
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)
      .padding({ right: 12 })
      .onClick(() => {
        if (this.busyKey.length > 0) {
          return;
        }
        const cur = boolProp(this.props, key, fallback);
        this.applyProp(key, !cur, cur ? okOff : okOn);
      })

      Toggle({ type: ToggleType.Switch, isOn: boolProp(this.props, key, fallback) })
        .selectedColor(CC.teal)
        .switchPointColor('#FFFFFF')
        .enabled(this.busyKey.length === 0)
        .onChange((isOn: boolean) => {
          if (this.busyKey.length > 0) {
            return;
          }
          if (isOn === boolProp(this.props, key, fallback)) {
            return;
          }
          this.applyProp(key, isOn, isOn ? okOn : okOff);
        })
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 13, bottom: 13 })
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
  }

  @Builder
  sleepSwitchRow() {
    Row() {
      Text('定时休眠')
        .fontSize(15)
        .fontColor(CC.textPrimary)
        .layoutWeight(1)
        .onClick(() => {
          this.toggleTimeOff();
        })
      Toggle({ type: ToggleType.Switch, isOn: this.timeOff().enable })
        .selectedColor(CC.teal)
        .switchPointColor('#FFFFFF')
        .enabled(this.busyKey.length === 0)
        .onChange((isOn: boolean) => {
          if (this.busyKey.length > 0) {
            return;
          }
          if (isOn === this.timeOff().enable) {
            return;
          }
          this.setTimeOffEnable(isOn);
        })
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 13, bottom: 13 })
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
  }

  @Builder
  arrowRow(title: string, summary: string, summaryGray: boolean, summaryBig: boolean, target: string) {
    Row() {
      Text(title)
        .fontSize(15)
        .fontColor(CC.textPrimary)
        .layoutWeight(1)
      if (summary.length > 0) {
        Text(summary)
          .fontSize(summaryBig ? 16 : 14)
          .fontColor(summaryGray ? CC.textSecondary : CC.textPrimary)
          .textAlign(TextAlign.End)
          .lineHeight(20)
          .margin({ right: 4 })
      }
      Text('›')
        .fontSize(20)
        .fontColor(CC.textSecondary)
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 15, bottom: 15 })
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
    .onClick(() => {
      this.openPage(target);
    })
  }

  @Builder
  kvRow(label: string, value: string) {
    Row() {
      Text(label)
        .fontSize(15)
        .fontColor(CC.textPrimary)
        .layoutWeight(1)
      Text(value)
        .fontSize(14)
        .fontColor(CC.textSecondary)
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 15, bottom: 15 })
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
  }

  // ====================== 主设置页 ======================

  @Builder
  deviceInfoRow() {
    Row() {
      Column() {
        Text('◉')
          .fontSize(28)
          .fontColor(CC.teal)
      }
      .width(54)
      .height(54)
      .borderRadius(12)
      .backgroundColor(CC.chipBg)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)

      Column() {
        Text(this.device.displayName())
          .fontSize(17)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text('设备ID: ' + this.fullDeviceId())
          .fontSize(11)
          .fontColor(CC.textSecondary)
          .margin({ top: 3 })
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)
      .margin({ left: 12 })

      Text('›')
        .fontSize(24)
        .fontColor(CC.textSecondary)
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 14, bottom: 14 })
    .backgroundColor(CC.cardBg)
    .alignItems(VerticalAlign.Center)
    .onClick(() => {
      this.page = 'info';
    })
  }

  @Builder
  mainContent() {
    Scroll() {
      Column() {
        this.deviceInfoRow()

        if (this.loading && !this.hasProps) {
          Column() {
            LoadingProgress()
              .width(38)
              .height(38)
              .color(CC.teal)
            Text('正在读取设备设置…')
              .fontSize(13)
              .fontColor(CC.textSecondary)
              .margin({ top: 10 })
          }
          .width('100%')
          .padding({ top: 60, bottom: 60 })
        } else if (this.loadError.length > 0 && !this.hasProps) {
          Column() {
            Text('读取设备设置失败：' + this.loadError)
              .fontSize(14)
              .fontColor(CC.textSecondary)
              .textAlign(TextAlign.Center)
            Text('重试')
              .fontSize(15)
              .fontWeight(FontWeight.Medium)
              .fontColor('#FFFFFF')
              .textAlign(TextAlign.Center)
              .width(110)
              .height(40)
              .borderRadius(20)
              .backgroundColor(CC.teal)
              .margin({ top: 14 })
              .onClick(() => {
                this.refreshAll(true);
              })
          }
          .width('100%')
          .padding(32)
          .alignItems(HorizontalAlign.Center)
        } else {
          this.sectionHeader('功能设置')
          Column() {
            this.switchRow(P_SWITCH, '摄像机开关', '', true, '摄像机已开启', '摄像机已进入休眠')
            this.dividerLine()
            this.sleepSwitchRow()
            this.dividerLine()
            this.arrowRow('定时休眠时间段', sleepSummary(this.timeOff()), true, false, 'sleepTime')
            this.dividerLine()
            if (this.hasKey(P_PING_IP_OFF) || this.hasKey(P_PHONE_MAC_LIST)) {
              Row() {
                Text('智能开关机')
                  .fontSize(15)
                  .fontColor(CC.textPrimary)
                  .layoutWeight(1)
                Text(boolProp(this.props, P_PING_IP_OFF, false) ? '已开启' : '未开启')
                  .fontSize(14)
                  .fontColor(boolProp(this.props, P_PING_IP_OFF, false) ? CC.textPrimary : CC.textSecondary)
                  .margin({ right: 4 })
                Text('›')
                  .fontSize(20)
                  .fontColor(CC.textSecondary)
              }
              .width('100%')
              .padding({ left: 16, right: 16, top: 15, bottom: 15 })
              .backgroundColor(CC.cardBg)
              .alignItems(VerticalAlign.Center)
              .onClick(() => {
                this.openPage('smartPower');
              })
              this.dividerLine()
            }
            this.arrowRow('智能看护设置', '', true, false, 'care')
            this.dividerLine()
            this.switchRow(P_PTZ_CRUISE_SWITCH, '定时巡航', '开启后，摄像机会在设定时内定期转动镜头，查看周围异常情况', false,
              '定时巡航已开启', '定时巡航已关闭')
            this.dividerLine()
            this.arrowRow('画面、夜视及声音', '', true, false, 'sound')
            if (this.hasKey(P_SD_STORAGE) || this.hasKey(P_SD_FORMAT_STATE)) {
              this.dividerLine()
              this.arrowRow('存储', '', true, false, 'storage')
            }
          }
          .width('100%')
          .backgroundColor(CC.cardBg)

          this.gap(10)
          Column() {
            this.arrowRow('设备分组', this.deviceGroupName.length > 0 ? this.deviceGroupName : '未分组', true, false, 'group')
          }
          .width('100%')
          .backgroundColor(CC.cardBg)
          this.gap(20)
        }
      }
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：设备信息 ======================

  @Builder
  infoPage() {
    this.topBar('关于 ' + (this.productName().length > 0 ? this.productName() : this.device.displayName()), 'main', '', '')
    Scroll() {
      Column() {
        Column() {
          Column() {
            Text('◉')
              .fontSize(40)
              .fontColor(CC.teal)
          }
          .width(96)
          .height(96)
          .borderRadius(48)
          .backgroundColor(CC.chipBg)
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
        }
        .width('100%')
        .padding({ top: 22, bottom: 18 })
        .backgroundColor(CC.cardBg)
        .alignItems(HorizontalAlign.Center)

        this.dividerLine()
        this.kvRow('设备名称', this.device.displayName())
        this.dividerLine()
        Row() {
          Text('设备ID')
            .fontSize(15)
            .fontColor(CC.textPrimary)
            .layoutWeight(1)
          Text(this.fullDeviceId())
            .fontSize(14)
            .fontColor(CC.textSecondary)
          Text('⧉')
            .fontSize(18)
            .fontColor(CC.textSecondary)
            .padding({ left: 8 })
            .onClick(() => {
              this.copyDeviceId();
            })
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 15, bottom: 15 })
        .backgroundColor(CC.cardBg)
        .alignItems(VerticalAlign.Center)

        this.dividerLine()
        if (this.firmwareVersion().length > 0) {
          this.kvRow('固件版本', this.firmwareVersion())
          this.dividerLine()
        }
        if (this.productName().length > 0) {
          this.kvRow('产品型号', this.productName())
          this.dividerLine()
        }
        this.gap(12)
      }
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：时间段编辑 ======================

  @Builder
  dayChip(day: number) {
    Text(weekdayName(day))
      .fontSize(13)
      .fontColor(this.isDaySelected(day) ? CC.teal : CC.textSecondary)
      .backgroundColor(this.isDaySelected(day) ? '#1A00A896' : CC.cardBg)
      .borderRadius(16)
      .border({ width: 1, color: this.isDaySelected(day) ? CC.teal : CC.divider })
      .padding({ left: 18, right: 18, top: 7, bottom: 7 })
      .margin({ right: 12 })
      .onClick(() => {
        this.toggleDay(day);
      })
  }

  @Builder
  timeRangePage(title: string, backPage: string, startLabel: string, endLabel: string) {
    this.topBar(title, backPage, '保存', 'saveTime')
    Scroll() {
      Column() {
        Column() {
          Row() {
            Text(startLabel)
              .fontSize(15)
              .fontColor(CC.textPrimary)
              .layoutWeight(1)
            Text(this.draftStart)
              .fontSize(16)
              .fontColor(CC.textPrimary)
              .margin({ right: 4 })
            Text('›')
              .fontSize(20)
              .fontColor(CC.textSecondary)
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 15, bottom: 15 })
          .alignItems(VerticalAlign.Center)
          .onClick(() => {
            this.openPicker('start');
          })

          this.dividerLine()
          Row() {
            Text(endLabel)
              .fontSize(15)
              .fontColor(CC.textPrimary)
              .layoutWeight(1)
            Text(this.draftEnd)
              .fontSize(16)
              .fontColor(CC.textPrimary)
              .margin({ right: 4 })
            Text('›')
              .fontSize(20)
              .fontColor(CC.textSecondary)
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 15, bottom: 15 })
          .alignItems(VerticalAlign.Center)
          .onClick(() => {
            this.openPicker('end');
          })
        }
        .width('100%')
        .backgroundColor(CC.cardBg)

        this.gap(10)
        Column() {
          Text('选择执行频率')
            .fontSize(14)
            .fontColor(CC.textPrimary)
          Row() {
            ForEach(WEEK_ROW_1, (day: number) => {
              this.dayChip(day)
            }, (day: number) => 'w1_' + day.toString())
          }
          .width('100%')
          .margin({ top: 12 })
          Row() {
            ForEach(WEEK_ROW_2, (day: number) => {
              this.dayChip(day)
            }, (day: number) => 'w2_' + day.toString())
          }
          .width('100%')
          .margin({ top: 10 })
          Text('修改后点击右上角「保存」生效')
            .fontSize(11)
            .fontColor(CC.textSecondary)
            .margin({ top: 12 })
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 14, bottom: 14 })
        .backgroundColor(CC.cardBg)
        .alignItems(HorizontalAlign.Start)
      }
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：智能开关机 ======================

  @Builder
  smartPowerPage() {
    this.topBar('智能开关机', 'main', '', '')
    Scroll() {
      Column() {
        if (this.hasKey(P_PING_IP_OFF)) {
          Column() {
            this.switchRow(P_PING_IP_OFF, '主人在家时关机', '摄像机与手机连接同一 WIFI 时，认为主人在家', false, '', '')
          }
          .width('100%')
          .backgroundColor(CC.cardBg)
        }
        if (this.hasKey(P_PHONE_MAC_LIST)) {
          this.gap(10)
          this.sectionHeader('手机MAC地址')
          Row() {
            TextInput({ text: this.mac, placeholder: '输入手机MAC地址' })
              .fontSize(15)
              .placeholderColor(CC.textHint)
              .backgroundColor('#00000000')
              .padding(0)
              .layoutWeight(1)
              .onChange((value: string) => {
                this.onMacInput(value);
              })
            if (this.mac.length > 0) {
              Text('✕')
                .fontSize(16)
                .fontColor(CC.textSecondary)
                .padding({ left: 8, right: 4, top: 8, bottom: 8 })
                .onClick(() => {
                  this.clearMac();
                })
            }
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 6, bottom: 6 })
          .backgroundColor(CC.cardBg)
          .alignItems(VerticalAlign.Center)

          Text(this.macHint())
            .fontSize(12)
            .fontColor(this.macInvalid() ? CC.callRed : CC.textSecondary)
            .lineHeight(18)
            .padding({ left: 16, right: 16 })
            .margin({ top: 10 })
        }
      }
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：智能看护 ======================

  @Builder
  carePage() {
    this.topBar('智能看护设置', 'main', '', '')
    Scroll() {
      Column() {
        this.sectionHeader('智能看护')
        Column() {
          this.switchRow(P_DETECTION_SWITCH, '智能看护', 'AI智能识别，开启侦测并触发录像', true, '', '')
          this.dividerLine()
          this.arrowRow('智能看护时间段', timeRangeSummary(this.detectTimer()), true, false, 'careTime')
          this.dividerLine()
          this.arrowRow('侦测灵敏度', sensitivityLabel(intProp(this.props, P_DETECT_SENSITIVITY, 1)), true, false, 'careSens')
          if (this.hasKey(P_HUMAN_OUTLINE)) {
            this.dividerLine()
            this.switchRow(P_HUMAN_OUTLINE, '人形画框标识', '在画面中标记识别到的人形', false, '', '')
          }
          if (this.hasKey(P_HUMANOID_FILTER)) {
            this.dividerLine()
            this.switchRow(P_HUMANOID_FILTER, '人形过滤', '仅在检测到人形时触发告警', false, '', '')
          }
          if (this.hasKey(P_FACE_RECON)) {
            this.dividerLine()
            this.switchRow(P_FACE_RECON, 'AI人脸识别', '识别人脸并区分家人与陌生人', false, '', '')
          }
          if (this.hasKey(P_PTZ_TRACKING)) {
            this.dividerLine()
            this.switchRow(P_PTZ_TRACKING, '自动追踪', '检测到画面中物体移动时自动转动云台，保持移动区域在画面中心', false, '', '')
          }
        }
        .width('100%')
        .backgroundColor(CC.cardBg)

        this.gap(10)
        this.sectionHeader('哭声与异响侦测')
        Column() {
          this.switchRow(P_CRY_SWITCH, '哭声侦测开关', '检测到哭声、异响时录制视频', true, '', '')
          if (this.hasKey(P_CRY_SENSITIVITY)) {
            this.dividerLine()
            this.arrowRow('哭声侦测灵敏度', sensitivityLabel(intProp(this.props, P_CRY_SENSITIVITY, 1)), true, false, 'careCrySens')
          }
          this.dividerLine()
          this.switchRow(P_DECIBEL_SWITCH, '异响侦测开关', '监测到较大声响时录制视频', true, '', '')
          if (this.hasKey(P_DECIBEL_TRACKING)) {
            this.dividerLine()
            this.switchRow(P_DECIBEL_TRACKING, '异响智能追踪', '检测到异响时云台机左右巡视，抓取异常画面', false, '', '')
          }
        }
        .width('100%')
        .backgroundColor(CC.cardBg)
        this.gap(20)
      }
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：单选列表 ======================

  @Builder
  optionPage(title: string, backPage: string, items: OptionItem[], key: string, fallback: number, okMsg: string,
    afterPage: string) {
    this.topBar(title, backPage, '', '')
    Column() {
      ForEach(items, (item: OptionItem, index: number) => {
        Column() {
          Row() {
            Text(item.label)
              .fontSize(15)
              .fontColor(CC.textPrimary)
              .layoutWeight(1)
            if (intProp(this.props, key, fallback) === item.value) {
              Text('✓')
                .fontSize(14)
                .fontColor('#FFFFFF')
                .width(20)
                .height(20)
                .borderRadius(10)
                .backgroundColor(CC.teal)
                .textAlign(TextAlign.Center)
            }
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 15, bottom: 15 })
          .alignItems(VerticalAlign.Center)
          .onClick(() => {
            if (this.busyKey.length > 0) {
              return;
            }
            this.applyProp(key, item.value, okMsg, afterPage);
          })
          if (index < items.length - 1) {
            this.dividerLine()
          }
        }
        .width('100%')
      }, (item: OptionItem) => key + '_' + item.value.toString())
    }
    .width('100%')
    .layoutWeight(1)
    .backgroundColor(CC.cardBg)
  }

  // ====================== 子页面：画面、夜视及声音 ======================

  @Builder
  soundPage() {
    this.topBar('画面、夜视及声音', 'main', '', '')
    Scroll() {
      Column() {
        this.sectionHeader('画面')
        Column() {
          this.arrowRow('安装方向', imageFlipLabel(intProp(this.props, P_IMAGE_FLIP, 0)), true, false, 'install')
          this.dividerLine()
          this.arrowRow('夜视模式', nightvisionLabel(intProp(this.props, P_NIGHTVISION, 2)), true, false, 'nightVision')
          this.dividerLine()
          this.arrowRow('清晰度', clarityLabel(intProp(this.props, P_CLARITY_MODE, 2)), true, false, 'clarity')
        }
        .width('100%')
        .backgroundColor(CC.cardBg)

        this.gap(10)
        this.sectionHeader('声音')
        Column() {
          Column() {
            Text('摄像机发出声音的音量')
              .fontSize(15)
              .fontColor(CC.textPrimary)
            Row() {
              Text('0')
                .fontSize(11)
                .fontColor(CC.textSecondary)
              Slider({ value: this.volume, min: 0, max: 100, step: 1 })
                .layoutWeight(1)
                .selectedColor(CC.teal)
                .blockColor('#FFFFFF')
                .trackColor(CC.divider)
                .margin({ left: 8, right: 8 })
                .onChange((value: number, mode: SliderChangeMode) => {
                  this.volume = clampInt(Math.round(value), 0, 100);
                  if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                    this.applyProp(P_VOLUME, this.volume, '');
                  }
                })
              Text('100')
                .fontSize(11)
                .fontColor(CC.textSecondary)
            }
            .width('100%')
            .alignItems(VerticalAlign.Center)
            .margin({ top: 6 })
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 12, bottom: 12 })
          .alignItems(HorizontalAlign.Start)

          this.dividerLine()
          this.switchRow(P_VOICE_ONLINE, '设备上线提示音', '', false, '', '')
          this.dividerLine()
          this.switchRow(P_VOICE_OFFLINE, '设备离线提示音', '', false, '', '')
          this.dividerLine()
          this.switchRow(P_VOICE_WATCH, '有人查看提示音', '', false, '', '')
          this.dividerLine()
          this.switchRow(P_VOICE_UPGRADE, '更新提示音', '', false, '', '')
          this.dividerLine()
          this.switchRow(P_MUTE_RECORD, '无声录制', '关闭录像中的声音，对卡录像、云录像和事件录像生效', false, '', '')
        }
        .width('100%')
        .backgroundColor(CC.cardBg)
        this.gap(20)
      }
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：安装方向 ======================

  @Builder
  installCard(value: number, title: string, desc: string) {
    Stack({ alignContent: Alignment.TopEnd }) {
      Row() {
        Column() {
          Text('◉')
            .fontSize(22)
            .fontColor(CC.teal)
        }
        .width(42)
        .height(42)
        .borderRadius(21)
        .backgroundColor(CC.chipBg)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)

        Column() {
          Text(title)
            .fontSize(16)
            .fontWeight(FontWeight.Medium)
            .fontColor(CC.textPrimary)
          Text(desc)
            .fontSize(12)
            .fontColor(CC.textSecondary)
            .margin({ top: 3 })
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)
        .margin({ left: 12 })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 16, bottom: 16 })
      .alignItems(VerticalAlign.Center)

      if (this.installSelected(value)) {
        Text('✓')
          .fontSize(12)
          .fontColor('#FFFFFF')
          .width(24)
          .height(20)
          .textAlign(TextAlign.Center)
          .backgroundColor(CC.teal)
          .borderRadius({ topRight: 8, bottomLeft: 8 })
      }
    }
    .width('100%')
    .margin({ bottom: 12 })
    .borderRadius(8)
    .backgroundColor(CC.cardBg)
    .border({ width: this.installSelected(value) ? 1.5 : 0.5, color: this.installSelected(value) ? CC.teal : CC.divider })
    .onClick(() => {
      if (this.busyKey.length > 0) {
        return;
      }
      this.applyProp(P_IMAGE_FLIP, value, '已切换安装方向', 'sound');
    })
  }

  @Builder
  installPage() {
    this.topBar('安装方向', 'sound', '', '')
    Column() {
      this.installCard(0, '正向安装', '画面不旋转')
      this.installCard(3, '倒置安装', '旋转 180°')
    }
    .width('100%')
    .layoutWeight(1)
    .padding(16)
    .alignItems(HorizontalAlign.Start)
  }

  // ====================== 子页面：存储 ======================

  @Builder
  storagePage() {
    this.topBar('存储', 'main', '?', 'storageTip')
    Scroll() {
      Column() {
        Column() {
          Text('剩余空间')
            .fontSize(12)
            .fontColor('#E6FFFFFF')
          Text(this.storageHas() ? formatBytes(this.sd().free) : '--')
            .fontSize(28)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF')
            .margin({ top: 4 })
          Text(this.storageHas() ? formatBytes(this.sd().total) : '未上报')
            .fontSize(11)
            .fontColor('#B3FFFFFF')
            .margin({ top: 6 })
        }
        .width(168)
        .height(168)
        .borderRadius(84)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .linearGradient({ angle: 180, colors: [[CC.teal, 0.0], [CC.tealDark, 1.0]] })

        Text(this.storageStatusText())
          .fontSize(13)
          .fontColor(this.hasKey(P_SD_FORMAT_STATE) ? CC.textPrimary : CC.textSecondary)
          .margin({ top: 14 })

        Row() {
          Text('存储卡是电子耗材，和累计存储总量有关 点击了解')
            .fontSize(13)
            .fontColor(CC.textPrimary)
            .layoutWeight(1)
          Text('›')
            .fontSize(20)
            .fontColor(CC.textSecondary)
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 14, bottom: 14 })
        .backgroundColor(CC.cardBg)
        .alignItems(VerticalAlign.Center)
        .margin({ top: 18 })
        .onClick(() => {
          this.toast('存储卡是电子耗材，和累计存储总量有关');
        })

        if (this.storageHas()) {
          Text('格式化存储卡')
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor('#FFFFFF')
            .textAlign(TextAlign.Center)
            .width('100%')
            .height(44)
            .backgroundColor(CC.teal)
            .borderRadius(22)
            .margin({ top: 34 })
            .onClick(() => {
              this.confirmFormat = true;
            })
        } else {
          Text('未检测到存储卡，或设备未上报存储信息，存储卡相关操作暂不可用')
            .fontSize(12)
            .fontColor(CC.textSecondary)
            .textAlign(TextAlign.Center)
            .lineHeight(18)
            .margin({ top: 34 })
        }
      }
      .width('100%')
      .padding({ left: 24, right: 24, top: 26, bottom: 24 })
      .alignItems(HorizontalAlign.Center)
    }
    .width('100%')
    .layoutWeight(1)
    .backgroundColor(CC.cardBg)
    .scrollBar(BarState.Off)
    .align(Alignment.TopStart)
  }

  // ====================== 子页面：设备分组 ======================

  @Builder
  groupPage() {
    this.topBar('移动至分组', 'main', '', '')
    Stack({ alignContent: Alignment.Bottom }) {
      Scroll() {
        Column() {
          ForEach(this.groups, (g: IotGroup) => {
            Row() {
              Text(this.deviceGroupId === g.id ? '●' : '○')
                .fontSize(18)
                .fontColor(this.deviceGroupId === g.id ? CC.teal : CC.textHint)
              Text(g.name)
                .fontSize(15)
                .fontColor(CC.textPrimary)
                .margin({ left: 12 })
                .layoutWeight(1)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
            }
            .width('100%')
            .padding({ left: 14, right: 14, top: 15, bottom: 15 })
            .backgroundColor(CC.cardBg)
            .borderRadius(6)
            .margin({ left: 12, right: 12, top: 5, bottom: 5 })
            .alignItems(VerticalAlign.Center)
            .onClick(() => {
              this.pickGroup(g);
            })
          }, (g: IotGroup) => g.id)

          if (this.groups.length === 0) {
            Text('暂未获取到分组列表')
              .fontSize(13)
              .fontColor(CC.textSecondary)
              .padding(16)
          }
        }
        .width('100%')
        .padding({ top: 5, bottom: 90 })
      }
      .width('100%')
      .height('100%')
      .scrollBar(BarState.Off)
      .align(Alignment.TopStart)

      Text('新建分组')
        .fontSize(15)
        .fontWeight(FontWeight.Medium)
        .fontColor('#FFFFFF')
        .textAlign(TextAlign.Center)
        .width('86%')
        .height(44)
        .backgroundColor(CC.teal)
        .borderRadius(22)
        .margin({ bottom: 16 })
        .onClick(() => {
          this.newGroupName = '';
          this.showCreateGroup = true;
        })
    }
    .width('100%')
    .layoutWeight(1)
  }

  // ====================== 对话框 ======================

  @Builder
  formatDialog() {
    Column() {
      Column() {
        Text('格式化存储卡')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        Text('格式化后存储卡内的所有录像将被清空且无法恢复，确定继续吗？')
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
              this.confirmFormat = false;
            })
          Text('确定')
            .fontSize(15)
            .fontColor(CC.teal)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.confirmFormat = false;
              this.formatSd();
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
  createGroupDialog() {
    Column() {
      Column() {
        Text('新建分组')
          .fontSize(18)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        TextInput({ text: this.newGroupName, placeholder: '分组名称（1-12个字）' })
          .fontSize(14)
          .placeholderColor(CC.textHint)
          .height(44)
          .margin({ top: 14 })
          .onChange((value: string) => {
            if (value.length <= 12) {
              this.newGroupName = value;
            }
          })
        Row() {
          Text('取消')
            .fontSize(15)
            .fontColor(CC.textPrimary)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.showCreateGroup = false;
            })
          Text('确定')
            .fontSize(15)
            .fontColor(this.newGroupName.trim().length > 0 ? CC.teal : CC.textHint)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              if (this.newGroupName.trim().length > 0) {
                this.createGroup();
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
  timePickerDialog() {
    Column() {
      Column() {
        Text(this.pickerTarget === 'start' ? '选择开始时间' : '选择结束时间')
          .fontSize(17)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        TimePicker({ selected: this.pickerDate })
          .useMilitaryTime(true)
          .width('100%')
          .margin({ top: 8 })
          .onChange((value: TimePickerResult) => {
            this.pickerHour = value.hour;
            this.pickerMinute = value.minute;
          })
        Row() {
          Text('取消')
            .fontSize(15)
            .fontColor(CC.textPrimary)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.pickerVisible = false;
            })
          Text('确定')
            .fontSize(15)
            .fontColor(CC.teal)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .onClick(() => {
              this.confirmPicker();
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.End)
        .margin({ top: 8 })
      }
      .width('86%')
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

  build() {
    Stack() {
      Column() {
        if (this.page === 'main') {
          this.topBar('设置', '', '', '')
          this.mainContent()
        } else if (this.page === 'info') {
          this.infoPage()
        } else if (this.page === 'sleepTime') {
          this.timeRangePage('定时休眠时间设置', 'main', '开始休眠', '结束休眠')
        } else if (this.page === 'smartPower') {
          this.smartPowerPage()
        } else if (this.page === 'care') {
          this.carePage()
        } else if (this.page === 'careSens') {
          this.optionPage('侦测灵敏度', 'care', SENSITIVITY_OPTIONS, P_DETECT_SENSITIVITY, 1, '', 'care')
        } else if (this.page === 'careCrySens') {
          this.optionPage('哭声侦测灵敏度', 'care', SENSITIVITY_OPTIONS, P_CRY_SENSITIVITY, 1, '', 'care')
        } else if (this.page === 'careTime') {
          this.timeRangePage('智能看护时间段', 'care', '开始时间', '结束时间')
        } else if (this.page === 'sound') {
          this.soundPage()
        } else if (this.page === 'nightVision') {
          this.optionPage('夜视模式', 'sound', NIGHT_OPTIONS, P_NIGHTVISION, 2, '夜视模式已切换', 'sound')
        } else if (this.page === 'clarity') {
          this.optionPage('清晰度', 'sound', CLARITY_OPTIONS, P_CLARITY_MODE, 2, '清晰度已切换', 'sound')
        } else if (this.page === 'install') {
          this.installPage()
        } else if (this.page === 'storage') {
          this.storagePage()
        } else if (this.page === 'group') {
          this.groupPage()
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor(CC.pageBg)

      if (this.confirmFormat) {
        this.formatDialog()
      }
      if (this.showCreateGroup) {
        this.createGroupDialog()
      }
      if (this.pickerVisible) {
        this.timePickerDialog()
      }
    }
    .width('100%')
    .height('100%')
  }
}
