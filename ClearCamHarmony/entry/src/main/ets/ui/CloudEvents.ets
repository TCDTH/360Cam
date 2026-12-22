import { BusinessError } from '@kit.BasicServicesKit';
import { CameraDevice, CloudEvent, Session } from '../data/model/Models';
import { ReplayApi } from '../data/api/ReplayApi';
import { NavBack } from '../data/NavBack';
import { CC } from './Theme';

/**
 * 云录像（事件）列表：按天拉取某设备的云端事件（ReplayApi.getPlaybackEvents + parseEvents），
 * 点击事件后 resolvePlayUrl 换预签名 MP4 地址并用鸿蒙 Video 播放，支持上/下一条连续查看。
 */

const WEEK_NAMES: string[] = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'];

class DayItem {
  key: string = '';
  label: string = '';
  sub: string = '';

  constructor(key: string, label: string, sub: string) {
    this.key = key;
    this.label = label;
    this.sub = sub;
  }
}

function pad2(n: number): string {
  return n < 10 ? '0' + n.toString() : n.toString();
}

function dayKey(d: Date): string {
  return d.getFullYear().toString() + pad2(d.getMonth() + 1) + pad2(d.getDate());
}

function recentDays(): DayItem[] {
  const out: DayItem[] = [];
  const now = new Date();
  for (let i = 0; i < 7; i++) {
    const d = new Date(now.getFullYear(), now.getMonth(), now.getDate() - i);
    let label = WEEK_NAMES[d.getDay()];
    if (i === 0) {
      label = '今天';
    } else if (i === 1) {
      label = '昨天';
    }
    out.push(new DayItem(dayKey(d), label, pad2(d.getMonth() + 1) + '-' + pad2(d.getDate())));
  }
  return out;
}

function timeText(ms: number): string {
  const d = new Date(ms);
  return pad2(d.getHours()) + ':' + pad2(d.getMinutes()) + ':' + pad2(d.getSeconds());
}

@Component
export struct CloudEvents {
  device: CameraDevice = new CameraDevice();
  session: Session = new Session();
  @State days: DayItem[] = [];
  @State selectedKey: string = '';
  @State loading: boolean = false;
  @State errorMsg: string = '';
  @State events: CloudEvent[] = [];
  @State playIndex: number = -1;
  @State playUrl: string = '';
  @State resolving: boolean = false;
  @State playError: string = '';
  private api: ReplayApi = new ReplayApi();
  private controller: VideoController = new VideoController();
  private playSeq: number = 0;
  private loadSeq: number = 0;
  private backPushed: boolean = false;
  private backHandler: () => boolean = (): boolean => this.handleBack();

  aboutToAppear(): void {
    this.days = recentDays();
    if (this.days.length > 0) {
      this.selectedKey = this.days[0].key;
      this.load();
    }
  }

  aboutToDisappear(): void {
    this.playSeq++;
    this.loadSeq++;
    this.removeBack();
    try {
      this.controller.stop();
    } catch (e) {
      // 停止失败忽略
    }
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
    if (this.playIndex >= 0) {
      this.closePlay();
      return true;
    }
    return false;
  }

  private pushBack(): void {
    if (!this.backPushed) {
      this.backPushed = true;
      NavBack.push(this.backHandler);
    }
  }

  private removeBack(): void {
    if (this.backPushed) {
      this.backPushed = false;
      NavBack.remove(this.backHandler);
    }
  }

  private async load(): Promise<void> {
    const sn = this.device.serial;
    if (sn.length === 0) {
      this.errorMsg = '设备序列号为空';
      return;
    }
    this.loadSeq++;
    const seq = this.loadSeq;
    this.loading = true;
    this.errorMsg = '';
    try {
      const raw = await this.api.getPlaybackEvents(this.session, sn, this.selectedKey);
      if (seq !== this.loadSeq) {
        return;
      }
      this.events = this.api.parseEvents(raw);
    } catch (e) {
      if (seq !== this.loadSeq) {
        return;
      }
      const err = e as Error;
      this.events = [];
      this.errorMsg = err.message !== undefined ? err.message : '加载云录像失败';
    } finally {
      if (seq === this.loadSeq) {
        this.loading = false;
      }
    }
  }

  private selectDay(key: string): void {
    if (key === this.selectedKey) {
      return;
    }
    this.selectedKey = key;
    this.events = [];
    this.load();
  }

  private playTitle(): string {
    const idx = this.playIndex;
    if (idx < 0 || idx >= this.events.length) {
      return '';
    }
    const ev = this.events[idx];
    return this.device.displayName() + ' · ' + ev.typeLabel() + ' ' + timeText(ev.eventTime);
  }

  private hasPrev(): boolean {
    return this.playIndex > 0 && this.events[this.playIndex - 1].videoUrl.length > 0;
  }

