import SwiftUI

struct HomeHeroCard: View {
    @Environment(\.chalkakTheme) private var theme
    let hero: HomeHeroState
    let topic: String
    var onOpenPhotoUpload: () -> Void
    var onRetry: () -> Void
    var onLogin: () -> Void = {}
    // 사진 카드를 눌렀을 때. 게시물 ID를 아는 승인된 사진 카드만 눌린다. 어느 화면을 열지는 호출부가 정한다.
    var onOpenPhoto: () -> Void = {}
    // 내 사진은 피드처럼 원본 비율(height / width)로 보여 준다. 비율을 알기 전과 다른 상태는 기본 비율을 쓴다.
    @State private var photoRatio: CGFloat?

    var body: some View {
        ZStack {
            switch hero {
            case .loading:
                HeroStatusContent(text: "사진을 확인하고 있어요") {
                    ProgressView()
                        .tint(theme.colors.actionPrimary)
                        .controlSize(.regular)
                }
            case .empty:
                HeroActionContent(
                    title: "아직 \"\(displayTopic)\" 사진을 전시하지 않았어요.\n작가님의 시선을 공유해주세요!",
                    actionTitle: "사진 전시하기",
                    accessibilityLabel: "\(displayTopic) 사진 전시하기",
                    showsAddIcon: true,
                    action: onOpenPhotoUpload
                )
            case .loginRequired:
                HeroActionContent(
                    title: "사진을 전시하려면 로그인이 필요해요",
                    actionTitle: "로그인하기",
                    accessibilityLabel: "로그인하기",
                    action: onLogin
                )
            case let .rejected(canResubmit):
                if canResubmit {
                    HeroActionContent(
                        title: "사진이 반려되었어요",
                        subtitle: "참여 기간 안에 다시 제출할 수 있어요",
                        actionTitle: "다시 제출하기",
                        accessibilityLabel: "사진 다시 제출하기",
                        showsAddIcon: true,
                        action: onOpenPhotoUpload
                    )
                } else {
                    HeroStatusContent(text: "사진이 반려되었어요\n이 주제의 참여 기간이 종료되었어요")
                }
            case .noOpenTopic:
                HeroStatusContent(text: "지금은 참여할 수 있는 주제가 없어요")
            case .processing:
                HeroStatusContent(text: "사진을 처리하고 있어요")
            case let .processingPhoto(imageSource):
                // 서버 처리 중에는 상세를 열 수 없어 눌러도 아무 일이 없다.
                PhotoHeroContent(
                    imageSource: imageSource,
                    thumbnailSource: imageSource,
                    signatureSource: nil,
                    badge: "처리 중"
                )
                .task(id: imageSource) {
                    photoRatio = await ImageRatioLoader.ratio(for: imageSource)
                }
            case .error:
                HeroStatusContent(text: "사진 상태를 불러오지 못했어요") {
                    Button(action: onRetry) {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: Metrics.retryIconSize, weight: .semibold))
                            .foregroundStyle(theme.colors.onActionPrimary)
                            .frame(width: Metrics.retryButtonSize, height: Metrics.retryButtonSize)
                            .background(theme.colors.actionPrimary, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("홈 다시 시도")
                }
            case let .photo(photo):
                photoContent(photo)
                    .task(id: photo.imageSource) {
                        photoRatio = await ImageRatioLoader.ratio(for: photo.imageSource)
                    }
            }
        }
        .aspectRatio(aspectRatio, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: theme.shapes.photoCard))
        .accessibilityIdentifier(accessibilityIdentifier)
    }

    // 승인된 사진이고 게시물 ID를 알면 홈 랭킹 사진처럼 눌림 효과 없이 눌리고, 피드가 이 카드에서 확대되어 열린다.
    // 검수 대기 사진은 피드에서 볼 수 없어(POST-007) 처리 중 카드처럼 눌러도 아무 일이 없다.
    @ViewBuilder
    private func photoContent(_ photo: HomeHeroPhoto) -> some View {
        if !photo.isPending, let postID = photo.postID {
            Button(action: onOpenPhoto) {
                photoHeroContent(photo)
                    .feedZoomSource(
                        .homeHero(postID),
                        cornerRadius: theme.shapes.photoCard,
                        // 사인이 없는 카드는 피드 사인이 날아올 출발 위치가 없어 제자리에서 나타난다.
                        signatureSize: photo.signatureSource == nil ? nil : Metrics.signatureSize
                    )
                    .contentShape(RoundedRectangle(cornerRadius: theme.shapes.photoCard))
            }
            .buttonStyle(ChalkakUnhighlightedButtonStyle())
            .accessibilityHint("피드에서 봅니다")
        } else {
            photoHeroContent(photo)
        }
    }

    private func photoHeroContent(_ photo: HomeHeroPhoto) -> PhotoHeroContent {
        PhotoHeroContent(
            imageSource: photo.imageSource,
            thumbnailSource: photo.thumbnailSource,
            signatureSource: photo.signatureSource,
            badge: photo.isPending ? "검수 대기" : nil
        )
    }

    private var aspectRatio: CGFloat {
        switch hero {
        case .empty, .loginRequired, .rejected(canResubmit: true):
            return Metrics.emptyAspectRatio
        case .photo, .processingPhoto:
            guard let photoRatio, photoRatio > 0 else { return Metrics.aspectRatio }
            return 1 / photoRatio
        default:
            return Metrics.aspectRatio
        }
    }

    private var accessibilityIdentifier: String {
        switch hero {
        case .loading: "home-loading"
        case .empty: "home-empty"
        case .loginRequired: "home-login-required"
        case .rejected: "home-rejected"
        default: "home-hero"
        }
    }

    private var displayTopic: String {
        topic.isEmpty ? "오늘의 주제" : topic
    }
}

