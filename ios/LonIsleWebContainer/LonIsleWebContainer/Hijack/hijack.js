/**
 * LonIsle Hijack Script — iOS 版
 * 在 WKWebView atDocumentStart 时注入，透明拦截标准 Web API
 *
 * getUserMedia 策略：
 *  - 默认走 WKWebView 原生 getUserMedia（iOS 14.3+ 支持实时流）
 *  - 设置 window.__LONISLE_HIJACK_CAMERA = true 后，劫持到原生相机拍照
 *  - 适合只需要"拍一张照片"的场景（比原生 getUserMedia 体验更好）
 */
(function () {
  'use strict';
  if (window.__lonisle_hijack_injected) return;
  window.__lonisle_hijack_injected = true;

  if (!window.LonIsle) {
    console.warn('[LonIsle] window.LonIsle 未就绪，hijack 跳过');
    return;
  }

  // ============================================================
  // 1. navigator.userAgent — 附加容器标识 + 设备信息
  // ============================================================
  (function () {
    var ua = navigator.userAgent;
    // 编码设备信息到 UA 中，方便服务端识别
    var encoded = ' LonIsle/1.0';
    Object.defineProperty(navigator, 'userAgent', {
      get: function () { return ua + encoded; },
      configurable: true
    });
  })();

  // ============================================================
  // 2. navigator.lonisle — 私有设备 API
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
        setBadge: function (count) { window.LonIsle.invoke('ui.setBadge', { count: count }); },
        // 系统
        share: function (opts, cb) { window.LonIsle.invoke('system.share', opts || {}, cb); },
        copyToClipboard: function (text, cb) { window.LonIsle.invoke('system.copyToClipboard', { text: text }, cb); },
        getClipboard: function (cb) { window.LonIsle.invoke('system.getClipboard', {}, cb); },
        close: function () { window.LonIsle.invoke('ui.close', {}); }
      };
    }
  });

  // ============================================================
  // 3. Notification — 注册原生推送
  // ============================================================
  (function () {
    var Orig = window.Notification;
    window.Notification = function (title, options) {
      window.LonIsle.invoke('push.register', { title: title, options: options || {} });
      return { title: title, body: (options && options.body) || '', onclick: null, close: function () {} };
    };
    window.Notification.prototype = Orig.prototype;
    window.Notification.prototype.constructor = window.Notification;
    window.Notification.permission = 'granted';
    window.Notification.requestPermission = function (cb) {
      var r = 'granted';
      if (typeof cb === 'function') setTimeout(function () { cb(r); }, 0);
      return Promise.resolve(r);
    };
  })();

  // ============================================================
  // 4. getUserMedia — 可切换的原生/劫持模式
  // ============================================================
  (function () {
    // 确保 mediaDevices 存在
    if (!navigator.mediaDevices) {
      navigator.mediaDevices = {};
    }

    var md = navigator.mediaDevices;

    var _origGUM = md.getUserMedia
      ? md.getUserMedia.bind(md)
      : null;

    md.getUserMedia = function (constraints) {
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

      // 决策：走原生还是劫持
      var useHijack = window.__LONISLE_HIJACK_CAMERA === true;

      if (!useHijack && _origGUM) {
        // 模式 A：走 WKWebView 原生 getUserMedia（支持实时流）
        return _origGUM(constraints);
      }

      // 模式 B：劫持到原生相机/麦克风（拍照/录像/录音）
      // 场景 1：视频 + 音频 → 录像
      if (needsVideo && needsAudio) {
        return new Promise(function (resolve, reject) {
          window.LonIsle.invoke('camera.recordVideo', { facing: facingMode }, function (r) {
            if (r.code === 0) resolve(createMockStream('video+audio', r.data));
            else reject(new DOMException(r.message || 'Permission denied', 'NotAllowedError'));
          });
        });
      }

      // 场景 2：仅视频 → 拍照，返回带图片帧的伪 MediaStream
      if (needsVideo) {
        return new Promise(function (resolve, reject) {
          window.LonIsle.invoke('camera.takePhoto', { facing: facingMode }, function (r) {
            if (r.code === 0 && r.data && r.data.base64) {
              createImageStream(r.data.base64, r.data.width, r.data.height)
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
    // 辅助：从 Base64 图片异步创建带内容的 MediaStream
    // ========================================================
    function createImageStream(base64, width, height) {
      return new Promise(function (resolve) {
        var canvas = document.createElement('canvas');
        canvas.width = width || 640;
        canvas.height = height || 480;
        var ctx = canvas.getContext('2d');

        var img = new Image();
        img.onload = function () {
          // 图片加载完成后绘制
          canvas.width = img.naturalWidth || img.width || 640;
          canvas.height = img.naturalHeight || img.height || 480;
          ctx.drawImage(img, 0, 0, canvas.width, canvas.height);

          try {
            var stream = canvas.captureStream(0); // 0fps = 单帧静态流
            enhanceStream(stream, 'video');
            resolve(stream);
          } catch (e) {
            resolve(createMockStream('video'));
          }
        };
        img.onerror = function () {
          resolve(createMockStream('video'));
        };
        img.src = base64;
      });
    }

    // ========================================================
    // 辅助：创建完整的模拟 MediaStream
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
      var origGetAudio = stream.getAudioTracks.bind(stream);
      var origGetTracks = stream.getTracks.bind(stream);

      stream.getVideoTracks = function () {
        var t = origGetVideo();
        return t.length > 0 ? t : [newMockTrack('video')];
      };
      stream.getAudioTracks = function () {
        var t = origGetAudio();
        return t;
      };
      stream.getTracks = function () {
        var t = origGetTracks();
        if (t.length === 0 && kind === 'video') return [newMockTrack('video')];
        return t;
      };
    }

    // ========================================================
    // 5. enumerateDevices — 让页面能检测到设备
    // ========================================================
    var _origEnum = md.enumerateDevices
      ? md.enumerateDevices.bind(md)
      : null;

    md.enumerateDevices = function () {
      if (_origEnum) {
        return _origEnum().then(function (devices) {
          // 如果没有摄像头设备，补充虚拟设备
          var hasVideo = devices.some(function (d) { return d.kind === 'videoinput'; });
          var hasAudio = devices.some(function (d) { return d.kind === 'audioinput'; });
          if (!hasVideo) {
            devices.push({ deviceId: 'lonisle-camera', groupId: 'lonisle-group', kind: 'videoinput', label: 'LonIsle Camera' });
          }
          if (!hasAudio) {
            devices.push({ deviceId: 'lonisle-mic', groupId: 'lonisle-group', kind: 'audioinput', label: 'LonIsle Microphone' });
          }
          return devices;
        });
      }
      return Promise.resolve([
        { deviceId: 'lonisle-camera', groupId: 'lonisle-group', kind: 'videoinput', label: 'LonIsle Camera' },
        { deviceId: 'lonisle-mic', groupId: 'lonisle-group', kind: 'audioinput', label: 'LonIsle Microphone' }
      ]);
    };
  })();

  console.log('[LonIsle] iOS hijack 注入完成');
})();
