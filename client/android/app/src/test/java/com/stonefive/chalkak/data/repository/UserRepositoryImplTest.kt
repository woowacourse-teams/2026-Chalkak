package com.stonefive.chalkak.data.repository

import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionCredentials
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.signature.SignatureUploadResult
import com.stonefive.chalkak.data.remote.signature.SignatureUploader
import com.stonefive.chalkak.data.remote.user.UserDataSource
import com.stonefive.chalkak.data.remote.user.model.SignatureUpdateResponse
import com.stonefive.chalkak.data.remote.user.model.SignatureUploadResponse
import com.stonefive.chalkak.data.remote.user.model.UserSignatureResponse
import com.stonefive.chalkak.domain.model.AccountWithdrawalException
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.SignatureUpdateFailure
import com.stonefive.chalkak.domain.model.SignatureUpdateResult
import com.stonefive.chalkak.domain.model.UserProfile
import com.stonefive.chalkak.domain.model.UserProfileLoadException
import com.stonefive.chalkak.domain.model.UserProfileLoadFailure
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.InstagramConsentPreferenceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class UserRepositoryImplTest {
    private val userDataSource = FakeUserDataSource()
    private val signatureUploader = FakeUserSignatureUploader()
    private val sessionStore = FakeUserSessionStore()
    private val repository = UserRepositoryImpl(userDataSource, signatureUploader, sessionStore)

    @Test
    fun `탈퇴 성공에만 요청 계정의 동의 캐시를 제거한다`() = runTest {
        val cleared = mutableListOf<String>()
        val cache = object : InstagramConsentPreferenceRepository {
            override suspend fun get(userId: String): InstagramConsent? = null
            override suspend fun save(
                userId: String,
                consent: InstagramConsent,
            ) = Unit
            override suspend fun clear(userId: String) {
                cleared += userId
            }
        }
        val repository = UserRepositoryImpl(userDataSource, signatureUploader, sessionStore, cache)
        sessionStore.setAuthenticated()
        userDataSource.deleteAccountResult = ApiResult.Failure(ApiError.Network)
        runCatching { repository.withdraw() }
        assertEquals(emptyList<String>(), cleared)
        userDataSource.deleteAccountResult = ApiResult.Success(Unit)
        repository.withdraw()
        assertEquals(listOf("user-id"), cleared)
        assertEquals(UserSessionState.SignedOut, sessionStore.sessionState.value)
    }

    @Test
    fun `탈퇴에 성공하면 그 계정의 업로드를 취소하고 취소가 실패해도 로그아웃한다`() = runTest {
        // Given 올리던 사진이 있는 계정, 취소가 던지는 저장소
        // When  탈퇴에 한 번 실패하고 다시 성공한다
        // Then  성공했을 때만 로그인이 풀리기 전에 취소 1번, 취소가 실패해도 로그아웃
        val cancelled = mutableListOf<Pair<String, UserSessionState>>()
        val repository = UserRepositoryImpl(
            userDataSource,
            signatureUploader,
            sessionStore,
            uploadCanceller = { userId ->
                cancelled += userId to sessionStore.sessionState.value
                error("cancel failed")
            },
        )
        sessionStore.setAuthenticated()
        userDataSource.deleteAccountResult = ApiResult.Failure(ApiError.Network)
        runCatching { repository.withdraw() }
        assertEquals(0, cancelled.size)

        userDataSource.deleteAccountResult = ApiResult.Success(Unit)
        repository.withdraw()

        assertEquals(listOf("user-id" to UserSessionState.Authenticated("user-id")), cancelled)
        assertEquals(UserSessionState.SignedOut, sessionStore.sessionState.value)
    }

    @Test
    fun `사인 응답을 사용자 프로필로 변환한다`() = runTest {
        val profile = repository.getMySignature()

        assertEquals(
            UserProfile(
                signatureUrl = "original-signature-url",
                signatureThumbnailUrl = "thumbnail-signature-url",
            ),
            profile,
        )
    }

    @Test
    fun `서명 조회의 401 응답을 인증 오류로 변환한다`() = runTest {
        userDataSource.mySignatureResult = ApiResult.Failure(ApiError.Http(401, null))

        val error = runCatching { repository.getMySignature() }.exceptionOrNull()

        assertEquals(
            UserProfileLoadFailure.UNAUTHORIZED,
            (error as UserProfileLoadException).reason,
        )
    }

    @Test
    fun `사인 변경은 업로드 URL로 PNG를 업로드한 뒤 변경을 확정한다`() = runTest {
        val signaturePng = byteArrayOf(1, 2, 3)

        val result = repository.updateMySignature(signaturePng)

        assertEquals(
            SignatureUpdateResult.Success(
                UserProfile(
                    signatureUrl = "updated-signature-url",
                    signatureThumbnailUrl = "updated-signature-url",
                ),
            ),
            result,
        )
        assertEquals(signaturePng.toList(), signatureUploader.uploadedPng?.toList())
        assertEquals("upload-id", userDataSource.updatedUploadId)
    }

    @Test
    fun `사인 업로드가 실패하면 변경 확정을 호출하지 않는다`() = runTest {
        signatureUploader.result = SignatureUploadResult.NetworkFailure

        val result = repository.updateMySignature(byteArrayOf(1))

        assertEquals(
            SignatureUpdateResult.Failure(SignatureUpdateFailure.NETWORK_UNAVAILABLE),
            result,
        )
        assertEquals(null, userDataSource.updatedUploadId)
    }

    @Test
    fun `회원탈퇴 API 성공 후 세션을 삭제한다`() = runTest {
        sessionStore.setAuthenticated()

        repository.withdraw()

        assertEquals(1, userDataSource.deleteAccountCount)
        assertEquals(UserSessionState.SignedOut, sessionStore.sessionState.value)
    }

    @Test
    fun `회원탈퇴 API 실패 시 세션을 삭제하지 않는다`() = runTest {
        sessionStore.setAuthenticated()
        userDataSource.deleteAccountResult = ApiResult.Failure(ApiError.Network)

        val error = runCatching { repository.withdraw() }.exceptionOrNull()

        assertEquals(AccountWithdrawalException::class, error!!::class)
        assertEquals(UserSessionState.Authenticated("user-id"), sessionStore.sessionState.value)
    }
}