  private hasNext(): boolean {
    return this.playIndex >= 0 && this.playIndex < this.events.length - 1 &&
      this.events[this.playIndex + 1].videoUrl.length > 0;
  }

  private startPlay(index: number): void {
    if (index < 0 || index >= this.events.length) {
      return;
    }
    const ev = this.events[index];
    if (ev.videoUrl.length === 0) {
      this.toast('该事件没有可播放的录像');
      return;
    }
    this.playSeq++;
    const seq = this.playSeq;
    this.playIndex = index;
    this.playUrl = '';
    this.playError = '';
    this.resolving = true;
    this.pushBack();
    try {
      this.controller.stop();
    } catch (e) {
      // 停止失败忽略
    }
    this.resolve(ev, seq);
  }

  private async resolve(ev: CloudEvent, seq: number): Promise<void> {
    try {
      const url = await this.api.resolvePlayUrl(this.session, this.device.serial, ev.videoUrl);
      if (seq !== this.playSeq) {
        return;
      }
      this.playUrl = url;
      this.resolving = false;
    } catch (e) {
      if (seq !== this.playSeq) {
        return;
      }
      const err = e as Error;
      this.playError = err.message !== undefined ? err.message : '解析播放地址失败';
      this.resolving = false;
    }
  }

  private closePlay(): void {
    this.playSeq++;
    this.playIndex = -1;
    this.playUrl = '';
    this.playError = '';
    this.resolving = false;
    this.removeBack();
    try {
      this.controller.stop();
    } catch (e) {
      // 停止失败忽略
    }
  }

