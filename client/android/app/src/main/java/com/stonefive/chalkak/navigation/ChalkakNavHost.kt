package com.stonefive.chalkak.navigation

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.stonefive.chalkak.R
import com.stonefive.chalkak.core.analytics.AnalyticsTracker
import com.stonefive.chalkak.core.analytics.HomeInteraction
import com.stonefive.chalkak.core.designsystem.component.bottombar.ChalkakBottomBarHostState
import com.stonefive.chalkak.core.designsystem.component.bottombar.ChalkakBottomBarItem
import com.stonefive.chalkak.core.designsystem.component.image.PHOTO_CONTENT_FADE_DURATION_MILLIS
import com.stonefive.chalkak.core.designsystem.component.image.PHOTO_TRANSITION_DURATION_MILLIS
import com.stonefive.chalkak.core.designsystem.component.image.PhotoTransitionProvider
import com.stonefive.chalkak.core.designsystem.component.image.rememberPhotoTransitionCoordinator
import com.stonefive.chalkak.core.legal.LegalDocument
import com.stonefive.chalkak.core.legal.LegalDocumentDialog
import com.stonefive.chalkak.core.legal.LegalDocumentLauncher
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.core.ui.UiMessageEffect
import com.stonefive.chalkak.domain.model.NotificationResult
import com.stonefive.chalkak.domain.model.Post
import com.stonefive.chalkak.domain.model.PostSort
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.model.photoedit.CropWindow
import com.stonefive.chalkak.domain.model.photoedit.PhotoAdjustmentLayers
import com.stonefive.chalkak.domain.model.photoedit.PhotoAdjustments
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.model.photoedit.PhotoFilter
import com.stonefive.chalkak.feature.authorposts.AuthorPostsRoute
import com.stonefive.chalkak.feature.display.DisplayRoute
import com.stonefive.chalkak.feature.feed.FeedContentState
import com.stonefive.chalkak.feature.feed.FeedRoute
import com.stonefive.chalkak.feature.feedback.FeedbackDetailRoute
import com.stonefive.chalkak.feature.feedback.FeedbackListRoute
import com.stonefive.chalkak.feature.feedback.FeedbackRoute
import com.stonefive.chalkak.feature.home.HomeRoute
import com.stonefive.chalkak.feature.home.HomeViewModel
import com.stonefive.chalkak.feature.login.LoginRoute
import com.stonefive.chalkak.feature.notification.NotificationDetailRoute
import com.stonefive.chalkak.feature.notification.NotificationItemUiState
import com.stonefive.chalkak.feature.notification.NotificationRoute
import com.stonefive.chalkak.feature.record.RecordRoute
import com.stonefive.chalkak.feature.record.RecordViewModel
import com.stonefive.chalkak.feature.record.component.RecordPhotoStackStyle
import com.stonefive.chalkak.feature.settings.NotificationSettingsRoute
import com.stonefive.chalkak.feature.settings.SettingsRoute
import com.stonefive.chalkak.feature.signature.ChangeSignaturePreviewRoute
import com.stonefive.chalkak.feature.signature.ChangeSignatureRoute
import com.stonefive.chalkak.feature.signature.OnboardingSignaturePreviewRoute
import com.stonefive.chalkak.feature.signature.OnboardingSignatureRoute
import com.stonefive.chalkak.feature.signature.SignUpViewModel
import com.stonefive.chalkak.feature.terms.TermsRoute
import com.stonefive.chalkak.feature.upload.PhotoUploadEntryGateViewModel
import com.stonefive.chalkak.feature.upload.PhotoUploadRoute
import com.stonefive.chalkak.feature.upload.PhotoUploadSuccessContent
import com.stonefive.chalkak.feature.upload.PhotoUploadSuccessScreen
import com.stonefive.chalkak.feature.upload.SharedPhotoEntry
import com.stonefive.chalkak.feature.web.WebPageRoute
import dagger.hilt.android.EntryPointAccessors
import java.time.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ChalkakNavHost(
    analyticsTracker: AnalyticsTracker,
    homeViewModel: HomeViewModel,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    startDestination: Any = Login,
    signUpViewModel: SignUpViewModel? = null,
) {
    val photoTransitionCoordinator = rememberPhotoTransitionCoordinator()
    val bottomBarHostState = remember { ChalkakBottomBarHostState() }
    val context = LocalContext.current
    val dependencies = remember(context) {
        EntryPointAccessors.fromApplication<ChalkakNavHostEntryPoint>(context.applicationContext)
    }
    val authRepository = dependencies.authRepository()
    val pendingNotificationNavigation = dependencies.pendingNotificationNavigation()
    val sessionState by authRepository.sessionState
        .collectAsStateWithLifecycle()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val pendingNotificationPush by pendingNotificationNavigation.pending
        .collectAsStateWithLifecycle()
    val pendingSharedPhoto = dependencies.pendingSharedPhoto()
    val pendingSharedImage by pendingSharedPhoto.pending
        .collectAsStateWithLifecycle()
    var selectedLegalDocument by remember { mutableStateOf<LegalDocument?>(null) }
    var signaturePreviewPng by rememberSaveable { mutableStateOf<ByteArray?>(null) }
    var pendingAuthorPosts by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingMessage by remember { mutableStateOf<UiMessage?>(null) }
    var nextMessageId by remember { mutableLongStateOf(0L) }
    val photoUploadEntryGateViewModel: PhotoUploadEntryGateViewModel =
        hiltViewModel()
    val photoUploadEntryGateUiState by photoUploadEntryGateViewModel.uiState
        .collectAsStateWithLifecycle()
    val pushNotificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {}

    UiMessageEffect(
        message = pendingMessage,
        onMessageShown = { messageId ->
            if (pendingMessage?.id == messageId) pendingMessage = null
        },
    )
    UiMessageEffect(
        message = photoUploadEntryGateUiState.pendingMessage,
        onMessageShown = photoUploadEntryGateViewModel::onMessageShown,
    )

    val showToast: (String) -> Unit = { text ->
        pendingMessage = UiMessage.Toast(id = nextMessageId++, text = text)
    }

    val navigateToLogin: () -> Unit = {
        navController.navigate(Login) {
            popUpTo<Home> { inclusive = true }
            launchSingleTop = true
        }
    }

    // 로그인 만료(재인증 필요) 때의 이동은 ReauthenticationNavigator가 정한다. 세션 상태는 그 순간의 값을 읽는다.
    val reauthenticationNavigator = remember(navController) {
        ReauthenticationNavigator(NavControllerReauthenticationHost(navController, context))
    }
    val currentSessionState: () -> UserSessionState = {
        authRepository.sessionState.value
    }
    val onReauthenticationRequired: () -> Unit = {
        if (!reauthenticationNavigator.onReauthenticationRequired(currentSessionState())) navigateToLogin()
    }

    val openPhotoUpload: () -> Unit = {
        photoUploadEntryGateViewModel.openPhotoUpload()
    }

    val navigateToBottomBar: (NavBackStackEntry, ChalkakBottomBarItem) -> Unit = { entry, item ->
        if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
            if (item == ChalkakBottomBarItem.RECORD &&
                sessionState !is UserSessionState.Authenticated
            ) {
                showToast(RECORD_LOGIN_REQUIRED_MESSAGE)
            } else {
                navController.navigateToBottomBar(item, analyticsTracker)
            }
        }
    }

    val legalDocumentLauncher = remember {
        LegalDocumentLauncher(
            showLegalDocument = { selectedLegalDocument = it },
            onOpenFailed = {
                showToast("문서를 열 수 없어요")
            },
        )
    }

    LaunchedEffect(currentBackStackEntry, selectedLegalDocument) {
        val screen = selectedLegalDocument?.analyticsScreen()
            ?: currentBackStackEntry?.destination?.analyticsScreen()
        screen?.let {
            analyticsTracker.trackScreenView(
                screenName = it.name,
                screenClass = it.screenClass,
            )
        }
    }

    // 업로드 진입 확인 ViewModel은 NavHost 범위라 홈으로 돌아와도 남는다. 처리한 뒤 비워 같은 이동을 반복하지 않는다.
    LaunchedEffect(
        photoUploadEntryGateUiState.uploadableTopicDate,
        photoUploadEntryGateUiState.isReauthenticationRequired,
    ) {
        val topicDate = photoUploadEntryGateUiState.uploadableTopicDate
        // 재인증 필요는 다른 화면과 달리 onReauthenticationRequired를 거치지 않고 기존처럼 로그인 화면으로 보낸다.
        // 그 흐름은 세션 상태에 따라 목적지가 달라져 진입 동작이 바뀐다. 근거: 이슈 #1114
        // 처리한 결과만 비운다. 둘 다 있으면 남은 쪽은 상태가 바뀐 뒤 다음 실행에서 처리한다.
        when {
            topicDate != null -> {
                navController.navigateToPhotoUpload(topicDate)
                photoUploadEntryGateViewModel.uploadTopicHandled()
            }

            photoUploadEntryGateUiState.isReauthenticationRequired -> {
                navigateToLogin()
                photoUploadEntryGateViewModel.reauthenticationHandled()
            }
        }
    }

    // 공유받은 사진은 푸시처럼 로그인·가입 화면이 끝날 때까지 기다렸다가 업로드 진입을 확인한다.
    LaunchedEffect(
        pendingSharedImage,
        sessionState,
        currentBackStackEntry?.destination,
        photoUploadEntryGateUiState.sharedPhotoEntry,
        photoUploadEntryGateUiState.isChecking,
    ) {
        val image = pendingSharedImage ?: return@LaunchedEffect
        // + 버튼 진입을 확인하는 중이면 끝난 뒤(isChecking이 false로 바뀔 때) 다시 본다.
        if (photoUploadEntryGateUiState.isChecking) return@LaunchedEffect
        if (photoUploadEntryGateUiState.sharedPhotoEntry != null) return@LaunchedEffect
        // 바로 앞에서 이동했으면 수집한 화면이 늦을 수 있어 지금 화면을 직접 본다.
        val destination = navController.currentBackStackEntry?.destination ?: return@LaunchedEffect
        if (destination.isSignInFlow()) return@LaunchedEffect
        // 업로드 화면이면 그 화면이 사진을 받아 편집을 시작한다(PhotoUploadRoute). 업로드 완료 화면이면 끝난 뒤 확인한다.
        if (destination.isPhotoUploadFlow()) return@LaunchedEffect
        if (sessionState != UserSessionState.Guest && sessionState !is UserSessionState.Authenticated) {
            return@LaunchedEffect
        }
        photoUploadEntryGateViewModel.openSharedPhotoUpload(image)
    }

    LaunchedEffect(photoUploadEntryGateUiState.sharedPhotoEntry) {
        when (val entry = photoUploadEntryGateUiState.sharedPhotoEntry ?: return@LaunchedEffect) {
            is SharedPhotoEntry.Open -> {
                val destination = navController.currentBackStackEntry?.destination
                val canOpen = destination != null &&
                    !destination.isSignInFlow() &&
                    !destination.isPhotoUploadFlow() &&
                    sessionState is UserSessionState.Authenticated
                if (canOpen) {
                    navController.navigateToPhotoUpload(entry.topicDate, entry.image)
                    photoUploadEntryGateViewModel.onSharedPhotoUploadOpened(entry.image)
                } else {
                    // 확인하는 사이 로그인·업로드 화면으로 바뀌었거나 로그인이 풀렸으면 이 결과는 버린다.
                    // 사진은 남아 있어 그 화면이 끝나면 지금 세션으로 다시 확인한다.
                    photoUploadEntryGateViewModel.onSharedPhotoEntryHandled()
                }
                return@LaunchedEffect
            }

            SharedPhotoEntry.Unavailable -> navController.navigate(Home) {
                popUpTo<Home> { inclusive = false }
                launchSingleTop = true
            }

            // 공유 사진은 남아 있어 로그인하면 이어서 연다.
            SharedPhotoEntry.LoginRequired -> navigateToLogin()
        }
        photoUploadEntryGateViewModel.onSharedPhotoEntryHandled()
    }

    LaunchedEffect(sessionState) {
        reauthenticationNavigator.onSessionChanged(sessionState)
    }

    LaunchedEffect(sessionState) {
        if (sessionState is UserSessionState.Authenticated &&
            context.shouldRequestPushNotificationPermissionOnce()
        ) {
            context.markPushNotificationPermissionRequested()
            pushNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(
        pendingNotificationPush,
        sessionState,
        currentBackStackEntry?.destination,
    ) {
        val push = pendingNotificationPush ?: return@LaunchedEffect
        if (currentBackStackEntry == null) return@LaunchedEffect
        if (currentBackStackEntry?.destination?.isSignInFlow() == true) return@LaunchedEffect
        // 둘러보기 중이면 로그인 화면으로 보낸다. 푸시는 남겨 두고 로그인하면 이어서 연다.
        if (sessionState == UserSessionState.Guest) {
            showToast(PUSH_LOGIN_REQUIRED_MESSAGE)
            navigateToLogin()
            return@LaunchedEffect
        }
        if (sessionState !is UserSessionState.Authenticated) return@LaunchedEffect

        val screen = push.screen
        if (screen != null) {
            pendingNotificationNavigation.consume(push)
            val target = screenPushTargetOf(screen)
            if (target == null) showToast(INVALID_SCREEN_PUSH_MESSAGE)
            navController.openPushNotificationTarget(target ?: NotificationTarget.NotificationList)
            return@LaunchedEffect
        }

        if (push.type == TOPIC) {
            pendingNotificationNavigation.consume(push)
            navController.openPushNotificationTarget(
                notificationTargetOf(push.type, push.sourceType, push.sourceId, push.notificationId),
            )
            return@LaunchedEffect
        }

        val notificationId = push.notificationId?.takeIf(String::isNotBlank)
        if (notificationId == null) {
            pendingNotificationNavigation.consume(push)
            showToast("알림 정보를 확인할 수 없어요.")
            return@LaunchedEffect
        }

        when (val result = dependencies.notificationRepository().markAsRead(notificationId)) {
            is NotificationResult.Success -> {
                pendingNotificationNavigation.consume(push)
                navController.openPushNotificationTarget(
                    notificationTargetOf(push.type, push.sourceType, push.sourceId, notificationId),
                )
            }

            is NotificationResult.Failure -> {
                pendingNotificationNavigation.consume(push)
                val handling = pushReadFailureHandlingOf(
                    type = push.type,
                    sourceType = push.sourceType,
                    sourceId = push.sourceId,
                    notificationId = notificationId,
                    failure = result.reason,
                )
                handling.message?.let(showToast)
                handling.target?.let(navController::openPushNotificationTarget)
            }
        }
    }

    selectedLegalDocument?.let { document ->
        LegalDocumentDialog(
            document = document,
            closeContentDescription = "닫기",
            loadFailedText = "문서를 불러오지 못했어요",
            retryText = "다시 시도",
            onDismiss = { selectedLegalDocument = null },
        )
    }

    MainBottomBarLayout(
        hostState = bottomBarHostState,
        selectedItem = currentBackStackEntry?.destination?.bottomBarItem(),
        onItemSelected = { item -> currentBackStackEntry?.let { navigateToBottomBar(it, item) } },
        onAddClick = {
            if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
                openPhotoUpload()
            }
        },
        modifier = modifier,
    ) {
        val sharedTransitionScope = this
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize(),
            popEnterTransition = {
                fadeIn(tween(initialState.destination.popFadeDurationMillis()))
            },
            popExitTransition = {
                fadeOut(tween(initialState.destination.popFadeDurationMillis()))
            },
        ) {
            composable<Login> {
                val isReauthentication = sessionState is UserSessionState.ReauthenticationRequired
                BackHandler(enabled = isReauthentication) {
                    reauthenticationNavigator.onBackPressed()
                }
                LoginRoute(
                    isReauthentication = isReauthentication,
                    onLoginSuccess = onLoginSuccess@{
                        if (reauthenticationNavigator.onLoginSucceeded(currentSessionState())) return@onLoginSuccess
                        navController.navigate(Home) {
                            popUpTo<Login> { inclusive = true }
                            launchSingleTop = true
                        }
                        pendingAuthorPosts?.let { encoded ->
                            navController.navigate(Json.decodeFromString<AuthorPosts>(encoded))
                            pendingAuthorPosts = null
                        }
                    },
                    onGuestAccessGranted = onGuestAccessGranted@{
                        pendingAuthorPosts = null
                        // 재인증 로그인(다른 화면 위에 쌓인 로그인)에서는 AuthGate가 게스트 앱 화면을 새로 만든다.
                        if (navController.previousBackStackEntry != null) return@onGuestAccessGranted
                        navController.navigate(Home) {
                            popUpTo<Login> { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onSignUpRequired = {
                        navController.navigate(Terms)
                    },
                )
            }

            composable<Terms> { backStackEntry ->
                TermsRoute(
                    onNextClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.navigate(OnboardingSignature)
                    },
                    onServiceTermsViewClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        legalDocumentLauncher.open(LegalDocument.TERMS_OF_SERVICE)
                    },
                    onPrivacyPolicyViewClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        legalDocumentLauncher.open(LegalDocument.PRIVACY_POLICY)
                    },
                )
            }

            composable<OnboardingSignature> { backStackEntry ->
                OnboardingSignatureRoute(
                    onPreviewRequested = { signaturePng ->
                        if (navController.currentBackStackEntry?.id == backStackEntry.id) {
                            signaturePreviewPng = signaturePng
                            navController.navigate(OnboardingSignaturePreview)
                        }
                    },
                )
            }

            composable<ChangeSignature> { backStackEntry ->
                ChangeSignatureRoute(
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onPreviewRequested = { signaturePng ->
                        if (navController.currentBackStackEntry?.id == backStackEntry.id) {
                            signaturePreviewPng = signaturePng
                            navController.navigate(ChangeSignaturePreview)
                        }
                    },
                )
            }

            composable<OnboardingSignaturePreview> { backStackEntry ->
                signaturePreviewPng?.let { signaturePng ->
                    val previewSignUpViewModel = signUpViewModel
                        ?: hiltViewModel()

                    OnboardingSignaturePreviewRoute(
                        imageModel = R.drawable.preview_photo,
                        signaturePng = signaturePng,
                        onRedrawClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navController.popBackStack()
                            signaturePreviewPng = null
                        },
                        onSignUpSuccess = {
                            navController.navigate(Home) {
                                popUpTo<Terms> { inclusive = true }
                                launchSingleTop = true
                            }
                            signaturePreviewPng = null
                            // 가입을 마친 사용자는 홈에서 시작한다. 남겨 두면 다음 로그인 때 상관없는 작가 화면이 열린다.
                            pendingAuthorPosts = null
                        },
                        onReauthenticationRequired = {
                            navController.navigate(Login) {
                                popUpTo<Login> { inclusive = true }
                            }
                            signaturePreviewPng = null
                        },
                        viewModel = previewSignUpViewModel,
                    )
                }
            }

            composable<ChangeSignaturePreview> { backStackEntry ->
                signaturePreviewPng?.let { signaturePng ->
                    ChangeSignaturePreviewRoute(
                        signaturePng = signaturePng,
                        onRedrawClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navController.popBackStack()
                            signaturePreviewPng = null
                        },
                        onSignatureChanged = { profile ->
                            navController.getBackStackEntry<Settings>().savedStateHandle[
                                SETTINGS_SIGNATURE_UPDATED_KEY,
                            ] = profile.signatureUrl
                            signaturePreviewPng = null
                            navController.popBackStack(Settings, inclusive = false)
                        },
                    )
                }
            }

            composable<Home> { backStackEntry ->
                val backPressExitGate = remember { BackPressExitGate() }
                BackHandler {
                    if (navController.previousBackStackEntry != null) {
                        navController.popBackStack()
                    } else if (backPressExitGate.onBackPressed(SystemClock.elapsedRealtime())) {
                        context.findActivity()?.finish()
                    } else {
                        showToast(HOME_BACK_EXIT_MESSAGE)
                    }
                }
                PhotoTransitionProvider(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    coordinator = photoTransitionCoordinator,
                ) {
                    HomeRoute(
                        onOpenPhotoUpload = dropUnlessResumed(lifecycleOwner = backStackEntry, block = openPhotoUpload),
                        onNavigateToLogin = dropUnlessResumed(lifecycleOwner = backStackEntry, block = navigateToLogin),
                        onNavigateToBottomBar = { item -> navigateToBottomBar(backStackEntry, item) },
                        onOpenRecord = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navigateToBottomBar(backStackEntry, ChalkakBottomBarItem.RECORD)
                        },
                        onOpenRecordDate = { date ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navigateToBottomBar(backStackEntry, ChalkakBottomBarItem.RECORD)
                                if (sessionState is UserSessionState.Authenticated) {
                                    navController.currentBackStackEntry
                                        ?.savedStateHandle
                                        ?.set(RECORD_SELECTED_DATE_KEY, date.toString())
                                }
                            }
                        },
                        onOpenDisplay = { date ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.navigate(
                                    Display(
                                        date = date.toString(),
                                        sort = PostSort.POPULAR.name,
                                    ),
                                ) {
                                    launchSingleTop = true
                                }
                            }
                        },
                        onOpenFeed = { post ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                if (sessionState is UserSessionState.Authenticated) {
                                    navController.navigate(
                                        FeedById(
                                            postId = post.id,
                                            isOwnedByCurrentUser = post.isOwnedByCurrentUser,
                                            thumbnailImageUrl = post.thumbnailImageUrl,
                                        ),
                                    )
                                } else {
                                    showToast(DISPLAY_FEED_LOGIN_REQUIRED_MESSAGE)
                                }
                            }
                        },
                        onOpenOwnFeed = { target ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.navigate(
                                    FeedById(
                                        postId = target.postId,
                                        isOwnedByCurrentUser = target.isOwnedByCurrentUser,
                                        thumbnailImageUrl = target.thumbnailImageUrl,
                                    ),
                                )
                            }
                        },
                        onNotificationClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navController.navigate(Notifications) { launchSingleTop = true }
                        },
                        onIssueClick = { title, url ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.navigate(WebPage(title = title, url = url)) {
                                    launchSingleTop = true
                                }
                            }
                        },
                        viewModel = homeViewModel,
                        onInteraction = { interaction ->
                            val requiresLogin = interaction is HomeInteraction.Ranking &&
                                interaction.action == HomeInteraction.RankingAction.Photo &&
                                sessionState !is UserSessionState.Authenticated
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED && !requiresLogin) {
                                analyticsTracker.trackHomeInteraction(interaction)
                            }
                        },
                    )
                }
            }

            composable<WebPage> { backStackEntry ->
                val page = backStackEntry.toRoute<WebPage>()
                WebPageRoute(
                    title = page.title,
                    url = page.url,
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                )
            }

            composable<Notifications> { backStackEntry ->
                NotificationRoute(
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onNotificationClick = { item ->
                        if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                            navController.openNotificationTarget(item)
                        }
                    },
                    onReadFailureMessage = showToast,
                )
            }

            composable<NotificationDetail> { backStackEntry ->
                val detail = backStackEntry.toRoute<NotificationDetail>()
                NotificationDetailRoute(
                    notificationId = detail.notificationId,
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onOpenNotificationList = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        if (!navController.popBackStack<Notifications>(inclusive = false)) {
                            navController.navigate(Notifications) { launchSingleTop = true }
                        }
                    },
                )
            }

            composable<Display> { backStackEntry ->
                PhotoTransitionProvider(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    coordinator = photoTransitionCoordinator,
                ) {
                    val display = backStackEntry.toRoute<Display>()

                    val scrollToTopRequested by backStackEntry.savedStateHandle
                        .getStateFlow(DISPLAY_SCROLL_TO_TOP_KEY, false)
                        .collectAsStateWithLifecycle()

                    DisplayRoute(
                        scrollToTopRequested = scrollToTopRequested,
                        onScrollToTopHandled = {
                            backStackEntry.savedStateHandle[DISPLAY_SCROLL_TO_TOP_KEY] = false
                        },
                        onOpenPhotoUpload = dropUnlessResumed(lifecycleOwner = backStackEntry, block = openPhotoUpload),
                        onNavigateToBottomBar = { item -> navigateToBottomBar(backStackEntry, item) },
                        initialDate = display.date.toLocalDateOrNull(),
                        initialSort = PostSort.entries.firstOrNull {
                            it.name == display.sort
                        } ?: PostSort.RANDOM,
                        onOpenFeed = { post, dateLabel, topic, topicDate ->
                            if (backStackEntry.lifecycle.currentState != Lifecycle.State.RESUMED) {
                                false
                            } else if (sessionState is UserSessionState.Authenticated) {
                                navController.navigate(
                                    Feed(
                                        postId = post.id,
                                        authorId = post.authorId,
                                        originalImageUrl = post.originalImageUrl,
                                        thumbnailImageUrl = post.thumbnailImageUrl,
                                        signatureOriginalImageUrl = post.signatureOriginalImageUrl,
                                        signatureThumbnailImageUrl = post.signatureThumbnailImageUrl,
                                        contentDescription = post.contentDescription,
                                        title = post.title,
                                        likeCount = post.likeCount,
                                        isLiked = post.isLiked,
                                        dateLabel = dateLabel,
                                        topic = topic,
                                        topicDate = topicDate?.toString(),
                                        isOwnedByCurrentUser = post.isOwnedByCurrentUser,
                                    ),
                                )
                                true
                            } else {
                                showToast(DISPLAY_FEED_LOGIN_REQUIRED_MESSAGE)
                                false
                            }
                        },
                    )
                }
            }

            composable<Feed>(
                enterTransition = { fadeIn(tween(PHOTO_CONTENT_FADE_DURATION_MILLIS)) },
            ) { backStackEntry ->
                PhotoTransitionProvider(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    coordinator = photoTransitionCoordinator,
                ) {
                    val feed = backStackEntry.toRoute<Feed>()
                    DisposableEffect(backStackEntry) {
                        onDispose { photoTransitionCoordinator.clear(feed.postId) }
                    }

                    FeedRoute(
                        onAuthorClick = { authorId, signatureUrl, isMine ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.openAuthorPosts(authorId, signatureUrl, isMine, feed.sourceAuthorId)
                            }
                        },
                        postId = feed.postId.takeIf { feed.fetchDetail },
                        initialContent = FeedContentState.Success(
                            dateLabel = feed.dateLabel,
                            topic = feed.topic,
                            post = Post(
                                id = feed.postId,
                                authorId = feed.authorId,
                                originalImageUrl = feed.originalImageUrl,
                                thumbnailImageUrl = feed.thumbnailImageUrl,
                                signatureOriginalImageUrl = feed.signatureOriginalImageUrl,
                                signatureThumbnailImageUrl = feed.signatureThumbnailImageUrl,
                                contentDescription = feed.contentDescription,
                                title = feed.title,
                                likeCount = feed.likeCount,
                                isLiked = feed.isLiked,
                                isOwnedByCurrentUser = feed.isOwnedByCurrentUser,
                            ),
                            isLiked = feed.isLiked,
                            topicDate = feed.topicDate?.toLocalDateOrNull(),
                        ),
                        onNavigateBack = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navController.popBackStack()
                        },
                        onPostDeleted = { postId ->
                            showToast(POST_DELETED_MESSAGE)
                            navController.previousBackStackEntry?.savedStateHandle?.set(
                                POST_DELETED_KEY,
                                postId,
                            )
                            navController.popBackStack()
                        },
                    )
                }
            }

            composable<FeedById>(
                enterTransition = { fadeIn(tween(PHOTO_CONTENT_FADE_DURATION_MILLIS)) },
            ) { backStackEntry ->
                PhotoTransitionProvider(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    coordinator = photoTransitionCoordinator,
                ) {
                    val feed = backStackEntry.toRoute<FeedById>()
                    DisposableEffect(backStackEntry) {
                        onDispose { photoTransitionCoordinator.clear(feed.postId) }
                    }

                    FeedRoute(
                        onAuthorClick = { authorId, signatureUrl, isMine ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.openAuthorPosts(authorId, signatureUrl, isMine)
                            }
                        },
                        postId = feed.postId,
                        entryThumbnailImageUrl = feed.thumbnailImageUrl,
                        isOwnedByCurrentUser = feed.isOwnedByCurrentUser,
                        openAiReviewResult = feed.openAiReviewResult,
                        onNavigateBack = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navController.popBackStack()
                        },
                        onPostDeleted = { postId ->
                            showToast(POST_DELETED_MESSAGE)
                            navController.previousBackStackEntry?.savedStateHandle?.set(
                                POST_DELETED_KEY,
                                postId,
                            )
                            navController.popBackStack()
                        },
                    )
                }
            }

            composable<AuthorPosts> { backStackEntry ->
                PhotoTransitionProvider(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    coordinator = photoTransitionCoordinator,
                ) {
                    val author = backStackEntry.toRoute<AuthorPosts>()
                    val isMine = author.isMineFor(sessionState)
                    val removedPostId by backStackEntry.savedStateHandle
                        .getStateFlow<String?>(POST_DELETED_KEY, null)
                        .collectAsStateWithLifecycle()
                    AuthorPostsRoute(
                        authorId = author.authorId,
                        removedPostId = removedPostId,
                        signatureThumbnailImageUrl = author.signatureThumbnailImageUrl,
                        isMine = isMine,
                        onNavigateBack = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                            navController.popBackStack()
                        },
                        onPhotoClick = { post, dateLabel, topic, topicDate ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.navigate(
                                    Feed(
                                        postId = post.id,
                                        authorId = author.authorId,
                                        sourceAuthorId = author.authorId,
                                        originalImageUrl = post.originalImageUrl,
                                        thumbnailImageUrl = post.thumbnailImageUrl,
                                        signatureOriginalImageUrl = author.signatureThumbnailImageUrl.orEmpty(),
                                        signatureThumbnailImageUrl = author.signatureThumbnailImageUrl,
                                        contentDescription = post.contentDescription,
                                        title = null,
                                        likeCount = post.likeCount,
                                        isLiked = post.isLiked,
                                        dateLabel = dateLabel,
                                        topic = topic,
                                        topicDate = topicDate.toString(),
                                        isOwnedByCurrentUser = isMine,
                                    ),
                                )
                            }
                        },
                        onLoginRequired = {
                            pendingAuthorPosts = Json.encodeToString(author)
                            navigateToLogin()
                        },
                    )
                }
            }

            composable<Record> { backStackEntry ->
                val recordViewModel: RecordViewModel = hiltViewModel()
                val recordUiState by recordViewModel.uiState.collectAsStateWithLifecycle()
                val recordLifecycleState by backStackEntry.lifecycle.currentStateAsState()

                // 모드 전환과 피드에서 돌아오는 시점에 현재 모드의 참여 시간을 구분한다.
                LaunchedEffect(recordUiState.photoStackStyle, recordLifecycleState) {
                    if (recordLifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
                    analyticsTracker.trackScreenView(
                        screenName = when (recordUiState.photoStackStyle) {
                            RecordPhotoStackStyle.PILLARS -> "record_scroll"
                            RecordPhotoStackStyle.BOOK -> "record_book"
                        },
                        screenClass = "Record",
                    )
                }

                PhotoTransitionProvider(
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = this,
                    coordinator = photoTransitionCoordinator,
                ) {
                    val deletedPostId by backStackEntry.savedStateHandle
                        .getStateFlow<String?>(POST_DELETED_KEY, null)
                        .collectAsStateWithLifecycle()

                    val selectedDate by backStackEntry.savedStateHandle
                        .getStateFlow<String?>(RECORD_SELECTED_DATE_KEY, null)
                        .collectAsStateWithLifecycle()

                    RecordRoute(
                        viewModel = recordViewModel,
                        requestedDate = selectedDate?.let(LocalDate::parse),
                        onRequestedDateConsumed = {
                            backStackEntry.savedStateHandle[RECORD_SELECTED_DATE_KEY] = null
                        },
                        onOpenPhotoUpload = dropUnlessResumed(lifecycleOwner = backStackEntry, block = openPhotoUpload),
                        onNavigateToBottomBar = { item -> navigateToBottomBar(backStackEntry, item) },
                        onOpenFeed = { postId, thumbnailImageUrl ->
                            if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                                navController.navigate(
                                    FeedById(
                                        postId = postId,
                                        isOwnedByCurrentUser = true,
                                        thumbnailImageUrl = thumbnailImageUrl,
                                    ),
                                )
                            }
                        },
                        onNavigateToLogin = dropUnlessResumed(lifecycleOwner = backStackEntry, block = navigateToLogin),
                        deletedPostId = deletedPostId,
                        onDeletedPostConsumed = {
                            backStackEntry.savedStateHandle[POST_DELETED_KEY] = null
                        },
                    )
                }
            }

            composable<Settings> { backStackEntry ->
                val updatedSignatureUrl by backStackEntry.savedStateHandle
                    .getStateFlow<String?>(SETTINGS_SIGNATURE_UPDATED_KEY, null)
                    .collectAsStateWithLifecycle()

                SettingsRoute(
                    signatureUpdateUrl = updatedSignatureUrl,
                    onSignatureUpdateConsumed = {
                        backStackEntry.savedStateHandle[SETTINGS_SIGNATURE_UPDATED_KEY] = null
                    },
                    onNavigateToSignature = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.navigate(ChangeSignature)
                    },
                    onOpenPrivacyPolicy = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        legalDocumentLauncher.open(LegalDocument.PRIVACY_POLICY)
                    },
                    onOpenTerms = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        legalDocumentLauncher.open(LegalDocument.TERMS_OF_SERVICE)
                    },
                    onOpenFeedback = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        if (sessionState is UserSessionState.Authenticated) {
                            navController.navigate(FeedbackList) { launchSingleTop = true }
                        } else {
                            showToast(FEEDBACK_LOGIN_REQUIRED_MESSAGE)
                        }
                    },
                    onOpenNotificationSettings = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.navigate(NotificationSettings) { launchSingleTop = true }
                    },
                    onNavigateToBottomBar = { item -> navigateToBottomBar(backStackEntry, item) },
                    onOpenPhotoUpload = dropUnlessResumed(lifecycleOwner = backStackEntry, block = openPhotoUpload),
                )
            }

            composable<FeedbackList> { backStackEntry ->
                val refreshRequested by backStackEntry.savedStateHandle
                    .getStateFlow(FEEDBACK_LIST_REFRESH_KEY, false)
                    .collectAsStateWithLifecycle()

                FeedbackListRoute(
                    refreshRequested = refreshRequested,
                    onRefreshConsumed = {
                        backStackEntry.savedStateHandle[FEEDBACK_LIST_REFRESH_KEY] = false
                    },
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onComposeClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.navigate(Feedback) { launchSingleTop = true }
                    },
                    onInquiryClick = { feedbackId ->
                        if (backStackEntry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                            navController.navigate(FeedbackDetail(feedbackId)) { launchSingleTop = true }
                        }
                    },
                    onReauthenticationRequired = onReauthenticationRequired,
                )
            }

            composable<NotificationSettings> { backStackEntry ->
                NotificationSettingsRoute(
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                )
            }

            composable<Feedback> { backStackEntry ->
                FeedbackRoute(
                    onBack = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onSubmitted = {
                        showToast(FEEDBACK_SUBMITTED_MESSAGE)
                        navController.returnToFeedbackList<Feedback>()
                    },
                    onReauthenticationRequired = onReauthenticationRequired,
                )
            }

            composable<FeedbackDetail> { backStackEntry ->
                val detail = backStackEntry.toRoute<FeedbackDetail>()
                FeedbackDetailRoute(
                    feedbackId = detail.feedbackId,
                    onBackClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onNotFound = { message ->
                        showToast(message)
                        navController.returnToFeedbackList<FeedbackDetail>()
                    },
                    onDeleted = { navController.returnToFeedbackList<FeedbackDetail>() },
                    onReauthenticationRequired = onReauthenticationRequired,
                )
            }

            composable<PhotoUpload> { backStackEntry ->
                val upload = backStackEntry.toRoute<PhotoUpload>()
                PhotoUploadRoute(
                    topicDate = LocalDate.parse(upload.topicDate),
                    onBack = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.popBackStack()
                    },
                    onReauthenticationRequired = onReauthenticationRequired,
                    sharedImage = upload.sharedImage,
                    // 맨 위에 있는 업로드 화면만 새로 공유한 사진을 받는다.
                    incomingSharedImage = pendingSharedImage.takeIf {
                        currentBackStackEntry?.id == backStackEntry.id
                    },
                    onIncomingSharedImageTaken = pendingSharedPhoto::consume,
                    onSubmitted = { submission ->
                        navController.navigate(
                            PhotoUploadSuccess(
                                imageModel = submission.imageModel,
                                caption = submission.caption,
                                date = submission.content.date
                                    .toString(),
                                topic = submission.content.topic,
                                moderationStatus = submission.content.moderationStatus,
                                quarterTurns = submission.edit.quarterTurns,
                                straightenDegrees = submission.edit.straightenDegrees,
                                cropCenterX = submission.edit.crop.centerX,
                                cropCenterY = submission.edit.crop.centerY,
                                cropWidth = submission.edit.crop.width,
                                cropHeight = submission.edit.crop.height,
                                filter = submission.edit.filter.name,
                                exposure = submission.edit.adjustments.exposure,
                                contrast = submission.edit.adjustments.contrast,
                                highlights = submission.edit.adjustments.highlights,
                                shadows = submission.edit.adjustments.shadows,
                                blackPoint = submission.edit.adjustments.blackPoint,
                                saturation = submission.edit.adjustments.saturation,
                                warmth = submission.edit.adjustments.warmth,
                            ),
                        ) {
                            popUpTo<PhotoUpload> { inclusive = true }
                        }
                    },
                )
            }

            composable<PhotoUploadSuccess> { backStackEntry ->
                val success = backStackEntry.toRoute<PhotoUploadSuccess>()

                PhotoUploadSuccessScreen(
                    imageModel = success.imageModel,
                    edit = success.toPhotoEdit(),
                    caption = success.caption,
                    content = PhotoUploadSuccessContent(
                        date = LocalDate.parse(success.date),
                        topic = success.topic,
                        moderationStatus = success.moderationStatus,
                    ),
                    // 홈 맨 위 카드에서 방금 올린 사진을 바로 보여 주므로 전시 대신 홈으로 돌아간다(#1049).
                    onConfirmClick = dropUnlessResumed(lifecycleOwner = backStackEntry) {
                        navController.navigate(Home) {
                            popUpTo<Home> { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    }
}

private fun PhotoUploadSuccess.toPhotoEdit() = PhotoEdit(
    quarterTurns = quarterTurns,
    straightenDegrees = straightenDegrees,
    crop = CropWindow(
        centerX = cropCenterX,
        centerY = cropCenterY,
        width = cropWidth,
        height = cropHeight,
    ),
    filter = PhotoFilter.entries.firstOrNull { it.name == filter } ?: PhotoFilter.Original,
    // 성공 화면은 결과만 보여 주므로 적용한 값을 직접 정한 값으로 옮긴다.
    adjustmentLayers = PhotoAdjustmentLayers.manualOnly(
        PhotoAdjustments(
            exposure = exposure,
            contrast = contrast,
            highlights = highlights,
            shadows = shadows,
            blackPoint = blackPoint,
            saturation = saturation,
            warmth = warmth,
        ),
    ),
)

private fun NavHostController.openNotificationTarget(item: NotificationItemUiState) {
    openNotificationTarget(
        type = item.type,
        sourceType = item.sourceType,
        sourceId = item.sourceId,
        notificationId = item.id,
    )
}

internal fun NavHostController.openNotificationTarget(
    type: String?,
    sourceType: String?,
    sourceId: String?,
    notificationId: String?,
) {
    openNotificationTarget(notificationTargetOf(type, sourceType, sourceId, notificationId))
}

/**
 * 푸시로 [target]을 연다. 쌓을 화면 순서는 [pushNotificationRouteOf]가 정한다.
 * 예: 답변 푸시면 고객센터 목록 → 문의 상세(F)를 차례로 쌓는다.
 */
internal fun NavHostController.openPushNotificationTarget(target: NotificationTarget) {
    pushNotificationRouteOf(target).forEach(::openNotificationTarget)
}

/** [NotificationTarget]을 실제 목적지로 옮긴다. 열 곳의 결정은 [notificationTargetOf]가 한다. */
private fun NavHostController.openNotificationTarget(target: NotificationTarget) {
    when (target) {
        NotificationTarget.TodayHome -> {
            navigate(Home) {
                popUpTo<Home>()
                launchSingleTop = true
            }
        }

        is NotificationTarget.Post -> if (target.openAiReviewResult) {
            val samePostFeedId = currentBackStackEntry
                ?.takeIf { it.feedPostId() == target.postId }
                ?.destination
                ?.id
            navigate(
                FeedById(
                    postId = target.postId,
                    isOwnedByCurrentUser = true,
                    openAiReviewResult = true,
                ),
            ) {
                if (samePostFeedId != null) popUpTo(samePostFeedId) { inclusive = true }
            }
        } else {
            navigate(
                FeedById(
                    postId = target.postId,
                    isOwnedByCurrentUser = true,
                ),
            ) { launchSingleTop = true }
        }

        is NotificationTarget.NotificationDetail ->
            navigate(NotificationDetail(target.notificationId)) { launchSingleTop = true }

        is NotificationTarget.FeedbackInquiry ->
            navigate(FeedbackDetail(target.feedbackId)) { launchSingleTop = true }

        // 이미 고객센터 목록을 보고 있으면 하나 더 쌓지 않고, 상세에서 돌아왔을 때 답변 여부가 바뀌어 있게 새로고침을 걸어 둔다.
        // 새로 쌓은 목록은 처음 그려질 때 첫 페이지부터 불러온다.
        NotificationTarget.FeedbackList -> {
            val shownList = currentBackStackEntry?.takeIf { it.destination.hasRoute<FeedbackList>() }
            if (shownList != null) {
                shownList.savedStateHandle[FEEDBACK_LIST_REFRESH_KEY] = true
            } else {
                navigate(FeedbackList) {
                    popUpTo<FeedbackList> { inclusive = true }
                }
            }
        }

        NotificationTarget.NotificationList -> navigate(Notifications) { launchSingleTop = true }

        NotificationTarget.RecordTab -> navigateToPushTab(Record)

        NotificationTarget.SettingsTab -> navigateToPushTab(Settings)

        NotificationTarget.NotificationSettings -> navigate(NotificationSettings) { launchSingleTop = true }
    }
}

/**
 * 푸시로 탭([tab])을 연다. 하단 탭을 누를 때처럼 홈 위에 탭 하나만 두어 뒤로 가면 홈이다.
 * 탭을 누를 때와 달리 탭에 저장해 둔 하위 화면은 되살리지 않고 탭 첫 화면을 연다.
 * 그 탭의 이전 하위 화면은 버려서, 나중에 하단 탭으로 돌아와도 되살아나지 않는다. 다른 탭의 저장 상태는 그대로 둔다.
 */
private fun NavHostController.navigateToPushTab(tab: Any) {
    val isTabInBackStack = runCatching { getBackStackEntry(tab) }.isSuccess
    clearBackStack(tab)
    navigate(tab) {
        launchSingleTop = true
        popUpTo(Home) {
            // 같은 탭을 보던 중이면 그 하위 화면을 저장하지 않는다. 저장하면 하단 탭을 다시 누를 때 되살아난다.
            saveState = !isTabInBackStack
        }
    }
}

/**
 * 문의 작성·상세([T])를 닫고 고객센터 목록을 첫 페이지부터 다시 불러오게 한다.
 * 백스택에 목록이 있으면 그 목록으로 돌아가고, 답변 푸시로 상세에 바로 들어와 목록이 없으면 [T]를 목록으로 바꾼다.
 * 그래서 목록에서 뒤로 가면 푸시를 누르기 전 화면이다.
 */
private inline fun <reified T : Any> NavHostController.returnToFeedbackList() {
    val listEntry = runCatching { getBackStackEntry<FeedbackList>() }.getOrNull()
    if (listEntry != null) {
        listEntry.savedStateHandle[FEEDBACK_LIST_REFRESH_KEY] = true
        popBackStack<FeedbackList>(inclusive = false)
    } else {
        navigate(FeedbackList) {
            popUpTo<T> { inclusive = true }
            launchSingleTop = true
        }
    }
}

private fun NavBackStackEntry.feedPostId(): String? = when {
    destination.hasRoute<Feed>() -> toRoute<Feed>().postId
    destination.hasRoute<FeedById>() -> toRoute<FeedById>().postId
    else -> null
}

private fun NavHostController.navigateToBottomBar(
    item: ChalkakBottomBarItem,
    analyticsTracker: AnalyticsTracker,
) {
    if (item == ChalkakBottomBarItem.HOME && currentDestination?.hasRoute<Home>() == true) return

    if (item == ChalkakBottomBarItem.DISPLAY && currentDestination?.hasRoute<Display>() == true) {
        currentBackStackEntry?.savedStateHandle?.set(DISPLAY_SCROLL_TO_TOP_KEY, true)
        return
    }

    analyticsTracker.trackBottomNavigationSelection(item.analyticsName)

    val isDisplayOpenedFromRecord =
        currentDestination?.hasRoute<Display>() == true &&
            previousBackStackEntry?.destination?.hasRoute<Record>() == true
    if (isDisplayOpenedFromRecord) {
        if (item == ChalkakBottomBarItem.RECORD) {
            popBackStack()
            return
        }
        if (item == ChalkakBottomBarItem.DISPLAY) return

        popBackStack()
    }

    val destination = when (item) {
        ChalkakBottomBarItem.HOME -> Home
        ChalkakBottomBarItem.DISPLAY -> Display(date = "")
        ChalkakBottomBarItem.RECORD -> Record
        ChalkakBottomBarItem.SETTINGS -> Settings
    }

    navigate(destination) {
        launchSingleTop = true
        // Home is the retained root; restoring its saved stack can reopen the Display just popped.
        restoreState = item != ChalkakBottomBarItem.HOME
        popUpTo(Home) {
            saveState = true
        }
    }
}

private val ChalkakBottomBarItem.analyticsName: String
    get() = when (this) {
        ChalkakBottomBarItem.HOME -> "home"
        ChalkakBottomBarItem.DISPLAY -> "display"
        ChalkakBottomBarItem.RECORD -> "record"
        ChalkakBottomBarItem.SETTINGS -> "settings"
    }

private fun NavDestination.analyticsScreen(): AnalyticsScreen? = when {
    hasRoute<Login>() -> AnalyticsScreen(name = "login", screenClass = "Login")
    hasRoute<Terms>() -> AnalyticsScreen(name = "terms", screenClass = "Terms")
    hasRoute<OnboardingSignature>() -> OnboardingSignatureAnalyticsScreen
    hasRoute<ChangeSignature>() -> AnalyticsScreen(name = "change_signature", screenClass = "ChangeSignature")
    hasRoute<OnboardingSignaturePreview>() -> OnboardingSignaturePreviewAnalyticsScreen
    hasRoute<ChangeSignaturePreview>() -> ChangeSignaturePreviewAnalyticsScreen
    hasRoute<Home>() -> AnalyticsScreen(name = "home", screenClass = "Home")
    hasRoute<WebPage>() -> AnalyticsScreen(name = "issue", screenClass = "IssueWeb")
    hasRoute<Notifications>() -> AnalyticsScreen(name = "notifications", screenClass = "Notifications")
    hasRoute<NotificationDetail>() -> AnalyticsScreen(name = "notification_detail", screenClass = "NotificationDetail")
    hasRoute<AuthorPosts>() -> AnalyticsScreen(name = "author_posts", screenClass = "AuthorPosts")
    hasRoute<Display>() -> AnalyticsScreen(name = "display", screenClass = "Display")
    hasRoute<Feed>() || hasRoute<FeedById>() -> AnalyticsScreen(name = "feed", screenClass = "Feed")
    hasRoute<Settings>() -> AnalyticsScreen(name = "settings", screenClass = "Settings")
    hasRoute<NotificationSettings>() -> NotificationSettingsAnalyticsScreen
    hasRoute<Feedback>() -> AnalyticsScreen(name = "feedback", screenClass = "Feedback")
    hasRoute<FeedbackList>() -> AnalyticsScreen(name = "customer_support", screenClass = "FeedbackList")
    hasRoute<FeedbackDetail>() -> AnalyticsScreen(name = "feedback_detail", screenClass = "FeedbackDetail")
    hasRoute<PhotoUpload>() -> AnalyticsScreen(name = "photo_upload", screenClass = "PhotoUpload")
    hasRoute<PhotoUploadSuccess>() -> AnalyticsScreen(name = "photo_upload_success", screenClass = "PhotoUploadSuccess")
    else -> null
}

private fun LegalDocument.analyticsScreen(): AnalyticsScreen = when (this) {
    LegalDocument.PRIVACY_POLICY -> AnalyticsScreen(name = "privacy_policy", screenClass = "PrivacyPolicy")
    LegalDocument.TERMS_OF_SERVICE -> AnalyticsScreen(name = "terms_of_service", screenClass = "TermsOfService")
}

private data class AnalyticsScreen(
    val name: String,
    val screenClass: String,
)

private val OnboardingSignatureAnalyticsScreen = AnalyticsScreen(
    name = "onboarding_signature",
    screenClass = "OnboardingSignature",
)
private val OnboardingSignaturePreviewAnalyticsScreen = AnalyticsScreen(
    name = "onboarding_signature_preview",
    screenClass = "OnboardingSignaturePreview",
)
private val ChangeSignaturePreviewAnalyticsScreen = AnalyticsScreen(
    name = "change_signature_preview",
    screenClass = "ChangeSignaturePreview",
)

private val NotificationSettingsAnalyticsScreen = AnalyticsScreen(
    name = "notification_settings",
    screenClass = "NotificationSettings",
)

private const val SETTINGS_SIGNATURE_UPDATED_KEY = "settings_signature_updated"
private const val DISPLAY_SCROLL_TO_TOP_KEY = "display_scroll_to_top"
private const val RECORD_SELECTED_DATE_KEY = "record_selected_date"
private const val POST_DELETED_KEY = "post_deleted"
private const val POST_DELETED_MESSAGE = "게시물을 삭제했어요"
private const val DISPLAY_FEED_LOGIN_REQUIRED_MESSAGE = "게시물 피드를 보려면 로그인이 필요해요"
private const val RECORD_LOGIN_REQUIRED_MESSAGE = "기록을 보려면 로그인이 필요해요"
private const val FEEDBACK_LOGIN_REQUIRED_MESSAGE = "피드백을 보내려면 로그인이 필요해요"
private const val PUSH_LOGIN_REQUIRED_MESSAGE = "로그인하면 알림을 이어서 열어요"
private const val INVALID_SCREEN_PUSH_MESSAGE = "열 수 없는 알림이에요"
private const val HOME_BACK_EXIT_MESSAGE = "한 번 더 누르면 앱이 종료돼요"
private const val FEEDBACK_SUBMITTED_MESSAGE = "피드백을 보내주셔서 감사해요."
private const val FEEDBACK_LIST_REFRESH_KEY = "feedback_list_refresh"
private const val PUSH_PERMISSION_PROMPT_PREFS = "push_notification_permission_prompt"
private const val PUSH_PERMISSION_REQUESTED_KEY = "requested"

private fun Context.shouldRequestPushNotificationPermissionOnce(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED &&
        !getSharedPreferences(PUSH_PERMISSION_PROMPT_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PUSH_PERMISSION_REQUESTED_KEY, false)

private fun Context.markPushNotificationPermissionRequested() {
    getSharedPreferences(PUSH_PERMISSION_PROMPT_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(PUSH_PERMISSION_REQUESTED_KEY, true)
        .apply()
}

private class NavControllerReauthenticationHost(
    private val navController: NavHostController,
    private val context: Context,
) : ReauthenticationNavigationHost {
    override val isLoginOnTop: Boolean
        get() = navController.currentBackStackEntry
            ?.destination
            ?.hasRoute<Login>() == true

    override fun showLogin() {
        navController.navigate(Login) { launchSingleTop = true }
    }

    override fun returnToPreviousScreen() {
        navController.popBackStack()
    }

    override fun restartFromHome() {
        navController.navigate(Home) {
            popUpTo(navController.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }

    override fun moveAppToBackground() {
        context.findActivity()?.moveTaskToBack(true)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun NavHostController.navigateToPhotoUpload(
    topicDate: LocalDate,
    sharedImage: String? = null,
) {
    navigate(PhotoUpload(topicDate = topicDate.toString(), sharedImage = sharedImage)) {
        launchSingleTop = true
    }
}

// 로그인·약관·첫 서명 화면. 푸시와 공유 사진은 이 화면들이 끝날 때까지 기다린다.
private fun NavDestination.isSignInFlow(): Boolean =
    hasRoute<Login>() || hasRoute<Terms>() || hasRoute<OnboardingSignature>() || hasRoute<OnboardingSignaturePreview>()

// 업로드·업로드 완료 화면. 공유 사진은 이 화면들이 끝날 때까지 기다린다.
private fun NavDestination.isPhotoUploadFlow(): Boolean = hasRoute<PhotoUpload>() || hasRoute<PhotoUploadSuccess>()

// Both sides must settle together before Navigation resumes the returning screen's input.
private fun NavDestination.popFadeDurationMillis(): Int = if (hasRoute<Feed>() || hasRoute<FeedById>()) {
    PHOTO_TRANSITION_DURATION_MILLIS
} else {
    PHOTO_CONTENT_FADE_DURATION_MILLIS
}

private fun String.toLocalDateOrNull(): LocalDate? = runCatching {
    LocalDate.parse(this)
}.getOrNull()

private fun NavDestination.bottomBarItem(): ChalkakBottomBarItem? = when {
    hasRoute<Home>() -> ChalkakBottomBarItem.HOME
    hasRoute<Display>() -> ChalkakBottomBarItem.DISPLAY
    hasRoute<Record>() -> ChalkakBottomBarItem.RECORD
    hasRoute<Settings>() -> ChalkakBottomBarItem.SETTINGS
    else -> null
}

internal fun NavHostController.openAuthorPosts(
    authorId: String,
    signatureUrl: String?,
    isMine: Boolean,
    sourceAuthorId: String? = null,
) {
    if (authorId == sourceAuthorId) {
        popBackStack()
    } else {
        navigate(AuthorPosts(authorId, signatureUrl, isMine))
    }
}
