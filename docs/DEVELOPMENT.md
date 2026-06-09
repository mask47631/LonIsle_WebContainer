# 开发指南

## 环境要求

| 平台 | 要求 |
|------|------|
| iOS | macOS + Xcode 15+，iOS 18.0+ |
| Android | Android Studio + Android 14+，minSdk 21 / targetSdk 34 |

## 编译运行

### iOS

```bash
open ios/LonIsleWebContainer/LonIsleWebContainer.xcodeproj
# ⌘R 编译运行
```

默认加载 `webapp/index.html`（首次启动自动从 Bundle 复制），不存在则显示 404 页面。

**直接访问 URL：** 修改 `LonIsleConfig.swift`：

```swift
static let useLocalWeb = false                    // 关闭本地包
static let defaultURL = "https://your-app.com"   // 改为你的线上地址
```

推送需 Xcode → Signing & Capabilities → + Push Notifications。

### Android

```bash
# Android Studio → File → Open → 选择 android/ 目录
# 等待 Gradle Sync → ▶️ Run
```

默认加载 `webapp/index.html`（首次启动自动从 Bundle 复制），不存在则显示 404 页面。

**直接访问 URL：** 修改 `LonIsleConfig.kt`：

```kotlin
const val useLocalWeb = false                    // 关闭本地包
const val defaultURL = "https://your-app.com"    // 改为你的线上地址
```

配置 FCM：Firebase Console → 下载 `google-services.json` → 放入 `android/app/` → 取消 `build.gradle` 中 FCM 依赖注释。

## 配置

所有可修改的配置集中在 `LonIsleConfig` 文件中，无需改动业务代码：

| 平台 | 配置文件 |
|------|---------|
| iOS | `LonIsleConfig.swift` |
| Android | `LonIsleConfig.kt` |

| 配置项 | 说明 |
|------|------|
| `useLocalWeb` | 是否加载 webapp 本地包 |
| `updateConfigURL` | 远程更新检测 URL，空字符串跳过检测 |
| `defaultURL` | 未找到本地包时的默认 URL |
| `domainWhitelist` | 域名白名单，空 = 允许所有（开发模式） |

## 本地 Web 包 + 热更新

### 放入前端包

```
iOS:     ios/LonIsleWebContainer/LonIsleWebContainer/webapp/
Android: android/app/src/main/assets/webapp/
```

必含 `version.json` 和 `index.html`。

### 启用更新检测

`LonIsleConfig` 中填写远程 URL：

```swift
// iOS
static let updateConfigURL = "https://your-server.com/webapp/latest.json"
```

```kotlin
// Android
const val updateConfigURL = "https://your-server.com/webapp/latest.json"
```

### 版本检测格式

本地 `version.json`：

```json
{"version": 1}
{"version": "1.1.0"}
```
（支持整数或语义版本字符串）

远程 `latest.json`：

```json
{
  "version": 2,
  "zipUrl": "https://cdn.example.com/webapp-v2.zip",
  "changelog": "修复了登录样式问题"
}
```

`version` 支持整数或字符串（如 `"2.0.1"`），比较逻辑按 `.` 分段，如 `2.1.0 > 2.0.9 > 1.9.9`。

启动时自动比对版本号，有新版本弹窗确认 → 下载 ZIP → 解压到本地 → 重新加载。

### Bridge 调用

```javascript
// JS 主动检测更新
window.LonIsle.invoke('localWeb.checkUpdate', {}, (r) => {
  if (r.data.hasUpdate) { /* 有新版本 */ }
});

// 获取版本信息
window.LonIsle.invoke('localWeb.getInfo', {}, (r) => {
  console.log(r.data); // { bundleVersion, localVersion, isLocal }
});
```

## 测试页面

启动 App 自动加载本地 Web 包（`webapp/index.html`），包含 8 个模块：

| 模块 | 测试方式 |
|------|---------|
| 环境检测 | 自动显示 Bridge/Hijack 注入状态 |
| 文件上传 | `<input type="file">` 图片/拍照/任意文件 |
| 摄像头 | `getUserMedia({video:true})` → 视频流 → 截图 |
| 麦克风 | `getUserMedia({audio:true})` → 录音 → 播放 |
| 推送 | Bridge `push.register` + 推送渠道查询 |
| 设备信息 | Bridge `device.getInfo` + 权限状态 |
| 系统功能 | Toast / 分享 / 剪贴板 |
| 本地 Web 包 | 版本信息 / 检测更新 / 模拟 404 |

测试页源文件：`demo/index.html`（iOS 和 Android 共享同一份）。

## 架构

```
┌──────────────────────────────────────┐
│  H5 页面（任意第三方，无需改造）        │
│  <input type="file"> | getUserMedia() │
├──────────────────────────────────────┤
│  透明拦截              JS 注入劫持     │
│  onShowFileChooser     getUserMedia   │
│  onPermissionRequest   Notification   │
│  setDownloadListener   userAgent      │
├──────────────────────────────────────┤
│  LonIsleBridge 消息路由               │
│  Camera │ Mic │ File │ Push │ Web    │
└──────────────────────────────────────┘
```

### 摄像头劫持控制

```javascript
// 默认 false，原生 WebRTC 工作
// 设为 true 启用劫持模式（拍照代替实时流）
window.__LONISLE_HIJACK_CAMERA = true;
```

## 文件结构

```
LonIsle_WebContainer/
├── ios/LonIsleWebContainer/           # iOS Xcode 项目
│   └── LonIsleWebContainer/
│       ├── LonIsleConfig.swift        # 全局配置
│       ├── LonIsleWebContainerApp.swift
│       ├── ContentView.swift
│       ├── AppDelegate.swift
│       ├── notfound.html              # 404 页面
│       ├── webapp/                    # 前端包目录
│       ├── WebView/
│       ├── Bridge/
│       ├── Hijack/
│       └── Modules/ (File, Camera, Mic, Permission, Push, Security, LocalWeb)
│
├── android/                           # Android 项目
│   └── app/src/main/
│       ├── java/com/lonisle/webcontainer/
│       │   ├── LonIsleConfig.kt       # 全局配置
│       │   ├── MainActivity.kt
│       │   ├── webview/
│       │   ├── bridge/
│       │   ├── hijack/
│       │   └── modules/ (File, Camera, Mic, Permission, Push, Security, LocalWeb)
│       └── assets/
│           ├── hijack.js
│           ├── notfound.html          # 404 页面
│           └── webapp/                # 前端包目录
│
├── demo/index.html                    # 统一测试页
├── docs/                              # 文档
├── packages/bridge/src/types/         # TypeScript 类型
└── LOCO/                              # 应用图标源文件
```

## TypeScript 支持

将 `packages/bridge/src/types/lonisle.d.ts` 复制到项目中获得 IDE 自动补全：

```typescript
navigator.lonisle.getDeviceInfo((data) => {
  console.log(data.platform);  // "iOS" | "Android" (typed)
});

window.LonIsle.invoke('camera.takePhoto', {}, (r) => {
  if (r.code === 0) console.log(r.data.width);
});
```
