# navigator.lonisle API 参考

> LonIsle WebContainer 注入的私有 API，所有方法在容器内自动可用，无需引入任何依赖。

---

## 概览

| 分类 | 方法 | 说明 |
|------|------|------|
| 设备信息 | `getDeviceInfo(cb)` | 设备型号、系统版本、屏幕尺寸 |
| 推送 | `getPushChannel(cb)` | 推送 Token + 渠道（APNs/FCM/MiPush...） |
| 网络 | `getNetworkType(cb)` | WiFi / 4G / 5G |
| 权限 | `checkPermissions(cb)` | 摄像头/麦克风/存储权限状态 |
| UI | `toast(msg)` | 原生 Toast 提示 |
| UI | `setStatusBar(options)` | 状态栏深色/浅色 |
| UI | `vibrate(pattern)` | 震动反馈 |
| UI | `setBadge(count)` | 应用角标（iOS） |
| 系统 | `share(options, cb)` | 系统分享面板 |
| 系统 | `copyToClipboard(text, cb)` | 复制文本 |
| 系统 | `getClipboard(cb)` | 读取剪贴板 |
| 系统 | `close()` | 退出 WebView |

---

## 设备信息

### `getDeviceInfo(callback)`

```javascript
navigator.lonisle.getDeviceInfo(function (data) {
  console.log(data.platform);   // "iOS" | "Android"
  console.log(data.deviceModel);// "iPhone15,2" | "SM-S9280"
  console.log(data.osVersion);  // "17.4" | "14"
  console.log(data.screenWidth, data.screenHeight); // px
  console.log(data.language);   // "zh-Hans-CN"
});
```

**返回字段：**

| 字段 | iOS | Android | 说明 |
|------|-----|---------|------|
| `platform` | ✅ | ✅ | 平台 |
| `brand` | — | ✅ | 厂商 |
| `manufacturer` | — | ✅ | 制造商 |
| `deviceModel` | ✅ | ✅ | 设备型号 |
| `osVersion` | ✅ | ✅ | 系统版本 |
| `screenWidth` | ✅ | ✅ | 屏幕宽 (px) |
| `screenHeight` | ✅ | ✅ | 屏幕高 (px) |
| `locale` | ✅ | ✅ | 地区 |
| `language` | ✅ | ✅ | 语言 |
| `isDarkMode` | ✅ | ✅ | 系统深色模式 |

---

## 推送渠道

### `getPushChannel(callback)`

```javascript
navigator.lonisle.getPushChannel(function (data) {
  console.log(data.pushToken);   // "e17f8a3b..." (APNs) / "fxF9D..." (FCM)
  console.log(data.pushChannel); // "APNs" / "FCM" / "MiPush"
  console.log(data.registered);  // true / false
});
```

**返回字段：**

| 字段 | 说明 |
|------|------|
| `platform` | 平台 |
| `pushToken` | 推送 Token（未注册时为空） |
| `pushChannel` | 推送渠道标识 |
| `sdkChannel` | SDK 名称 |
| `registered` | 是否已注册 |
| `supportedChannels` | 支持的渠道列表（Android） |

**各厂商渠道：**

| 设备品牌 | pushChannel |
|----------|-------------|
| 小米 / Redmi | `mipush` |
| 华为 / 荣耀 | `hmspush` |
| OPPO / Realme | `oppopush` |
| Vivo | `vivopush` |
| 三星 / 其他 | `fcm` |
| iOS | `apns` |

---

## 网络类型

### `getNetworkType(callback)`

```javascript
navigator.lonisle.getNetworkType(function (data) {
  console.log(data.type); // "wifi" | "cellular" | "4g" | "5g" | "unknown"
});
```

---

## 权限检查

### `checkPermissions(callback)` ⚠️ 部分平台支持

```javascript
navigator.lonisle.checkPermissions(function (data) {
  console.log(data.camera);     // "granted" | "denied"
  console.log(data.microphone); // "granted" | "denied"
});
```

---

## UI 方法

### `toast(message)`

```javascript
navigator.lonisle.toast("操作成功");
navigator.lonisle.toast("网络连接失败，请重试");
```

### `setStatusBar(options)`

```javascript
// 深色文字（白色背景）
navigator.lonisle.setStatusBar({ style: "dark" });

// 浅色文字（深色背景）
navigator.lonisle.setStatusBar({ style: "light" });
```

### `vibrate(pattern)` ⚠️ Android

```javascript
navigator.lonisle.vibrate("light");   // 轻震
navigator.lonisle.vibrate("heavy");   // 重震
navigator.lonisle.vibrate("success"); // 成功反馈
```

### `setBadge(count)` ⚠️ iOS

```javascript
navigator.lonisle.setBadge(3);   // 角标数字 3
navigator.lonisle.setBadge(0);   // 清除角标
```

---

## 系统方法

### `share(options, callback)`

```javascript
navigator.lonisle.share({
  title: "分享标题",
  text: "分享内容描述",
  url: "https://example.com/page"
}, function (result) {
  console.log(result.success); // true / false
  console.log(result.action);  // "copy" | "wechat" | "save" | ...
});
```

### `copyToClipboard(text, callback)`

```javascript
navigator.lonisle.copyToClipboard("要复制的内容", function (result) {
  if (result.success) {
    navigator.lonisle.toast("已复制到剪贴板");
  }
});
```

### `close()`

```javascript
// 关闭当前 WebView，返回上一级
navigator.lonisle.close();
```

---

## 本地 Web 包（热更新）

通过 `window.LonIsle.invoke()` 调用：

### `localWeb.checkUpdate`

```javascript
window.LonIsle.invoke('localWeb.checkUpdate', {}, function (r) {
  if (r.data.hasUpdate) {
    console.log('新版本:', r.data.version, r.data.changelog);
  }
});
```

### `localWeb.downloadUpdate`

由页面传入参数自行下载更新（通常配合 `checkUpdate` 使用）：

```javascript
window.LonIsle.invoke('localWeb.downloadUpdate', {
  version: 2,                                      // 支持整数或 "1.1.2"
  zipUrl: 'https://cdn.example.com/webapp-v2.zip'  // ZIP 下载地址
}, function (r) {
  if (r.code === 0) location.reload();              // 更新完成，重新加载
});
```

### `localWeb.getInfo`

```javascript
window.LonIsle.invoke('localWeb.getInfo', {}, function (r) {
  console.log(r.data); // { bundleVersion, localVersion, isLocal, configURL }
});
```

---

## User-Agent

容器会自动在 `navigator.userAgent` 末尾追加标识：

```javascript
console.log(navigator.userAgent);
// "... LonIsle/1.0"

// 判断是否在容器内运行
var isInLonIsle = /LonIsle/.test(navigator.userAgent);
var isInLonIsle = typeof window.LonIsle !== 'undefined'; // 更可靠的判断
```
