/**
 * LonIsle 伪 MediaStream 方案文档
 * ====================================
 *
 * 背景：Android WebView 默认不支持 navigator.mediaDevices.getUserMedia，
 * iOS WKWebView 虽然 iOS 14.3+ 支持，但部分场景（如 UI 定制、质量控制）
 * 仍需要劫持到原生相机。
 *
 * 当 getUserMedia 被劫持后，必须返回一个符合 MediaStream 接口的对象，
 * 否则依赖 Standard Web API 的页面会崩溃。
 *
 * 本文件提供两种伪 MediaStream 创建方案，由 hijack.js 引用。
 */

var LonIsleMediaStream = (function () {
  'use strict';

  // ============================================================
  // 方案 A：canvas.captureStream() — 真・MediaStream
  // ============================================================
  // 优点：浏览器原生 MediaStream，兼容性最好
  // 缺点：需要加载图片后才能创建，有异步延迟
  //       且 Android WebView 可能不支持 canvas.captureStream
  //
  // 适用场景：拍照结果需要伪装成实时视频流返回给页面

  /**
   * 从 Base64 图片异步创建 MediaStream
   * @param {string} base64 - data:image/jpeg;base64,xxx
   * @param {number} [width] - 图片宽度
   * @param {number} [height] - 图片高度
   * @returns {Promise<MediaStream>}
   */
  function fromImage(base64, width, height) {
    return new Promise(function (resolve, reject) {
      var canvas = document.createElement('canvas');
      canvas.width = width || 640;
      canvas.height = height || 480;
      var ctx = canvas.getContext('2d');

      var img = new Image();
      img.onload = function () {
        canvas.width = img.naturalWidth || img.width || 640;
        canvas.height = img.naturalHeight || img.height || 480;
        ctx.drawImage(img, 0, 0, canvas.width, canvas.height);

        try {
          // 0fps = 单帧静态流，适合拍照场景
          var stream = canvas.captureStream(0);
          // 确保 getVideoTracks 返回有效轨道
          enhanceVideoTracks(stream);
          resolve(stream);
        } catch (e) {
          // canvas.captureStream 不可用 → 降级到方案 B
          console.warn('[LonIsle] canvas.captureStream 不可用，降级到模拟流');
          resolve(createMockStream('video'));
        }
      };
      img.onerror = function () {
        resolve(createMockStream('video'));
      };
      img.src = base64;
    });
  }

  /**
   * 从文件路径异步创建 MediaStream（Android 主要使用）
   * @param {string} filePath - file:// 或 content:// 路径
   * @returns {Promise<MediaStream>}
   */
  function fromPath(filePath) {
    return new Promise(function (resolve) {
      var canvas = document.createElement('canvas');
      var img = new Image();

      img.onload = function () {
        canvas.width = img.naturalWidth || img.width;
        canvas.height = img.naturalHeight || img.height;
        canvas.getContext('2d').drawImage(img, 0, 0);

        try {
          var stream = canvas.captureStream(0);
          enhanceVideoTracks(stream);
          resolve(stream);
        } catch (e) {
          resolve(createMockStream('video'));
        }
      };
      img.onerror = function () {
        resolve(createMockStream('video'));
      };
      img.src = filePath;
    });
  }

  // ============================================================
  // 方案 B：createMockStream() — 模拟 MediaStream
  // ============================================================
  // 优点：纯 JS，无依赖，立即可用
  // 缺点：非浏览器原生对象，极少数页面可能检测失败
  //
  // 适用场景：canvas.captureStream 不可用时（Android WebView 常见）

  /**
   * 创建模拟 MediaStream
   * @param {string} kind - 'video' | 'audio' | 'video+audio'
   * @param {object} [data] - 附加数据
   * @returns {object} 模拟的 MediaStream
   */
  function createMockStream(kind, data) {
    var tracks = [];
    if (kind.indexOf('video') >= 0) tracks.push(createMockTrack('video'));
    if (kind.indexOf('audio') >= 0) tracks.push(createMockTrack('audio'));

    return {
      id: 'lonisle-stream-' + Date.now(),
      active: true,

      // --- MediaStream 标准方法 ---
      getTracks: function () { return tracks.slice(); },
      getVideoTracks: function () {
        return tracks.filter(function (t) { return t.kind === 'video'; });
      },
      getAudioTracks: function () {
        return tracks.filter(function (t) { return t.kind === 'audio'; });
      },
      getTrackById: function (id) {
        return tracks.find(function (t) { return t.id === id; }) || null;
      },

      // --- 轨道管理 ---
      addTrack: function (track) { tracks.push(track); },
      removeTrack: function (track) {
        var index = tracks.indexOf(track);
        if (index >= 0) {
          tracks.splice(index, 1);
          track.stop();
        }
      },

      // --- 克隆 ---
      clone: function () { return createMockStream(kind, data); },

      // --- 事件（空实现）---
      addEventListener: function () {},
      removeEventListener: function () {},
      dispatchEvent: function () { return true; }
    };
  }

  /**
   * 创建模拟 MediaStreamTrack
   * @param {string} kind - 'video' | 'audio'
   * @returns {object} 模拟的 MediaStreamTrack
   */
  function createMockTrack(kind) {
    var listeners = {};
    var _enabled = true;
    var _muted = false;
    var _readyState = 'live';

    return {
      kind: kind,
      id: 'lonisle-' + kind + '-' + Math.random().toString(36).substr(2, 9),
      label: kind === 'video' ? 'LonIsle Camera' : 'LonIsle Microphone',

      // --- 状态属性 ---
      get enabled() { return _enabled; },
      set enabled(v) { _enabled = v; },
      get muted() { return _muted; },
      set muted(v) { _muted = v; },
      get readyState() { return _readyState; },

      // --- 控制方法 ---
      stop: function () {
        _readyState = 'ended';
        _enabled = false;
        emitEvent('ended');
      },

      // --- Settings ---
      getSettings: function () {
        return {
          width: 640, height: 480,
          frameRate: 30, deviceId: this.id,
          facingMode: 'user',
          aspectRatio: 640 / 480
        };
      },
      getConstraints: function () { return {}; },
      getCapabilities: function () {
        return {
          width: { min: 1, max: 4096 },
          height: { min: 1, max: 4096 },
          frameRate: { min: 1, max: 60 },
          facingMode: ['user', 'environment']
        };
      },
      applyConstraints: function () { return Promise.resolve(); },

      // --- 克隆 ---
      clone: function () { return createMockTrack(kind); },

      // --- 事件 ---
      addEventListener: function (event, fn) {
        if (!listeners[event]) listeners[event] = [];
        listeners[event].push(fn);
      },
      removeEventListener: function (event, fn) {
        if (!listeners[event]) return;
        listeners[event] = listeners[event].filter(function (f) { return f !== fn; });
      },
      dispatchEvent: function (event) {
        var fns = listeners[event.type] || [];
        fns.forEach(function (fn) {
          try { fn(event); } catch (e) {}
        });
        return true;
      }
    };

    function emitEvent(type) {
      var fns = listeners[type] || [];
      fns.forEach(function (fn) {
        try { fn({ type: type }); } catch (e) {}
      });
    }
  }

  // ============================================================
  // 辅助函数
  // ============================================================

  /**
   * 增强 canvas.captureStream 返回的 stream，
   * 确保 getVideoTracks 即使无真实轨道也返回模拟轨道
   */
  function enhanceVideoTracks(stream) {
    var origGetVideo = stream.getVideoTracks.bind(stream);
    var origGetTracks = stream.getTracks.bind(stream);

    stream.getVideoTracks = function () {
      var t = origGetVideo();
      return t.length > 0 ? t : [createMockTrack('video')];
    };
    stream.getTracks = function () {
      var t = origGetTracks();
      return t.length > 0 ? t : [createMockTrack('video')];
    };
  }

  // ============================================================
  // 公开 API
  // ============================================================
  return {
    fromImage: fromImage,
    fromPath: fromPath,
    createMockStream: createMockStream,
    createMockTrack: createMockTrack,
    enhanceVideoTracks: enhanceVideoTracks
  };
})();

// 导出到全局，供 hijack.js 使用
if (typeof window !== 'undefined') {
  window.LonIsleMediaStream = LonIsleMediaStream;
}
