package com.lonisle.webcontainer.bridge

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * JS Bridge 脚本生成器
 * 生成注入到 WebView 中的 JavaScript 代码
 */
object LonIsleJSBridge {

    /**
     * 核心 Bridge 注入脚本 — 在页面加载完成后注入
     * 创建 window.LonIsle 全局对象
     */
    fun injectionScript(): String {
        return """
(function() {
    if (window.LonIsle) { return; }

    var callbackId = 0;
    var callbacks = {};
    var eventListeners = {};

    window.LonIsle = {
        invoke: function(method, params, callback) {
            var id = 'cb_' + (++callbackId) + '_' + Date.now();
            if (typeof callback === 'function') {
                callbacks[id] = callback;
            }
            window.LonIsleNative.postMessage(JSON.stringify({
                id: id,
                method: method,
                params: params || {}
            }));
        },

        on: function(event, callback) {
            if (!eventListeners[event]) {
                eventListeners[event] = [];
            }
            eventListeners[event].push(callback);
        },

        off: function(event, callback) {
            if (!eventListeners[event]) { return; }
            eventListeners[event] = eventListeners[event].filter(function(cb) {
                return cb !== callback;
            });
        },

        __receive: function(id, result) {
            var cb = callbacks[id];
            if (cb) {
                try { cb(JSON.parse(result)); } catch(e) { console.error(e); }
                delete callbacks[id];
            }
        },

        __emit: function(event, data) {
            var listeners = eventListeners[event] || [];
            listeners.forEach(function(cb) {
                try { cb(data); } catch(e) { console.error(e); }
            });
        }
    };
})();
""".trimIndent()
    }

    /**
     * Hijack 脚本 — 劫持 getUserMedia、Notification 等标准 API
     * 优先读取 assets 中的 hijack.js，若不存在则返回内联版本
     */
    fun hijackScript(context: Context): String {
        return try {
            val inputStream = context.assets.open("hijack.js")
            BufferedReader(InputStreamReader(inputStream)).use { it.readText() }
        } catch (e: Exception) {
            hijackScriptInline()
        }
    }

    private fun hijackScriptInline(): String {
        return """
(function() {
    if (window.__lonisle_hijack_injected) { return; }
    window.__lonisle_hijack_injected = true;

    if (!window.LonIsle) { return; }

    // --- navigator.lonisle 私有 API ---
    Object.defineProperty(navigator, 'lonisle', {
        get: function() {
            return {
                getPushChannel: function(cb) { window.LonIsle.invoke('device.getPushChannel', {}, cb); },
                getDeviceInfo: function(cb) { window.LonIsle.invoke('device.getInfo', {}, cb); },
                getNetworkType: function(cb) { window.LonIsle.invoke('device.getNetworkType', {}, cb); },
                checkPermissions: function(cb) { window.LonIsle.invoke('device.checkPermissions', {}, cb); },
                toast: function(msg) { window.LonIsle.invoke('ui.toast', { message: msg }); },
                setStatusBar: function(opts) { window.LonIsle.invoke('ui.setStatusBar', opts || {}); },
                share: function(opts, cb) { window.LonIsle.invoke('system.share', opts || {}, cb); },
                copyToClipboard: function(text, cb) { window.LonIsle.invoke('system.copyToClipboard', { text: text }, cb); },
                close: function() { window.LonIsle.invoke('ui.close', {}); }
            };
        }
    });

    // --- 劫持 Notification ---
    if (!window.Notification) { window.Notification = function() { return {close:function(){}}; }; }
    var _OrigNotification = window.Notification;
    window.Notification = function(title, options) {
        window.LonIsle.invoke('push.register', { title: title, options: options || {} });
        return { title: title, body: (options && options.body) || '', close: function(){} };
    };
    try { window.Notification.prototype = _OrigNotification.prototype || {}; } catch(e) {}
    window.Notification.requestPermission = function(cb) {
        var result = 'granted';
        if (cb) { setTimeout(function() { cb(result); }, 0); }
        return Promise.resolve(result);
    };
    window.Notification.permission = 'granted';

    // --- 提供 enumerateDevices（如果原生没有）---
    if (!navigator.mediaDevices) { navigator.mediaDevices = {}; }
    if (!navigator.mediaDevices.enumerateDevices) {
        navigator.mediaDevices.enumerateDevices = function() {
            return Promise.resolve([
                {deviceId:'lonisle-camera',groupId:'lonisle-group',kind:'videoinput',label:'Camera'},
                {deviceId:'lonisle-mic',groupId:'lonisle-group',kind:'audioinput',label:'Microphone'}
            ]);
        };
    }
    // 不劫持 getUserMedia，让原生 WebRTC 工作

    console.log('[LonIsle] hijack injected');
})();
""".trimIndent()
    }
}
