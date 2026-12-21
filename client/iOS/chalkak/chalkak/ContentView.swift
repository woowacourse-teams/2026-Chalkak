//
//  ContentView.swift
//  chalkak
//
//  Created by 정찬 on 8/9/26.
//

import SwiftUI
import UIKit
import UserNotifications

struct ContentView: View {
    @Environment(\.chalkakTheme) private var theme
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase

    @State private var route: AppRoute = Self.initialRoute
    @State private var selectedTab: ChalkakBottomBarItem = .home
    @State private var isBottomBarCompact = false
    @State private var selectedFeed: FeedTarget?
    // 피드에서 사인을 눌러 연 작가 사진 목록과, 그 목록에서 연 피드. 피드 overlay 위에 차례로 쌓인다.
    @State private var selectedAuthorPosts: AuthorPostsViewModel?
    @State private var selectedAuthorFeed: FeedTarget?
    // 작가 사진 목록 카드에서 마지막으로 바꾼 좋아요. 목록을 연 피드가 같은 게시물이면 맞춘다.
    @State private var authorPostsLikeUpdate: FeedLikeUpdate?
    @State private var selectedIssueURL: URL?
    @State private var onboardingAnalyticsScreen = AnalyticsScreen(name: "terms", screenClass: "Terms")
    @State private var signatureAnalyticsScreen: AnalyticsScreen?
    @AppStorage("record.photoStackStyle") private var recordStackStyle: RecordPhotoStackStyle = .pillars
    @State private var notificationPath: [NotificationRoute] = []
    @State private var feedbackPushNavigation = FeedbackPushNavigation()
    @State private var feedNativePresentationIDs: Set<UUID> = []
    @State private var notificationNavigationID: String?
    @State private var notificationNavigationTask: Task<Void, Never>?
    @State private var notificationInboxViewModel = Self.makeNotificationInboxViewModel()
    @State private var feedZoomRegistry = FeedZoomRegistry()
    @State private var homeViewModel = Self.makeHomeViewModel()
    @State private var displayViewModel = Self.makeDisplayViewModel()
    @State private var settingsViewModel = Self.makeSettingsViewModel()
    @State private var notificationSettingsViewModel = Self.makeNotificationSettingsViewModel()
    @State private var recordViewModel = Self.makeRecordViewModel()
    // 필터 탭 상태. 즐겨찾기는 앱 안에서만 유지된다(저장 API 없음).
    @State private var filterViewModel = FilterViewModel()
    @State private var authRepository = APIAuthRepository(
        baseURL: AppConfiguration().apiBaseURL
    )
    @State private var selectedLegalDocument: LegalDocument?
    @State private var photoUploadViewModel: PhotoUploadViewModel?
    @State private var isPhotoUploadPresented = false
    @State private var feedbackViewModel: FeedbackViewModel?
    // 고객센터 목록. 답변 푸시로 상세만 열려도 삭제·목록 갱신을 같은 인스턴스로 한다.
    @State private var feedbackListViewModel = Self.makeFeedbackListViewModel()
    @State private var isFeedbackPresented = false
    @State private var photoUploadEntryTask: Task<Void, Never>?
    @State private var photoUploadEntryTaskID: UUID?
    @State private var successSubmission: PhotoUploadSubmission?
    @State private var photoUploadReturnTab: ChalkakBottomBarItem = .home
    @State private var sharedPhotoEntryTask: Task<Void, Never>?
    /// 공유 진입으로 연 업로드 화면이 뜬 뒤 편집을 시작할 사진.
    @State private var pendingSharedPhotoData: Data?
    /// 공유 확장이 연 요청을 아직 처리하지 않았다. 다른 화면 때문에 미뤄도 둘러보기 중 로그인 안내를 잃지 않는다.
    @State private var hasUnhandledShareRequest = false
    @State private var message: String?
    @State private var messageDismissTask: Task<Void, Never>?
    @State private var appVersionGate = AppVersionGateViewModel()
    @AppStorage("notifications.permissionSettingsGuidanceShown")
    private var hasShownNotificationPermissionPrompt = false
    @State private var isNotificationSettingsGuidancePresented = false
    @State private var hasHandledNotificationPermissionAtHomeEntry = false
    private let analyticsTracker: any AnalyticsTracking
    private let pushTapRouter: PushTapRouter
    private let pushDeviceRegistrar: PushDeviceRegistrar
    private let sharedPhotoRouter: SharedPhotoRouter

    init(
        analyticsTracker: any AnalyticsTracking = FirebaseAnalyticsTracker(),
        pushTapRouter: PushTapRouter = .shared,
        pushDeviceRegistrar: PushDeviceRegistrar = .shared,
        sharedPhotoRouter: SharedPhotoRouter = .shared
    ) {
        self.analyticsTracker = analyticsTracker
        self.pushTapRouter = pushTapRouter
        self.pushDeviceRegistrar = pushDeviceRegistrar
        self.sharedPhotoRouter = sharedPhotoRouter
    }

