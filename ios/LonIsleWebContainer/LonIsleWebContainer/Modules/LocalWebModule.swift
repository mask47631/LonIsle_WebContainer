import Foundation
import UIKit
import Compression
import zlib

/// 本地 Web 包管理器
/// - 启动时加载 bundle 内的 webapp/ 或已下载的更新包
/// - 通过远程 config.json 检测版本更新
/// - 下载 zip 解压覆盖本地包
class LocalWebModule: NSObject {

    static let shared = LocalWebModule()

    // MARK: - 辅助

    /// 语义版本比较：a > b
    static func compareVersion(_ a: String, greaterThan b: String) -> Bool {
        let va = a.components(separatedBy: ".").compactMap(Int.init)
        let vb = b.components(separatedBy: ".").compactMap(Int.init)
        let maxLen = max(va.count, vb.count)
        for i in 0..<maxLen {
            let na = i < va.count ? va[i] : 0
            let nb = i < vb.count ? vb[i] : 0
            if na > nb { return true }
            if na < nb { return false }
        }
        return false
    }

    // MARK: - 配置

    /// 远程配置文件 URL（返回 JSON: {"version": 1, "zipUrl": "https://..."}）
    /// 远程更新检测 URL，从 LonIsleConfig 读取
    var configURL: String { LonIsleConfig.updateConfigURL }
    /// bundle 中的初始 webapp 目录名
    var bundleDir = "webapp"
    /// 本地存储目录（Documents/webapp）
    var localDir: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        return docs.appendingPathComponent("webapp", isDirectory: true)
    }
    /// 版本存储 Key
    private let versionKey = "lonisle_webapp_version"

    // MARK: - 获取本地包 URL

    /// 返回已下载的本地 index.html，未下载返回 nil
    func localIndexURL() -> URL? {
        let indexPath = localDir.appendingPathComponent("index.html")
        return FileManager.default.fileExists(atPath: indexPath.path) ? indexPath : nil
    }

    /// 首次启动时将 bundle webapp 文件按需复制到 Documents
    func initLocalCopy() {
        let targetDir = localDir
        guard !FileManager.default.fileExists(atPath: targetDir.appendingPathComponent("index.html").path) else { return }

        try? FileManager.default.createDirectory(at: targetDir, withIntermediateDirectories: true)

        // 逐文件复制而非整个文件夹（Xcode 可能打平目录结构）
        let files = ["index.html", "version.json"]
        for file in files {
            if let src = Bundle.main.url(forResource: file, withExtension: nil, subdirectory: nil) {
                let dest = targetDir.appendingPathComponent(file)
                try? FileManager.default.removeItem(at: dest)
                try? FileManager.default.copyItem(at: src, to: dest)
            }
        }
        print("[LocalWeb] 初始化本地包: \(targetDir.path)")
    }

    // MARK: - 版本检查

    /// 检查远程更新，返回是否需要更新
    func checkForUpdate(completion: @escaping (UpdateInfo?) -> Void) {
        print("[LocalWeb] checkForUpdate configURL=\(configURL)")
        guard !configURL.isEmpty, let url = URL(string: configURL) else {
            print("[LocalWeb] configURL 为空，跳过")
            completion(nil)
            return
        }

        var request = URLRequest(url: url)
        request.cachePolicy = .reloadIgnoringLocalCacheData  // 忽略缓存，每次都从服务器获取
        URLSession.shared.dataTask(with: request) { data, response, error in
            // 网络错误
            if let error = error {
                print("[LocalWeb] 网络错误: \(error.localizedDescription)")
                DispatchQueue.main.async { completion(nil) }
                return
            }

            // HTTP 状态码
            if let httpResponse = response as? HTTPURLResponse {
                print("[LocalWeb] HTTP \(httpResponse.statusCode)")
            }

            // 无数据
            guard let data = data else {
                print("[LocalWeb] 响应无数据")
                DispatchQueue.main.async { completion(nil) }
                return
            }

            let rawString = String(data: data, encoding: .utf8) ?? "(非 UTF-8)"
            print("[LocalWeb] 远端返回: \(rawString)")

            // JSON 解析
            guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                print("[LocalWeb] JSON 解析失败")
                DispatchQueue.main.async { completion(nil) }
                return
            }

            // 版本支持 Int 或 String（如 1.1.2）
            let remoteVersion = json["version"] as? String ?? {
                if let v = json["version"] as? Int { return "\(v)" }
                return nil
            }()
            guard let remoteVersion else {
                print("[LocalWeb] 缺少 version 字段, json=\(json)")
                DispatchQueue.main.async { completion(nil) }
                return
            }

            guard let zipUrl = json["zipUrl"] as? String else {
                print("[LocalWeb] 缺少 zipUrl 字段, json=\(json)")
                DispatchQueue.main.async { completion(nil) }
                return
            }

            let localVersion = UserDefaults.standard.string(forKey: self.versionKey) ?? "0"
            let changelog = json["changelog"] as? String ?? ""

            print("[LocalWeb] 本地版本=\(localVersion) 远端版本=\(remoteVersion) zipUrl=\(zipUrl)")

            DispatchQueue.main.async {
                if Self.compareVersion(remoteVersion, greaterThan: localVersion) {
                    print("[LocalWeb] ✅ 发现新版本 v\(remoteVersion)")
                    let info = UpdateInfo(version: remoteVersion, zipUrl: zipUrl, changelog: changelog)
                    completion(info)
                } else {
                    print("[LocalWeb] 已是最新版本 (本地=\(localVersion) 远端=\(remoteVersion))")
                    completion(nil)
                }
            }
        }.resume()
    }

    // MARK: - 下载 & 解压

    func downloadAndInstall(
        zipUrl: String,
        version: String,
        progress: @escaping (Float) -> Void,
        completion: @escaping (Bool, String?) -> Void
    ) {
        guard let url = URL(string: zipUrl) else {
            completion(false, "无效的下载地址")
            return
        }

        print("[LocalWeb] 开始下载: \(zipUrl)")

        var request = URLRequest(url: url)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let task = URLSession.shared.downloadTask(with: request) { tmpURL, response, error in
            if let error = error {
                print("[LocalWeb] 下载失败: \(error.localizedDescription)")
                DispatchQueue.main.async { completion(false, error.localizedDescription) }
                return
            }

            guard let tmpURL = tmpURL else {
                print("[LocalWeb] 下载完成但无文件")
                DispatchQueue.main.async { completion(false, "下载失败：无文件") }
                return
            }

            let fileSize = (try? FileManager.default.attributesOfItem(atPath: tmpURL.path)[.size] as? Int) ?? 0
            print("[LocalWeb] 下载完成: \(fileSize) bytes")

            // 解压到临时目录
            let extractDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("webapp_update_\(version)", isDirectory: true)
            try? FileManager.default.removeItem(at: extractDir)
            try? FileManager.default.createDirectory(at: extractDir, withIntermediateDirectories: true)

            print("[LocalWeb] 开始解压到: \(extractDir.path)")
            let success = self.extractZip(at: tmpURL, to: extractDir)

            if !success {
                print("[LocalWeb] ❌ 解压失败")
                DispatchQueue.main.async { completion(false, "解压失败") }
                return
            }

            print("[LocalWeb] ✅ 解压成功")

            // 删除旧包 → 移入新包（不会累积）
            let targetDir = self.localDir
            try? FileManager.default.removeItem(at: targetDir)
            do {
                try FileManager.default.moveItem(at: extractDir, to: targetDir)
                // 清理临时 zip
                try? FileManager.default.removeItem(at: tmpURL)
                UserDefaults.standard.set(version, forKey: self.versionKey)
                print("[LocalWeb] ✅ 更新完成，版本 \(version)")
                DispatchQueue.main.async {
                    progress(1.0)
                    completion(true, nil)
                }
            } catch {
                // 清理残留
                try? FileManager.default.removeItem(at: extractDir)
                try? FileManager.default.removeItem(at: tmpURL)
                print("[LocalWeb] ❌ 移动文件失败: \(error.localizedDescription)")
                DispatchQueue.main.async { completion(false, error.localizedDescription) }
            }
        }

        task.resume()
    }

    // MARK: - 版本信息

    func getInfo() -> [String: Any] {
        let localVersion = UserDefaults.standard.string(forKey: versionKey) ?? "0"
        let bundleVersion: String = {
            guard let url = Bundle.main.url(forResource: bundleDir + "/version", withExtension: "json"),
                  let data = try? Data(contentsOf: url),
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let v = json["version"] as? String else { return "0" }
            return v
        }()
        return [
            "bundleVersion": bundleVersion,
            "localVersion": localVersion,
            "isLocal": localVersion != "0",
            "configURL": configURL
        ]
    }
}

