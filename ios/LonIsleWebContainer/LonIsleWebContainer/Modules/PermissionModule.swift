import AVFoundation
import Photos
import UIKit

/// 统一权限管理模块
/// 处理摄像头、麦克风、相册等敏感权限的检查、请求和引导
class PermissionModule {

    enum PermissionType {
        case camera
        case microphone
        case photoLibrary

        var avMediaType: AVMediaType? {
            switch self {
            case .camera: return .video
            case .microphone: return .audio
            case .photoLibrary: return nil
            }
        }

        var usageDescriptionKey: String {
            switch self {
            case .camera: return "NSCameraUsageDescription"
            case .microphone: return "NSMicrophoneUsageDescription"
            case .photoLibrary: return "NSPhotoLibraryUsageDescription"
            }
        }

        var displayName: String {
            switch self {
            case .camera: return "摄像头"
            case .microphone: return "麦克风"
            case .photoLibrary: return "相册"
            }
        }
    }

    enum PermissionStatus {
        case authorized
        case denied
        case notDetermined
        case restricted
    }

    // MARK: - 检查权限状态

    static func status(for type: PermissionType) -> PermissionStatus {
        switch type {
        case .camera:
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: return .authorized
            case .denied: return .denied
            case .notDetermined: return .notDetermined
            case .restricted: return .restricted
            @unknown default: return .denied
            }
        case .microphone:
            switch AVCaptureDevice.authorizationStatus(for: .audio) {
            case .authorized: return .authorized
            case .denied: return .denied
            case .notDetermined: return .notDetermined
            case .restricted: return .restricted
            @unknown default: return .denied
            }
        case .photoLibrary:
            let status: PHAuthorizationStatus
            if #available(iOS 14, *) {
                status = PHPhotoLibrary.authorizationStatus(for: .readWrite)
            } else {
                status = PHPhotoLibrary.authorizationStatus()
            }
            switch status {
            case .authorized, .limited: return .authorized
            case .denied: return .denied
            case .notDetermined: return .notDetermined
            case .restricted: return .restricted
            @unknown default: return .denied
            }
        }
    }

    // MARK: - 请求权限

    /// 请求权限，支持显示说明弹窗
    static func request(
        _ type: PermissionType,
        on presenter: UIViewController? = nil,
        completion: @escaping (PermissionStatus) -> Void
    ) {
        let currentStatus = status(for: type)

        switch currentStatus {
        case .authorized:
            completion(.authorized)

        case .denied:
            // 已拒绝 → 弹窗引导去设置
            showSettingsAlert(for: type, on: presenter) {
                completion(.denied)
            }

        case .notDetermined:
            // 未决定 → 请求权限
            if let mediaType = type.avMediaType {
                AVCaptureDevice.requestAccess(for: mediaType) { granted in
                    DispatchQueue.main.async {
                        if granted {
                            completion(.authorized)
                        } else {
                            self.showSettingsAlert(for: type, on: presenter) {
                                completion(.denied)
                            }
                        }
                    }
                }
            } else if type == .photoLibrary {
                if #available(iOS 14, *) {
                    PHPhotoLibrary.requestAuthorization(for: .readWrite) { status in
                        DispatchQueue.main.async {
                            completion(status == .authorized || status == .limited ? .authorized : .denied)
                        }
                    }
                } else {
                    PHPhotoLibrary.requestAuthorization { status in
                        DispatchQueue.main.async {
                            completion(status == .authorized ? .authorized : .denied)
                        }
                    }
                }
            }

        case .restricted:
            // 受限（家长控制等）
            showRestrictedAlert(for: type, on: presenter) {
                completion(.restricted)
            }
        }
    }

    /// 检查并请求多个权限
    static func requestMultiple(
        _ types: [PermissionType],
        on presenter: UIViewController? = nil,
        completion: @escaping ([PermissionType: PermissionStatus]) -> Void
    ) {
        var results: [PermissionType: PermissionStatus] = [:]
        let group = DispatchGroup()

        for type in types {
            group.enter()
            request(type, on: presenter) { status in
                results[type] = status
                group.leave()
            }
        }

        group.notify(queue: .main) {
            completion(results)
        }
    }

    // MARK: - 隐私说明

    static func usageDescription(for type: PermissionType) -> String {
        guard let info = Bundle.main.infoDictionary else { return "" }
        return info[type.usageDescriptionKey] as? String ?? ""
    }

    // MARK: - 引导弹窗

    private static func showSettingsAlert(
        for type: PermissionType,
        on presenter: UIViewController?,
        completion: @escaping () -> Void
    ) {
        guard let presenter = presenter ?? topViewController() else {
            completion()
            return
        }

        let alert = UIAlertController(
            title: "需要\(type.displayName)权限",
            message: "请在系统设置中允许访问\(type.displayName)，以便使用此功能。",
            preferredStyle: .alert
        )

        alert.addAction(UIAlertAction(title: "取消", style: .cancel) { _ in
            completion()
        })

        alert.addAction(UIAlertAction(title: "去设置", style: .default) { _ in
            if let url = URL(string: UIApplication.openSettingsURLString) {
                UIApplication.shared.open(url)
            }
            completion()
        })

        presenter.present(alert, animated: true)
    }

    private static func showRestrictedAlert(
        for type: PermissionType,
        on presenter: UIViewController?,
        completion: @escaping () -> Void
    ) {
        guard let presenter = presenter ?? topViewController() else {
            completion()
            return
        }

        let alert = UIAlertController(
            title: "\(type.displayName)访问受限",
            message: "\(type.displayName)访问已被家长控制或企业策略限制，无法使用此功能。",
            preferredStyle: .alert
        )
        alert.addAction(UIAlertAction(title: "确定", style: .default) { _ in
            completion()
        })
        presenter.present(alert, animated: true)
    }

    // MARK: - Helper

    private static func topViewController() -> UIViewController? {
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