    var body: some View {
        Group {
            switch route {
            case .login:
                LoginView(
                    authRepository: authRepository,
                    onAuthenticated: showMainAfterAuthentication,
                    onGuestAccessGranted: showMain,
                    onSignUpRequired: showOnboarding
                )
            case .onboarding:
                OnboardingRoute(
                    authRepository: authRepository,
                    onFinish: showMainAfterAuthentication,
                    onReauthenticationRequired: showLogin,
                    onServiceTermsView: showServiceTerms,
                    onPrivacyPolicyView: showPrivacyPolicy,
                    onScreenChange: { onboardingAnalyticsScreen = $0 }
                )
            case .main:
                NavigationStack(path: $notificationPath) {
                    mainTab
                        .navigationDestination(item: $selectedIssueURL) { url in
                            IssueWebScreen(url: url, onBack: { selectedIssueURL = nil })
                                .background(InteractivePopGestureEnabler())
                        }
                        .navigationDestination(for: NotificationRoute.self) { destination in
                            switch destination {
                            case .inbox:
                                NotificationScreen(
                                    viewModel: notificationInboxViewModel,
                                    onBackClick: { closeNotificationDestination(destination) },
                                    onSelect: openInboxNotification
                                )
                                .toolbar(.hidden, for: .navigationBar)
                                .background(InteractivePopGestureEnabler())
                            case .appSettings:
                                SettingsScreen(
                                    viewModel: settingsViewModel,
                                    onBackClick: { closeNotificationDestination(destination) },
                                    onLogin: showLogin,
                                    onPrivacyPolicy: { selectedLegalDocument = .privacyPolicy },
                                    onTerms: { selectedLegalDocument = .termsOfService },
                                    onOpenFeedback: openCustomerSupport,
                                    // 설정 위에 쌓아 뒤로 가면 설정으로 돌아오게 한다.
                                    onOpenNotificationSettings: {
                                        withAnimation { notificationPath.append(.settings) }
                                    },
                                    onSignedOut: showLogin,
                                    onSignatureScreenChange: { signatureAnalyticsScreen = $0 }
                                )
                                .toolbar(.hidden, for: .navigationBar)
                                .background(InteractivePopGestureEnabler())
                            case .settings:
                                NotificationSettingsScreen(
                                    viewModel: notificationSettingsViewModel,
                                    onBackClick: { closeNotificationDestination(destination) }
                                )
                                .toolbar(.hidden, for: .navigationBar)
                                .background(InteractivePopGestureEnabler())
                            case let .approved(postID), let .aiReview(postID), let .likeMilestone(postID):
                                FeedScreen(
                                    viewModel: makeFeedViewModel(FeedTarget(
                                        postID: postID,
                                        isOwnedByCurrentUser: true
                                    )),
                                    usesPhotoTransition: false,
                                    opensAIReviewOnEntry: destination == .aiReview(postID),
                                    onBack: { closeNotificationDestination(destination) },
                                    onDeleted: { postID in
                                        closeNotificationDestination(destination)
                                        handleDeletedPost(postID)
                                    },
                                    onOpenAuthorPosts: openAuthorPosts,
                                    externalLikeUpdate: authorPostsLikeUpdate,
                                    isPresentationActive: notificationPath.last == destination && !feedbackPushNavigation.hidesPreviousOverlays,
                                    onNativePresentationChange: handleFeedNativePresentationChange
                                )
                                .id(postID)
                                .background(InteractivePopGestureEnabler())
                            case .customerSupport:
                                FeedbackListScreen(
                                    viewModel: feedbackListViewModel,
                                    onBackClick: { closeNotificationDestination(destination) },
                                    onCompose: openFeedback,
                                    onSelect: { item in
                                        withAnimation { notificationPath.append(.feedbackDetail(item.id)) }
                                    }
                                )
                                .toolbar(.hidden, for: .navigationBar)
                                .background(InteractivePopGestureEnabler())
                            case let .feedbackDetail(feedbackID):
                                FeedbackDetailScreen(
                                    viewModel: Self.makeFeedbackDetailViewModel(feedbackID: feedbackID),
                                    isDeleting: feedbackListViewModel.isDeleting(feedbackID),
                                    onBackClick: { closeNotificationDestination(destination) },
                                    onDelete: { deleteFeedback(feedbackID, from: destination) },
                                    onNotFound: {
                                        if let result = feedbackPushNavigation.missingDetail(path: notificationPath, feedbackID: feedbackID) {
                                            notificationPath = result.path
                                            showMessage(result.message)
                                        }
                                        Task { await feedbackListViewModel.refresh() }
                                    },
                                    returnsToListOnNotFound: feedbackPushNavigation.hidesPreviousOverlays
                                )
                                .id(feedbackID)
                                .toolbar(.hidden, for: .navigationBar)
                                .background(InteractivePopGestureEnabler())
                            case let .rejected(target), let .notice(target):
                                NotificationDetailScreen(
                                    viewModel: Self.makeNotificationDetailViewModel(target),
                                    onBackClick: { closeNotificationDestination(destination) },
                                    onNotFound: {
                                        Task { await notificationInboxViewModel.refresh() }
                                    }
                                )
                                .id(target.id)
                                .toolbar(.hidden, for: .navigationBar)
                                .background(InteractivePopGestureEnabler())
                            }
                        }
                }
                // 백 스와이프로 드러난 아래 화면이 눌리지 않게 Feed가 떠 있는 동안 터치를 막는다.
                .allowsHitTesting(selectedFeed == nil || feedbackPushNavigation.hidesPreviousOverlays)
                // 사진만 확대되며 열리도록 push 대신 탭 화면 위에 Feed를 덮어 띄운다.
                .overlay {
                    if let target = selectedFeed {
                        FeedScreen(
                            viewModel: makeFeedViewModel(target),
                            placeholder: target.placeholder,
                            zoomSource: target.zoomSource,
                            transitionSource: target.transitionSource,
                            onBack: { selectedFeed = nil },
                            onDeleted: handleDeletedPost,
                            onOpenAuthorPosts: openAuthorPosts,
                            externalLikeUpdate: authorPostsLikeUpdate,
                            isPresentationActive: !feedbackPushNavigation.hidesPreviousOverlays,
                            onNativePresentationChange: handleFeedNativePresentationChange
                        )
                        .id(target.id)
                        .transition(.identity)
                        .accessibilityAddTraits(.isModal)
                        .opacity(feedbackPushNavigation.hidesPreviousOverlays ? 0 : 1)
                        .allowsHitTesting(!feedbackPushNavigation.hidesPreviousOverlays)
                        .accessibilityHidden(feedbackPushNavigation.hidesPreviousOverlays)
                    }
                }
                // 피드 위에 작가 사진 목록을 새 층으로 띄운다. 닫으면 아래 피드가 그대로 남아 있다.
                .overlay {
                    if let authorPostsViewModel = selectedAuthorPosts {
                        // 오른쪽에서 밀려 들어오고 나가는 전환과 백 스와이프는 화면이 스스로 한다.
                        AuthorPostsScreen(
                            viewModel: authorPostsViewModel,
                            onBack: { selectedAuthorPosts = nil },
                            onSelectPost: { selectedAuthorFeed = $0 },
                            onLikeChange: { authorPostsLikeUpdate = $0 }
                        )
                        .id(ObjectIdentifier(authorPostsViewModel))
                        .transition(.identity)
                        .accessibilityAddTraits(.isModal)
                        .opacity(feedbackPushNavigation.hidesPreviousOverlays ? 0 : 1)
                        .allowsHitTesting(!feedbackPushNavigation.hidesPreviousOverlays)
                        .accessibilityHidden(feedbackPushNavigation.hidesPreviousOverlays)
                    }
                }
                // 목록에서 연 피드는 목록 위의 또 다른 층이다. 닫으면 목록이 스크롤 위치 그대로 보인다.
                .overlay {
                    if let target = selectedAuthorFeed {
                        FeedScreen(
                            viewModel: makeFeedViewModel(target),
                            placeholder: target.placeholder,
                            zoomSource: target.zoomSource,
                            transitionSource: target.transitionSource,
                            onBack: { selectedAuthorFeed = nil },
                            onDeleted: handleDeletedAuthorPost,
                            onOpenAuthorPosts: openAuthorPosts,
                            // 상세에서 확인·변경한 좋아요를 목록 카드와 목록을 연 피드에 맞춘다.
                            onLikeChange: { update in
                                selectedAuthorPosts?.applyLike(update)
                                authorPostsLikeUpdate = update
                            },
                            // 카드 좋아요 응답이 상세를 연 뒤에 도착해도 이 상세에 맞춘다.
                            externalLikeUpdate: authorPostsLikeUpdate,
                            isPresentationActive: !feedbackPushNavigation.hidesPreviousOverlays,
                            onNativePresentationChange: handleFeedNativePresentationChange
                        )
                        .id(target.id)
                        .transition(.identity)
                        .accessibilityAddTraits(.isModal)
                        .opacity(feedbackPushNavigation.hidesPreviousOverlays ? 0 : 1)
                        .allowsHitTesting(!feedbackPushNavigation.hidesPreviousOverlays)
                        .accessibilityHidden(feedbackPushNavigation.hidesPreviousOverlays)
                    }
                }
                .overlay(alignment: .bottom) {
                    if selectedFeed != nil && !feedbackPushNavigation.hidesPreviousOverlays {
                        bottomBar
                            .opacity(feedZoomRegistry.sourceBarOpacity)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
                .environment(\.feedZoomRegistry, feedZoomRegistry)
            case .photoUploadSuccess:
                if let successSubmission {
                    PhotoUploadSuccessScreen(
                        submission: successSubmission,
                        onConfirmClick: showHomeAfterPhotoUpload
                    )
                } else {
                    mainTab
                }
            }
        }
        .animation(.default, value: route)
        .fullScreenCover(isPresented: $isPhotoUploadPresented, onDismiss: {
            photoUploadViewModel = nil
            pendingSharedPhotoData = nil
        }) { [photoUploadViewModel] in
            if let photoUploadViewModel {
                NavigationStack {
                    PhotoUploadRoute(
                        viewModel: photoUploadViewModel,
                        onBack: showPhotoUploadOrigin,
                        onSubmitted: showPhotoUploadSuccess,
                        onReauthenticationRequired: showLogin
                    )
                }
                .chalkakToastHost()
                .interactiveDismissDisabled()
                .task {
                    // 업로드 화면이 뜬 뒤에 편집 화면을 띄워야 겹친 표시가 무시되지 않는다.
                    guard let data = pendingSharedPhotoData else { return }
                    pendingSharedPhotoData = nil
                    photoUploadViewModel.beginEditing(sourceData: data)
                }
            }
        }
        .fullScreenCover(isPresented: $isFeedbackPresented, onDismiss: {
            feedbackViewModel = nil
        }) { [feedbackViewModel] in
            if let feedbackViewModel {
                NavigationStack {
                    FeedbackScreen(
                        viewModel: feedbackViewModel,
                        onDismiss: closeFeedback,
                        onSubmitted: handleFeedbackSubmitted,
                        onReauthenticationRequired: showLogin
                    )
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) {
                            ChalkakCloseButton(action: closeFeedback)
                                .disabled(feedbackViewModel.viewState.isSubmitting)
                                .accessibilityLabel("닫기")
                                .accessibilityIdentifier("feedback.close")
                        }
                        .chalkakNavigationBackground()
                    }
                }
                .chalkakToastHost()
                .interactiveDismissDisabled(feedbackViewModel.viewState.isSubmitting)
            }
        }
        .sheet(item: $selectedLegalDocument) { document in
            LegalDocumentSheet(document: document)
                .presentationDetents([.large])
                .presentationDragIndicator(.hidden)
        }
        .onReceive(NotificationCenter.default.publisher(for: .authSessionDidRequireReauthentication)) { _ in
            showLogin()
        }
        .onChange(of: pushTapRouter.pendingTap, initial: true) { _, _ in
            handlePendingPushTap()
        }
        .onChange(of: canOpenPushDestination) { _, _ in
            handlePendingPushTap()
            handlePendingSharedPhoto()
        }
        .onChange(of: photoUploadViewModel?.viewState.isSubmitting) { _, isSubmitting in
            // 제출 중에 공유한 사진은 제출이 실패해 업로드 화면에 남으면 이어서 넣는다.
            if isSubmitting == false { handlePendingSharedPhoto() }
        }
        .onChange(of: sharedPhotoRouter.requestCount, initial: true) { _, count in
            if count > 0 { hasUnhandledShareRequest = true }
            handlePendingSharedPhoto()
        }
        .onChange(of: notificationPath) { _, path in
            feedbackPushNavigation.pathChanged(path)
        }
        .onChange(of: selectedFeed) { previousFeed, currentFeed in
            guard previousFeed != nil, currentFeed == nil else { return }
            Task {
                await displayViewModel.revalidate()
                await homeViewModel.resume()
            }
        }
        .chalkakToast(message)
        .environment(\.chalkakShowToast, showMessage)
        .alert(
            "업데이트가 필요해요",
            isPresented: Binding(
                get: { appVersionGate.requiredUpdateStoreURL != nil },
                set: { _ in }
            )
        ) {
            if let storeURL = appVersionGate.requiredUpdateStoreURL {
                Button("업데이트") { openURL(storeURL) }
            }
        } message: {
            Text("최신 버전으로 업데이트하면 찰칵을 계속 이용할 수 있어요.")
        }
        .onAppear {
            trackCurrentScreen()
        }
        .onChange(of: currentAnalyticsScreen) { _, _ in
            trackCurrentScreen()
        }
        .onChange(of: selectedTab) { _, _ in
            guard isBottomBarCompact else { return }
            withAnimation(.smooth(duration: 0.75)) {
                isBottomBarCompact = false
            }
        }
        .task {
            await appVersionGate.checkForUpdate()
        }
        .task(id: route) {
            await handleNotificationPermissionAtHomeEntry()
            await migrateLikePushIfNeeded()
        }
        .task(id: NotificationUnreadRefreshID(
            modelID: ObjectIdentifier(notificationInboxViewModel), isHome: route == .main
        )) {
            guard route == .main, KeychainSessionStore.hasAuthenticatedSession() else { return }
            await notificationInboxViewModel.refreshUnread()
        }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active else { return }
            handlePendingSharedPhoto()
            Task {
                await appVersionGate.checkForUpdate()
                guard route == .main, KeychainSessionStore.hasAuthenticatedSession() else { return }
                await notificationInboxViewModel.refreshUnread()
                if isNotificationInboxPresented { await notificationInboxViewModel.refresh() }
            }
            if route == .main, selectedTab == .home {
#if DEBUG
                if ProcessInfo.processInfo.arguments.contains("-test-home-hero-state") || ProcessInfo.processInfo.arguments.contains("-test-home-banner-state") { return }
#endif
                Task { await homeViewModel.resume() }
            }
        }
    }

    private var isNotificationInboxPresented: Bool {
        get { notificationPath.contains(.inbox) }
        nonmutating set {
            withAnimation {
                notificationPath = newValue ? [.inbox] : []
            }
        }
    }

    @MainActor
    private func migrateLikePushIfNeeded() async {
        guard route == .main, let userID = KeychainSessionStore.userID() else { return }
        let client = NotificationSettingsAPIClient(
            baseURL: AppConfiguration().apiBaseURL,
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
        await LikePushMigration.run(
            userID: userID,
            load: { try await client.fetch() },
            save: { try await client.update(likePushEnabled: $0) }
        )
    }

    private func handleNotificationPermissionAtHomeEntry() async {
        guard route == .main,
              KeychainSessionStore.hasAuthenticatedSession(),
              !hasHandledNotificationPermissionAtHomeEntry else { return }

        hasHandledNotificationPermissionAtHomeEntry = true
        guard !hasShownNotificationPermissionPrompt else { return }

        let model = notificationSettingsViewModel
        let center = UNUserNotificationCenter.current()
        let status = await center.notificationSettings().authorizationStatus
        guard model === notificationSettingsViewModel,
              route == .main,
              KeychainSessionStore.hasAuthenticatedSession() else { return }

        switch NotificationPermissionPromptAction.resolve(
            status: status,
            hasShownPrompt: hasShownNotificationPermissionPrompt
        ) {
        case .requestSystemPermission:
            do {
                let granted = try await center.requestAuthorization(options: [.alert, .badge, .sound])
                hasShownNotificationPermissionPrompt = true
                guard model === notificationSettingsViewModel,
                      route == .main,
                      KeychainSessionStore.hasAuthenticatedSession() else { return }
                await applyInitialNotificationChoice(enabled: granted)
            } catch {
                showMessage("알림 권한을 요청하지 못했어요. 기기 설정에서 확인해 주세요.")
            }
        case .showAppPrompt:
            hasShownNotificationPermissionPrompt = true
            isNotificationSettingsGuidancePresented = true
        case .none:
            break
        }
    }

    @MainActor
    private func applyInitialNotificationChoice(enabled: Bool) async {
        let model = notificationSettingsViewModel
        let saved = await model.setAllPushEnabled(enabled)
        guard model === notificationSettingsViewModel,
              route == .main,
              KeychainSessionStore.hasAuthenticatedSession() else { return }

        guard saved else {
            showMessage("알림 설정을 저장하지 못했어요. 앱 설정에서 다시 시도해 주세요.")
            return
        }
        guard enabled else { return }

        let center = UNUserNotificationCenter.current()
        let status = await center.notificationSettings().authorizationStatus
        guard model === notificationSettingsViewModel,
              route == .main,
              KeychainSessionStore.hasAuthenticatedSession() else { return }
        switch status {
        case .notDetermined:
            do {
                _ = try await center.requestAuthorization(options: [.alert, .badge, .sound])
            } catch {
                showMessage("알림 권한을 요청하지 못했어요. 기기 설정에서 확인해 주세요.")
            }
        case .denied:
            openNotificationSettings()
        case .authorized, .provisional, .ephemeral:
            break
        @unknown default:
            break
        }
    }

    private func openNotificationSettings() {
        guard let url = URL(string: UIApplication.openNotificationSettingsURLString) else { return }
        openURL(url)
    }

    private var mainTab: some View {
        ZStack {
            tabContent
        }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                bottomBar
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: {
                        feedZoomRegistry.bottomBarFrame = $0
                    }
                    // 전환 레이어의 바가 대신 그리되, 기존 inset과 카드 위치는 유지한다.
                    .opacity(feedZoomRegistry.activeSource == nil ? 1 : 0)
                    .animation(nil, value: feedZoomRegistry.activeSource)
            }
            .alert("알림을 켤까요?", isPresented: $isNotificationSettingsGuidancePresented) {
                Button("나중에", role: .cancel) {
                    Task { await applyInitialNotificationChoice(enabled: false) }
                }
                Button("알림 켜기") {
                    Task { await applyInitialNotificationChoice(enabled: true) }
                }
            } message: {
                Text("알림을 켜면 오늘의 주제와 게시물 승인·반려 소식을 받아볼 수 있어요.")
            }
    }

    private var bottomBar: some View {
        ChalkakBottomBar(
            selectedItem: selectedTab,
            isCompact: $isBottomBarCompact,
            onSelect: selectBottomBarItem,
            onAdd: { openPhotoUpload(from: selectedTab) }
        )
        .padding(
            .horizontal,
            bottomBarHorizontalPadding
        )
        .padding(.bottom, bottomBarBottomPadding)
        .background(bottomBarBackground)
        .animation(.smooth(duration: 0.75), value: isBottomBarCompact)
    }

    private var bottomBarHorizontalPadding: CGFloat {
        if ChalkakPlatformAppearance.usesLiquidGlass {
            (isBottomBarCompact ? theme.spacing.xxl : theme.spacing.lg) + theme.spacing.xs
        } else {
            0
        }
    }

    private var bottomBarBottomPadding: CGFloat {
        if ChalkakPlatformAppearance.usesLiquidGlass { theme.spacing.sm } else { 0 }
    }

    private var bottomBarBackground: Color {
        if ChalkakPlatformAppearance.usesLiquidGlass { .clear } else { theme.colors.surfaceElevated }
    }

    @ViewBuilder
    private var tabContent: some View {
        switch selectedTab {
        case .display:
            DisplayScreen(
                viewModel: displayViewModel,
                onOpenPhotoUpload: { openPhotoUpload(from: .display) },
                onSelectBottomBarItem: select,
                onSelectPhoto: { selectedFeed = $0 },
                bottomBarCompact: $isBottomBarCompact
            )
        case .settings:
            SettingsScreen(
                viewModel: settingsViewModel,
                showsBackButton: false,
                onLogin: showLogin,
                onPrivacyPolicy: { selectedLegalDocument = .privacyPolicy },
                onTerms: { selectedLegalDocument = .termsOfService },
                onOpenFeedback: openCustomerSupport,
                onOpenNotificationSettings: {
                    withAnimation { notificationPath.append(.settings) }
                },
                onSignedOut: showLogin,
                onSignatureScreenChange: { signatureAnalyticsScreen = $0 }
            )
        case .record:
            RecordScreen(
                viewModel: recordViewModel,
                onOpenPhotoUpload: { openPhotoUpload(from: .record) },
                onSelectBottomBarItem: select,
                onOpenDisplay: { openDisplay(at: $0) },
                onOpenFeed: { post, heightToWidthRatio in
                    selectedFeed = FeedTarget(
                        postID: post.postId,
                        isOwnedByCurrentUser: true,
                        zoomSource: .record(post.postId),
                        placeholder: FeedPhotoPlaceholder(
                            imageSource: post.thumbnailImageSource,
                            heightToWidthRatio: heightToWidthRatio
                        )
                    )
                },
                onNavigateToLogin: showLogin,
                bottomBarCompact: $isBottomBarCompact
            )
        default:
            HomeScreen(
                viewModel: homeViewModel,
                onOpenPhotoUpload: { openPhotoUpload(from: .home) },
                onLogin: showLogin,
                onOpenRecord: { select(.record) },
                onOpenRecordDate: openRecord(at:),
                onOpenDisplay: { date in openDisplay(at: date, sort: .popular) },
                onOpenFeed: openHomeFeed,
                onOpenHeroFeed: openHomeHeroFeed,
                onOpenNotifications: {
                    guard KeychainSessionStore.hasAuthenticatedSession() else {
                        showMessage("로그인 후 알림을 확인할 수 있어요")
                        return
                    }
                    analyticsTracker.trackHomeInteraction(.notification)
                    isNotificationInboxPresented = true
                },
                hasUnreadNotifications: notificationInboxViewModel.hasUnread,
                onIssueClick: { selectedIssueURL = $0 },
                onInteraction: trackHomeInteraction,
                bottomBarCompact: $isBottomBarCompact,
                isActive: selectedFeed == nil && notificationPath.isEmpty
                    && selectedIssueURL == nil && !isNotificationInboxPresented && !isFeedbackPresented
            )
            .task(id: ObjectIdentifier(homeViewModel)) {
#if DEBUG
                if ProcessInfo.processInfo.arguments.contains("-test-home-hero-state") || ProcessInfo.processInfo.arguments.contains("-test-home-banner-state") { return }
#endif
                await homeViewModel.resume()
            }
        }
    }

    private func openRecord(at date: Date) {
        guard KeychainSessionStore.hasAuthenticatedSession() else {
            showMessage("기록을 보려면 로그인이 필요해요")
            return
        }
        // 뷰모델을 새로 만들지 않고 날짜만 넘긴다. 새로 만들면 탭 전환 중 재사용된 기록 화면이 불러오지 않아 빈 달력에 멈춘다.
        Task { await recordViewModel.open(date: date) }
        select(.record)
    }

    private var canOpenHomeFeed: Bool {
#if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-test-home-preview") {
            return false
        }
