/**
 * LonIsle Hijack Script — Android 版
 * 在 WebView onPageFinished 时注入，透明拦截标准 Web API
 *
 * Android WebView 默认不支持 getUserMedia，
 * 此脚本劫持后重定向到原生相机/麦克风。
 * 通过 __LONISLE_HIJACK_CAMERA 控制是否劫持（默认 true，Android 必须劫持）
 */
(function () {
  'use strict';
  if (window.__lonisle_hijack_injected) return;
  window.__lonisle_hijack_injected = true;

  if (!window.LonIsle) return;

  // 检测 WebView 是否原生支持 getUserMedia
  // 现代 Chromium WebView (v100+) 已支持，无需劫持
  if (window.__LONISLE_HIJACK_CAMERA === undefined) {
    // 默认不劫持，让原生 WebRTC 工作
    window.__LONISLE_HIJACK_CAMERA = false;
  }

  // ============================================================
  // 1. navigator.lonisle — 私有设备 API
  // ============================================================
  Object.defineProperty(navigator, 'lonisle', {
    get: function () {
      return {
        // 设备信息
        getPushChannel: function (cb) { window.LonIsle.invoke('device.getPushChannel', {}, cb); },
        getDeviceInfo: function (cb) { window.LonIsle.invoke('device.getInfo', {}, cb); },
        getNetworkType: function (cb) { window.LonIsle.invoke('device.getNetworkType', {}, cb); },
        checkPermissions: function (cb) { window.LonIsle.invoke('device.checkPermissions', {}, cb); },
        // UI
        toast: function (msg) { window.LonIsle.invoke('ui.toast', { message: msg }); },
        setStatusBar: function (opts) { window.LonIsle.invoke('ui.setStatusBar', opts || {}); },
        vibrate: function (pattern) { window.LonIsle.invoke('ui.vibrate', { pattern: pattern }); },
        setBadge: function (count) { window.LonIsle.invoke('ui.setBadge', { count: count }); },
        // 系统
        share: function (opts, cb) { window.LonIsle.invoke('system.share', opts || {}, cb); },
        copyToClipboard: function (text, cb) { window.LonIsle.invoke('system.copyToClipboard', { text: text }, cb); },
        close: function () { window.LonIsle.invoke('ui.close', {}); }
      };
    }
  });

  // ============================================================
  // 2. Notification — 注册原生推送
  // ============================================================
  (function () {
    // Android WebView 可能没有 window.Notification
    if (!window.Notification) {
      window.Notification = function () { return { close: function(){} }; };
    }
    var Orig = window.Notification;
    var emptyFn = function() {};
    window.Notification = function (title, options) {
      window.LonIsle.invoke('push.register', { title: title, options: options || {} });
      return { title: title, body: (options && options.body) || '', onclick: null, close: emptyFn };
    };
    try { window.Notification.prototype = Orig.prototype || {}; } catch(e) {}
    window.Notification.prototype.constructor = window.Notification;
    window.Notification.permission = 'granted';
    window.Notification.requestPermission = function (cb) {
      var r = 'granted';
      if (typeof cb === 'function') setTimeout(function () { cb(r); }, 0);
      return Promise.resolve(r);
    };
  })();

  // ============================================================
  // 3. getUserMedia — 劫持到原生相机/麦克风
  // ============================================================
  (function () {
    if (!navigator.mediaDevices) {
      navigator.mediaDevices = {};
    }

    // 提供 getSupportedConstraints 让页面认为摄像头可用
    if (!navigator.mediaDevices.getSupportedConstraints) {
      navigator.mediaDevices.getSupportedConstraints = function () {
        return {
          width: true, height: true, frameRate: true,
          facingMode: true, deviceId: true, aspectRatio: true,
          sampleRate: true, sampleSize: true, echoCancellation: true,
          autoGainControl: true, noiseSuppression: true,
          channelCount: true, latency: true
        };
      };
    }

    var _origGUM = navigator.mediaDevices.getUserMedia
      ? navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices)
      : null;

    navigator.mediaDevices.getUserMedia = function (constraints) {
      var c = constraints || {};
      var needsVideo = !!(c.video);
      var needsAudio = !!(c.audio);

      // 提取 facingMode
      var facingMode = 'user';
      if (c.video && typeof c.video === 'object') {
        if (c.video.facingMode) {
          facingMode = typeof c.video.facingMode === 'string'
            ? c.video.facingMode
            : (c.video.facingMode.exact || c.video.facingMode.ideal || 'user');
        }
      }

      console.log('[LonIsle] getUserMedia', 'video=' + needsVideo, 'audio=' + needsAudio, 'facing=' + facingMode);

      // 检查是否禁用劫持
      if (window.__LONISLE_HIJACK_CAMERA === false && _origGUM) {
        return _origGUM(constraints);
      }

      // 场景 1：视频 + 音频 → 录像
      if (needsVideo && needsAudio) {
        return new Promise(function (resolve, reject) {
          window.LonIsle.invoke('camera.recordVideo', { facing: facingMode }, function (r) {
            if (r.code === 0) resolve(createMockStream('video+audio', r.data));
            else reject(new DOMException(r.message || 'Permission denied', 'NotAllowedError'));
          });
        });
      }

      // 场景 2：仅视频 → 拍照，异步加载图片后创建伪流
      if (needsVideo) {
        return new Promise(function (resolve, reject) {
          window.LonIsle.invoke('camera.takePhoto', { facing: facingMode }, function (r) {
            if (r.code === 0 && r.data && (r.data.base64 || r.data.path)) {
              loadImageToStream(r.data)
                .then(resolve)
                .catch(function () { resolve(createMockStream('video')); });
            } else if (r.data && r.data.cancelled) {
              reject(new DOMException('Permission denied', 'NotAllowedError'));
            } else {
              reject(new DOMException(r.data && r.data.error || 'Unknown error', 'NotAllowedError'));
            }
          });
        });
      }

      // 场景 3：仅音频 → 录音
      if (needsAudio) {
        return new Promise(function (resolve, reject) {
          window.LonIsle.invoke('microphone.record', {}, function (r) {
            if (r.code === 0) resolve(createMockStream('audio', r.data));
            else reject(new DOMException(r.message || 'Permission denied', 'NotAllowedError'));
          });
        });
      }

      // 无匹配
      if (_origGUM) return _origGUM(constraints);
      return Promise.reject(new DOMException('Not supported', 'NotSupportedError'));
    };

    // ========================================================
    // 辅助：异步加载图片到 canvas → captureStream
    // ========================================================
    function loadImageToStream(data) {
      return new Promise(function (resolve) {
        var canvas = document.createElement('canvas');
        var img = new Image();

        img.onload = function () {
          canvas.width = img.naturalWidth || img.width || 640;
          canvas.height = img.naturalHeight || img.height || 480;
          var ctx = canvas.getContext('2d');
          ctx.drawImage(img, 0, 0, canvas.width, canvas.height);

          try {
            var stream = canvas.captureStream(0);
            enhanceStream(stream, 'video');
            resolve(stream);
          } catch (e) {
            // Android WebView 可能不支持 canvas.captureStream
            resolve(createMockStream('video'));
          }
        };
        img.onerror = function () {
          resolve(createMockStream('video'));
        };

        if (data.base64) {
          img.src = data.base64;
        } else if (data.path) {
          img.src = data.path;
        } else {
          resolve(createMockStream('video'));
        }
      });
    }

    // ========================================================
    // 创建模拟 MediaStream
    // ========================================================
    function createMockStream(kind, data) {
      var tracks = [];
      if (kind.indexOf('video') >= 0) tracks.push(newMockTrack('video'));
      if (kind.indexOf('audio') >= 0) tracks.push(newMockTrack('audio'));

      return {
        id: 'lonisle-stream-' + Date.now(),
        active: true,
        getTracks: function () { return tracks.slice(); },
        getVideoTracks: function () { return tracks.filter(function (t) { return t.kind === 'video'; }); },
        getAudioTracks: function () { return tracks.filter(function (t) { return t.kind === 'audio'; }); },
        addTrack: function (t) { tracks.push(t); },
        removeTrack: function (t) {
          var i = tracks.indexOf(t);
          if (i >= 0) { tracks.splice(i, 1); t.stop(); }
        },
        getTrackById: function (id) { return tracks.find(function (t) { return t.id === id; }) || null; },
        clone: function () { return createMockStream(kind, data); },
        addEventListener: function () {},
        removeEventListener: function () {},
        dispatchEvent: function () { return true; }
      };
    }

    function newMockTrack(k) {
      var listeners = {};
      return {
        kind: k,
        id: 'lonisle-' + k + '-' + Math.random().toString(36).substr(2, 9),
        label: k === 'video' ? 'LonIsle Camera' : 'LonIsle Microphone',
        enabled: true,
        muted: false,
        readyState: 'live',
        stop: function () {
          this.readyState = 'ended';
          this.enabled = false;
          emit('ended');
        },
        getSettings: function () { return { width: 640, height: 480, frameRate: 30, deviceId: this.id, facingMode: 'user' }; },
        getConstraints: function () { return {}; },
        getCapabilities: function () { return { width: { max: 4096 }, height: { max: 4096 }, frameRate: { max: 60 } }; },
        applyConstraints: function () { return Promise.resolve(); },
        clone: function () { return newMockTrack(k); },
        addEventListener: function (evt, fn) {
          if (!listeners[evt]) listeners[evt] = [];
          listeners[evt].push(fn);
        },
        removeEventListener: function (evt, fn) {
          if (!listeners[evt]) return;
          listeners[evt] = listeners[evt].filter(function (f) { return f !== fn; });
        },
        dispatchEvent: function () { return true; }
      };

      function emit(evt) {
        (listeners[evt] || []).forEach(function (fn) {
          try { fn({ type: evt }); } catch (e) {}
        });
      }
    }

    function enhanceStream(stream, kind) {
      var origGetVideo = stream.getVideoTracks.bind(stream);
      stream.getVideoTracks = function () {
        var t = origGetVideo();
        return t.length > 0 ? t : [newMockTrack('video')];
      };
    }

    // ========================================================
    // 4. enumerateDevices — 注入虚拟设备
    // ========================================================
    var _origEnum = navigator.mediaDevices.enumerateDevices
      ? navigator.mediaDevices.enumerateDevices.bind(navigator.mediaDevices)
      : null;

    navigator.mediaDevices.enumerateDevices = function () {
      if (_origEnum) {
        return _origEnum().then(function (devices) {
          var hasVideo = devices.some(function (d) { return d.kind === 'videoinput'; });
          var hasAudio = devices.some(function (d) { return d.kind === 'audioinput'; });
          if (!hasVideo) devices.push({ deviceId: 'lonisle-camera', groupId: 'lonisle-group', kind: 'videoinput', label: 'LonIsle Camera' });
          if (!hasAudio) devices.push({ deviceId: 'lonisle-mic', groupId: 'lonisle-group', kind: 'audioinput', label: 'LonIsle Microphone' });
          return devices;
        });
      }
      return Promise.resolve([
        { deviceId: 'lonisle-camera', groupId: 'lonisle-group', kind: 'videoinput', label: 'LonIsle Camera' },
        { deviceId: 'lonisle-mic', groupId: 'lonisle-group', kind: 'audioinput', label: 'LonIsle Microphone' }
      ]);
    };
  })();

  console.log('[LonIsle] Android hijack 注入完成');
})();