private struct PhotoHeroContent: View {
    @Environment(\.chalkakTheme) private var theme
    let imageSource: ChalkakImageSource
    let thumbnailSource: ChalkakImageSource
    let signatureSource: ChalkakImageSource?
    /// 오른쪽 위 배지 문구. 검수 대기, 처리 중처럼 아직 공개 전인 상태를 알린다.
    let badge: String?

    var body: some View {
        ZStack(alignment: .topTrailing) {
            if let signatureSource {
                ChalkakSignedImage(
                    imageSource: imageSource,
                    signatureSource: signatureSource,
                    contentDescription: nil,
                    signatureSize: Metrics.signatureSize,
                    thumbnailImageSource: thumbnailSource
                )
            } else {
                ChalkakImage(
                    source: imageSource,
                    contentDescription: nil,
                    thumbnailSource: thumbnailSource
                )
            }

            if let badge {
                Text(badge)
                    .font(theme.typography.caption)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.textOnImage)
                    .padding(.horizontal, theme.spacing.md)
                    .padding(.vertical, theme.spacing.xs)
                    .background(theme.colors.scrim, in: Capsule())
                    .padding(theme.spacing.md)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfaceElevated)
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isImage)
        .accessibilityLabel(badge.map { "오늘 제출한 사진, \($0)" } ?? "오늘 제출한 사진")
    }
}

