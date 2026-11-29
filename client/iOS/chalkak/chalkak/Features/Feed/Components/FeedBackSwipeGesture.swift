import SwiftUI
import UIKit

/// 화면 어디서나 오른쪽으로 미는 백 스와이프. DragGesture와 달리 시작하면 아래 버튼의 터치를 취소하고,
/// 끄는 동안 다른 손가락으로 무엇을 눌러도 끊기지 않는다.
struct FeedBackSwipeGesture: UIGestureRecognizerRepresentable {
    let canBegin: () -> Bool
    let onChanged: (CGSize) -> Void
    let onEnded: (_ translation: CGSize, _ velocity: CGSize) -> Void
    let onCancelled: () -> Void

    /// 오른쪽으로 미는 스와이프만 백 스와이프로 시작한다. 위아래나 왼쪽으로 밀면 스크롤에 넘긴다.
    static func shouldBegin(velocity: CGPoint, canBegin: Bool) -> Bool {
        velocity.x > abs(velocity.y) && canBegin
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator {
        Coordinator()
    }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let recognizer = UIPanGestureRecognizer()
        recognizer.maximumNumberOfTouches = 1
        recognizer.delegate = context.coordinator
        return recognizer
    }

    func updateUIGestureRecognizer(_ recognizer: UIPanGestureRecognizer, context: Context) {
        context.coordinator.canBegin = canBegin
    }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        // 화면이 손을 따라 움직이므로 창 기준으로 잰다.
        let translation = recognizer.translation(in: nil)
        let velocity = recognizer.velocity(in: nil)
        switch recognizer.state {
        case .began, .changed:
            onChanged(CGSize(width: translation.x, height: translation.y))
        case .ended:
            onEnded(
                CGSize(width: translation.x, height: translation.y),
                CGSize(width: velocity.x, height: velocity.y)
            )
        case .cancelled, .failed:
            onCancelled()
        default:
            break
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var canBegin: () -> Bool = { false }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return false }
            return FeedBackSwipeGesture.shouldBegin(velocity: pan.velocity(in: nil), canBegin: canBegin())
        }

        // 스크롤보다 백 스와이프가 먼저 판단한다. 세로로 밀면 위에서 바로 실패해 스크롤로 넘어간다.
        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            otherGestureRecognizer.view is UIScrollView
        }
    }
}

