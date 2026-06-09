import SwiftUI

struct ContentView: View {
    @State private var urlString = "about:blank"
    @State private var showAddressBar = false
    @State private var hasCheckedUpdate = false

    private var defaultURL: String {
        if LonIsleConfig.useLocalWeb, let url = LocalWebModule.shared.localIndexURL() {
            return url.absoluteString
        }
        return LonIsleConfig.defaultURL
    }

    var body: some View {
        VStack(spacing: 0) {
            if showAddressBar {
                HStack(spacing: 8) {
                    TextField("输入网址", text: $urlString, onCommit: { loadPage() })
                        .textFieldStyle(RoundedBorderTextFieldStyle())
                        .keyboardType(.URL)
                        .autocapitalization(.none)
                    Button("前往") { loadPage() }
                        .padding(.horizontal, 8).padding(.vertical, 4)
                        .background(Color.blue).foregroundColor(.white).cornerRadius(6)
                }
                .padding(.horizontal).padding(.top, 4)
            }
            LonIsleWebViewWrapper(urlString: $urlString)
        }
        .onAppear {
            LocalWebModule.shared.initLocalCopy()
            urlString = defaultURL
            checkForUpdateIfNeeded()
        }
    }

    private func loadPage() {
        let current = urlString
        urlString = ""
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
            urlString = current.hasPrefix("http") ? current : "https://\(current)"
        }
    }

    private func checkForUpdateIfNeeded() {
        print("[LonIsle] checkForUpdate: useLocalWeb=\(LonIsleConfig.useLocalWeb) configURL=\(LonIsleConfig.updateConfigURL)")
        guard LonIsleConfig.useLocalWeb, !hasCheckedUpdate, !LonIsleConfig.updateConfigURL.isEmpty else {
            print("[LonIsle] 跳过更新检测")
            return
        }
        hasCheckedUpdate = true
        print("[LonIsle] 开始检测更新: \(LonIsleConfig.updateConfigURL)")

        LocalWebModule.shared.checkForUpdate { info in
            guard let info = info else { return }
            LocalWebModule.showUpdateAlert(info: info) {
                LocalWebModule.shared.downloadAndInstall(
                    zipUrl: info.zipUrl, version: info.version,
                    progress: { _ in }
                ) { success, _ in
                    if success {
                        // 重新加载（用 #reload 标记强制刷新，因为 URL 可能相同）
                        if let url = LocalWebModule.shared.localIndexURL() {
                            self.urlString = url.absoluteString + "#reload=\(Int(Date().timeIntervalSince1970))"
                        }
                    }
                }
            } onCancel: { }
        }
    }
}
