import UIKit

/// 시스템 alert가 완전히 닫힐 때까지 기다린다.
/// alert가 닫히는 애니메이션 도중에 다음 alert를 띄우면 iOS가 표시를 무시하므로,
/// 고정 시간 대신 화면에서 alert가 사라지는 순간까지 프레임 단위로 확인한다.
@MainActor
enum SystemAlertDismissal {
    private static let pollInterval: Duration = .milliseconds(16)
    /// alert가 예상과 달리 남아 있어도 다음 동작이 막히지 않게 하는 상한.
    private static let timeout: Duration = .seconds(1)

    static func wait() async {
        let clock = ContinuousClock()
        let deadline = clock.now.advanced(by: timeout)
        while isAlertPresented, clock.now < deadline {
            do {
                try await Task.sleep(for: pollInterval)
            } catch {
                return
            }
        }
    }

    private static var isAlertPresented: Bool {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .contains { window in
                var presented = window.rootViewController?.presentedViewController
                while let viewController = presented {
                    if viewController is UIAlertController { return true }
                    presented = viewController.presentedViewController
                }
                return false
            }
    }
}
