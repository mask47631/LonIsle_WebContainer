import UIKit
import PhotosUI
import UniformTypeIdentifiers

/// 文件选择模块
/// 处理 file.pickImage / file.pickFile / file.pickVideo
struct FileModule {

    // MARK: - 选择图片

    static func pickImage(params: [String: Any], completion: @escaping ([String: Any]) -> Void) {
        let maxCount = params["maxCount"] as? Int ?? 1

        guard let presenter = topViewController() else {
            completion(["error": "无法获取顶层 ViewController"])
            return
        }

        if #available(iOS 14, *) {
            var config = PHPickerConfiguration()
            config.selectionLimit = maxCount
            config.filter = .images

            let picker = PHPickerViewController(configuration: config)
            picker.delegate = PickerDelegate(completion: completion)

            presenter.present(picker, animated: true)
        } else {
            // iOS 13 及以下，使用 UIImagePickerController
            let picker = UIImagePickerController()
            picker.sourceType = .photoLibrary
            picker.mediaTypes = ["public.image"]

            let delegate = LegacyImagePickerDelegate(completion: completion)
            picker.delegate = delegate
            // 保持引用防止被释放
            objc_setAssociatedObject(picker, "pickerDelegate", delegate, .OBJC_ASSOCIATION_RETAIN)

            presenter.present(picker, animated: true)
        }
    }

    // MARK: - 选择文件

    static func pickFile(params: [String: Any], completion: @escaping ([String: Any]) -> Void) {
        guard let presenter = topViewController() else {
            completion(["error": "无法获取顶层 ViewController"])
            return
        }

        let acceptTypes = params["accept"] as? String ?? "*/*"

        if #available(iOS 14, *) {
            var config = PHPickerConfiguration()
            config.selectionLimit = params["maxCount"] as? Int ?? 1

            // 根据 accept 设置 filter
            if acceptTypes.contains("image") {
                config.filter = .images
            } else if acceptTypes.contains("video") {
                config.filter = .videos
            } else {
                config.filter = .any(of: [.images, .videos])
            }

            let picker = PHPickerViewController(configuration: config)
            picker.delegate = PickerDelegate(completion: completion)
            presenter.present(picker, animated: true)
        } else {
            let picker = UIDocumentPickerViewController(
                documentTypes: UTType.types(
                    tag: acceptTypes,
                    tagClass: .filenameExtension,
                    conformingTo: nil
                ).map { $0.identifier },
                in: .import
            )
            picker.allowsMultipleSelection = (params["maxCount"] as? Int ?? 1) > 1

            let delegate = DocumentPickerDelegate(completion: completion)
            picker.delegate = delegate
            objc_setAssociatedObject(picker, "pickerDelegate", delegate, .OBJC_ASSOCIATION_RETAIN)

            presenter.present(picker, animated: true)
        }
    }

    // MARK: - 选择视频

    static func pickVideo(params: [String: Any], completion: @escaping ([String: Any]) -> Void) {
        guard let presenter = topViewController() else {
            completion(["error": "无法获取顶层 ViewController"])
            return
        }

        if #available(iOS 14, *) {
            var config = PHPickerConfiguration()
            config.selectionLimit = params["maxCount"] as? Int ?? 1
            config.filter = .videos

            let picker = PHPickerViewController(configuration: config)
            picker.delegate = PickerDelegate(completion: completion)

            presenter.present(picker, animated: true)
        } else {
            let picker = UIImagePickerController()
            picker.sourceType = .photoLibrary
            picker.mediaTypes = ["public.movie"]

            let delegate = LegacyImagePickerDelegate(completion: completion)
            picker.delegate = delegate
            objc_setAssociatedObject(picker, "pickerDelegate", delegate, .OBJC_ASSOCIATION_RETAIN)

            presenter.present(picker, animated: true)
        }
    }

    // MARK: - 获取当前 VC

    private static func topViewController() -> UIViewController? {
        guard let windowScene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
              let rootVC = windowScene.windows.first?.rootViewController else {
            return nil
        }
        var top = rootVC
        while let presented = top.presentedViewController {
            top = presented
        }
        return top
    }
}