#endif
        return KeychainSessionStore.hasAuthenticatedSession()
    }

    private func trackHomeInteraction(_ interaction: HomeInteraction) {
        // 비로그인 사용자의 랭킹 사진은 로그인 안내만 보여 주므로 이동으로 세지 않는다.
        if case .ranking(_, .photo) = interaction, !canOpenHomeFeed { return }
        analyticsTracker.trackHomeInteraction(interaction)
    }

    private func openHomeFeed(_ photo: DisplayPhoto, zoomSource: FeedZoomSource) {
        guard canOpenHomeFeed else {
            showMessage("상세를 보려면 로그인이 필요해요")
            return
        }
        selectedFeed = FeedTarget(
            postID: photo.id,
            isOwnedByCurrentUser: photo.isOwnedByCurrentUser,
            zoomSource: zoomSource,
            placeholder: FeedPhotoPlaceholder(
                imageSource: photo.thumbnailImageSource,
                signatureImageSource: nil
            )
        )
    }

    // 맨 위 카드는 로그인해야 사진 상태가 되지만, 홈 미리보기 실행에서는 랭킹 사진처럼 열지 않는다.
    private func openHomeHeroFeed(_ target: FeedTarget) {
        guard canOpenHomeFeed else {
            showMessage("상세를 보려면 로그인이 필요해요")
            return
        }
        selectedFeed = target
    }

    private func makeFeedViewModel(_ target: FeedTarget) -> FeedViewModel {
        let baseURL = Self.resolvedAPIBaseURL
        return FeedViewModel(
            target: target,
            apiClient: FeedAPIClient(
                configuration: FeedAPIConfiguration(baseURL: baseURL),
                accessTokenProvider: { KeychainSessionStore.accessToken() }
            ),
            aiReviewRepository: APIAIReviewRepository(
                client: AIReviewAPIClient(baseURL: baseURL)
            ),
            consentPreferenceStore: Self.makeInstagramConsentPreferenceStore()
        )
    }

    private func selectBottomBarItem(_ item: ChalkakBottomBarItem) {
        if selectedTab == .home, item == .home {
            homeViewModel.scrollToTop()
            Task { await homeViewModel.refresh() }
        } else {
            if selectedTab == .display, item == .display {
                displayViewModel.scrollToTop()
            }
            select(item)
        }
    }

    private func select(_ item: ChalkakBottomBarItem) {
        guard item == .home || item == .display || item == .record || item == .settings else { return }

        if item == .record, !KeychainSessionStore.hasAuthenticatedSession() {
            showMessage("기록을 보려면 로그인이 필요해요")
            return
        }

        analyticsTracker.trackBottomNavigationSelection(destination: item.rawValue)

        let shouldRevalidateDisplay = item == .display
            && displayViewModel.viewState.contentStatus != .loading
        let shouldRevalidateRecord = item == .record
            && recordViewModel.viewState.contentStatus != .loading

        selectedTab = item

        if shouldRevalidateDisplay {
            Task { await displayViewModel.revalidate() }
        } else if shouldRevalidateRecord {
            Task { await recordViewModel.revalidate() }
        }
    }

    private func openDisplay(at date: Date, sort: DisplaySort = .random) {
        displayViewModel = Self.makeDisplayViewModel(initialDate: date, initialSort: sort)
        selectedTab = .display
    }

    private func handleDeletedPost(_ postID: FeedPost.ID) {
        selectedFeed = nil
        showMessage("게시물이 삭제됐어요")
        removeDeletedPostFromTabs(postID)
    }

    /// 지운 게시물을 홈·기록 탭에서 뺀다. 피드에서 내 게시물을 지운 모든 경로(`handleDeletedPost`, `handleDeletedAuthorPost`)가 부른다.
    /// 홈 맨 위 카드에 지운 게시물이 남으면 홈이 다시 보일 때 그 AI 리뷰를 조회해 404 안내창이 뜬다(근거: 이슈 #1069).
    private func removeDeletedPostFromTabs(_ postID: FeedPost.ID) {
        recordViewModel.removeDeletedPost(postID)
        homeViewModel.removeDeletedPost(postID)
    }

    private func openAuthorPosts(_ target: AuthorPostsTarget) {
        // 작가 사진 목록은 로그인이 필요하다(POST-007). 비로그인 피드에서도 사인은 보이므로 안내만 띄운다.
        guard KeychainSessionStore.hasAuthenticatedSession() else {
            showMessage("다른 사진도 보려면 로그인이 필요해요")
            return
        }
        let viewModel = AuthorPostsViewModel(
            target: target,
            apiClient: AuthorPostsAPIClient(
                configuration: AuthorPostsAPIConfiguration(baseURL: Self.resolvedAPIBaseURL),
                accessTokenProvider: { KeychainSessionStore.accessToken() }
            ),
            likeClient: FeedAPIClient(
                configuration: FeedAPIConfiguration(baseURL: Self.resolvedAPIBaseURL),
                accessTokenProvider: { KeychainSessionStore.accessToken() }
            )
        )
        // 목록에서 연 피드의 사인은 같은 작가라 돌아가기로 처리된다. 여기 오는 건 피드에서 처음 여는 경우다.
        selectedAuthorFeed = nil
        // 이전 목록의 값이 남아 있으면 같은 값으로 바뀐 좋아요가 변경으로 감지되지 않는다.
        authorPostsLikeUpdate = nil
        selectedAuthorPosts = viewModel
    }

    // 목록에서 연 피드에서 내 사진을 지웠을 때. 목록에서 빼고, 목록을 연 피드도 같은 사진이면 함께 닫는다.
    private func handleDeletedAuthorPost(_ postID: FeedPost.ID) {
        selectedAuthorFeed = nil
        selectedAuthorPosts?.removePost(postID)
        if selectedFeed?.id == postID {
            selectedAuthorPosts = nil
            handleDeletedPost(postID)
            return
        }
        if let destination = notificationPath.last,
           destination == .approved(postID) || destination == .aiReview(postID)
               || destination == .likeMilestone(postID) {
            selectedAuthorPosts = nil
            closeNotificationDestination(destination)
        }
        showMessage("게시물이 삭제됐어요")
        removeDeletedPostFromTabs(postID)
    }

    private func showMain() {
        resetMainState()
        route = .main
    }

    private func showMainAfterAuthentication() {
        pushDeviceRegistrar.registerCurrentDevice()
        showMain()
    }

    // 작성 중인 화면을 닫지 않도록, 홈이 보이고 다른 전체 화면이 없을 때만 푸시의 화면으로 이동한다.
    // 업로드 화면은 다 내려가 onDismiss에서 ViewModel을 비운 뒤에 닫힌 것으로 본다.
    // 내려가는 동안 새 업로드를 열면 늦게 불린 onDismiss가 새 화면의 ViewModel까지 비운다.
    private var canOpenPushDestination: Bool {
        route == .main
            && !isPhotoUploadPresented
            && photoUploadViewModel == nil
            && !isFeedbackPresented
            && selectedLegalDocument == nil
            && feedNativePresentationIDs.isEmpty
    }

    private func handleFeedNativePresentationChange(_ id: UUID, _ isPresented: Bool) {
        if isPresented {
            feedNativePresentationIDs.insert(id)
        } else {
            feedNativePresentationIDs.remove(id)
        }
    }

    private func handlePendingPushTap() {
        guard pushTapRouter.pendingTap != nil else { return }
        // 로그아웃 상태의 클릭은 이동 정책이 정해지지 않아 화면을 바꾸지 않는다.
        guard KeychainSessionStore.hasAuthenticatedSession() else {
            _ = pushTapRouter.consume()
            return
        }
        guard let tap = pushTapRouter.consume(ifAllowed: canOpenPushDestination) else { return }

        if tap == .topic {
            notificationNavigationTask?.cancel()
            notificationNavigationTask = nil
            notificationNavigationID = nil
            openNotificationDestination(tap, fromInbox: false)
            return
        }
        guard let notificationID = tap.notificationID,
              notificationNavigationID != notificationID else { return }
        notificationNavigationID = notificationID
        let inbox = notificationInboxViewModel
        notificationNavigationTask?.cancel()
        notificationNavigationTask = Task {
            defer {
                if notificationNavigationID == notificationID { notificationNavigationID = nil }
            }
            // 문의·답변 삭제 시 알림도 지워지므로, 옛 답변 푸시는 읽음 404여도
            // 문의 상세 API로 현재 문의·답변을 확인한다. 근거: #964, NOTIFICATION-018
            let allowsMissingNotification: Bool
            if case .feedbackAnswered = tap {
                allowsMissingNotification = true
            } else {
                allowsMissingNotification = false
            }
            let canNavigate = await inbox.readForNavigation(
                notificationID, allowsMissingNotification: allowsMissingNotification
            )
            guard FeedbackPushNavigation.permitsNavigation(
                cancelled: Task.isCancelled, sameAccount: inbox === notificationInboxViewModel,
                authenticated: KeychainSessionStore.hasAuthenticatedSession(),
                mainRoute: route == .main, readAllowed: canNavigate
            ) else {
                if !Task.isCancelled, inbox === notificationInboxViewModel, route == .main,
                   KeychainSessionStore.hasAuthenticatedSession(), let message = inbox.message { showMessage(message) }
                return
            }
            // 읽음 요청 중 시트가 열렸다면 입력·표시를 닫지 않고, 닫힌 뒤 다시 처리한다.
            guard canOpenPushDestination else {
                pushTapRouter.restoreIfEmpty(tap)
                return
            }
            openNotificationDestination(tap, fromInbox: false)
            if let message = inbox.message { showMessage(message) }
        }
    }

    private func openInboxNotification(_ item: NotificationItem) {
        guard let tap = item.destination else {
            showMessage("이 알림은 아직 열 수 없어요")
            return
        }
        guard let notificationID = tap.notificationID,
              notificationNavigationID != notificationID else { return }
        notificationNavigationID = notificationID
        let inbox = notificationInboxViewModel
        notificationNavigationTask?.cancel()
        notificationNavigationTask = Task {
            defer {
                if notificationNavigationID == notificationID { notificationNavigationID = nil }
            }
            let canNavigate = await inbox.readForNavigation(item.id)
            guard !Task.isCancelled, inbox === notificationInboxViewModel, route == .main,
                  isNotificationInboxPresented, KeychainSessionStore.hasAuthenticatedSession() else { return }
            guard canNavigate else { return }
            openNotificationDestination(tap, fromInbox: true)
        }
    }

    private func closeNotificationDestination(_ destination: NotificationRoute) {
        guard notificationPath.last == destination else { return }
        withAnimation {
            notificationPath.removeLast()
        }
    }

    private func openNotificationDestination(_ tap: PushNotificationTap, fromInbox: Bool) {
        if case let .feedbackAnswered(feedbackID, _) = tap {
            if fromInbox {
                feedbackPushNavigation.reset()
                selectedFeed = nil
                selectedAuthorPosts = nil
                selectedAuthorFeed = nil
            }
            withAnimation {
                notificationPath = fromInbox
                    ? FeedbackPushNavigation.inboxPath(feedbackID: feedbackID)
                    : feedbackPushNavigation.open(feedbackID: feedbackID, path: notificationPath)
            }
            return
        }
        feedbackPushNavigation.reset()
        selectedFeed = nil
        selectedAuthorPosts = nil
        selectedAuthorFeed = nil
        withAnimation {
            notificationPath = FeedbackPushNavigation.destinationPath(for: tap, fromInbox: fromInbox)
            if tap == .topic {
                // 주제 푸시는 클릭한 날의 오늘 주제가 보이는 홈으로 이동한다.
                selectedTab = .home
                homeViewModel.scrollToTop()
                Task { await homeViewModel.refresh() }
            }
        }
    }

    private func showOnboarding() {
        onboardingAnalyticsScreen = AnalyticsScreen(name: "terms", screenClass: "Terms")
        route = .onboarding
    }

    private func openPhotoUpload(from tab: ChalkakBottomBarItem) {
        guard KeychainSessionStore.hasAuthenticatedSession() || Self.isPhotoUploadEntryUITest else {
            showMessage("게시물을 추가하려면 로그인이 필요해요")
            return
        }

        guard photoUploadEntryTask == nil else { return }

        let entryGate = Self.makePhotoUploadEntryGate()
        let taskID = UUID()
        photoUploadEntryTaskID = taskID
        photoUploadEntryTask = Task { @MainActor in
            let outcome = await entryGate.check()

            guard photoUploadEntryTaskID == taskID else { return }
            photoUploadEntryTask = nil
            photoUploadEntryTaskID = nil

            guard Task.isCancelled == false else { return }
            handlePhotoUploadEntry(outcome, from: tab)
            // 확인하는 동안 들어온 공유를 이어서 처리한다. 업로드 화면을 열었으면 닫힌 뒤에 처리된다.
            handlePendingSharedPhoto()
        }
    }

    /// 공유 확장이 맡긴 사진이 있으면 + 버튼과 같은 진입 확인을 거쳐 업로드를 연다.
    /// 업로드 화면이 열려 있으면 그 화면에 사진만 넣는다.
    /// 로그인·약관·업로드 완료 화면이나 다른 전체 화면이 떠 있으면 끝날 때까지 기다린다.
    /// 아직 처리하지 않은 공유 요청이 있을 때만 비로그인 상태를 안내한다.
    /// 앱 활성화·화면 전환으로 다시 확인할 때는 둘러보기 중인 사람을 로그인으로 보내지 않는다.
    private func handlePendingSharedPhoto() {
        guard sharedPhotoEntryTask == nil, photoUploadEntryTask == nil else { return }
        let store = SharedPhotoStore.appGroup
        guard let photo = store.latest else {
            hasUnhandledShareRequest = false
            return
        }

        switch route {
        case .onboarding, .photoUploadSuccess:
            return
        case .login:
            if hasUnhandledShareRequest {
                hasUnhandledShareRequest = false
                showMessage(SharedPhotoEntry.loginRequiredMessage)
            }
            return
        case .main:
            break
        }
        if isPhotoUploadPresented, let photoUploadViewModel {
            takeSharedPhoto(photo, from: store, into: photoUploadViewModel)
            return
        }
        guard canOpenPushDestination else { return }

        let isAuthenticated = KeychainSessionStore.hasAuthenticatedSession()
        guard isAuthenticated || hasUnhandledShareRequest else { return }
        hasUnhandledShareRequest = false

        let entry = SharedPhotoEntry(
            store: store,
            isAuthenticated: { isAuthenticated },
            entryGate: Self.makePhotoUploadEntryGate()
        )
        sharedPhotoEntryTask = Task { @MainActor in
            let result = await entry.handle(photo)
            guard !Task.isCancelled else {
                // 로그인 화면으로 바뀌어 취소됐으면 꺼낸 사진을 되돌려 로그인 뒤 이어서 연다.
                if case let .openUpload(_, data) = result { restoreSharedPhoto(data, in: store) }
                return
            }
            sharedPhotoEntryTask = nil
            applySharedPhotoEntry(result, store: store)
            // 확인하는 동안 새로 공유한 사진이 있으면 이어서 처리한다.
            if let latest = store.latest, latest != photo {
                handlePendingSharedPhoto()
            }
        }
    }

    /// 열려 있는 업로드 화면에 공유 사진만 넣고 편집 화면을 연다. 적어 둔 글은 그대로 둔다.
    /// 게시 여부는 이 화면을 열 때 이미 확인했다. 제출 중이면 제출이 끝난 뒤에 넣는다.
    private func takeSharedPhoto(
        _ photo: SharedPhotoStore.Photo,
        from store: SharedPhotoStore,
        into viewModel: PhotoUploadViewModel
    ) {
        guard !viewModel.viewState.isSubmitting else { return }
        hasUnhandledShareRequest = false
        guard let data = store.take(photo) else { return }
        viewModel.beginEditing(sourceData: data)
    }

    /// 꺼낸 사진을 다시 맡긴다. 그사이 새로 공유한 사진이 있으면 새 사진을 남긴다.
    private func restoreSharedPhoto(_ data: Data, in store: SharedPhotoStore) {
        guard !store.hasPhoto else { return }
        try? store.save(data)
    }

    private func applySharedPhotoEntry(_ result: SharedPhotoEntryResult, store: SharedPhotoStore) {
        switch result {
        case let .openUpload(topicDate, photo):
            // 확인하는 사이 다른 화면이 열렸으면 사진을 되돌려 두고 그 화면이 닫힌 뒤 다시 연다.
            guard canOpenPushDestination else {
                restoreSharedPhoto(photo, in: store)
                return
            }
            photoUploadReturnTab = selectedTab
            photoUploadViewModel = Self.makePhotoUploadViewModel(topicDate: topicDate) { message in
                showMessage(message)
            }
            pendingSharedPhotoData = photo
            isPhotoUploadPresented = true
        case let .showHome(message):
            showHomeRoot()
            showMessage(message)
        case let .showLogin(message):
            showLogin()
            showMessage(message)
        case .reauthenticate:
            showLogin()
        case .none:
            break
        }
    }

    /// 홈 탭의 첫 화면으로 돌아간다. 피드·작성자·이슈·알림 화면이 홈을 가리지 않게 닫는다.
    private func showHomeRoot() {
        feedbackPushNavigation.reset()
        selectedFeed = nil
        selectedAuthorPosts = nil
        selectedAuthorFeed = nil
        selectedIssueURL = nil
        notificationPath = []
        selectedTab = .home
    }

    private func handlePhotoUploadEntry(
        _ outcome: PhotoUploadEntryOutcome,
        from tab: ChalkakBottomBarItem
    ) {
        switch outcome {
        case let .allowed(topicDate):
            photoUploadReturnTab = tab
            photoUploadViewModel = Self.makePhotoUploadViewModel(topicDate: topicDate) { message in
                showMessage(message)
            }
            isPhotoUploadPresented = true
        case .reauthenticationRequired:
            showLogin()
        case .cancelled:
            break
        case .alreadyPosted, .noActiveTopic, .suspended, .failed:
            if let message = outcome.message {
                showMessage(message)
            }
        }
    }

    private func showMessage(_ text: String) {
        messageDismissTask?.cancel()
        withAnimation(.snappy) {
            message = text
        }
        messageDismissTask = Task {
            try? await Task.sleep(for: .seconds(2.5))
            guard !Task.isCancelled else { return }
            withAnimation(.snappy) {
                message = nil
            }
        }
    }

    private func showPhotoUploadSuccess(_ submission: PhotoUploadSubmission) {
        successSubmission = submission
        isPhotoUploadPresented = false
        route = .photoUploadSuccess
    }

    // 홈 맨 위 카드에서 방금 올린 사진을 바로 보여 주므로 전시 대신 홈으로 돌아간다(#1049).
    private func showHomeAfterPhotoUpload() {
        guard successSubmission != nil else { return }

        successSubmission = nil
        photoUploadViewModel = nil
        isPhotoUploadPresented = false
        selectedTab = .home
        route = .main
        homeViewModel.scrollToTop()
        Task { await homeViewModel.refresh() }
    }

    private func showPhotoUploadOrigin() {
        isPhotoUploadPresented = false
        route = .main
        selectedTab = photoUploadReturnTab
    }

    private func openCustomerSupport() {
        guard KeychainSessionStore.hasAuthenticatedSession() || Self.isFeedbackEntryUITest else {
            showMessage("고객센터를 이용하려면 로그인이 필요해요")
            return
        }

        // 설정 위에 쌓아 뒤로 가면 설정으로 돌아오게 한다.
        withAnimation {
            notificationPath.append(.customerSupport)
        }
    }

    private func openFeedback() {
        guard KeychainSessionStore.hasAuthenticatedSession() || Self.isFeedbackEntryUITest else {
            showMessage("문의를 보내려면 로그인이 필요해요")
            return
        }

        feedbackViewModel = Self.makeFeedbackViewModel()
        isFeedbackPresented = true
    }

    /// 상세의 삭제 확인 후. 지웠거나(204) 이미 없는 문의(404)면 상세를 닫고, 그 밖의 실패는 상세에 남는다.
    private func deleteFeedback(_ feedbackID: String, from destination: NotificationRoute) {
        let listViewModel = feedbackListViewModel
        Task {
            let result = await listViewModel.delete(feedbackID)
            guard listViewModel === feedbackListViewModel else { return }
            switch result {
            case .deleted:
                closeNotificationDestination(destination)
                showMessage("문의를 삭제했어요")
            case let .notFound(message):
                closeNotificationDestination(destination)
                showMessage(message)
            case let .failed(message):
                showMessage(message)
            case .ignored:
                break
            }
        }
    }

    private func closeFeedback() {
        isFeedbackPresented = false
    }

    private func handleFeedbackSubmitted() {
        closeFeedback()
        showMessage("피드백을 보내주셔서 감사해요.")
        Task { await feedbackListViewModel.feedbackSubmitted() }
    }

    private func showServiceTerms() {
        selectedLegalDocument = .termsOfService
    }

    private func showPrivacyPolicy() {
        selectedLegalDocument = .privacyPolicy
    }

    private func showLogin() {
        hasHandledNotificationPermissionAtHomeEntry = false
        photoUploadEntryTask?.cancel()
        photoUploadEntryTask = nil
        photoUploadEntryTaskID = nil
        sharedPhotoEntryTask?.cancel()
        sharedPhotoEntryTask = nil
        pendingSharedPhotoData = nil
        selectedLegalDocument = nil
        photoUploadViewModel = nil
        isPhotoUploadPresented = false
        feedbackViewModel = nil
        isFeedbackPresented = false
        successSubmission = nil
        resetMainState()
        route = .login
    }

    private func resetMainState() {
        feedbackPushNavigation.reset()
        feedNativePresentationIDs.removeAll()
        notificationNavigationTask?.cancel()
        notificationNavigationTask = nil
        notificationNavigationID = nil
        homeViewModel.cancel()
        selectedTab = .home
        selectedFeed = nil
        selectedAuthorPosts = nil
        selectedAuthorFeed = nil
        selectedIssueURL = nil
        signatureAnalyticsScreen = nil
        isNotificationInboxPresented = false
        isPhotoUploadPresented = false
        feedbackViewModel = nil
        isFeedbackPresented = false
        homeViewModel = Self.makeHomeViewModel()
        displayViewModel = Self.makeDisplayViewModel()
        recordViewModel = Self.makeRecordViewModel()
        filterViewModel = FilterViewModel()
        notificationSettingsViewModel.reset()
        settingsViewModel = Self.makeSettingsViewModel()
        notificationSettingsViewModel = Self.makeNotificationSettingsViewModel()
        notificationInboxViewModel = Self.makeNotificationInboxViewModel()
        feedbackListViewModel = Self.makeFeedbackListViewModel()
    }

    private static func makeNotificationSettingsViewModel() -> NotificationSettingsViewModel {
        let client = NotificationSettingsAPIClient(
            baseURL: AppConfiguration().apiBaseURL,
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
        return NotificationSettingsViewModel(
            loadSettings: { try await client.fetch() },
            saveSettings: { topic, moderation, aiReview, like in
                try await client.update(
                    topicPushEnabled: topic,
                    moderationPushEnabled: moderation,
                    aiReviewPushEnabled: aiReview,
                    likePushEnabled: like
                )
            },
        )
    }

    private static func makeHomeViewModel() -> HomeViewModel {
#if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-test-home-preview") {
            var state = HomePreviewData.contentState
            var loader = HomePreviewData.loader
            let arguments = ProcessInfo.processInfo.arguments
            if let index = arguments.firstIndex(of: "-test-home-banner-state"), arguments.indices.contains(index + 1) {
                state.banners = []
                switch arguments[index + 1] {
                case "loading": state.bannerStatus = .loading
                case "error": state.bannerStatus = .error
                case "pagination":
                    let firstPage = HomePreviewData.paginatedBannerPage(page: 1, pageSize: 10)
                    state.banners = firstPage.banners
                    state.bannerStatus = .ready
                    state.bannerCurrentPage = firstPage.currentPage
                    state.bannerHasNext = firstPage.hasNext
                    loader.banners = { page, pageSize in
                        await HomePreviewData.paginatedBannerPage(page: page, pageSize: pageSize)
                    }
                default: state.bannerStatus = .ready
                }
            }
            if let index = arguments.firstIndex(of: "-test-home-hero-state"), arguments.indices.contains(index + 1) {
                switch arguments[index + 1] {
                case "empty": state.hero = .empty
                case "login-required": state.hero = .loginRequired
                case "loading": state.hero = .loading
                case "processing": state.hero = .processing
                case "error": state.hero = .error
                case "no-open-topic": state.hero = .noOpenTopic
                case "rejected-open": state.hero = .rejected(canResubmit: true)
                case "rejected-closed": state.hero = .rejected(canResubmit: false)
                case "pending":
                    let photo = HomePreviewData.heroPhoto
                    state.hero = .photo(HomeHeroPhoto(imageSource: photo.imageSource, thumbnailSource: photo.thumbnailSource, signatureSource: nil, isPending: true))
                default: break
                }
                switch state.hero {
                case .photo:
                    break
                default:
                    state.week = state.week.map { day in
                        RecordMonth.calendar.isDate(day.date, inSameDayAs: state.date)
                            ? HomeWeekDay(date: day.date)
                            : day
                    }
                }
            }
            return HomePreviewData.viewModel(state: state, loader: loader)
        }
#endif
        return HomeViewModel(
            loader: .live(baseURL: resolvedAPIBaseURL),
            uploadedPhotoStore: .shared,
            aiReviewRepository: APIAIReviewRepository(
                client: AIReviewAPIClient(baseURL: resolvedAPIBaseURL)
            )
        )
    }

    private static func makeDisplayViewModel(initialDate: Date? = nil, initialSort: DisplaySort = .random) -> DisplayViewModel {
        DisplayViewModel(
            initialDate: initialDate,
            initialSort: initialSort,
            apiClient: DisplayAPIClient(
                configuration: DisplayAPIConfiguration(baseURL: resolvedAPIBaseURL),
                accessTokenProvider: { KeychainSessionStore.accessToken() }
            )
        )
    }

    private static func makeRecordViewModel() -> RecordViewModel {
        // 월간 책자 속표지의 사인은 설정 화면과 같은 내 사인 API로 받는다.
        let settingsClient = SettingsAPIClient(
            baseURL: resolvedAPIBaseURL,
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
        return RecordViewModel(
            apiClient: RecordAPIClient(
                configuration: RecordAPIConfiguration(baseURL: resolvedAPIBaseURL),
                accessTokenProvider: { KeychainSessionStore.accessToken() }
            ),
            signatureHandler: { try? await settingsClient.fetchSignature() }
        )
    }

    private static func makeSettingsViewModel() -> SettingsViewModel {
#if DEBUG
        if isPhotoUploadEntryUITest {
            return SettingsViewModel(
                initialState: SettingsViewState(
                    isLoading: false,
                    isLoggedIn: true,
                    version: AppVersion.currentString()
                ),
                isAuthenticated: { true }
            )
        }
#endif

        let configuration = AppConfiguration()
        let apiClient = SettingsAPIClient(
            baseURL: configuration.apiBaseURL,
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
        let authRepository = APIAuthRepository(baseURL: configuration.apiBaseURL)
        return SettingsViewModel(
            initialState: SettingsViewState(version: AppVersion.currentString()),
            isAuthenticated: { KeychainSessionStore.hasAuthenticatedSession() },
            loadSignature: { try await apiClient.fetchSignature() },
            updateSignature: { try await apiClient.updateSignature(pngData: $0) },
            logout: { await authRepository.logout() },
            withdraw: {
                let userID = KeychainSessionStore.userID()
                try await apiClient.withdraw()
                if let userID { InstagramConsentPreferenceStore.remove(userID: userID) }
                KeychainSessionStore.delete()
            },
            waitForDialogDismissal: { await SystemAlertDismissal.wait() }
        )
    }

    private static func makeNotificationAPIClient() -> NotificationAPIClient {
        NotificationAPIClient(
            baseURL: AppConfiguration().apiBaseURL,
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
    }

    private static func makeNotificationInboxViewModel() -> NotificationInboxViewModel {
        let client = makeNotificationAPIClient()
        return NotificationInboxViewModel(
            loadPage: { try await client.fetchPage(page: $0) },
            loadUnread: { try await client.fetchUnreadStatus() },
            markRead: { try await client.markRead(notificationID: $0) },
            markAllRead: { try await client.markAllRead() }
        )
    }

    private static func makeNotificationDetailViewModel(
        _ target: NotificationDetailTarget
    ) -> NotificationDetailViewModel {
        let apiClient = makeNotificationAPIClient()
        return NotificationDetailViewModel(
            loadDetail: { try await apiClient.fetchDetail(notificationID: target.id) }
        )
    }

    private static func makeFeedbackViewModel() -> FeedbackViewModel {
#if DEBUG
        if isFeedbackEntryUITest {
            return FeedbackViewModel(submitFeedback: { _ in })
        }
#endif
        let apiClient = makeFeedbackAPIClient()
        return FeedbackViewModel(
            submitFeedback: { content in
                _ = try await apiClient.submitFeedback(content: content)
            }
        )
    }

    private static func makeFeedbackAPIClient() -> FeedbackAPIClient {
        FeedbackAPIClient(
            configuration: FeedbackAPIConfiguration(baseURL: resolvedAPIBaseURL),
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
    }

    private static func makeFeedbackListViewModel() -> FeedbackListViewModel {
#if DEBUG
        if isFeedbackEntryUITest {
            return FeedbackListViewModel(
                loadPage: { FeedbackPage(currentPage: $0, pageSize: 20, hasNext: false, items: []) },
                deleteFeedback: { _ in }
            )
        }
#endif
        let apiClient = makeFeedbackAPIClient()
        return FeedbackListViewModel(
            loadPage: { try await apiClient.fetchFeedbacks(page: $0) },
            deleteFeedback: { try await apiClient.deleteFeedback(id: $0) }
        )
    }

    private static func makeFeedbackDetailViewModel(feedbackID: String) -> FeedbackDetailViewModel {
        let apiClient = makeFeedbackAPIClient()
        return FeedbackDetailViewModel(
            feedbackID: feedbackID,
            loadDetail: { try await apiClient.fetchFeedback(id: feedbackID) }
        )
    }

    private static func makeInstagramConsentPreferenceStore() -> InstagramConsentPreferenceStore? {
        KeychainSessionStore.userID().map { InstagramConsentPreferenceStore(userID: $0) }
    }

    private static func makePhotoUploadViewModel(
        topicDate: Date,
        onCameraImageSaveFailure: @escaping PhotoUploadViewModel.CameraImageSaveFailureHandler
    ) -> PhotoUploadViewModel {
#if DEBUG
        if isPhotoUploadEntryUITest {
            let viewModel = PhotoUploadViewModel(
                topicDate: topicDate,
                repository: PhotoUploadRepository(
                    getCreationTopic: { date in
                        .success(PhotoUploadTopic(id: "ui-test-topic", title: "테스트", date: date))
                    },
                    prepareImage: { data in
                        .success(
                            PhotoUploadPreparation(
                                id: UUID(),
                                sourceData: data,
                                encodedData: data,
                                upload: PhotoUploadUploadPolicy(
                                    uploadID: "ui-test-upload",
                                    uploadURL: URL(string: "https://example.com/upload")!,
                                    expiresInSeconds: 600,
                                    contentType: "image/jpeg",
                                    maxBytes: Int64(data.count)
                                ),
                                uploadURLExpiresAt: .distantFuture
                            )
                        )
                    }
                ),
                onCameraImageSaveFailure: onCameraImageSaveFailure
            )
            // 사진 선택 창을 거치지 않고 사진을 고른 상태로 시작한다.
            if ProcessInfo.processInfo.arguments.contains("-test-photo-upload-selected"),
               let image = UIImage(named: "preview_photo"),
               let data = image.jpegData(compressionQuality: 0.8) {
                viewModel.selectImage(data: data, preview: image)
            }
            return viewModel
        }
#endif

        let appConfiguration = AppConfiguration()
        let apiClient = PhotoUploadAPIClient(
            configuration: PhotoUploadAPIConfiguration(
                baseURL: appConfiguration.apiBaseURL
                    ?? PhotoUploadAPIConfiguration.development.baseURL
            ),
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
        return PhotoUploadViewModel(
            topicDate: topicDate,
            repository: .api(client: apiClient, uploadedPhotoStore: .shared),
            consentPreferenceStore: makeInstagramConsentPreferenceStore(),
            onCameraImageSaveFailure: onCameraImageSaveFailure
        )
    }

    private static func makePhotoUploadEntryGate() -> PhotoUploadEntryGate {
#if DEBUG
        if isPhotoUploadEntryUITest {
            return PhotoUploadEntryGate {
                PhotoUploadTodayPostStatus(
                    topicDate: PhotoUploadDate.today(),
                    isPosted: false,
                    postID: nil,
                    moderationStatus: nil
                )
            }
        }
#endif

        let appConfiguration = AppConfiguration()
        let apiClient = PhotoUploadAPIClient(
            configuration: PhotoUploadAPIConfiguration(
                baseURL: appConfiguration.apiBaseURL
                    ?? PhotoUploadAPIConfiguration.development.baseURL
            ),
            accessTokenProvider: { KeychainSessionStore.accessToken() }
        )
        return .api(client: apiClient)
    }

    private static var resolvedAPIBaseURL: URL {
        AppConfiguration().apiBaseURL ?? PhotoUploadAPIConfiguration.development.baseURL
    }

    private static var isPhotoUploadEntryUITest: Bool {
#if DEBUG
        ProcessInfo.processInfo.arguments.contains("-test-photo-upload-entry")
#else
        false
#endif
    }

    private static var initialRoute: AppRoute {
#if DEBUG
        if isPhotoUploadEntryUITest || isFeedbackEntryUITest
            || ProcessInfo.processInfo.arguments.contains("-test-home-preview") {
            return .main
        }
        if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("-show-onboarding") }) {
            return .onboarding
        }
#endif
        guard KeychainSessionStore.hasActiveSession() else { return .login }
        return .main
    }

    private static var isFeedbackEntryUITest: Bool {
#if DEBUG
        ProcessInfo.processInfo.arguments.contains("-test-feedback-entry")
#else
        false
#endif
    }

    private var currentAnalyticsScreen: AnalyticsScreen? {
        if let selectedLegalDocument {
            return switch selectedLegalDocument {
            case .privacyPolicy: AnalyticsScreen(name: "privacy_policy", screenClass: "PrivacyPolicy")
            case .termsOfService: AnalyticsScreen(name: "terms_of_service", screenClass: "TermsOfService")
            }
        }
        if isFeedbackPresented {
            return AnalyticsScreen(name: "feedback", screenClass: "Feedback")
        }
        if isPhotoUploadPresented {
            return AnalyticsScreen(name: "photo_upload", screenClass: "PhotoUpload")
        }
        switch route {
        case .login:
            return AnalyticsScreen(name: "login", screenClass: "Login")
        case .onboarding:
            return onboardingAnalyticsScreen
        case .photoUploadSuccess:
            return successSubmission == nil
                ? selectedTabAnalyticsScreen
                : AnalyticsScreen(name: "photo_upload_success", screenClass: "PhotoUploadSuccess")
        case .main:
            break
        }
        if let signatureAnalyticsScreen, !feedbackPushNavigation.hidesPreviousOverlays {
            return signatureAnalyticsScreen
        }
        if selectedAuthorFeed != nil && !feedbackPushNavigation.hidesPreviousOverlays {
            return AnalyticsScreen(name: "feed", screenClass: "Feed")
        }
        if selectedAuthorPosts != nil && !feedbackPushNavigation.hidesPreviousOverlays {
            return AnalyticsScreen(name: "author_posts", screenClass: "AuthorPosts")
        }
        if selectedFeed != nil && !feedbackPushNavigation.hidesPreviousOverlays {
            return AnalyticsScreen(name: "feed", screenClass: "Feed")
        }
        if let notificationDestination = notificationPath.last {
            switch notificationDestination {
            case .inbox:
                return AnalyticsScreen(name: "notifications", screenClass: "Notifications")
            case .appSettings:
                return AnalyticsScreen(name: "settings", screenClass: "Settings")
            case .settings:
                return AnalyticsScreen(name: "notification_settings", screenClass: "NotificationSettings")
            case .approved, .aiReview, .likeMilestone:
                return AnalyticsScreen(name: "feed", screenClass: "Feed")
            case .rejected, .notice:
                return AnalyticsScreen(name: "notification_detail", screenClass: "NotificationDetail")
            case .customerSupport:
                return AnalyticsScreen(name: "customer_support", screenClass: "CustomerSupport")
            case .feedbackDetail:
                return AnalyticsScreen(name: "feedback_detail", screenClass: "FeedbackDetail")
            }
        }
        if selectedIssueURL != nil {
            return AnalyticsScreen(name: "issue", screenClass: "IssueWeb")
        }
        return selectedTabAnalyticsScreen
    }

    private var selectedTabAnalyticsScreen: AnalyticsScreen {
        selectedTab == .record ? recordStackStyle.analyticsScreen : selectedTab.analyticsScreen
    }

    private func trackCurrentScreen() {
        guard let screen = currentAnalyticsScreen else { return }
        analyticsTracker.trackScreenView(
            screenName: screen.name,
            screenClass: screen.screenClass
        )
    }
}

enum AppRoute: Equatable {
    case login
    case onboarding
    case main
    case photoUploadSuccess
}

private extension ChalkakBottomBarItem {
    var analyticsScreen: AnalyticsScreen {
        switch self {
        case .home:
            AnalyticsScreen(name: "home", screenClass: "Home")
        case .display:
            AnalyticsScreen(name: "display", screenClass: "Display")
        case .record:
            AnalyticsScreen(name: "record", screenClass: "Record")
        case .settings:
            AnalyticsScreen(name: "settings", screenClass: "Settings")
        }
    }
}

private enum ContentMetrics {
}

#Preview {
    ContentView()
        .chalkakTheme(.light)
}

private struct NotificationUnreadRefreshID: Hashable {
    let modelID: ObjectIdentifier
    let isHome: Bool
}



enum NotificationPermissionPromptAction: Equatable {
    case requestSystemPermission
    case showAppPrompt
    case none

    static func resolve(
        status: UNAuthorizationStatus,
        hasShownPrompt: Bool
    ) -> NotificationPermissionPromptAction {
        guard !hasShownPrompt else { return .none }

        return switch status {
        case .notDetermined:
            .requestSystemPermission
        case .denied, .authorized, .provisional, .ephemeral:
            .showAppPrompt
        @unknown default:
            .none
        }
    }
}
