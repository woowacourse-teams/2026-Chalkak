import Foundation
import Testing
import UIKit

@testable import chalkak

struct SharedPhotoStoreTests {
    @Test("확장이 저장한 공유 사진을 앱이 한 번 꺼낸다")
    func takesSavedPhotoOnce() throws {
        // Given 공유 폴더에 사진 데이터 [0xFF, 0xD8, 0x01]이 저장됨
        let directory = try Self.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try store.save(Data([0xFF, 0xD8, 0x01]))

        // When  앱이 공유 사진을 꺼낸다
        let first = store.latest.flatMap(store.take)
        let second = store.latest.flatMap(store.take)

        // Then  [0xFF, 0xD8, 0x01]을 받고, 다시 꺼내면 nil
        #expect(first == Data([0xFF, 0xD8, 0x01]))
        #expect(second == nil)
    }

    @Test("공유 사진이 없거나 비어 있으면 nil")
    func returnsNilWhenPhotoIsMissingOrEmpty() throws {
        // Given 공유 폴더가 비었음 / 0바이트 파일
        let emptyDirectory = try Self.makeDirectory()
        let zeroByteDirectory = try Self.makeDirectory()
        defer {
            try? FileManager.default.removeItem(at: emptyDirectory)
            try? FileManager.default.removeItem(at: zeroByteDirectory)
        }
        let emptyStore = SharedPhotoStore(directory: emptyDirectory)
        let zeroByteStore = SharedPhotoStore(directory: zeroByteDirectory)
        try zeroByteStore.save(Data())

        // When  앱이 공유 사진을 꺼낸다
        let fromEmpty = emptyStore.latest.flatMap(emptyStore.take)
        let fromZeroByte = zeroByteStore.latest.flatMap(zeroByteStore.take)

        // Then  둘 다 nil
        #expect(fromEmpty == nil)
        #expect(fromZeroByte == nil)
    }

    @Test("꺼내는 사진 뒤에 맡긴 사진은 남긴다")
    func keepsPhotoSavedAfterTakenOne() throws {
        // Given 사진 A [0x0A]를 맡기고 앱이 A를 가리킨 뒤, 확장이 사진 B [0x0B]를 맡김
        let directory = try Self.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try store.save(Data([0x0A]))
        let photoA = try #require(store.latest)
        try store.save(Data([0x0B]))

        // When  앱이 A를 꺼낸다
        let taken = store.take(photoA)

        // Then  [0x0A]를 받고, 남은 최근 사진은 [0x0B]
        #expect(taken == Data([0x0A]))
        #expect(store.latest.flatMap(store.take) == Data([0x0B]))
    }

    @Test("고른 뒤 맡긴 사진은 이름 순서가 앞서도 남긴다")
    func keepsPhotoSavedAfterSelectionEvenIfOrderedEarlier() throws {
        // Given 사진 A(이름 shared-photo-9…)를 앱이 고른 뒤, 기기 시간이 뒤로 가서 이름이 앞서는 사진 B(shared-photo-0…) [0x0B]가 맡겨짐
        let directory = try Self.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try Data([0x0A]).write(to: directory.appendingPathComponent("shared-photo-99999999999999999999-a"))
        let photoA = try #require(store.latest)
        try Data([0x0B]).write(to: directory.appendingPathComponent("shared-photo-00000000000000000001-b"))

        // When  앱이 A를 꺼낸다
        let taken = store.take(photoA)

        // Then  [0x0A]를 받고, B [0x0B]는 남는다
        #expect(taken == Data([0x0A]))
        #expect(store.latest.flatMap(store.take) == Data([0x0B]))
    }

    @Test("공유 열기 URL만 공유 진입으로 본다")
    func recognizesOnlyShareURL() {
        // Given chalkak://share-photo / kakao1234://oauth / https://chalkak.app
        let share = URL(string: "chalkak://share-photo")!
        let kakao = URL(string: "kakao1234://oauth")!
        let web = URL(string: "https://chalkak.app")!

        // When  URL을 해석한다
        // Then  true / false / false
        #expect(SharedPhotoStore.isShareURL(share))
        #expect(!SharedPhotoStore.isShareURL(kakao))
        #expect(!SharedPhotoStore.isShareURL(web))
    }

