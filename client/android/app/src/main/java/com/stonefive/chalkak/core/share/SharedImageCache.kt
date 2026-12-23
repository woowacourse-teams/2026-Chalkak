package com.stonefive.chalkak.core.share

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.UUID

/**
 * 공유받은 URI의 읽기 권한은 공유한 화면이 끝나면 사라질 수 있어, 받는 즉시 앱 캐시로 복사한다.
 * 복사한 파일의 file URI를 돌려주고, 읽지 못하면 null이다. 하루 지난 복사본은 이때 지운다.
 */
fun Context.copySharedImageToCache(source: Uri): Uri? {
    val directory = File(cacheDir, SHARED_IMAGE_DIRECTORY).apply { mkdirs() }
    val expiredBefore = System.currentTimeMillis() - SHARED_IMAGE_RETENTION_MILLIS
    directory
        .listFiles()
        ?.filter { it.lastModified() < expiredBefore }
        ?.forEach(File::delete)

    val target = File(directory, "${UUID.randomUUID()}.img")
    val copied = runCatching {
        val input = contentResolver.openInputStream(source) ?: return@runCatching false
        input.use { stream -> target.outputStream().use(stream::copyTo) }
        target.length() > 0
    }.getOrDefault(false)
    if (!copied) {
        target.delete()
        return null
    }
    return Uri.fromFile(target)
}

private const val SHARED_IMAGE_DIRECTORY = "shared_images"
private const val SHARED_IMAGE_RETENTION_MILLIS = 24L * 60 * 60 * 1000
