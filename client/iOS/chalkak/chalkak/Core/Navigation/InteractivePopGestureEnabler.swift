import SwiftUI
import UIKit

struct InteractivePopGestureEnabler: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        InteractivePopGestureViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
        guard let viewController = uiViewController as? InteractivePopGestureViewController else {
            return
        }

        viewController.enableInteractivePopGesture()
    }

    static func dismantleUIViewController(
        _ uiViewController: UIViewController,
        coordinator: ()
    ) {
        (uiViewController as? InteractivePopGestureViewController)?
            .restoreInteractivePopGesture()
    }
}

private final class InteractivePopGestureViewController: UIViewController {
    private let interactivePopDelegate = InteractivePopGestureDelegate()
    private var edgePopGesture = InstalledPopGesture()
    // iOS 26부터 화면 어디서나 미는 pop. 가장자리 pop과 같은 방식으로 켜고 되돌린다.
    private var contentPopGesture = InstalledPopGesture()

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        enableInteractivePopGesture()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        restoreInteractivePopGesture()
    }

    func enableInteractivePopGesture() {
        DispatchQueue.main.async { [weak self] in
            guard
                let self,
                let navigationController = navigationController,
                navigationController.viewControllers.count > 1,
                let gestureRecognizer = navigationController.interactivePopGestureRecognizer
            else {
                return
            }

            self.interactivePopDelegate.navigationController = navigationController
            self.edgePopGesture.enable(gestureRecognizer, delegate: self.interactivePopDelegate)
            if #available(iOS 26.0, *),
               let contentGestureRecognizer = navigationController.interactiveContentPopGestureRecognizer {
                self.contentPopGesture.enable(contentGestureRecognizer, delegate: self.interactivePopDelegate)
            }
        }
    }

    func restoreInteractivePopGesture() {
        edgePopGesture.restore(ifDelegateIs: interactivePopDelegate)
        contentPopGesture.restore(ifDelegateIs: interactivePopDelegate)
        interactivePopDelegate.navigationController = nil
    }
}

/// delegate를 바꿔 끼운 pop 제스처와 원래 delegate·isEnabled를 기억해 두었다가 되돌린다.
private struct InstalledPopGesture {
    private weak var gestureRecognizer: UIGestureRecognizer?
    private var originalDelegate: UIGestureRecognizerDelegate?
    private var originalIsEnabled = false

    mutating func enable(_ gestureRecognizer: UIGestureRecognizer, delegate: UIGestureRecognizerDelegate) {
        guard self.gestureRecognizer !== gestureRecognizer else {
            gestureRecognizer.isEnabled = true
            return
        }

        originalDelegate = gestureRecognizer.delegate
        originalIsEnabled = gestureRecognizer.isEnabled
        self.gestureRecognizer = gestureRecognizer
        gestureRecognizer.delegate = delegate
        gestureRecognizer.isEnabled = true
    }

    mutating func restore(ifDelegateIs delegate: UIGestureRecognizerDelegate) {
        if let gestureRecognizer, gestureRecognizer.delegate === delegate {
            gestureRecognizer.delegate = originalDelegate
            gestureRecognizer.isEnabled = originalIsEnabled
        }

        gestureRecognizer = nil
        originalDelegate = nil
    }
}

private final class InteractivePopGestureDelegate: NSObject, UIGestureRecognizerDelegate {
    weak var navigationController: UINavigationController?

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let navigationController else { return false }

        return navigationController.viewControllers.count > 1
            && navigationController.transitionCoordinator == nil
    }
}
