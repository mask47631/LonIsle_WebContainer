import SwiftUI

struct ContentView: View {
    @State private var urlString = "about:blank"
    @State private var showAddressBar = false

    // 默认加载内置全功能测试页面（通过 http://localhost origin 加载，避免 file:// 限制）
    private let defaultURL = "lonisle://test"

    var body: some View {
        VStack(spacing: 0) {
            if showAddressBar {
                HStack(spacing: 8) {
                    TextField("输入网址", text: $urlString, onCommit: {
                        loadPage()
                    })
                    .textFieldStyle(RoundedBorderTextFieldStyle())
                    .keyboardType(.URL)
                    .autocapitalization(.none)

                    Button("前往") { loadPage() }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color.blue)
                        .foregroundColor(.white)
                        .cornerRadius(6)
                }
                .padding(.horizontal)
                .padding(.top, 4)
            }

            LonIsleWebViewWrapper(urlString: $urlString)
        }
        .onAppear {
            urlString = defaultURL
        }
    }

    private func loadPage() {
        let current = urlString
        urlString = ""
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
            urlString = current.hasPrefix("http") ? current : "https://\(current)"
        }
    }
}
