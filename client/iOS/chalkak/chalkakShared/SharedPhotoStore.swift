import Foundation

/// 공유 확장이 받은 사진을 앱이 꺼낼 때까지 App Group 폴더에 맡아 둔다.
/// 앱과 공유 확장이 같이 쓴다. 가장 최근에 맡긴 사진 한 장만 꺼낸다.
nonisolated struct SharedPhotoStore: Sendable {
    static let appGroupIdentifier = "group.com.stonefive.chalkak"
    /// 공유 확장이 사진을 맡긴 뒤 앱을 여는 주소.
    static let openURL = URL(string: "chalkak://share-photo")!

    /// 맡긴 사진 한 장과, 그 사진을 고를 때 폴더에 있던 사진 파일들.
    /// 꺼내거나 지울 때 그때 본 파일만 지워서, 이후에 맡긴 사진은 기기 시간과 관계없이 남는다.
    struct Photo: Equatable, Sendable {
        fileprivate let url: URL
        fileprivate let observedURLs: [URL]
    }

    private static let fileNamePrefix = "shared-photo-"

    private let directory: URL?

    /// `directory`가 nil이면(App Group을 쓸 수 없는 빌드) 맡기지도 꺼내지도 않는다.
    init(directory: URL?) {
        self.directory = directory
    }

    static var appGroup: SharedPhotoStore {
        SharedPhotoStore(
            directory: FileManager.default.containerURL(
                forSecurityApplicationGroupIdentifier: appGroupIdentifier
            )
        )
    }

    /// 가장 최근에 맡긴 사진.
    var latest: Photo? {
        let urls = photoURLs()
        return urls.last.map { Photo(url: $0, observedURLs: urls) }
    }

    var hasPhoto: Bool {
        latest != nil
    }

    /// 맡길 때마다 새 파일로 저장한다.
    /// 앱이 꺼내거나 지우는 중인 사진을 덮지 않으려고 같은 경로를 다시 쓰지 않는다.
    func save(_ data: Data) throws {
        guard let directory else { throw CocoaError(.fileNoSuchFile) }
        // 이름 순서가 대개 맡긴 순서가 되도록 시각을 앞에 고정 길이로 둔다. 순서는 최근 사진을 고를 때만 쓴다.
        let nanoseconds = clock_gettime_nsec_np(CLOCK_REALTIME)
        let name = Self.fileNamePrefix + String(format: "%020llu", nanoseconds) + "-" + UUID().uuidString
        try data.write(to: directory.appendingPathComponent(name, isDirectory: false), options: .atomic)
    }

    /// 그 사진을 꺼낸다. 그 사진을 고를 때 있던 사진은 지우고, 뒤에 맡긴 사진은 남긴다.
    /// 없거나 비어 있으면 nil.
    func take(_ photo: Photo) -> Data? {
        let data = try? Data(contentsOf: photo.url)
        remove(photo)
        guard let data, !data.isEmpty else { return nil }
        return data
    }

    /// 그 사진을 고를 때 있던 사진을 지운다. 뒤에 맡긴 사진은 남긴다.
    func remove(_ photo: Photo) {
        for url in photo.observedURLs {
            try? FileManager.default.removeItem(at: url)
        }
    }

    static func isShareURL(_ url: URL) -> Bool {
        url.scheme?.lowercased() == openURL.scheme && url.host?.lowercased() == openURL.host
    }

    /// 맡긴 순서대로 정렬한 사진 파일.
    private func photoURLs() -> [URL] {
        guard let directory,
              let names = try? FileManager.default.contentsOfDirectory(atPath: directory.path) else {
            return []
        }
        return names
            .filter { $0.hasPrefix(Self.fileNamePrefix) }
            .sorted()
            .map { directory.appendingPathComponent($0, isDirectory: false) }
    }
}
