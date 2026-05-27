/**
 * LonIsle WebContainer — navigator.lonisle TypeScript 类型定义
 *
 * 安装后获得 IDE IntelliSense：
 *   声明文件放入项目中即可，无需 npm 包
 *
 * 使用：
 *   navigator.lonisle.getDeviceInfo((data) => console.log(data.platform));
 *   navigator.lonisle.toast("操作成功");
 */

declare global {
  interface Navigator {
    readonly lonisle: LonIsleAPI;
    readonly userAgent: string; // 已注入 " LonIsle/1.0" 后缀
  }

  interface Window {
    LonIsle: LonIsleBridge;
    /** 控制 getUserMedia 劫持开关（默认 false，原生 WebRTC 工作） */
    __LONISLE_HIJACK_CAMERA?: boolean;
  }
}

interface LonIsleAPI {
  // ============================================================
  // 设备信息
  // ============================================================

  /**
   * 获取完整设备信息
   * @returns platform, brand, deviceModel, osVersion, screenWidth, screenHeight 等
   */
  getDeviceInfo(callback: (result: DeviceInfoResult) => void): void;

  /**
   * 获取推送渠道信息
   * @returns pushToken, pushChannel (APNs/FCM/MiPush 等)
   */
  getPushChannel(callback: (result: PushChannelResult) => void): void;

  /**
   * 获取网络类型
   * @returns type: "wifi" | "4g" | "5g" | "cellular" | "unknown"
   */
  getNetworkType(callback: (result: NetworkTypeResult) => void): void;

  /**
   * 检查权限状态
   * @returns camera, microphone, storage, location 权限状态
   */
  checkPermissions(callback: (result: PermissionsResult) => void): void;

  // ============================================================
  // UI
  // ============================================================

  /** 显示原生 Toast（iOS 弹窗 2s 消失，Android 原生 Toast） */
  toast(message: string): void;

  /** 设置状态栏样式 */
  setStatusBar(options: StatusBarOptions): void;

  /** 震动反馈（Android） */
  vibrate?(pattern: VibratePattern): void;

  /** 设置应用角标数字（iOS） */
  setBadge?(count: number): void;

  // ============================================================
  // 系统
  // ============================================================

  /** 调用系统分享 */
  share(options: ShareOptions, callback?: (result: ShareResult) => void): void;

  /** 复制到剪贴板 */
  copyToClipboard(text: string, callback?: (result: ClipboardResult) => void): void;

  /** 获取剪贴板内容（仅 iOS） */
  getClipboard?(callback: (result: ClipboardResult) => void): void;

  /** 退出 WebView（关闭当前页面/返回上一级） */
  close(): void;
}

// ============================================================
// 结果类型
// ============================================================

interface BridgeResult<T = any> {
  id: string;
  code: number;    // 0 = 成功, -1 = 失败
  message: string;
  data: T;
}

interface DeviceInfoResult {
  platform: string;     // "iOS" | "Android"
  brand?: string;       // 厂商（Android）
  manufacturer?: string;
  deviceModel: string;
  deviceName?: string;
  systemName?: string;
  osVersion: string;
  identifierForVendor?: string;
  screenWidth: number;
  screenHeight: number;
  scale?: number;
  density?: number;
  locale: string;
  language: string;
  isDarkMode: boolean;  // 系统深色模式
}

interface PushChannelResult {
  platform: string;
  pushToken: string;
  pushChannel?: string;      // "MiPush" | "HmsPush" | "OppoPush" | "FCM" | "APNs"
  sdkChannel?: string;
  sdkVersion?: string;
  registered?: boolean;
  supportedChannels?: Record<string, boolean>;
}

interface NetworkTypeResult {
  type: "wifi" | "cellular" | "ethernet" | "4g" | "5g" | "unknown";
}

interface PermissionsResult {
  camera: "granted" | "denied" | "denied_permanently";
  microphone: "granted" | "denied" | "denied_permanently";
  storage?: "granted" | "denied" | "denied_permanently";
  photoLibrary?: "granted" | "denied";
}

interface StatusBarOptions {
  style?: "dark" | "light";
  backgroundColor?: string;
}

interface ShareOptions {
  text?: string;
  url?: string;
  title?: string;
}

type VibratePattern = "light" | "medium" | "heavy" | "success" | "warning" | "error";

interface ShareResult {
  success: boolean;
  action?: string;
}

interface ClipboardResult {
  success: boolean;
  text?: string;
}

// ============================================================
// window.LonIsle Bridge 底层接口
// ============================================================

interface LonIsleBridge {
  /** 调用原生方法 */
  invoke(method: string, params: Record<string, any>, callback?: (result: BridgeResult) => void): void;

  /** 监听原生事件 */
  on(event: string, callback: (data: any) => void): void;

  /** 取消监听 */
  off(event: string, callback?: (data: any) => void): void;
}

export {};
