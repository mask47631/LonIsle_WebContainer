# LonIsle WebContainer

跨平台 Web 容器（iOS / Android），加载任意 H5 页面，透明拦截标准 Web API 路由到原生实现，同时提供私有 API 给页面显式调用原生能力。

## 功能

### 透明拦截（页面无需改造）

| 能力 | iOS | Android |
|------|-----|---------|
| `<input type="file">` 文件选择 | WKWebView 原生 | `onShowFileChooser` 拦截 |
| `<input capture="camera">` 拍照 | WKWebView 原生 | `isCaptureEnabled` → 系统相机 |
| `getUserMedia()` 视频流 | WKWebView 原生 | Chromium WebView 原生 |
| `getUserMedia()` 录音 | WKWebView 原生 | Chromium WebView 原生 |
| `Notification` 推送 | 劫持 → APNs | 劫持 → FCM / 厂商推送 |
| `<a download>` | WKWebView 原生 | `DownloadManager` 拦截 |

### 本地 Web 包 + 热更新

支持将前端包嵌入 App，启动即加载，并通过远程配置文件检测更新、下载 ZIP 解压覆盖。

| 能力 | 说明 |
|------|------|
| 内置 webapp | 放入 `webapp/` 目录（iOS Bundle / Android assets） |
| 启动加载 | 本地包优先 → 404 页面兜底 |
| 直接访问 URL | 修改 `LonIsleConfig` 中的 `useLocalWeb` / `defaultURL` |
| 版本检测 | 远程 `latest.json` 比对版本号 |
| 更新弹窗 | 发现新版本弹出确认框 |
| 下载解压 | ZIP 包下载 → 解压到 Documents/filesDir → 重新加载 |
| Bridge 调用 | `localWeb.checkUpdate` / `localWeb.getInfo` / `localWeb.downloadUpdate` |

### navigator.lonisle 私有 API（注入后自动可用）

```javascript
navigator.lonisle.getDeviceInfo(callback)     // 设备型号/系统版本/屏幕尺寸
navigator.lonisle.getPushChannel(callback)    // 推送 Token + 渠道
navigator.lonisle.getNetworkType(callback)    // WiFi / 4G / 5G
navigator.lonisle.checkPermissions(callback)  // 摄像头/麦克风权限状态
navigator.lonisle.toast(message)              // 原生 Toast
navigator.lonisle.share(options)              // 系统分享面板
navigator.lonisle.copyToClipboard(text)       // 复制到剪贴板
navigator.lonisle.close()                     // 退出 WebView
```

### 判断是否在容器内

```javascript
if (typeof window.LonIsle !== 'undefined') { /* 在 LonIsle 容器内 */ }
if (/LonIsle/.test(navigator.userAgent))   { /* User-Agent 含 LonIsle/1.0 */ }
if (navigator.lonisle)                      { /* 私有 API 可用 */ }
```

## 包名

`com.lonisle.webcontainer` · iOS 18.0+ · Android 14+

## 文档

| 文档 | 说明 |
|------|------|
| [docs/DEVELOPMENT.md](./docs/DEVELOPMENT.md) | 开发环境、编译运行、测试调试 |
| [docs/API.md](./docs/API.md) | `navigator.lonisle` 完整 API 参考 |
| [packages/bridge/src/types/lonisle.d.ts](./packages/bridge/src/types/lonisle.d.ts) | TypeScript 类型声明 |

## 配置

所有配置集中在 `LonIsleConfig` 文件中（iOS: `.swift` / Android: `.kt`），修改无需动业务代码。
