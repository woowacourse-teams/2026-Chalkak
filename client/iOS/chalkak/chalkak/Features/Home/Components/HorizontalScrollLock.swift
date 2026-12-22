import SwiftUI
import UIKit

/// 감싼 세로 `ScrollView`가 좌우로 끌리지 않게 가로 오프셋을 0으로 고정한다.
/// SwiftUI에는 한 축만 막는 API가 없어서 아래에 깔린 `UIScrollView`를 직접 다룬다.
struct HorizontalScrollLock: UIViewRepresentable {
    func makeUIView(context: Context) -> LockView { LockView() }
    func updateUIView(_ uiView: LockView, context: Context) {}

    final class LockView: UIView {
        private var observation: NSKeyValueObservation?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            observation = nil
            guard window != nil, let scrollView = enclosingScrollView else { return }
            scrollView.alwaysBounceHorizontal = false
            observation = scrollView.observe(\.contentOffset, options: .new) { scrollView, _ in
                MainActor.assumeIsolated {
                    guard scrollView.contentOffset.x != 0 else { return }
                    scrollView.contentOffset.x = 0
                }
            }
        }

        private var enclosingScrollView: UIScrollView? {
            sequence(first: superview, next: { $0?.superview })
                .lazy
                .compactMap { $0 as? UIScrollView }
                .first
        }
    }
}
