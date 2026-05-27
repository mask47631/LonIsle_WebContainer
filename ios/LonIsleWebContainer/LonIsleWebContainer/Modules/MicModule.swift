import AVFoundation

/// 麦克风模块（Phase 2 完善）
/// 当前为骨架实现，后续接入 AVAudioRecorder 录音
class MicModule {
    static let shared = MicModule()

    private var audioRecorder: AVAudioRecorder?
    private var recordFilePath: String?

    private init() {}

    /// 开始录音
    func startRecord(completion: @escaping ([String: Any]?) -> Void) {
        let status = AVCaptureDevice.authorizationStatus(for: .audio)
        switch status {
        case .authorized:
            beginRecording(completion: completion)
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .audio) { granted in
                DispatchQueue.main.async {
                    if granted {
                        self.beginRecording(completion: completion)
                    } else {
                        completion(["error": "用户拒绝麦克风权限"])
                    }
                }
            }
        default:
            completion(["error": "麦克风权限未授权，请在设置中开启"])
        }
    }

    /// 停止录音
    func stopRecord(completion: @escaping ([String: Any]?) -> Void) {
        audioRecorder?.stop()
        if let path = recordFilePath {
            completion([
                "type": "audio",
                "path": path,
                "duration": audioRecorder?.currentTime ?? 0
            ])
        } else {
            completion(["error": "没有正在进行的录音"])
        }
        audioRecorder = nil
        recordFilePath = nil
    }

    private func beginRecording(completion: @escaping ([String: Any]?) -> Void) {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playAndRecord, mode: .default)
            try session.setActive(true)
        } catch {
            completion(["error": "音频会话初始化失败: \(error.localizedDescription)"])
            return
        }

        let tempDir = FileManager.default.temporaryDirectory
        let fileName = "lonisle_recording_\(Int(Date().timeIntervalSince1970)).m4a"
        let fileURL = tempDir.appendingPathComponent(fileName)

        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: 44100,
            AVNumberOfChannelsKey: 1,
            AVEncoderAudioQualityKey: AVAudioQuality.high.rawValue
        ]

        do {
            audioRecorder = try AVAudioRecorder(url: fileURL, settings: settings)
            recordFilePath = fileURL.path
            audioRecorder?.record()
            completion(["recording": true, "path": fileURL.path])
        } catch {
            completion(["error": "录音启动失败: \(error.localizedDescription)"])
        }
    }
}