// MARK: - 数据类型

struct UpdateInfo {
    let version: String
    let zipUrl: String
    let changelog: String
}

// MARK: - 文件操作

private extension LocalWebModule {

    /// 安全读取 UInt32（无需对齐）
    private func readUInt32(_ data: Data, _ offset: Int) -> UInt32 {
        var value: UInt32 = 0
        _ = withUnsafeMutableBytes(of: &value) { buf in
            data.copyBytes(to: buf, from: offset..<offset+4)
        }
        return UInt32(littleEndian: value)
    }

    /// 安全读取 UInt16（无需对齐）
    private func readUInt16(_ data: Data, _ offset: Int) -> UInt16 {
        var value: UInt16 = 0
        _ = withUnsafeMutableBytes(of: &value) { buf in
            data.copyBytes(to: buf, from: offset..<offset+2)
        }
        return UInt16(littleEndian: value)
    }

    /// 使用 libcompression 解压 ZIP
    func extractZip(at zipURL: URL, to destination: URL) -> Bool {
        guard let data = try? Data(contentsOf: zipURL) else {
            print("[LocalWeb] 无法读取 ZIP: \(zipURL.path)")
            return false
        }
        let length = data.count
        print("[LocalWeb] ZIP 大小: \(length) bytes")
        var fileCount = 0
        var offset = 0
        while offset < length - 4 {
            // 读取 Local File Header signature
            guard offset + 30 <= length else { break }
            let sig = readUInt32(data, offset)
            if sig != 0x04034b50 { offset += 1; continue }

            let compressionMethod = readUInt16(data, offset + 8)
            let compressedSize = Int(readUInt32(data, offset + 18))
            let uncompressedSize = Int(readUInt32(data, offset + 22))
            let fileNameLen = Int(readUInt16(data, offset + 26))
            let extraLen = Int(readUInt16(data, offset + 28))

            let fileNameData = data.subdata(in: (offset + 30)..<(offset + 30 + fileNameLen))
            let fileName = String(data: fileNameData, encoding: .utf8) ?? "unknown"

            let headerSize = 30 + fileNameLen + extraLen
            guard offset + headerSize + compressedSize <= length else {
                print("[LocalWeb] ⚠️ 文件数据越界 \(fileName)")
                offset += 1; continue
            }
            let fileDataStart = offset + headerSize

            // 跳过目录
            if fileName.hasSuffix("/") {
                offset += headerSize
                continue
            }

            // 解压
            let compressedData = data.subdata(in: fileDataStart..<(fileDataStart + compressedSize))
            let filePath = destination.appendingPathComponent(fileName)

            // 确保父目录存在
            try? FileManager.default.createDirectory(
                at: filePath.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )

            if compressionMethod == 0 {
                try? compressedData.write(to: filePath)
            } else if compressionMethod == 8 {
                if let decompressed = decompressDeflate(data: compressedData, expectedSize: uncompressedSize) {
                    try? decompressed.write(to: filePath)
                } else {
                    print("[LocalWeb]   ⚠️ 解压失败: \(fileName)，存储原始数据")
                    try? compressedData.write(to: filePath)
                }
            } else {
                print("[LocalWeb]   ⚠️ 未知压缩方式 \(compressionMethod): \(fileName), 跳过")
            }

            fileCount += 1
            offset += headerSize + compressedSize
        }

        print("[LocalWeb] 解压完成: \(fileCount) 个文件")
        return fileCount > 0
    }