private struct HeroActionContent: View {
    @Environment(\.chalkakTheme) private var theme
    let title: String
    var subtitle: String?
    let actionTitle: String
    let accessibilityLabel: String
    var showsAddIcon = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: theme.spacing.xl) {
                VStack(spacing: theme.spacing.xs) {
                    Text(title)
                        .font(theme.typography.subheadline)
                        .foregroundStyle(theme.colors.textPrimary)
                        .multilineTextAlignment(.center)

                    if let subtitle {
                        Text(subtitle)
                            .font(theme.typography.footnote)
                            .foregroundStyle(theme.colors.textSecondary)
                            .multilineTextAlignment(.center)
                    }
                }
                .padding(.horizontal, theme.spacing.lg)

                HStack(spacing: theme.spacing.sm) {
                    if showsAddIcon {
                        Image(systemName: "plus")
                            .font(.system(size: Metrics.addIconSize, weight: .semibold))
                            .accessibilityHidden(true)
                    }
                    Text(actionTitle)
                        .font(theme.typography.subheadline)
                }
                .foregroundStyle(theme.colors.onActionPrimary)
                .padding(.horizontal, theme.spacing.lg)
                .padding(.vertical, theme.spacing.md)
                .background(theme.colors.actionPrimary, in: RoundedRectangle(cornerRadius: theme.shapes.button))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(theme.colors.surface)
            .overlay {
                RoundedRectangle(cornerRadius: theme.shapes.photoCard)
                    .strokeBorder(theme.colors.border, lineWidth: Metrics.borderWidth)
            }
            .contentShape(RoundedRectangle(cornerRadius: theme.shapes.photoCard))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityLabel)
    }
}

private struct HeroStatusContent<Action: View>: View {
    @Environment(\.chalkakTheme) private var theme
    let text: String
    @ViewBuilder var action: () -> Action

    var body: some View {
        VStack(spacing: theme.spacing.md) {
            Text(text)
                .font(theme.typography.subheadline)
                .foregroundStyle(theme.colors.textSecondary)
                .multilineTextAlignment(.center)

            action()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surface)
        .overlay {
            RoundedRectangle(cornerRadius: theme.shapes.photoCard)
                .strokeBorder(theme.colors.border, lineWidth: Metrics.borderWidth)
        }
    }
}

private extension HeroStatusContent where Action == EmptyView {
    init(text: String) {
        self.text = text
        self.action = { EmptyView() }
    }
}

private enum Metrics {
    static let aspectRatio: CGFloat = 5 / 6
    static let emptyAspectRatio: CGFloat = 19 / 10
    static let borderWidth: CGFloat = 1
    static let addIconSize: CGFloat = 14
    static let retryButtonSize: CGFloat = 40
    static let retryIconSize: CGFloat = 18
    static let signatureSize = CGSize(width: 64, height: 48)
}

#Preview("Hero Empty", traits: .sizeThatFitsLayout) {
    HomeHeroCard(
        hero: .empty,
        topic: "하늘",
        onOpenPhotoUpload: {},
        onRetry: {}
    )
    .frame(width: 320)
    .padding()
    .chalkakTheme(.light)
}

#Preview("Hero Login Required", traits: .sizeThatFitsLayout) {
    HomeHeroCard(
        hero: .loginRequired,
        topic: "하늘",
        onOpenPhotoUpload: {},
        onRetry: {}
    )
    .frame(width: 320)
    .padding()
    .chalkakTheme(.light)
}

#Preview("Hero Photo", traits: .sizeThatFitsLayout) {
    HomeHeroCard(
        hero: .photo(HomePreviewData.heroPhoto),
        topic: "하늘",
        onOpenPhotoUpload: {},
        onRetry: {}
    )
    .frame(width: 320)
    .padding()
    .chalkakTheme(.light)
}

#Preview("Hero Processing Photo", traits: .sizeThatFitsLayout) {
    HomeHeroCard(
        hero: .processingPhoto(.asset("preview_photo")),
        topic: "하늘",
        onOpenPhotoUpload: {},
        onRetry: {}
    )
    .frame(width: 320)
    .padding()
    .chalkakTheme(.light)
}

#Preview("Hero Processing", traits: .sizeThatFitsLayout) {
    HomeHeroCard(
        hero: .processing,
        topic: "하늘",
        onOpenPhotoUpload: {},
        onRetry: {}
    )
    .frame(width: 320)
    .padding()
    .chalkakTheme(.light)
}
