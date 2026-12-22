import { IotGroup, IotInvokeResult, Session } from '../model/Models';
import { ReplayApi } from './ReplayApi';
import { parseGroups } from './DeviceSettingsApi';

/**
 * 单设备 IoT 操作入口（对应 Android 版 AppViewModel 的 withIot / iotMutex）：
 *  - 缓存 product_key（设备标识），云台/设置/分组请求自动补齐；
 *  - 所有 IoT 请求串行执行，避免同账号并发触发网关 102003「账号在其他设备上登录」。
 */
export class IotClient {
  private api: ReplayApi;
  private session: Session;
  private serial: string;
  private pk: string = '';
  private tail: Promise<void> = Promise.resolve();

  constructor(session: Session, serial: string, api: ReplayApi = new ReplayApi()) {
    this.session = session;
    this.serial = serial;
    this.api = api;
  }

  private async serialized<T>(task: () => Promise<T>): Promise<T> {
    const prev = this.tail;
    let release: () => void = () => {
    };
    this.tail = new Promise<void>((resolve: () => void) => {
      release = resolve;
    });
    await prev;
    try {
      return await task();
    } finally {
      release();
    }
  }

  /** 取设备 product_key：优先缓存，其次查 IoT 设备列表。 */
  async productKey(): Promise<string> {
    if (this.pk.length > 0) {
      return this.pk;
    }
    const map = await this.api.getIotProductKeys(this.session);
    const pk = map.get(this.serial);
    if (pk !== undefined && pk.length > 0) {
      this.pk = pk;
      return pk;
    }
    throw new Error('未获取到设备产品标识 product_key');
  }

  /** 读取全部物模型属性（identifier → 值）。 */
  async properties(): Promise<Record<string, Object>> {
    return this.serialized<Record<string, Object>>(async () => {
      const pk = await this.productKey();
      return await this.api.getIotProperty(this.session, pk, this.serial);
    });
  }

  /** 写入单个属性。 */
  async setProperty(key: string, value: Object): Promise<string> {
    const items: Record<string, Object> = {};
    items[key] = value;
    return this.setProperties(items);
  }

  /** 批量写入属性。 */
  async setProperties(items: Record<string, Object>): Promise<string> {
    return this.serialized<string>(async () => {
      const pk = await this.productKey();
      return await this.api.setIotProperty(this.session, pk, this.serial, JSON.stringify(items));
    });
  }

  /** 设备基础信息（名称/产品名/型号/固件版本等）。 */
  async deviceInfo(): Promise<Record<string, Object>> {
    return this.serialized<Record<string, Object>>(async () => {
      const pk = await this.productKey();
      return await this.api.getIotDeviceInfo(this.session, pk, this.serial);
    });
  }

  /** 账号下全部分组。 */
  async groups(): Promise<IotGroup[]> {
    return this.serialized<IotGroup[]>(async () => {
      const raw = await this.api.getIotGroupList(this.session);
      return parseGroups(raw);
    });
  }

  /** 设备当前所属分组（未分组返回 null）。 */
  async deviceGroup(): Promise<IotGroup | null> {
    return this.serialized<IotGroup | null>(async () => {
      const pk = await this.productKey();
      const raw = await this.api.getIotDeviceGroups(this.session, pk, this.serial);
      const list = parseGroups(raw);
      return list.length > 0 ? list[0] : null;
    });
  }

  /** 把设备移动到新分组。 */
  async moveGroup(fromGroupId: string, toGroupId: string): Promise<void> {
    await this.serialized<void>(async () => {
      const pk = await this.productKey();
      await this.api.moveIotDeviceGroup(this.session, pk, this.serial, fromGroupId, toGroupId);
    });
  }

  /** 新建分组，返回 group_id。 */
  async createGroup(name: string): Promise<string> {
    return this.serialized<string>(async () => {
      return await this.api.createIotGroup(this.session, name);
    });
  }

  /** 调用物模型服务（云台控制 / 校准 / 收藏点 / 巡航 / 格式化）。 */
  async invoke(identifier: string, inputJson: string, async: boolean): Promise<IotInvokeResult> {
    return this.serialized<IotInvokeResult>(async () => {
      const pk = await this.productKey();
      return await this.api.invokeIotService(this.session, pk, this.serial, identifier, inputJson, async);
    });
  }
}
