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

默认加载内置测试页面。修改默认 URL：`ContentView.swift` → `defaultURL`。

推送需 Xcode → Signing & Capabilities → + Push Notifications。

### Android

```bash
# Android Studio → File → Open → 选择 android/ 目录
# 等待 Gradle Sync → ▶️ Run
```

默认加载内置测试页面 `assets/test.html`。修改默认 URL：`MainActivity.kt` → `loadUrl("https://...")`。

配置 FCM：Firebase Console → 下载 `google-services.json` → 放入 `android/app/` → 取消 `build.gradle` 中 FCM 依赖注释。

## 测试页面

启动 App 自动加载内置测试页，包含 7 个模块：

| 模块 | 测试方式 |
|------|---------|
| 环境检测 | 自动显示 Bridge/Hijack 注入状态 |
| 文件上传 | `<input type="file">` 图片/拍照/任意文件 |
| 摄像头 | `getUserMedia({video:true})` → 视频流 → 截图 |
| 麦克风 | `getUserMedia({audio:true})` → 录音 → 停止 |
| 推送 | Bridge `push.register` + 推送渠道查询 |
| 设备信息 | Bridge `device.getInfo` + 权限状态 |
| 系统功能 | Toast / 分享 / 剪贴板 |

测试页源文件：`demo/test.html`（iOS 和 Android 共享同一份）。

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
│  Camera │ Mic │ FilePicker │ Push     │
└──────────────────────────────────────┘
```

### 关键配置

**域名白名单：**

```swift
// iOS
SecurityModule.domainWhitelist = ["example.com", "*.trusted.com"]
```

```kotlin
// Android
SecurityModule.domainWhitelist = setOf("example.com", "*.trusted.com")
```

**摄像头劫持控制：**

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
│       ├── LonIsleWebContainerApp.swift
│       ├── ContentView.swift
│       ├── AppDelegate.swift
│       ├── WebView/LonIsleWebViewWrapper.swift
│       ├── Bridge/LonIsleBridge.swift, LonIsleJSBridge.swift
│       ├── Hijack/hijack.js, media-stream-polyfill.js
│       └── Modules/ (File, Camera, Mic, Permission, Push, Security)
│
├── android/                           # Android 项目
│   └── app/src/main/java/com/lonisle/webcontainer/
│       ├── MainActivity.kt
│       ├── webview/LonIsleWebView.kt
│       ├── bridge/LonIsleBridge.kt, LonIsleJSBridge.kt
│       ├── hijack/hijack.js
│       └── modules/ (File, Camera, Mic, Permission, Push, Security)
│
├── demo/test.html                     # 统一测试页
├── docs/                              # 文档
├── packages/bridge/src/types/         # TypeScript 类型
└── .gitignore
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