// MARK: - PHPicker Delegate (iOS 14+)

@available(iOS 14, *)
private class PickerDelegate: NSObject, PHPickerViewControllerDelegate {
    let completion: ([String: Any]) -> Void

    init(completion: @escaping ([String: Any]) -> Void) {
        self.completion = completion
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)

        guard !results.isEmpty else {
            completion(["files": [], "cancelled": true])
            return
        }

        var files: [[String: Any]] = []
        let group = DispatchGroup()

        for result in results {
            group.enter()
            let provider = result.itemProvider

            if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
                provider.loadObject(ofClass: UIImage.self) { image, _ in
                    if let img = image as? UIImage,
                       let data = img.jpegData(compressionQuality: 0.8) {
                        let base64 = data.base64EncodedString()
                        files.append([
                            "type": "image",
                            "base64": "data:image/jpeg;base64,\(base64)",
                            "size": data.count,
                            "width": Int(img.size.width),
                            "height": Int(img.size.height)
                        ])
                    }
                    group.leave()
                }
            } else {
                // 视频或其他文件类型：复制到临时目录
                if let typeIdentifier = UTType(provider.registeredTypeIdentifiers.first ?? "") {
                    provider.loadFileRepresentation(forTypeIdentifier: typeIdentifier.identifier) { url, _ in
                        if let url = url {
                            let tempDir = FileManager.default.temporaryDirectory
                            let destURL = tempDir.appendingPathComponent(url.lastPathComponent)
                            try? FileManager.default.copyItem(at: url, to: destURL)
                            files.append([
                                "type": "file",
                                "path": destURL.path,
                                "name": url.lastPathComponent
                            ])
                        }
                        group.leave()
                    }
                } else {
                    group.leave()
                }
            }
        }

        group.notify(queue: .main) {
            self.completion(["files": files, "count": files.count])
        }
    }
}

// MARK: - Legacy UIImagePickerController Delegate (iOS 13-)

private class LegacyImagePickerDelegate: NSObject, UIImagePickerControllerDelegate,
                                         UINavigationControllerDelegate {
    let completion: ([String: Any]) -> Void

    init(completion: @escaping ([String: Any]) -> Void) {
        self.completion = completion
    }

    func imagePickerController(_ picker: UIImagePickerController,
                               didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
        picker.dismiss(animated: true)

        if let image = info[.originalImage] as? UIImage,
           let data = image.jpegData(compressionQuality: 0.8) {
            let base64 = data.base64EncodedString()
            completion([
                "files": [[
                    "type": "image",
                    "base64": "data:image/jpeg;base64,\(base64)",
                    "size": data.count,
                    "width": Int(image.size.width),
                    "height": Int(image.size.height)
                ]],
                "count": 1
            ])
        } else if let videoURL = info[.mediaURL] as? URL {
            completion([
                "files": [[
                    "type": "video",
                    "path": videoURL.path,
                    "name": videoURL.lastPathComponent
                ]],
                "count": 1
            ])
        } else {
            completion(["files": [], "count": 0])
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true)
        completion(["files": [], "cancelled": true])
    }
}

// MARK: - UIDocumentPickerDelegate (iOS 13-)

private class DocumentPickerDelegate: NSObject, UIDocumentPickerDelegate {
    let completion: ([String: Any]) -> Void

    init(completion: @escaping ([String: Any]) -> Void) {
        self.completion = completion
    }

    func documentPicker(_ controller: UIDocumentPickerViewController,
                        didPickDocumentsAt urls: [URL]) {
        let files = urls.map { url -> [String: Any] in
            return [
                "type": "file",
                "path": url.path,
                "name": url.lastPathComponent
            ]
        }
        completion(["files": files, "count": files.count])
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        completion(["files": [], "cancelled": true])
    }
}
