import SwiftUI
import WebKit

/// SwiftUI 包装 UIKit 的 WKWebView
struct LonIsleWebViewWrapper: UIViewRepresentable {
    @Binding var urlString: String

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()

        // --- 注入 LonIsle JS Bridge ---
        let userContentController = WKUserContentController()

        // 注册 Native 消息接收器
        userContentController.add(context.coordinator, name: "LonIsleBridge")

        // 注入 LonIsle 全局对象 + getUserMedia 等劫持脚本
        let bridgeJS = LonIsleJSBridge.injectionScript()
        let bridgeUserScript = WKUserScript(
            source: bridgeJS,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: false
        )
        userContentController.addUserScript(bridgeUserScript)

        // 注入 hijack 脚本（劫持 getUserMedia、Notification 等）
        if let hijackJS = LonIsleJSBridge.hijackScript() {
            let hijackUserScript = WKUserScript(
                source: hijackJS,
                injectionTime: .atDocumentStart,
                forMainFrameOnly: false
            )
            userContentController.addUserScript(hijackUserScript)
        }

        config.userContentController = userContentController

        // 允许内联播放
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        webView.allowsBackForwardNavigationGestures = true
        webView.scrollView.bounces = false       // 禁止弹性回弹露出空白
        webView.isOpaque = false
        webView.backgroundColor = .clear

        // 加载初始页面
        if !urlString.isEmpty {
            loadURL(webView, urlString)
        }

        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        guard !urlString.isEmpty else { return }
        let isForceReload = urlString.contains("#reload=")
        if uiView.url?.absoluteString != urlString || isForceReload {
            loadURL(uiView, urlString)
        }
    }

    /// 统一加载入口：file:// → loadFileURL，http:// → loadRequest，否则 -> 404
    private func loadURL(_ webView: WKWebView, _ rawURL: String) {
        // 清理 #reload 标记
        let clean = rawURL.replacingOccurrences(of: "#reload=\\d+", with: "", options: .regularExpression)

        if clean == "lonisle://notfound" {
            loadNotFound(webView)
            return
        }

        guard let url = URL(string: clean) else {
            loadNotFound(webView)
            return
        }

        if url.isFileURL {
            webView.loadFileURL(url, allowingReadAccessTo: url.deletingLastPathComponent())
        } else {
            webView.load(URLRequest(url: url))
        }
    }

    private func loadNotFound(_ webView: WKWebView) {
        guard let path = Bundle.main.url(forResource: "notfound", withExtension: "html"),
              let html = try? String(contentsOf: path, encoding: .utf8) else { return }
        webView.loadHTMLString(html, baseURL: URL(string: "http://localhost/"))
    }

    // MARK: - Coordinator

    class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate,
                      WKScriptMessageHandler {

        var webView: WKWebView?
        private var lifecycleObserver: NSObjectProtocol?

        override init() {
            super.init()
            // 监听推送和生命周期事件
            lifecycleObserver = NotificationCenter.default.addObserver(
                forName: NSNotification.Name("LonIslePushEvent"),
                object: nil,
                queue: .main
            ) { [weak self] notification in
                guard let userInfo = notification.userInfo,
                      let event = userInfo["event"] as? String,
                      let data = userInfo["data"] as? [String: Any] else { return }
                self?.emitToWeb(event: event, data: data)
            }
        }

        deinit {
            if let observer = lifecycleObserver {
                NotificationCenter.default.removeObserver(observer)
            }
        }

        private func emitToWeb(event: String, data: [String: Any]) {
            guard let wv = webView,
                  let jsonData = try? JSONSerialization.data(withJSONObject: data),
                  let jsonStr = String(data: jsonData, encoding: .utf8) else { return }
            let escaped = jsonStr.replacingOccurrences(of: "'", with: "\\'")
            wv.evaluateJavaScript("window.LonIsle && window.LonIsle.__emit('\(event)', '\(escaped)')")
        }

        // MARK: WKScriptMessageHandler — 接收 JS → Native 消息

        func userContentController(
            _ userContentController: WKUserContentController,
            didReceive message: WKScriptMessage
        ) {
            guard message.name == "LonIsleBridge",
                  let body = message.body as? [String: Any],
                  let id = body["id"] as? String,
                  let method = body["method"] as? String else {
                return
            }

            let params = body["params"] as? [String: Any] ?? [:]
            print("[LonIsleBridge] 收到 JS 调用: \(method) id=\(id)")

            DispatchQueue.main.async {
                LonIsleBridge.shared.handle(method: method,
                                             params: params,
                                             id: id,
                                             webView: self.webView)
            }
        }

        // MARK: WKNavigationDelegate

        func webView(_ webView: WKWebView,
                     didFinish navigation: WKNavigation!) {
            self.webView = webView
            print("[LonIsle] 页面加载完成: \(webView.url?.absoluteString ?? "")")
        }

        func webView(_ webView: WKWebView,
                     didFail navigation: WKNavigation!,
                     withError error: Error) {
            print("[LonIsle] 页面加载失败: \(error.localizedDescription)")
        }

        // 拦截 window.open
        func webView(_ webView: WKWebView,
                     createWebViewWith configuration: WKWebViewConfiguration,
                     for navigationAction: WKNavigationAction,
                     windowFeatures: WKWindowFeatures) -> WKWebView? {
            if let url = navigationAction.request.url {
                webView.load(URLRequest(url: url))
            }
            return nil
        }
    }
}