    func decompressDeflate(data: Data, expectedSize: Int) -> Data? {
        let maxSize = max(expectedSize + 4096, data.count * 20)
        var outBuffer = [UInt8](repeating: 0, count: maxSize)

        var stream = z_stream()
        stream.next_in = UnsafeMutablePointer(mutating: (data as NSData).bytes.bindMemory(to: UInt8.self, capacity: data.count))
        stream.avail_in = uInt(data.count)
        stream.next_out = UnsafeMutablePointer(mutating: &outBuffer)
        stream.avail_out = uInt(maxSize)

        // -MAX_WBITS = raw deflate（无 zlib header/footer，ZIP 格式）
        let initResult = inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initResult == Z_OK else {
            print(" [init\(initResult)]")
            return nil
        }
        defer { inflateEnd(&stream) }

        let result = inflate(&stream, Z_FINISH)
        guard result == Z_STREAM_END || result == Z_OK else {
            print(" [err\(result)]")
            return nil
        }

        let decompressedSize = maxSize - Int(stream.avail_out)
        guard decompressedSize > 0 else { print(" [0]"); return nil }

        return Data(outBuffer[0..<decompressedSize])
    }
}

// MARK: - 更新弹窗

extension LocalWebModule {

    /// 弹出更新确认弹窗
    static func showUpdateAlert(
        info: UpdateInfo,
        onConfirm: @escaping () -> Void,
        onCancel: @escaping () -> Void
    ) {
        let alert = UIAlertController(
            title: "发现新版本",
            message: "版本 \(info.version)\n\(info.changelog)\n\n是否下载更新？",
            preferredStyle: .alert
        )
        alert.addAction(UIAlertAction(title: "取消", style: .cancel) { _ in onCancel() })
        alert.addAction(UIAlertAction(title: "更新", style: .default) { _ in onConfirm() })

        DispatchQueue.main.async {
            guard let windowScene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
                  let rootVC = windowScene.windows.first(where: { $0.isKeyWindow })?.rootViewController else { return }
            var presenter = rootVC
            while let p = presenter.presentedViewController { presenter = p }
            presenter.present(alert, animated: true)
        }
    }
}
