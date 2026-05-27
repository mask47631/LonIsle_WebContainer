import Foundation

/// JS Bridge 脚本生成器
/// 负责生成注入到 WKWebView 中的 JavaScript 代码
struct LonIsleJSBridge {

    /// 核心 Bridge 注入脚本 — 在页面加载前注入
    /// 创建 window.LonIsle 全局对象，提供 invoke / on / __receive 方法
    static func injectionScript() -> String {
        return """
        (function() {
            if (window.LonIsle) { return; }

            var callbackId = 0;
            var callbacks = {};
            var eventListeners = {};

            window.LonIsle = {
                // 调用原生方法
                invoke: function(method, params, callback) {
                    var id = 'cb_' + (++callbackId) + '_' + Date.now();
                    if (typeof callback === 'function') {
                        callbacks[id] = callback;
                    }
                    window.webkit.messageHandlers.LonIsleBridge.postMessage({
                        id: id,
                        method: method,
                        params: params || {}
                    });
                },

                // 监听原生事件
                on: function(event, callback) {
                    if (!eventListeners[event]) {
                        eventListeners[event] = [];
                    }
                    eventListeners[event].push(callback);
                },

                // 取消监听
                off: function(event, callback) {
                    if (!eventListeners[event]) { return; }
                    eventListeners[event] = eventListeners[event].filter(
                        function(cb) { return cb !== callback; }
                    );
                },

                // Native 回调入口
                __receive: function(id, result) {
                    var cb = callbacks[id];
                    if (cb) {
                        try { cb(JSON.parse(result)); } catch(e) { console.error(e); }
                        delete callbacks[id];
                    }
                },

                // Native 事件推送入口
                __emit: function(event, data) {
                    var listeners = eventListeners[event] || [];
                    listeners.forEach(function(cb) {
                        try { cb(data); } catch(e) { console.error(e); }
                    });
                }
            };
        })();
        """
    }

    /// 标准 API 劫持脚本 — 拦截 getUserMedia, Notification 等
    /// 从 Hijack/hijack.js 读取，此处提供内联版本
    static func hijackScript() -> String? {
        // 尝试从 Bundle 中读取 hijack.js 文件
        if let path = Bundle.main.path(forResource: "hijack", ofType: "js"),
           let script = try? String(contentsOfFile: path, encoding: .utf8) {
            return script
        }
        // 若文件不存在，返回内联基础版本
        return hijackScriptInline()
    }

    private static func hijackScriptInline() -> String {
        return """
        (function() {
            if (!window.LonIsle) { return; }

            // --- 劫持 navigator.userAgent ---
            var _origUA = navigator.userAgent;
            Object.defineProperty(navigator, 'userAgent', {
                get: function() {
                    return _origUA + ' LonIsle/1.0';
                },
                configurable: true
            });

            // --- 注入 navigator.lonisle 私有 API ---
            Object.defineProperty(navigator, 'lonisle', {
                get: function() {
                    return {
                        getPushChannel: function(cb) {
                            window.LonIsle.invoke('device.getPushChannel', {}, cb);
                        },
                        getDeviceInfo: function(cb) {
                            window.LonIsle.invoke('device.getInfo', {}, cb);
                        },
                        getNetworkType: function(cb) {
                            window.LonIsle.invoke('device.getNetworkType', {}, cb);
                        },
                        toast: function(msg) {
                            window.LonIsle.invoke('ui.toast', { message: msg });
                        },
                        setStatusBar: function(opts) {
                            window.LonIsle.invoke('ui.setStatusBar', opts || {});
                        }
                    };
                }
            });

            // --- 劫持 Notification ---
            var _OrigNotification = window.Notification;
            window.Notification = function(title, options) {
                window.LonIsle.invoke('push.register', {
                    title: title,
                    options: options || {}
                });
                return {};
            };
            window.Notification.prototype = _OrigNotification.prototype;
            window.Notification.requestPermission = function(cb) {
                var result = 'granted';
                if (cb) { cb(result); }
                return Promise.resolve(result);
            };
            window.Notification.permission = 'granted';

            // --- 劫持 getUserMedia（预留，Phase 2 完善）---
            if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
                var _origGetUserMedia = navigator.mediaDevices.getUserMedia.bind(
                    navigator.mediaDevices
                );

                navigator.mediaDevices.getUserMedia = function(constraints) {
                    console.log('[LonIsle] getUserMedia 被调用, constraints:',
                        JSON.stringify(constraints || {}));
                    // iOS 14.3+ WKWebView 原生支持 getUserMedia
                    // 直接走原生实现，不劫持
                    return _origGetUserMedia(constraints);
                };
            }

            console.log('[LonIsle] 标准 API 劫持脚本已注入');
        })();
        """
    }
}
