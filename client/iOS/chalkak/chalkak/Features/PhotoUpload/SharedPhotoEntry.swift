import Foundation
import Observation

/// 공유 확장이 앱을 연 요청을 화면이 준비될 때까지 알린다.
/// 앱이 공유로 새로 실행되면 화면이 뜨기 전에 주소가 먼저 전달될 수 있다.
@Observable
final class SharedPhotoRouter {
    static let shared = SharedPhotoRouter()

    private(set) var requestCount = 0

    func receive() {
        requestCount += 1
    }
}

enum SharedPhotoEntryResult: Equatable {
    case openUpload(topicDate: Date, photo: Data)
    case showHome(message: String)
    case showLogin(message: String)
    case reauthenticate
    case none

    var message: String? {
        switch self {
        case let .showHome(message), let .showLogin(message):
            message
        case .openUpload, .reauthenticate, .none:
            nil
        }
    }
}

/// 공유받은 사진으로 업로드에 들어갈지 정한다. + 버튼과 같은 진입 확인을 거친다.
struct SharedPhotoEntry {
    static let loginRequiredMessage = "게시물을 추가하려면 로그인이 필요해요"

    let store: SharedPhotoStore
    let isAuthenticated: () -> Bool
    let entryGate: PhotoUploadEntryGate

    /// `photo`로 업로드에 들어갈지 정한다. 확인하는 동안 새로 맡긴 사진은 건드리지 않는다.
    func handle(_ photo: SharedPhotoStore.Photo) async -> SharedPhotoEntryResult {
        // 로그인한 뒤 이어서 올리도록 사진은 남긴다.
        guard isAuthenticated() else { return .showLogin(message: Self.loginRequiredMessage) }

        let outcome = await entryGate.check()
        switch outcome {
        case let .allowed(topicDate):
            guard let data = store.take(photo) else { return .none }
            return .openUpload(topicDate: topicDate, photo: data)
        case .reauthenticationRequired:
            return .reauthenticate
        case .cancelled:
            return .none
        case .alreadyPosted, .noActiveTopic, .suspended, .failed:
            // 앱을 다시 열 때마다 같은 안내가 뜨지 않도록 사진을 버린다.
            store.remove(through: photo)
            return .showHome(message: outcome.message ?? "")
        }
    }
}
