package com.stonefive.chalkak.core.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/**
 * 다른 앱의 공유(ACTION_SEND)로 받은 이미지 한 장의 URI를 꺼낸다. 이미지가 아니거나 URI가 없으면 null이다.
 * 최근 앱에서 다시 열면 처음 공유한 인텐트가 그대로 다시 온다. 이미 처리한 사진이라 다시 열지 않는다.
 *
 * 공유 인텐트는 어떤 앱이든 보낼 수 있다. file URI나 찰캌 자체 FileProvider URI를 받으면 다른 앱이 찰캌 내부 파일
 * (로그인 정보 등)을 캐시로 복사해 업로드하게 만들 수 있어, 다른 앱의 content URI만 받는다(#1116).
 */
fun sharedImageUriOf(
    intent: Intent?,
    appPackageName: String,
): Uri? {
    if (intent?.action != Intent.ACTION_SEND) return null
    if (intent.type?.startsWith(IMAGE_MIME_PREFIX) != true) return null
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return null
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    // content://0@<authority>처럼 사용자 번호를 붙여도 같은 provider로 열려서 번호를 떼고 본다.
    val authority = uri.authority
        ?.substringAfterLast('@')
        ?.takeIf { it.isNotEmpty() }
        ?: return null
    if (authority.startsWith(appPackageName)) return null
    return uri
}

private const val IMAGE_MIME_PREFIX = "image/"