    static func makeDirectory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("SharedPhotoStoreTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory
    }
}

@MainActor
@Suite(.serialized)
struct SharedPhotoEntryTests {
    @Test("공유 사진이 있고 아직 올리지 않았으면 업로드 열기 결과가 된다")
    func opensUploadWhenNotPosted() async throws {
        // Given 로그인 상태, 진입 확인 결과 allowed(2026-12-18), 공유 사진 [0xFF, 0xD8, 0x01]
        let directory = try SharedPhotoStoreTests.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try store.save(Data([0xFF, 0xD8, 0x01]))
        let topicDate = Self.date(2026, 12, 18)
        let entry = SharedPhotoEntry(
            store: store,
            isAuthenticated: { true },
            entryGate: Self.gate(status: PhotoUploadTodayPostStatus(
                topicDate: topicDate, isPosted: false, postID: nil, moderationStatus: nil
            ))
        )

        // When  공유 진입을 처리한다
        let result = await entry.handle(try #require(store.latest))

        // Then  결과가 업로드 열기(topicDate 2026-12-18, 사진 [0xFF, 0xD8, 0x01]), 메시지 없음
        #expect(result == .openUpload(topicDate: topicDate, photo: Data([0xFF, 0xD8, 0x01])))
        #expect(result.message == nil)
    }

    @Test("이미 올렸으면 토스트와 홈 이동 결과가 된다")
    func showsHomeWhenAlreadyPosted() async throws {
        // Given 로그인 상태, 진입 확인 결과 alreadyPosted
        let directory = try SharedPhotoStoreTests.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try store.save(Data([0xFF, 0xD8, 0x01]))
        let entry = SharedPhotoEntry(
            store: store,
            isAuthenticated: { true },
            entryGate: Self.gate(status: PhotoUploadTodayPostStatus(
                topicDate: Self.date(2026, 12, 18), isPosted: true, postID: "post-id", moderationStatus: nil
            ))
        )

        // When  공유 진입을 처리한다
        let result = await entry.handle(try #require(store.latest))

        // Then  메시지 "이미 이 주제에 게시물을 작성했어요.", 결과 홈 이동
        #expect(result == .showHome(message: "이미 이 주제에 게시물을 작성했어요."))
    }

    @Test("주제 없음·정지·확인 실패면 해당 토스트와 홈 이동 결과가 된다")
    func showsHomeWhenEntryIsBlocked() async throws {
        // Given 진입 확인 결과 noActiveTopic / suspended / failed
        let cases: [(PhotoUploadAPIError, String)] = [
            (.http(statusCode: 404, message: nil), "지금 참여할 수 있는 주제가 없어요."),
            (.http(statusCode: 403, message: nil), "이용이 정지되어 게시물을 작성할 수 없어요."),
            (.network, "게시물 작성 여부를 확인하지 못했어요. 다시 시도해 주세요."),
        ]
        for (error, message) in cases {
            let directory = try SharedPhotoStoreTests.makeDirectory()
            defer { try? FileManager.default.removeItem(at: directory) }
            let store = SharedPhotoStore(directory: directory)
            try store.save(Data([0xFF, 0xD8, 0x01]))
            let entry = SharedPhotoEntry(
                store: store,
                isAuthenticated: { true },
                entryGate: PhotoUploadEntryGate { throw error }
            )

            // When  공유 진입을 처리한다
            let result = await entry.handle(try #require(store.latest))

            // Then  각각 기존 문구와 결과 홈 이동
            #expect(result == .showHome(message: message))
        }
    }

    @Test("확인하는 동안 새로 공유한 사진은 지우지 않는다")
    func keepsPhotoSharedDuringCheck() async throws {
        // Given 로그인 상태, 사진 A [0x0A]로 확인 시작, 확인 중 확장이 사진 B [0x0B]를 맡기고 확인은 network 실패
        let directory = try SharedPhotoStoreTests.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try store.save(Data([0x0A]))
        let photoA = try #require(store.latest)
        let entry = SharedPhotoEntry(
            store: store,
            isAuthenticated: { true },
            entryGate: PhotoUploadEntryGate {
                try store.save(Data([0x0B]))
                throw PhotoUploadAPIError.network
            }
        )

        // When  A로 공유 진입을 처리한다
        let result = await entry.handle(photoA)

        // Then  결과 홈 이동, A는 지워지고 남은 최근 사진은 [0x0B]
        #expect(result == .showHome(message: "게시물 작성 여부를 확인하지 못했어요. 다시 시도해 주세요."))
        #expect(store.latest != photoA)
        #expect(store.latest.flatMap(store.take) == Data([0x0B]))
    }

    @Test("로그인하지 않았으면 로그인 필요 토스트와 로그인 이동, 공유 사진은 남긴다")
    func asksLoginAndKeepsPhotoWhenSignedOut() async throws {
        // Given 로그인 세션 없음, 대기 중인 공유 사진 [0xFF, 0xD8, 0x01]
        let directory = try SharedPhotoStoreTests.makeDirectory()
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = SharedPhotoStore(directory: directory)
        try store.save(Data([0xFF, 0xD8, 0x01]))
        let entry = SharedPhotoEntry(
            store: store,
            isAuthenticated: { false },
            entryGate: Self.gate(status: PhotoUploadTodayPostStatus(
                topicDate: Self.date(2026, 12, 18), isPosted: false, postID: nil, moderationStatus: nil
            ))
        )

        // When  공유 진입을 처리한다
        let result = await entry.handle(try #require(store.latest))

        // Then  메시지 "게시물을 추가하려면 로그인이 필요해요", 결과 로그인 이동, 대기 중인 사진 그대로
        #expect(result == .showLogin(message: "게시물을 추가하려면 로그인이 필요해요"))
        #expect(store.latest.flatMap(store.take) == Data([0xFF, 0xD8, 0x01]))
    }

    private static func gate(status: PhotoUploadTodayPostStatus) -> PhotoUploadEntryGate {
        PhotoUploadEntryGate { status }
    }

    private static func date(_ year: Int, _ month: Int, _ day: Int) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = PhotoUploadDate.timeZone
        return calendar.date(from: DateComponents(year: year, month: month, day: day))!
    }
}

extension PhotoUploadViewModelTests {
    @Test("공유 사진으로 업로드 화면을 열면 편집 요청이 생긴다")
    func sharedPhotoStartsEditing() async throws {
        // Given 업로드 ViewModel, 편집용 이미지 준비 성공
        let image = UIGraphicsImageRenderer(size: CGSize(width: 1, height: 1)).image { context in
            UIColor.black.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 1, height: 1))
        }
        let viewModel = PhotoUploadViewModel(
            topicDate: PhotoUploadDate.today(),
            prepareEditImage: { _ in image }
        )

        // When  공유 사진 데이터로 시작한다
        viewModel.beginEditing(sourceData: Data([0xFF, 0xD8, 0x01]))

        // Then  viewState.editRequest가 nil이 아님
        try await waitUntil { viewModel.viewState.editRequest != nil }
        #expect(viewModel.viewState.editRequest != nil)
    }

    @Test("편집 화면이 열려 있을 때 공유 사진으로 시작하면 새 편집 요청으로 바뀌고 적은 제목은 남는다")
    func sharedPhotoReplacesOpenEditRequest() async throws {
        // Given 제목 "겨울"을 적고 사진 A로 편집 화면이 열린 업로드 ViewModel
        let image = UIGraphicsImageRenderer(size: CGSize(width: 1, height: 1)).image { context in
            UIColor.black.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 1, height: 1))
        }
        let viewModel = PhotoUploadViewModel(
            topicDate: PhotoUploadDate.today(),
            prepareEditImage: { _ in image }
        )
        viewModel.handle(.captionChanged("겨울"))
        viewModel.beginEditing(sourceData: Data([0x0A]))
        try await waitUntil { viewModel.viewState.editRequest != nil }
        let first = try #require(viewModel.viewState.editRequest?.id)

        // When  공유 사진 B 데이터로 시작한다
        viewModel.beginEditing(sourceData: Data([0x0B]))

        // Then  editRequest가 다른 요청으로 바뀌고, 제목은 "겨울" 그대로
        try await waitUntil { viewModel.viewState.editRequest?.id != first }
        #expect(viewModel.viewState.editRequest != nil)
        #expect(viewModel.viewState.caption == "겨울")
    }
}
