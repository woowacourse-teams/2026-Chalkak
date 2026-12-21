import UIKit
import UniformTypeIdentifiers

/// 다른 앱에서 공유한 첫 사진을 App Group에 맡기고 찰캌을 연다. 화면은 띄우지 않는다.
final class ShareViewController: UIViewController {
    private var hasStarted = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !hasStarted else { return }
        hasStarted = true
        Task { await shareFirstImage() }
    }

    private func shareFirstImage() async {
        guard let provider = firstImageProvider(),
              let data = await Self.loadImageData(from: provider),
              !data.isEmpty,
              (try? SharedPhotoStore.appGroup.save(data)) != nil else {
            cancel()
            return
        }
        openApp(SharedPhotoStore.openURL)
        extensionContext?.completeRequest(returningItems: nil)
    }

    private func firstImageProvider() -> NSItemProvider? {
        let items = extensionContext?.inputItems.compactMap { $0 as? NSExtensionItem } ?? []
        return items
            .flatMap { $0.attachments ?? [] }
            .first { $0.hasItemConformingToTypeIdentifier(UTType.image.identifier) }
    }

    nonisolated private static func loadImageData(from provider: NSItemProvider) async -> Data? {
        await withCheckedContinuation { continuation in
            _ = provider.loadDataRepresentation(for: .image) { data, _ in
                continuation.resume(returning: data)
            }
        }
    }

    private func cancel() {
        extensionContext?.cancelRequest(withError: CocoaError(.fileReadUnknown))
    }

    /// 공유 확장에는 앱을 여는 공개 API가 없어, responder chain에서 UIApplication을 찾아 연다.
    /// `UIApplication.open`은 확장에서 컴파일되지 않아 같은 메서드를 런타임에 부른다.
    private func openApp(_ url: URL) {
        let selector = NSSelectorFromString("openURL:options:completionHandler:")
        var responder: UIResponder? = self
        while let current = responder {
            if let application = current as? UIApplication, application.responds(to: selector) {
                typealias OpenURL = @convention(c) (
                    AnyObject, Selector, NSURL, NSDictionary, UnsafeRawPointer?
                ) -> Void
                let open = unsafeBitCast(application.method(for: selector), to: OpenURL.self)
                open(application, selector, url as NSURL, NSDictionary(), nil)
                return
            }
            responder = current.next
        }
    }
}
