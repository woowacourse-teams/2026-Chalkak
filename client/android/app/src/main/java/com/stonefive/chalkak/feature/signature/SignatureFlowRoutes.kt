package com.stonefive.chalkak.feature.signature

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

@Composable
fun OnboardingSignatureRoute(
    onPreviewRequested: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SignatureViewModel = hiltViewModel(),
) {
    SignatureEditorRoute(
        onSignatureSaved = onPreviewRequested,
        modifier = modifier,
        viewModel = viewModel,
    )
}

@Composable
fun ChangeSignatureRoute(
    onPreviewRequested: (ByteArray) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SignatureViewModel = hiltViewModel(),
) {
    SignatureEditorRoute(
        onSignatureSaved = onPreviewRequested,
        onBackClick = onBackClick,
        modifier = modifier,
        viewModel = viewModel,
    )
}
