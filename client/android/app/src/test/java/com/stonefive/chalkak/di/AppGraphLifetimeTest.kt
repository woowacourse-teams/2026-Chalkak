package com.stonefive.chalkak.di

import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.local.auth.UserSessionStore
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 실제 앱 그래프(main·debug의 Hilt 모듈 그대로)에서 꺼내 객체 수명을 본다.
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class AppGraphLifetimeTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var firstSessionStore: SessionStore

    @Inject
    lateinit var secondSessionStore: SessionStore

    @Inject
    lateinit var userSessionStore: UserSessionStore

    @Inject
    lateinit var postRepository: PostRepository

    @Inject
    lateinit var photoUploadEntryRepository: PhotoUploadEntryRepository

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun `세션 저장소는 앱 전체에서 하나만 만든다`() {
        // Given Hilt 앱 그래프
        // When  세션 저장소를 두 번 꺼낸다
        // Then  두 값이 같은 인스턴스
        assertSame(firstSessionStore, secondSessionStore)
        assertSame(firstSessionStore, userSessionStore)
    }

    @Test
    fun `게시물 저장소와 업로드 진입 저장소는 같은 객체다`() {
        // Given Hilt 앱 그래프
        // When  PostRepository와 PhotoUploadEntryRepository를 꺼낸다
        // Then  두 값이 같은 인스턴스
        assertSame(postRepository, photoUploadEntryRepository)
    }
}
