package com.stonefive.chalkak

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HiltKonsistTest {
    // 개발자 도구 등 debug 전용 화면도 같은 규칙을 따른다.
    private val appScope by lazy {
        Konsist.scopeFromProject(moduleName = "app", sourceSetName = "main") +
            Konsist.scopeFromProject(moduleName = "app", sourceSetName = "debug")
    }

    // 객체를 만드는 쪽은 변형별 소스(release·localRelease)에도 있어서 AppContainer 검사는 모든 변형을 본다.
    private val allVariantScope by lazy {
        appScope +
            Konsist.scopeFromProject(moduleName = "app", sourceSetName = "release") +
            Konsist.scopeFromProject(moduleName = "app", sourceSetName = "localRelease")
    }

    private val viewModels: List<KoClassDeclaration> by lazy {
        appScope.classes().filter { it.hasParentWithName("ViewModel") }
    }

    @Test
    fun `의존성을 받는 ViewModel은 모두 Hilt로 만든다`() {
        // Given Factory를 쓰던 ViewModel 23개(main 22개, debug DeveloperToolsViewModel 1개)
        // When  아키텍처 검사를 돌린다
        // Then  23개 모두 @HiltViewModel이 붙어 있고, viewModelFactory를 쓰는 파일이 0개
        val found = viewModels.filter { it.name in FACTORY_VIEW_MODELS }
        assertEquals(FACTORY_VIEW_MODELS.sorted(), found.map { it.name }.sorted())

        val withoutHilt = found.filterNot { it.hasAnnotationWithName("HiltViewModel") }.map { it.name }
        assertTrue("@HiltViewModel이 없는 ViewModel:\n${withoutHilt.joinToString("\n")}", withoutHilt.isEmpty())

        val factoryFiles = appScope.files
            .filter { it.text.contains("viewModelFactory") }
            .map { it.path }
        assertTrue("viewModelFactory를 쓰는 파일:\n${factoryFiles.joinToString("\n")}", factoryFiles.isEmpty())
    }

    @Test
    fun `앱 코드에 AppContainer가 남지 않는다`() {
        // Given main·debug·release 소스
        // When  아키텍처 검사를 돌린다
        // Then  `AppContainer` 클래스 0개, `appContainer` 참조 0곳
        val appFiles = allVariantScope.files
        assertTrue("검사할 소스가 없다", appFiles.isNotEmpty())

        val containerClasses = allVariantScope
            .classes()
            .filter { it.name == "AppContainer" }
            .map { it.path }
        assertTrue("AppContainer 클래스:\n${containerClasses.joinToString("\n")}", containerClasses.isEmpty())

        val references = appFiles
            .filter { APP_CONTAINER_REFERENCE.containsMatchIn(it.text) }
            .map { it.path }
        assertTrue("appContainer 참조:\n${references.joinToString("\n")}", references.isEmpty())
    }

    @Test
    fun `의존성이 없는 ViewModel은 Hilt 대상에서 빠진다`() {
        // Given 생성자 인자가 없는 FilterViewModel, RecordStackImageStore
        // When  아키텍처 검사를 돌린다
        // Then  두 클래스는 @HiltViewModel 없이 검사를 통과한다
        val noArgViewModels = viewModels.filter { it.name in NO_ARG_VIEW_MODELS }
        assertEquals(NO_ARG_VIEW_MODELS.sorted(), noArgViewModels.map { it.name }.sorted())
        noArgViewModels.forEach { viewModel ->
            assertTrue(
                "${viewModel.name}의 생성자 인자",
                viewModel.primaryConstructor
                    ?.parameters
                    .isNullOrEmpty(),
            )
            assertTrue("${viewModel.name}에 @HiltViewModel", !viewModel.hasAnnotationWithName("HiltViewModel"))
        }

        val missingHilt = viewModels
            .filterNot { it.name in NO_ARG_VIEW_MODELS }
            .filterNot { it.hasAnnotationWithName("HiltViewModel") }
            .map { it.name }
        assertTrue("@HiltViewModel이 없는 ViewModel:\n${missingHilt.joinToString("\n")}", missingHilt.isEmpty())
    }

    private companion object {
        val APP_CONTAINER_REFERENCE = Regex("\\bappContainer\\b")

        val NO_ARG_VIEW_MODELS = listOf("FilterViewModel", "RecordStackImageStore")

        val FACTORY_VIEW_MODELS = listOf(
            "AuthGateViewModel",
            "AuthorPostsViewModel",
            "DeveloperToolsViewModel",
            "DisplayViewModel",
            "FeedViewModel",
            "FeedbackDetailViewModel",
            "FeedbackListViewModel",
            "FeedbackViewModel",
            "HomeViewModel",
            "LoginViewModel",
            "NotificationDetailViewModel",
            "NotificationSettingsViewModel",
            "NotificationViewModel",
            "PhotoEditViewModel",
            "PhotoUploadEntryGateViewModel",
            "PhotoUploadViewModel",
            "RecordViewModel",
            "SettingsViewModel",
            "SignUpViewModel",
            "SignatureChangeViewModel",
            "SignatureViewModel",
            "TodayViewModel",
            "VersionGateViewModel",
        )
    }
}
