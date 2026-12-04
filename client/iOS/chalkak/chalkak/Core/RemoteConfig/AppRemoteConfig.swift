import FirebaseRemoteConfig
import Foundation

/// Firebase Remote Config로 원격 설정을 받아 온다.
final class AppRemoteConfig {
    static let shared = AppRemoteConfig()

    func start() {
        let remoteConfig = RemoteConfig.remoteConfig()
        let settings = RemoteConfigSettings()
#if DEBUG
        settings.minimumFetchInterval = 0
#else
        settings.minimumFetchInterval = Self.fetchIntervalSeconds
#endif
        remoteConfig.configSettings = settings

        Task {
            // 받지 못하면 마지막으로 적용한 값이나 기본값을 그대로 쓴다.
            _ = try? await remoteConfig.fetchAndActivate()
        }
    }

    private static let fetchIntervalSeconds: TimeInterval = 60 * 60
}
