import UIKit
import AVFoundation

/// 摄像头模块
/// 支持拍照（UIImagePickerController）/ 录像（Phase 2 完善）
class CameraModule {
    static let shared = CameraModule()
    private init() {}

    // 保存回调引用，供录像 delegate 使用
    private var photoCompletion: (([String: Any]?) -> Void)?
    private var videoCompletion: (([String: Any]?) -> Void)?

    /// 拍照 — 支持 facingMode 参数
    func takePhoto(params: [String: Any]? = nil,
                   completion: @escaping ([String: Any]?) -> Void) {
        let facingMode = params?["facing"] as? String ?? "user"

        guard let presenter = topViewController() else {
            completion(["error": "无法获取顶层 ViewController"])
            return
        }

        let status = AVCaptureDevice.authorizationStatus(for: .video)
        switch status {
        case .authorized:
            presentCamera(on: presenter, facingMode: facingMode, completion: completion)
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { granted in
                DispatchQueue.main.async {
                    if granted {
                        self.presentCamera(on: presenter, facingMode: facingMode, completion: completion)
                    } else {
                        completion(["error": "用户拒绝摄像头权限"])
                    }
                }
            }
        default:
            completion(["error": "摄像头权限未授权，请在设置中开启"])
        }
    }

    /// 录像（Phase 2 基础实现，todo: 完善录制流程）
    func recordVideo(params: [String: Any]? = nil,
                     completion: @escaping ([String: Any]?) -> Void) {
        let facingMode = params?["facing"] as? String ?? "user"

        guard let presenter = topViewController() else {
            completion(["error": "无法获取顶层 ViewController"])
            return
        }

        let videoStatus = AVCaptureDevice.authorizationStatus(for: .video)
        let audioStatus = AVCaptureDevice.authorizationStatus(for: .audio)

        guard videoStatus == .authorized || videoStatus == .notDetermined,
              audioStatus == .authorized || audioStatus == .notDetermined else {
            completion(["error": "摄像头或麦克风权限未授权"])
            return
        }

        videoCompletion = completion

        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            completion(["error": "设备不支持摄像头"])
            return
        }

        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.mediaTypes = ["public.movie"]
        picker.cameraCaptureMode = .video
        picker.videoQuality = .typeMedium
        picker.videoMaximumDuration = 60 // 最长 60 秒

        if #available(iOS 13.0, *) {
            picker.cameraDevice = facingMode == "environment" ? .rear : .front
        }

        let delegate = VideoCaptureDelegate(completion: completion)
        picker.delegate = delegate
        objc_setAssociatedObject(picker, "videoDelegate", delegate, .OBJC_ASSOCIATION_RETAIN)

        presenter.present(picker, animated: true)
    }

    // MARK: - Private

    private func presentCamera(on presenter: UIViewController,
                                facingMode: String,
                                completion: @escaping ([String: Any]?) -> Void) {
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            completion(["error": "设备不支持摄像头"])
            return
        }

        photoCompletion = completion

        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.cameraCaptureMode = .photo
        picker.allowsEditing = false

        // 设置前后摄像头
        if #available(iOS 13.0, *) {
            picker.cameraDevice = facingMode == "environment" ? .rear : .front
        }

        let delegate = CameraCaptureDelegate(completion: completion)
        picker.delegate = delegate
        objc_setAssociatedObject(picker, "cameraDelegate", delegate, .OBJC_ASSOCIATION_RETAIN)

        presenter.present(picker, animated: true)
    }

    private func topViewController() -> UIViewController? {
        guard let windowScene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
              let rootVC = windowScene.windows.first(where: { $0.isKeyWindow })?.rootViewController else {
            return nil
        }
        var top = rootVC
        while let presented = top.presentedViewController {
            top = presented
        }
        return top
    }
}

// MARK: - Camera Delegate（拍照）

private class CameraCaptureDelegate: NSObject, UIImagePickerControllerDelegate,
                                     UINavigationControllerDelegate {
    let completion: ([String: Any]?) -> Void

    init(completion: @escaping ([String: Any]?) -> Void) {
        self.completion = completion
    }

    func imagePickerController(_ picker: UIImagePickerController,
                               didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
        picker.dismiss(animated: true)

        // 尝试多个可能的 key 获取图片
        let image = (info[.editedImage] ?? info[.originalImage]) as? UIImage

        guard let img = image,
              let data = img.jpegData(compressionQuality: 0.8) else {
            completion(nil)
            return
        }

        let base64 = "data:image/jpeg;base64," + data.base64EncodedString()
        completion([
            "type": "image",
            "base64": base64,
            "size": data.count,
            "width": Int(img.size.width),
            "height": Int(img.size.height)
        ])
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true)
        completion(["cancelled": true])
    }
}

// MARK: - Video Delegate（录像）

private class VideoCaptureDelegate: NSObject, UIImagePickerControllerDelegate,
                                    UINavigationControllerDelegate {
    let completion: ([String: Any]?) -> Void

    init(completion: @escaping ([String: Any]?) -> Void) {
        self.completion = completion
    }

    func imagePickerController(_ picker: UIImagePickerController,
                               didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
        picker.dismiss(animated: true)

        if let videoURL = info[.mediaURL] as? URL {
            // 复制视频到临时目录（URL 可能随时失效）
            let tempDir = FileManager.default.temporaryDirectory
            let destURL = tempDir.appendingPathComponent("lonisle_video_\(Int(Date().timeIntervalSince1970)).mp4")
            try? FileManager.default.copyItem(at: videoURL, to: destURL)

            // 生成缩略图
            let thumbnail = generateThumbnail(for: destURL)

            completion([
                "type": "video",
                "path": destURL.path,
                "name": videoURL.lastPathComponent,
                "thumbnailBase64": thumbnail ?? ""
            ])
        } else {
            completion(nil)
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true)
        completion(["cancelled": true])
    }

    private func generateThumbnail(for url: URL) -> String? {
        let asset = AVAsset(url: url)
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        do {
            let cgImage = try generator.copyCGImage(at: .zero, actualTime: nil)
            let image = UIImage(cgImage: cgImage)
            if let data = image.jpegData(compressionQuality: 0.5) {
                return "data:image/jpeg;base64," + data.base64EncodedString()
            }
        } catch { }
        return nil
    }
}
