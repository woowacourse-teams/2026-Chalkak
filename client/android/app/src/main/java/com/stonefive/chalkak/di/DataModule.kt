package com.stonefive.chalkak.di

import android.content.Context
import androidx.credentials.CredentialManager
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.core.analytics.AnalyticsTracker
import com.stonefive.chalkak.core.analytics.FirebaseAnalyticsTracker
import com.stonefive.chalkak.core.appupdate.AppUpdateGateway
import com.stonefive.chalkak.core.appupdate.DisabledAppUpdateGateway
import com.stonefive.chalkak.core.appupdate.PlayAppUpdateGateway
import com.stonefive.chalkak.core.auth.GoogleIdTokenClient
import com.stonefive.chalkak.core.auth.KakaoIdTokenClient
import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.core.crash.FirebaseCrashReporter
import com.stonefive.chalkak.core.network.AndroidConnectivityObserver
import com.stonefive.chalkak.core.network.ConnectivityObserver
import com.stonefive.chalkak.core.notification.LocalNotificationPublisher
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.local.auth.UserSessionStore
import com.stonefive.chalkak.data.local.feed.SignatureHintStore
import com.stonefive.chalkak.data.local.instagramconsent.InstagramConsentPreferenceStore
import com.stonefive.chalkak.data.local.notification.LikePushMigrationStore
import com.stonefive.chalkak.data.local.notification.LocalNotificationPublisherImpl
import com.stonefive.chalkak.data.local.record.PhotoColorStore
import com.stonefive.chalkak.data.local.record.RecordPreferenceStore
import com.stonefive.chalkak.data.post.AndroidPhotoEditImageRepository
import com.stonefive.chalkak.data.post.AndroidPostImageEncoder
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.BackendNetwork
import com.stonefive.chalkak.data.remote.appversion.ServerAppUpdateGateway
import com.stonefive.chalkak.data.remote.auth.AuthDataSource
import com.stonefive.chalkak.data.remote.config.FirebaseAppConfigRepository
import com.stonefive.chalkak.data.remote.post.PostCreationRemoteDataSource
import com.stonefive.chalkak.data.remote.post.PostImageUploader
import com.stonefive.chalkak.data.remote.post.PostRemoteDataSource
import com.stonefive.chalkak.data.remote.signature.SignatureUploader
import com.stonefive.chalkak.data.remote.topic.TopicRemoteDataSource
import com.stonefive.chalkak.data.remote.user.UserDataSource
import com.stonefive.chalkak.data.repository.AuthRepositoryImpl
import com.stonefive.chalkak.data.repository.PostCreationRepositoryImpl
import com.stonefive.chalkak.data.repository.PostRepositoryImpl
import com.stonefive.chalkak.data.repository.UserRepositoryImpl
import com.stonefive.chalkak.data.upload.PhotoUploadCanceller
import com.stonefive.chalkak.data.upload.PhotoUploadJobStore
import com.stonefive.chalkak.data.upload.PhotoUploadQueueRepositoryImpl
import com.stonefive.chalkak.data.upload.PhotoUploadRunner
import com.stonefive.chalkak.data.upload.PhotoUploadScheduler
import com.stonefive.chalkak.data.upload.WorkManagerPhotoUploadScheduler
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.InstagramConsentPreferenceRepository
import com.stonefive.chalkak.domain.repository.LikePushMigrationRepository
import com.stonefive.chalkak.domain.repository.PhotoColorRepository
import com.stonefive.chalkak.domain.repository.PhotoEditImageRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PostCreationRepository
import com.stonefive.chalkak.domain.repository.RecordPreferenceRepository
import com.stonefive.chalkak.domain.repository.SignatureHintRepository
import com.stonefive.chalkak.domain.repository.UserRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * Context·BuildConfig·외부 SDK가 필요하거나 기본 인자가 있는 생성자를 Hilt에 알려 준다.
 * 앱 전체에서 하나만 두는 객체라 모두 @Singleton이다.
 */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    // 세션 저장소가 둘이 되면 같은 DataStore 파일을 두 곳이 열고 sessionMutex가 나뉜다(auth-session-expiry).
    @Provides
    @Singleton
    fun userSessionStore(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): UserSessionStore = UserSessionStore(context, scope)

    @Provides
    @Singleton
    fun firebaseAppConfigRepository(@ApplicationScope scope: CoroutineScope): FirebaseAppConfigRepository =
        FirebaseAppConfigRepository(
            scope = scope,
            minimumFetchIntervalSeconds = if (BuildConfig.DEBUG) 0L else REMOTE_CONFIG_FETCH_INTERVAL_SECONDS,
        )

    @Provides
    @Singleton
    fun authRepository(
        authDataSource: AuthDataSource,
        signatureUploader: SignatureUploader,
        sessionStore: SessionStore,
        uploadCanceller: PhotoUploadCanceller,
    ): AuthRepository = AuthRepositoryImpl(
        authDataSource = authDataSource,
        signatureUploader = signatureUploader,
        sessionStore = sessionStore,
        uploadCanceller = uploadCanceller,
    )

    @Provides
    @Singleton
    fun userRepository(
        instagramConsentPreferences: InstagramConsentPreferenceRepository,
        userDataSource: UserDataSource,
        signatureUploader: SignatureUploader,
        sessionStore: SessionStore,
        uploadCanceller: PhotoUploadCanceller,
    ): UserRepository = UserRepositoryImpl(
        instagramConsentPreferences = instagramConsentPreferences,
        userDataSource = userDataSource,
        signatureUploader = signatureUploader,
        sessionStore = sessionStore,
        uploadCanceller = uploadCanceller,
    )

    // 게시물 저장소와 업로드 진입 저장소는 이 객체 하나를 두 이름으로 나눠 쓴다(DataBindsModule).
    @Provides
    @Singleton
    fun postRepositoryImpl(
        remoteDataSource: PostRemoteDataSource,
        topicRemoteDataSource: TopicRemoteDataSource,
        @ApplicationScope scope: CoroutineScope,
    ): PostRepositoryImpl = PostRepositoryImpl(
        remoteDataSource = remoteDataSource,
        topicRemoteDataSource = topicRemoteDataSource,
        likeRequestScope = scope,
    )

    // 업로드한 사진은 이 저장소 하나에 두고 사진 올리기와 홈이 같이 본다.
    @Provides
    @Singleton
    fun uploadedPostPhotoStore(@ApplicationContext context: Context): UploadedPostPhotoStore =
        UploadedPostPhotoStore(directory = File(context.cacheDir, UPLOADED_POST_PHOTO_DIRECTORY))

    @Provides
    @Singleton
    fun postCreationRepository(
        @ApplicationContext context: Context,
        topicRemoteDataSource: TopicRemoteDataSource,
        uploadQueue: PhotoUploadQueueRepositoryImpl,
    ): PostCreationRepository {
        val preparedImageDirectory = File(context.noBackupFilesDir, PREPARED_POST_IMAGE_DIRECTORY)
        return PostCreationRepositoryImpl(
            topicRemoteDataSource = topicRemoteDataSource,
            imageEncoder = AndroidPostImageEncoder(
                contentResolver = context.contentResolver,
                cacheDir = preparedImageDirectory,
            ),
            uploadQueue = uploadQueue,
            preparedImageDirectory = preparedImageDirectory,
        )
    }

    @Provides
    @Singleton
    fun photoUploadJobStore(@ApplicationContext context: Context): PhotoUploadJobStore =
        PhotoUploadJobStore(directory = File(context.noBackupFilesDir, PHOTO_UPLOAD_JOB_DIRECTORY))

    @Provides
    @Singleton
    fun photoUploadScheduler(@ApplicationContext context: Context): PhotoUploadScheduler =
        WorkManagerPhotoUploadScheduler(context)

    // 대기 목록과 로그아웃 때의 취소는 이 객체 하나를 두 이름으로 나눠 쓴다(DataBindsModule).
    @Provides
    @Singleton
    fun photoUploadQueueRepositoryImpl(
        store: PhotoUploadJobStore,
        scheduler: PhotoUploadScheduler,
        sessionStore: SessionStore,
        crashReporter: CrashReporter,
    ): PhotoUploadQueueRepositoryImpl = PhotoUploadQueueRepositoryImpl(
        store = store,
        scheduler = scheduler,
        sessionStore = sessionStore,
        crashReporter = crashReporter,
    )

    @Provides
    @Singleton
    fun photoUploadRunner(
        @ApplicationContext context: Context,
        store: PhotoUploadJobStore,
        sessionStore: SessionStore,
        entryRepository: PhotoUploadEntryRepository,
        remoteDataSource: PostCreationRemoteDataSource,
        imageUploader: PostImageUploader,
        uploadedPhotoStore: UploadedPostPhotoStore,
        crashReporter: CrashReporter,
    ): PhotoUploadRunner = PhotoUploadRunner(
        store = store,
        sessionStore = sessionStore,
        entryRepository = entryRepository,
        remoteDataSource = remoteDataSource,
        imageUploader = imageUploader,
        imageEncoder = AndroidPostImageEncoder(
            contentResolver = context.contentResolver,
            cacheDir = File(context.cacheDir, REENCODED_UPLOAD_PHOTO_DIRECTORY),
        ),
        uploadedPhotoStore = uploadedPhotoStore,
        // 앱을 다시 켠 뒤에도 업로드 URL 만료를 계산해야 하므로 벽시계를 쓴다.
        clock = Clock.systemUTC(),
        crashReporter = crashReporter,
    )

    @Provides
    @Singleton
    fun appUpdateGateway(
        @ApplicationContext context: Context,
        network: BackendNetwork,
    ): AppUpdateGateway = ServerAppUpdateGateway(
        api = network.appVersionApi,
        currentVersion = BuildConfig.VERSION_NAME.substringBefore("-"),
        playGateway = if (BuildConfig.ENABLE_PLAY_APP_UPDATES) {
            PlayAppUpdateGateway(
                context,
            )
        } else {
            DisabledAppUpdateGateway()
        },
    )

    @Provides
    @Singleton
    fun googleIdTokenClient(@ApplicationContext context: Context): GoogleIdTokenClient = GoogleIdTokenClient(
        credentialManager = CredentialManager.create(context),
        serverClientId = BuildConfig.GOOGLE_SERVER_CLIENT_ID,
    )

    @Provides
    @Singleton
    fun kakaoIdTokenClient(): KakaoIdTokenClient = KakaoIdTokenClient()

    @Provides
    @Singleton
    fun analyticsTracker(@ApplicationContext context: Context): AnalyticsTracker = FirebaseAnalyticsTracker(context)

    @Provides
    @Singleton
    fun crashReporter(): CrashReporter = FirebaseCrashReporter()

    @Provides
    @Singleton
    fun connectivityObserver(@ApplicationContext context: Context): ConnectivityObserver =
        AndroidConnectivityObserver(context)

    @Provides
    @Singleton
    fun localNotificationPublisher(@ApplicationContext context: Context): LocalNotificationPublisher =
        LocalNotificationPublisherImpl(context)

    @Provides
    @Singleton
    fun photoEditImageRepository(@ApplicationContext context: Context): PhotoEditImageRepository =
        AndroidPhotoEditImageRepository(contentResolver = context.contentResolver)

    // 회원 저장소와 화면(인스타 동의)이 같은 객체를 쓴다.
    @Provides
    @Singleton
    fun instagramConsentPreferences(@ApplicationContext context: Context): InstagramConsentPreferenceRepository =
        InstagramConsentPreferenceStore(context)

    @Provides
    @Singleton
    fun signatureHintRepository(@ApplicationContext context: Context): SignatureHintRepository =
        SignatureHintStore(context)

    @Provides
    @Singleton
    fun recordPreferenceRepository(@ApplicationContext context: Context): RecordPreferenceRepository =
        RecordPreferenceStore(context)

    @Provides
    @Singleton
    fun photoColorRepository(@ApplicationContext context: Context): PhotoColorRepository = PhotoColorStore(context)

    @Provides
    @Singleton
    fun likePushMigrationRepository(@ApplicationContext context: Context): LikePushMigrationRepository =
        LikePushMigrationStore(context)
}

// 운영 앱이 원격 설정을 다시 받는 최소 간격. 근거는 docs/architecture/remote-config.md 참고.
private const val REMOTE_CONFIG_FETCH_INTERVAL_SECONDS = 60L * 60L

// 서버 처리 전 홈에 보여 줄 업로드 사진을 두는 캐시 하위 폴더
private const val UPLOADED_POST_PHOTO_DIRECTORY = "uploaded-post-photo"

// 올리기 전에 준비한 이미지를 두는 noBackupFilesDir 하위 폴더. 저장소가 만들어질 때 통째로 비우므로 다른 파일을 두지 않는다.
private const val PREPARED_POST_IMAGE_DIRECTORY = "prepared-post-image"

// 전시하기를 누른 사진과 입력을 업로드가 끝날 때까지 두는 noBackupFilesDir 하위 폴더. 앱을 다시 켜도 비우지 않는다.
private const val PHOTO_UPLOAD_JOB_DIRECTORY = "photo-upload-jobs"

// 서버 최대 크기가 줄었을 때 다시 인코딩한 사진을 작업 폴더로 옮기기 전에 잠시 두는 cacheDir 하위 폴더.
private const val REENCODED_UPLOAD_PHOTO_DIRECTORY = "photo-upload"
