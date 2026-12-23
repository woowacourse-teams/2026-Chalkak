package com.stonefive.chalkak.core.share

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Intent·Uri가 Android 클래스라 Robolectric으로 돌린다.
@RunWith(RobolectricTestRunner::class)
class SharedImageIntentTest {
    @Test
    fun `공유 인텐트에서 이미지 URI 하나를 꺼낸다`() {
        // Given ACTION_SEND, type image/jpeg, EXTRA_STREAM content://media/1
        // When  인텐트를 해석한다
        // Then  content://media/1
        val intent = Intent(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://media/1"))

        assertEquals(Uri.parse("content://media/1"), sharedImageUriOf(intent, APP_PACKAGE))
    }

    @Test
    fun `이미지가 아니거나 URI가 없는 인텐트는 무시한다`() {
        // Given ACTION_SEND text/plain / ACTION_SEND image/* 인데 EXTRA_STREAM 없음 / ACTION_MAIN
        // When  인텐트를 해석한다
        // Then  셋 다 null
        val text = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://media/1"))
        val noStream = Intent(Intent.ACTION_SEND).setType("image/*")
        val main = Intent(Intent.ACTION_MAIN)

        assertEquals(listOf(null, null, null), listOf(text, noStream, main).map { sharedImageUriOf(it, APP_PACKAGE) })
    }

    @Test
    fun `최근 앱에서 다시 연 공유 인텐트는 무시한다`() {
        // Given 이미 처리한 공유 인텐트(ACTION_SEND image/jpeg, content://media/1)를 최근 앱에서 다시 연다
        // When  인텐트를 해석한다
        // Then  null(같은 사진으로 업로드를 다시 열지 않음)
        val intent = Intent(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://media/1"))
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)

        assertEquals(null, sharedImageUriOf(intent, APP_PACKAGE))
    }

    @Test
    fun `앱 내부 파일을 가리키는 공유 URI는 무시한다`() {
        // Given ACTION_SEND image/jpeg인데 EXTRA_STREAM이
        //       file:///data/data/com.stonefive.chalkak/shared_prefs/auth.xml /
        //       content://com.stonefive.chalkak.fileprovider/cache/a.jpg (찰캌 자체 FileProvider)
        // When  인텐트를 해석한다
        // Then  둘 다 null(다른 앱이 찰캌 내부 파일을 업로드하게 만들 수 없음)
        val uris = listOf(
            "file:///data/data/com.stonefive.chalkak/shared_prefs/auth.xml",
            "content://com.stonefive.chalkak.fileprovider/cache/a.jpg",
        ).map(Uri::parse)
        val intents = uris.map { uri ->
            Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
        }

        assertEquals(listOf(null, null), intents.map { sharedImageUriOf(it, APP_PACKAGE) })
    }

    @Test
    fun `사용자 번호를 붙이거나 authority가 없는 content URI는 무시한다`() {
        // Given ACTION_SEND image/jpeg인데 EXTRA_STREAM이
        //       content://0@com.stonefive.chalkak.fileprovider/photo-upload/a.jpg (사용자 번호를 붙인 자체 FileProvider) /
        //       content:///a.jpg (authority 없음)
        // When  인텐트를 해석한다
        // Then  둘 다 null
        val intents = listOf(
            "content://0@com.stonefive.chalkak.fileprovider/photo-upload/a.jpg",
            "content:///a.jpg",
        ).map { uri ->
            Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
        }

        assertEquals(listOf(null, null), intents.map { sharedImageUriOf(it, APP_PACKAGE) })
    }
}

private const val APP_PACKAGE = "com.stonefive.chalkak"