  @Builder
  dateStrip() {
    Scroll() {
      Row({ space: 8 }) {
        ForEach(this.days, (d: DayItem) => {
          Column() {
            Text(d.label)
              .fontSize(13)
              .fontWeight(d.key === this.selectedKey ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(d.key === this.selectedKey ? '#FFFFFF' : CC.textPrimary)
            Text(d.sub)
              .fontSize(11)
              .fontColor(d.key === this.selectedKey ? '#E6FFFB' : CC.textHint)
              .margin({ top: 2 })
          }
          .padding({ left: 14, right: 14, top: 8, bottom: 8 })
          .backgroundColor(d.key === this.selectedKey ? CC.teal : CC.cardBg)
          .borderRadius(10)
          .onClick(() => {
            this.selectDay(d.key);
          })
        }, (d: DayItem) => d.key)
      }
      .padding({ left: 12, right: 12 })
    }
    .scrollable(ScrollDirection.Horizontal)
    .scrollBar(BarState.Off)
    .width('100%')
    .margin({ top: 8 })
  }

  @Builder
  eventRow(ev: CloudEvent) {
    Row() {
      if (ev.thumbUrl.length > 0) {
        Image(ev.thumbUrl)
          .width(112)
          .height(70)
          .objectFit(ImageFit.Cover)
          .borderRadius(8)
          .backgroundColor(CC.chipBg)
      } else {
        Column() {
          Text('无封面')
            .fontSize(11)
            .fontColor(CC.textHint)
        }
        .width(112)
        .height(70)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .borderRadius(8)
        .backgroundColor(CC.chipBg)
      }

      Column() {
        Text(ev.typeLabel())
          .fontSize(15)
          .fontWeight(FontWeight.Medium)
          .fontColor(CC.textPrimary)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
        Text(timeText(ev.eventTime) + (ev.durationSec > 0 ? ' · ' + ev.durationSec.toString() + ' 秒' : ''))
          .fontSize(12)
          .fontColor(CC.textSecondary)
          .margin({ top: 6 })
          .width('100%')
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)
      .margin({ left: 12 })
    }
    .width('100%')
    .padding(10)
    .backgroundColor(CC.cardBg)
    .borderRadius(12)
    .alignItems(VerticalAlign.Center)
  }

  @Builder
  playerOverlay() {
    Column() {
      Row() {
        Text('‹ 返回')
          .fontSize(15)
          .fontColor('#FFFFFF')
          .padding({ left: 12, right: 12, top: 12, bottom: 12 })
          .onClick(() => {
            this.closePlay();
          })
        Text(this.playTitle())
          .fontSize(15)
          .fontWeight(FontWeight.Medium)
          .fontColor('#FFFFFF')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .layoutWeight(1)
          .margin({ left: 4, right: 12 })
      }
      .width('100%')
      .height(52)
      .alignItems(VerticalAlign.Center)

      Stack() {
        if (this.playUrl.length > 0) {
          Video({ src: this.playUrl, controller: this.controller })
            .width('100%')
            .aspectRatio(16 / 9)
            .autoPlay(true)
            .controls(true)
            .objectFit(ImageFit.Contain)
            .backgroundColor('#000000')
            .onError((err: BusinessError) => {
              this.playError = '播放失败（' + (err.code !== undefined ? err.code.toString() : '未知错误') + '）';
              this.playUrl = '';
            })
        } else if (this.resolving) {
          Column() {
            LoadingProgress()
              .width(36)
              .height(36)
              .color('#FFFFFF')
            Text('正在解析播放地址…')
              .fontSize(13)
              .fontColor('#E5E7EB')
              .margin({ top: 10 })
          }
          .width('100%')
          .height('100%')
          .justifyContent(FlexAlign.Center)
        } else {
          Column() {
            Text('播放失败')
              .fontSize(14)
              .fontColor('#FFFFFF')
            if (this.playError.length > 0) {
              Text(this.playError)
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
                if (this.playIndex >= 0) {
                  this.startPlay(this.playIndex);
                }
              })
          }
          .width('100%')
          .height('100%')
          .justifyContent(FlexAlign.Center)
        }
      }
      .width('100%')
      .aspectRatio(16 / 9)
      .backgroundColor('#000000')

      Row({ space: 12 }) {
        Text('上一条')
          .fontSize(14)
          .fontColor(this.hasPrev() ? '#FFFFFF' : '#666666')
          .padding({ left: 16, right: 16, top: 10, bottom: 10 })
          .backgroundColor('#333333')
          .borderRadius(18)
          .onClick(() => {
            if (this.hasPrev()) {
              this.startPlay(this.playIndex - 1);
            }
          })
        Text(this.playIndex >= 0 ? (this.playIndex + 1).toString() + '/' + this.events.length.toString() : '')
          .fontSize(13)
          .fontColor('#E5E7EB')
        Text('下一条')
          .fontSize(14)
          .fontColor(this.hasNext() ? '#FFFFFF' : '#666666')
          .padding({ left: 16, right: 16, top: 10, bottom: 10 })
          .backgroundColor('#333333')
          .borderRadius(18)
          .onClick(() => {
            if (this.hasNext()) {
              this.startPlay(this.playIndex + 1);
            }
          })
      }
      .width('100%')
      .justifyContent(FlexAlign.Center)
      .margin({ top: 18 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#000000')
    .justifyContent(FlexAlign.Start)
  }

  build() {
    Column() {
      Row() {
        Text('云录像')
          .fontSize(15)
          .fontWeight(FontWeight.Bold)
          .fontColor(CC.textPrimary)
        Blank()
        Text(this.loading ? '加载中…' : '刷新')
          .fontSize(12)
          .fontColor(this.loading ? CC.textHint : CC.teal)
          .padding({ left: 8, right: 8, top: 4, bottom: 4 })
          .onClick(() => {
            if (!this.loading) {
              this.load();
            }
          })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 12 })
      .alignItems(VerticalAlign.Center)

      this.dateStrip()

      if (this.loading && this.events.length === 0) {
        Column() {
          LoadingProgress()
            .width(36)
            .height(36)
            .color(CC.teal)
          Text('正在读取云录像…')
            .fontSize(13)
            .fontColor(CC.textSecondary)
            .margin({ top: 10 })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.errorMsg.length > 0) {
        Column() {
          Text('加载失败')
            .fontSize(15)
            .fontColor(CC.textPrimary)
          Text(this.errorMsg)
            .fontSize(12)
            .fontColor(CC.textSecondary)
            .margin({ top: 8 })
            .textAlign(TextAlign.Center)
            .padding({ left: 24, right: 24 })
          Text('重试')
            .fontSize(14)
            .fontColor(CC.teal)
            .padding({ left: 16, right: 16, top: 8, bottom: 8 })
            .margin({ top: 12 })
            .onClick(() => {
              this.load();
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.events.length === 0) {
        Column() {
          Text('这一天没有云录像')
            .fontSize(15)
            .fontColor(CC.textPrimary)
          Text('云录像由设备侦测触发并上传云端（近 7 天），可切换上方日期查看。')
            .fontSize(12)
            .fontColor(CC.textSecondary)
            .lineHeight(18)
            .textAlign(TextAlign.Center)
            .margin({ top: 8 })
            .padding({ left: 24, right: 24 })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 10 }) {
          ForEach(this.events, (ev: CloudEvent, index: number) => {
            ListItem() {
              this.eventRow(ev)
            }
            .onClick(() => {
              this.startPlay(index);
            })
          }, (ev: CloudEvent, index: number) => index.toString() + '|' + ev.videoUrl)
        }
        .width('100%')
        .layoutWeight(1)
        .padding({ left: 12, right: 12, top: 10, bottom: 16 })
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .bindContentCover(this.playIndex >= 0, this.playerOverlay(), {
      onDisappear: () => {
        if (this.playIndex >= 0) {
          this.closePlay();
        }
      },
    })
  }
}
