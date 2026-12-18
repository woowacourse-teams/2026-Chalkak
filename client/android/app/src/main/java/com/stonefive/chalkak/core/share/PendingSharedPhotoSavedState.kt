package com.stonefive.chalkak.core.share

import android.os.Bundle

fun PendingSharedPhotoStore.saveTo(outState: Bundle) {
    outState.putString(PENDING_SHARED_PHOTO_STATE_KEY, pending.value)
}

fun PendingSharedPhotoStore.restoreFrom(savedState: Bundle) {
    restore(savedState.getString(PENDING_SHARED_PHOTO_STATE_KEY))
}

private const val PENDING_SHARED_PHOTO_STATE_KEY = "pending_shared_photo"
