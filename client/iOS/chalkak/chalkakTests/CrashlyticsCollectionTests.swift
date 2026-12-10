import Foundation
import Testing

struct CrashlyticsCollectionTests {
    @Test("Debug 빌드는 크래시를 수집하지 않는다")
    func debugBuildDisablesCrashCollection() {
        // Given Debug 설정으로 빌드한 앱 (단위 테스트 호스트 앱)
        // When  Info.plist의 FirebaseCrashlyticsCollectionEnabled 값을 읽는다
        // Then  값이 NO
        let value = Bundle.main.object(forInfoDictionaryKey: "FirebaseCrashlyticsCollectionEnabled") as? String
        #expect(value == "NO")
    }
}
