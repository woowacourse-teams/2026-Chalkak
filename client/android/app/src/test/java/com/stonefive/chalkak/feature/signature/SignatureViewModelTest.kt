package com.stonefive.chalkak.feature.signature

import com.stonefive.chalkak.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SignatureViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val encodedPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
    private val encoder = RecordingSignaturePngEncoder(encodedPng)
    private val viewModel = SignatureViewModel(encoder)

    @Test
    fun `사인을 그리기 전에는 제출할 수 없다`() {
        viewModel.onAction(SignatureUiAction.SubmitClicked)

        assertFalse(viewModel.uiState.value.canSubmit)
        assertEquals(0, encoder.encodeCount)
    }

    @Test
    fun `사인을 그리면 제출 가능하고 되돌리면 다시 비활성화된다`() {
        viewModel.drawSampleStroke()

        assertTrue(viewModel.uiState.value.canSubmit)

        viewModel.onAction(SignatureUiAction.UndoClicked)

        assertFalse(viewModel.uiState.value.hasSignature)
        assertFalse(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `전체 지우기는 모든 획을 제거한다`() {
        viewModel.drawSampleStroke()
        viewModel.drawSampleStroke()

        viewModel.onAction(SignatureUiAction.ClearClicked)

        assertTrue(
            viewModel.uiState.value.strokes
                .isEmpty(),
        )
    }

    @Test
    fun `제출하면 PNG를 생성하고 저장된 사인 상태에 담는다`() = runTest {
        viewModel.drawSampleStroke()

        viewModel.onAction(SignatureUiAction.SubmitClicked)

        assertEquals(1, encoder.encodeCount)
        assertArrayEquals(encodedPng, viewModel.uiState.value.savedSignaturePng)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `사인을 저장하면 화면 상태에 저장된 PNG가 담긴다`() {
        // Given 획 1개, 인코더가 [1, 2, 3]을 돌려줌
        // When  저장
        // Then  화면 상태의 저장된 사인이 [1, 2, 3], 저장 중 false
        val viewModel = SignatureViewModel(RecordingSignaturePngEncoder(byteArrayOf(1, 2, 3)))
        viewModel.drawSampleStroke()

        viewModel.onAction(SignatureUiAction.SubmitClicked)

        assertArrayEquals(byteArrayOf(1, 2, 3), viewModel.uiState.value.savedSignaturePng)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `저장된 사인을 처리하면 상태를 비우고 그린 획은 남는다`() {
        // Given 저장된 사인이 [1, 2, 3]인 화면
        // When  저장 처리 완료를 알린다
        // Then  저장된 사인이 null, 획 1개 그대로
        val viewModel = SignatureViewModel(RecordingSignaturePngEncoder(byteArrayOf(1, 2, 3)))
        viewModel.drawSampleStroke()
        viewModel.onAction(SignatureUiAction.SubmitClicked)
        assertArrayEquals(byteArrayOf(1, 2, 3), viewModel.uiState.value.savedSignaturePng)

        viewModel.signatureSavedHandled()

        assertNull(viewModel.uiState.value.savedSignaturePng)
        assertEquals(1, viewModel.uiState.value.strokes.size)
    }

    @Test
    fun `사인 인코딩이 실패하면 저장된 사인 없이 오류만 남는다`() {
        // Given 인코더가 예외를 던짐
        // When  저장
        // Then  저장된 사인 null, error가 그 예외, 저장 중 false
        val failure = IllegalStateException("인코딩 실패")
        val viewModel = SignatureViewModel(FailingSignaturePngEncoder(failure))
        viewModel.drawSampleStroke()

        viewModel.onAction(SignatureUiAction.SubmitClicked)

        assertNull(viewModel.uiState.value.savedSignaturePng)
        assertSame(failure, viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    private fun SignatureViewModel.drawSampleStroke() {
        onAction(SignatureUiAction.StrokeStarted(SignaturePoint(0.2f, 0.3f)))
        onAction(SignatureUiAction.StrokeMoved(SignaturePoint(0.7f, 0.8f)))
        onAction(SignatureUiAction.StrokeFinished)
    }
}

private class RecordingSignaturePngEncoder(private val result: ByteArray) : SignaturePngEncoder {
    var encodeCount = 0

    override fun encode(strokes: List<SignatureStroke>): ByteArray {
        encodeCount += 1
        return result
    }
}

private class FailingSignaturePngEncoder(private val error: Throwable) : SignaturePngEncoder {
    override fun encode(strokes: List<SignatureStroke>): ByteArray = throw error
}