private class FakeUserDataSource : UserDataSource {
    var mySignatureResult: ApiResult<UserSignatureResponse> = ApiResult.Success(
        UserSignatureResponse(
            originalImageUrl = "original-signature-url",
            thumbnailImageUrl = "thumbnail-signature-url",
        ),
    )

    var updatedUploadId: String? = null
    var deleteAccountCount = 0
    var deleteAccountResult: ApiResult<Unit> = ApiResult.Success(Unit)

    override suspend fun getMySignature(): ApiResult<UserSignatureResponse> = mySignatureResult

    override suspend fun createSignatureUpload(): ApiResult<SignatureUploadResponse> = ApiResult.Success(
        SignatureUploadResponse(
            uploadId = "upload-id",
            uploadUrl = "https://example.com/upload",
            expiresInSeconds = 300,
        ),
    )

    override suspend fun updateSignature(signatureOriginalUploadId: String): ApiResult<SignatureUpdateResponse> {
        updatedUploadId = signatureOriginalUploadId
        return ApiResult.Success(SignatureUpdateResponse("updated-signature-url"))
    }

    override suspend fun deleteMyAccount(): ApiResult<Unit> {
        deleteAccountCount += 1
        return deleteAccountResult
    }
}

private class FakeUserSignatureUploader : SignatureUploader {
    var result: SignatureUploadResult = SignatureUploadResult.Success
    var uploadedPng: ByteArray? = null

    override suspend fun upload(
        uploadUrl: String,
        signaturePng: ByteArray,
    ): SignatureUploadResult {
        uploadedPng = signaturePng
        return result
    }
}

private class FakeUserSessionStore : SessionStore {
    private val mutableSessionState = MutableStateFlow<UserSessionState>(UserSessionState.SignedOut)
    private val mutableSession = MutableStateFlow<LocalSession>(LocalSession.SignedOut)

    override val session: StateFlow<LocalSession> = mutableSession
    override val sessionState: StateFlow<UserSessionState> = mutableSessionState

    fun setAuthenticated() {
        val credentials = SessionCredentials(
            userId = "user-id",
            accessToken = "access-token",
            expiresAtEpochSeconds = Long.MAX_VALUE,
            refreshToken = "refresh-token",
            refreshTokenExpiresAtEpochSeconds = Long.MAX_VALUE,
        )
        mutableSession.value = LocalSession.Authenticated(credentials)
        mutableSessionState.value = UserSessionState.Authenticated(credentials.userId)
    }

    override suspend fun continueAsGuest() {
        mutableSession.value = LocalSession.Guest
        mutableSessionState.value = UserSessionState.Guest
    }

    override suspend fun saveSession(credentials: SessionCredentials) {
        mutableSession.value = LocalSession.Authenticated(credentials)
        mutableSessionState.value = UserSessionState.Authenticated(credentials.userId)
    }

    override suspend fun updateTokens(credentials: SessionCredentials): Boolean {
        val current = (mutableSession.value as? LocalSession.Authenticated)?.credentials
        if (current == null || current.userId != credentials.userId) return false
        saveSession(credentials)
        return true
    }

    override suspend fun clear() {
        mutableSession.value = LocalSession.SignedOut
        mutableSessionState.value = UserSessionState.SignedOut
    }

    override suspend fun requireReauthentication(userId: String): Unit = error("unused")
}
