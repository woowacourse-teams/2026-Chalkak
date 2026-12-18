package com.stonefive.chalkak.feature.signature

import androidx.compose.runtime.Immutable

@Immutable
data class SignaturePoint(
    val xRatio: Float,
    val yRatio: Float,
)

@Immutable
data class SignatureStroke(val points: List<SignaturePoint>)

/**
 * @property savedSignaturePng 저장(PNG 인코딩)을 마친 사인. 미리보기를 연 뒤 [SignatureViewModel.signatureSavedHandled]로 비운다.
 */
data class SignatureUiState(
    val strokes: List<SignatureStroke> = emptyList(),
    val isSubmitting: Boolean = false,
    val error: Throwable? = null,
    val savedSignaturePng: ByteArray? = null,
) {
    val hasSignature: Boolean
        get() = strokes.any { it.points.isNotEmpty() }

    val canSubmit: Boolean
        get() = hasSignature && !isSubmitting
}
