import Foundation

/// 공유 확장이 받은 사진을 앱이 꺼낼 때까지 App Group 폴더에 한 장만 맡아 둔다.
/// 앱과 공유 확장이 같이 쓴다.
nonisolated struct SharedPhotoStore: Sendable {
    static let appGroupIdentifier = "group.com.stonefive.chalkak"
    /// 공유 확장이 사진을 맡긴 뒤 앱을 여는 주소.
    static let openURL = URL(string: "chalkak://share-photo")!

    private let fileURL: URL?

    /// `directory`가 nil이면(App Group을 쓸 수 없는 빌드) 맡기지도 꺼내지도 않는다.
    init(directory: URL?) {
        fileURL = directory?.appendingPathComponent("shared-photo", isDirectory: false)
    }

    static var appGroup: SharedPhotoStore {
        SharedPhotoStore(
            directory: FileManager.default.containerURL(
                forSecurityApplicationGroupIdentifier: appGroupIdentifier
            )
        )
    }

    var hasPhoto: Bool {
        guard let fileURL,
              let size = try? fileURL.resourceValues(forKeys: [.fileSizeKey]).fileSize else {
            return false
        }
        return size > 0
    }

    /// 새로 공유한 사진이 아직 꺼내지 않은 사진을 덮는다.
    func save(_ data: Data) throws {
        guard let fileURL else { throw CocoaError(.fileNoSuchFile) }
        try data.write(to: fileURL, options: .atomic)
    }

    /// 사진을 꺼내고 지운다. 없거나 비어 있으면 nil.
    func take() -> Data? {
        guard let fileURL else { return nil }
        let data = try? Data(contentsOf: fileURL)
        remove()
        guard let data, !data.isEmpty else { return nil }
        return data
    }

    func remove() {
        guard let fileURL else { return }
        try? FileManager.default.removeItem(at: fileURL)
    }

    static func isShareURL(_ url: URL) -> Bool {
        url.scheme?.lowercased() == openURL.scheme && url.host?.lowercased() == openURL.host
    }
}
