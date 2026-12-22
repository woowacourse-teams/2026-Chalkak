package com.stonefive.chalkak.feature.record

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.AuthorPostsPage
import com.stonefive.chalkak.domain.model.HomeFailure
import com.stonefive.chalkak.domain.model.HomeLike
import com.stonefive.chalkak.domain.model.HomeQuery
import com.stonefive.chalkak.domain.model.HomeResult
import com.stonefive.chalkak.domain.model.PhotoColor
import com.stonefive.chalkak.domain.model.PostCalendar
import com.stonefive.chalkak.domain.model.PostCalendarItem
import com.stonefive.chalkak.domain.model.PostContent
import com.stonefive.chalkak.domain.model.PostDetail
import com.stonefive.chalkak.domain.model.PostPage
import com.stonefive.chalkak.domain.model.PostStatus
import com.stonefive.chalkak.domain.model.SignatureUpdateResult
import com.stonefive.chalkak.domain.model.UserProfile
import com.stonefive.chalkak.domain.repository.PhotoColorRepository
import com.stonefive.chalkak.domain.repository.PostRepository
import com.stonefive.chalkak.domain.repository.RecordPreferenceRepository
import com.stonefive.chalkak.domain.repository.UserRepository
import com.stonefive.chalkak.feature.record.component.RecordPhotoStackStyle
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var repository: FakePostRepository
    private lateinit var viewModel: RecordViewModel

    @Before
    fun setUp() {
        repository = FakePostRepository()
        viewModel = RecordViewModel(
            repository = repository,
            initialMonth = RecordTestMonth,
            latestMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
        )
    }

    @Test
    fun `재조회 실패로 이전 화면을 복구해도 새로 선택한 날짜와 저장값을 유지한다`() = runTest {
        for (throws in listOf(false, true)) {
            val handle = SavedStateHandle()
            val restoredRepository = FakePostRepository()
            val original = RecordViewModel(
                restoredRepository,
                initialMonth = RecordTestMonth,
                currentMonthProvider = { RecordLatestMonth },
                savedStateHandle = handle,
            )
            advanceUntilIdle()
            val gate = CompletableDeferred<HomeResult<PostCalendar>>()
            restoredRepository.pendingCalendarResult = gate
            original.revalidate()
            advanceUntilIdle()
            original.selectDate(RecordTestMonth.atDay(2))

            if (throws) {
                gate.completeExceptionally(IllegalStateException("network"))
            } else {
                gate.complete(HomeResult.Failure(HomeFailure.Network))
            }
            advanceUntilIdle()

            assertEquals(RecordTestMonth.atDay(2), original.uiState.value.selectedDate)
            assertEquals(RecordTestMonth.atDay(2).toString(), handle.get<String>("record_selected_date"))
        }
    }

    @Test
    fun `월별 기록 조회가 취소되면 오류 메시지를 만들지 않는다`() = runTest {
        advanceUntilIdle()
        repository.pendingCalendarResult = CompletableDeferred()
        viewModel.revalidate()
        advanceUntilIdle()

        viewModel.viewModelScope.cancel()
        advanceUntilIdle()

        assertEquals(null, viewModel.uiState.value.pendingMessage)
        assertEquals(null, viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `기록 연월 목록 조회가 취소되면 오류 메시지를 만들지 않는다`() = runTest {
        advanceUntilIdle()
        repository.pendingMonthsResult = CompletableDeferred()
        viewModel.revalidate()
        advanceUntilIdle()

        viewModel.viewModelScope.cancel()
        advanceUntilIdle()

        assertEquals(null, viewModel.uiState.value.pendingMessage)
        assertEquals(null, viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `재조회 중 선택한 날짜는 응답 후에도 유지한다`() = runTest {
        advanceUntilIdle()
        val response = repository.getPostCalendar(RecordTestMonth)
        val gate = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = gate
        viewModel.revalidate()
        advanceUntilIdle()

        viewModel.selectDate(RecordTestMonth.atDay(2))
        gate.complete(response)
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun `피드로 연 날짜는 돌아와 재검증해도 다시 펼치고 그다음 재검증부터는 최신 날짜를 고른다`() = runTest {
        advanceUntilIdle()
        assertEquals(RecordTestMonth.atDay(5), viewModel.uiState.value.selectedDate)

        viewModel.keepDateOnReturn(RecordTestMonth.atDay(2))
        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)

        viewModel.revalidate()
        advanceUntilIdle()
        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)

        viewModel.revalidate()
        advanceUntilIdle()
        assertEquals(RecordTestMonth.atDay(5), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun `복원한 선택 날짜가 게시물에 있으면 최신 날짜보다 우선한다`() = runTest {
        val handle = SavedStateHandle(
            mapOf(
                "record_month" to RecordTestMonth.toString(),
                "record_selected_date" to RecordTestMonth.atDay(2).toString(),
            ),
        )
        val restored = RecordViewModel(
            FakePostRepository(),
            initialMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2), restored.uiState.value.selectedDate)
    }

    @Test
    fun `선택 날짜를 저장하고 새 ViewModel에서 복원한다`() = runTest {
        val handle = SavedStateHandle()
        val original = RecordViewModel(
            FakePostRepository(),
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        original.selectDate(RecordTestMonth.atDay(2))

        val snapshot = handle.keys().associateWith { handle.get<Any?>(it) }
        val restored = RecordViewModel(
            FakePostRepository(),
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = SavedStateHandle(snapshot),
        )
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2).toString(), handle.get<String>("record_selected_date"))
        assertEquals(RecordTestMonth.atDay(2), restored.uiState.value.selectedDate)
    }

    @Test
    fun `복원 날짜가 없거나 다른 달이거나 잘못된 값이면 기존 날짜를 선택한다`() = runTest {
        for (savedDate in listOf(
            "invalid",
            RecordTestMonth.atDay(3).toString(),
            RecordLatestMonth.atDay(1).toString(),
        )) {
            val handle = SavedStateHandle(mapOf("record_selected_date" to savedDate))
            val restored = RecordViewModel(
                FakePostRepository(),
                initialMonth = RecordTestMonth,
                currentMonthProvider = { RecordLatestMonth },
                savedStateHandle = handle,
            )
            advanceUntilIdle()

            assertEquals(RecordTestMonth.atDay(5), restored.uiState.value.selectedDate)
            assertEquals(RecordTestMonth.atDay(5).toString(), handle.get<String>("record_selected_date"))
        }
    }

    @Test
    fun `조회 중과 실패 후 재시도에도 복원 날짜를 잃지 않는다`() = runTest {
        val gate = CompletableDeferred<HomeResult<PostCalendar>>()
        val restoredRepository = FakePostRepository().apply { pendingCalendarResult = gate }
        val savedDate = RecordTestMonth.atDay(2).toString()
        val handle = SavedStateHandle(mapOf("record_selected_date" to savedDate))
        val restored = RecordViewModel(
            restoredRepository,
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        assertEquals(savedDate, handle.get<String>("record_selected_date"))

        gate.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
        assertEquals(savedDate, handle.get<String>("record_selected_date"))
        restoredRepository.pendingCalendarResult = null
        restored.retryCurrentMonth()
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2), restored.uiState.value.selectedDate)
    }

    @Test
    fun `빈 달 응답은 저장된 선택 날짜를 제거한다`() = runTest {
        val emptyMonth = RecordTestMonth.minusMonths(1)
        val handle = SavedStateHandle(mapOf("record_selected_date" to emptyMonth.atDay(2).toString()))
        val restored = RecordViewModel(
            FakePostRepository(),
            initialMonth = emptyMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()

        assertEquals(null, restored.uiState.value.selectedDate)
        assertEquals(null, handle.get<String>("record_selected_date"))
    }

    @Test
    fun `선택한 게시물을 삭제하면 저장 날짜도 다음 게시물로 바뀐다`() = runTest {
        val handle = SavedStateHandle()
        val original = RecordViewModel(
            FakePostRepository(),
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        original.selectDate(RecordTestMonth.atDay(2))
        original.removeDeletedPost("post-2")

        assertEquals(RecordTestMonth.atDay(5).toString(), handle.get<String>("record_selected_date"))
    }

    @Test
    fun `저장된 월을 초기 월보다 우선해서 조회한다`() = runTest {
        val restoredRepository = FakePostRepository()
        val handle = SavedStateHandle(mapOf("record_month" to RecordTestMonth.toString()))
        val restored = RecordViewModel(
            restoredRepository,
            initialMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()

        assertEquals(RecordTestMonth, restored.uiState.value.month)
        assertEquals(listOf(RecordTestMonth), restoredRepository.requests)
    }

    @Test
    fun `월 이동을 저장하고 새 ViewModel에서 복원한다`() = runTest {
        val handle = SavedStateHandle()
        val original = RecordViewModel(
            FakePostRepository(),
            initialMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        original.moveToPreviousMonth()
        advanceUntilIdle()

        val restoredRepository = FakePostRepository()
        val restored = RecordViewModel(
            restoredRepository,
            initialMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = SavedStateHandle(mapOf("record_month" to handle.get<String>("record_month"))),
        )
        advanceUntilIdle()

        assertEquals(RecordTestMonth.toString(), handle.get<String>("record_month"))
        assertEquals(RecordTestMonth, restored.uiState.value.month)
        assertEquals(listOf(RecordTestMonth), restoredRepository.requests)
    }

    @Test
    fun `잘못된 저장 월은 기존 초기 월로 조회한다`() = runTest {
        val restoredRepository = FakePostRepository()
        val restored = RecordViewModel(
            restoredRepository,
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = SavedStateHandle(mapOf("record_month" to "invalid")),
        )
        advanceUntilIdle()

        assertEquals(RecordTestMonth, restored.uiState.value.month)
        assertEquals(listOf(RecordTestMonth), restoredRepository.requests)
    }

    @Test
    fun `월 조회가 실패해도 선택한 월은 저장한다`() = runTest {
        val restoredRepository = FakePostRepository().apply { failureMonth = RecordTestMonth }
        val handle = SavedStateHandle()
        val original = RecordViewModel(
            restoredRepository,
            initialMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        original.moveToPreviousMonth()
        advanceUntilIdle()

        assertEquals(RecordTestMonth.toString(), handle.get<String>("record_month"))
        assertEquals("조회할 수 없는 연월이에요", original.uiState.value.errorMessage)
    }

    @Test
    fun `복원 날짜는 최초 조회에만 적용하고 일반 재검증은 최신 날짜를 선택한다`() = runTest {
        val handle = SavedStateHandle(
            mapOf(
                "record_month" to RecordTestMonth.toString(),
                "record_selected_date" to RecordTestMonth.atDay(2).toString(),
            ),
        )
        val restored = RecordViewModel(
            FakePostRepository(),
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        assertEquals(RecordTestMonth.atDay(2), restored.uiState.value.selectedDate)

        restored.revalidate()
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(5), restored.uiState.value.selectedDate)
        assertEquals(RecordTestMonth.atDay(5).toString(), handle.get<String>("record_selected_date"))
    }

    @Test
    fun `명시적으로 연 날짜는 저장된 월과 날짜보다 우선하고 저장값도 갱신한다`() = runTest {
        val handle = SavedStateHandle(
            mapOf(
                "record_month" to RecordTestMonth.toString(),
                "record_selected_date" to RecordTestMonth.atDay(2).toString(),
            ),
        )
        val restored = RecordViewModel(
            FakePostRepository(),
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        restored.openDate(RecordLatestMonth.atDay(1))
        advanceUntilIdle()

        assertEquals(RecordLatestMonth, restored.uiState.value.month)
        assertEquals(RecordLatestMonth.atDay(1), restored.uiState.value.selectedDate)
        assertEquals(RecordLatestMonth.toString(), handle.get<String>("record_month"))
        assertEquals(RecordLatestMonth.atDay(1).toString(), handle.get<String>("record_selected_date"))
    }

    @Test
    fun `명시한 날짜의 월 목록을 조회하는 중에도 새 ViewModel에서 그 날짜로 복원한다`() = runTest {
        val handle = SavedStateHandle()
        val source = FakePostRepository()
        val original = RecordViewModel(
            source,
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        val gate = CompletableDeferred<HomeResult<List<YearMonth>>>()
        source.pendingMonthsResult = gate
        original.openDate(RecordLatestMonth.atDay(1))
        advanceUntilIdle()

        val snapshot = handle.keys().associateWith { handle.get<Any?>(it) }
        val restored = RecordViewModel(
            FakePostRepository(),
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = SavedStateHandle(snapshot),
        )
        advanceUntilIdle()

        assertEquals(RecordLatestMonth, restored.uiState.value.month)
        assertEquals(RecordLatestMonth.atDay(1), restored.uiState.value.selectedDate)
        gate.complete(HomeResult.Success(listOf(RecordTestMonth, RecordLatestMonth)))
        advanceUntilIdle()
    }

    @Test
    fun `월 목록 조회가 실패해도 달력 응답 대기 중 명시한 날짜를 복원한다`() = runTest {
        val handle = SavedStateHandle()
        val source = FakePostRepository()
        val original = RecordViewModel(
            source,
            initialMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        source.pendingMonthsResult = CompletableDeferred(HomeResult.Failure(HomeFailure.Network))
        val gate = CompletableDeferred<HomeResult<PostCalendar>>()
        source.pendingCalendarResult = gate
        original.openDate(RecordTestMonth.atDay(2))
        advanceUntilIdle()

        val snapshot = handle.keys().associateWith { handle.get<Any?>(it) }
        val restored = RecordViewModel(
            FakePostRepository(),
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = SavedStateHandle(snapshot),
        )
        advanceUntilIdle()

        assertEquals(RecordTestMonth, restored.uiState.value.month)
        assertEquals(RecordTestMonth.atDay(2), restored.uiState.value.selectedDate)
        gate.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
    }

    @Test
    fun `캐시 재검증과 늦은 응답은 현재 화면의 저장 월과 날짜를 되돌리지 않는다`() = runTest {
        val handle = SavedStateHandle()
        val source = FakePostRepository()
        val original = RecordViewModel(
            source,
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        val oldResponse = source.getPostCalendar(RecordTestMonth)
        original.moveToNextMonth()
        advanceUntilIdle()
        val gate = CompletableDeferred<HomeResult<PostCalendar>>()
        source.pendingCalendarResult = gate
        original.moveToPreviousMonth()
        original.selectDate(RecordTestMonth.atDay(2))
        assertEquals(RecordTestMonth.atDay(2).toString(), handle.get<String>("record_selected_date"))

        source.pendingCalendarResult = null
        original.moveToNextMonth()
        advanceUntilIdle()
        gate.complete(oldResponse)
        advanceUntilIdle()

        assertEquals(RecordLatestMonth, original.uiState.value.month)
        assertEquals(RecordLatestMonth.toString(), handle.get<String>("record_month"))
        assertEquals(RecordLatestMonth.atDay(1).toString(), handle.get<String>("record_selected_date"))
    }

    @Test
    fun `캐시에서 선택한 게시물 삭제 후 재검증해도 삭제 날짜를 복원하지 않는다`() = runTest {
        val handle = SavedStateHandle()
        val source = FakePostRepository()
        val original = RecordViewModel(
            source,
            initialMonth = RecordTestMonth,
            currentMonthProvider = { RecordLatestMonth },
            savedStateHandle = handle,
        )
        advanceUntilIdle()
        val oldResponse = source.getPostCalendar(RecordTestMonth)
        original.moveToNextMonth()
        advanceUntilIdle()
        val gate = CompletableDeferred<HomeResult<PostCalendar>>()
        source.pendingCalendarResult = gate
        original.moveToPreviousMonth()
        original.selectDate(RecordTestMonth.atDay(5))
        original.removeDeletedPost("post-5")
        gate.complete(oldResponse)
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2), original.uiState.value.selectedDate)
        assertEquals(RecordTestMonth.atDay(2).toString(), handle.get<String>("record_selected_date"))
    }

    @Test
    fun loadsInitialMonth() = runTest {
        advanceUntilIdle()

        assertEquals(RecordTestMonth, viewModel.uiState.value.month)
        assertEquals(
            5,
            viewModel.uiState.value.selectedDate
                ?.dayOfMonth,
        )
        assertEquals(2, viewModel.uiState.value.posts.size)
        assertEquals(listOf(RecordTestMonth), repository.requests)
    }

    @Test
    fun opensRequestedDateAfterInitialLoading() = runTest {
        val date = RecordTestMonth.atDay(2)
        viewModel.openDate(date)
        advanceUntilIdle()

        assertEquals(date, viewModel.uiState.value.selectedDate)
        assertEquals(
            "post-2",
            viewModel.uiState.value.selectedPost
                ?.postId,
        )
    }

    @Test
    fun opensRequestedDateInAnotherMonthAndSupportsReusedRecordScreen() = runTest {
        advanceUntilIdle()
        viewModel.openDate(RecordLatestMonth.atDay(1))
        advanceUntilIdle()
        assertEquals(RecordLatestMonth, viewModel.uiState.value.month)
        assertEquals(RecordLatestMonth.atDay(1), viewModel.uiState.value.selectedDate)

        viewModel.openDate(RecordTestMonth.atDay(2))
        advanceUntilIdle()
        assertEquals(RecordTestMonth, viewModel.uiState.value.month)
        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun retainsRequestedDateDuringResumeRevalidation() = runTest {
        advanceUntilIdle()
        viewModel.openDate(RecordTestMonth.atDay(2))
        viewModel.onResume()
        viewModel.onResume()
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun loadsRequestedDateAfterSuspendedCalendarResponse() = runTest {
        advanceUntilIdle()
        val result = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = result
        val date = RecordLatestMonth.atDay(1)
        viewModel.openDate(date)
        assertEquals(true, viewModel.uiState.value.isLoading)
        result.complete(
            HomeResult.Success(
                PostCalendar(
                    month = RecordLatestMonth,
                    posts = listOf(
                        PostCalendarItem("requested", date, "photo", PostStatus.APPROVED),
                        PostCalendarItem("later", date.plusDays(1), "photo-later", PostStatus.APPROVED),
                    ),
                ),
            ),
        )
        advanceUntilIdle()

        assertEquals(date, viewModel.uiState.value.selectedDate)
        assertEquals(
            "requested",
            viewModel.uiState.value.selectedPost
                ?.postId,
        )
    }

    @Test
    fun doesNotSelectAnotherPhotoWhenRequestedDateIsMissing() = runTest {
        advanceUntilIdle()
        viewModel.openDate(RecordTestMonth.atDay(3))
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.posts.size)
        assertEquals(null, viewModel.uiState.value.selectedDate)
        assertEquals(null, viewModel.uiState.value.selectedPost)
    }

    @Test
    fun retainsRequestedMonthAndDateAfterFailureAndRetry() = runTest {
        advanceUntilIdle()
        val date = RecordLatestMonth.atDay(1)
        repository.failureMonth = RecordLatestMonth
        viewModel.openDate(date)
        advanceUntilIdle()
        assertEquals(RecordLatestMonth, viewModel.uiState.value.month)
        assertEquals(null, viewModel.uiState.value.selectedPost)

        repository.failureMonth = null
        viewModel.retryCurrentMonth()
        advanceUntilIdle()
        assertEquals(date, viewModel.uiState.value.selectedDate)
    }

    @Test
    fun selectsPostDate() = runTest {
        advanceUntilIdle()

        val selectedDate = RecordTestMonth.atDay(5)
        viewModel.selectDate(selectedDate)

        assertEquals(selectedDate, viewModel.uiState.value.selectedDate)
    }

    @Test
    fun keepsSelectionForDateWithoutPost() = runTest {
        advanceUntilIdle()

        viewModel.selectDate(RecordTestMonth.atDay(6))

        assertEquals(RecordTestMonth.atDay(5), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun movesToPreviousMonthEvenWhenItHasNoPosts() = runTest {
        advanceUntilIdle()

        viewModel.moveToPreviousMonth()
        advanceUntilIdle()

        assertEquals(RecordTestMonth.minusMonths(1), viewModel.uiState.value.month)
        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
        assertEquals(null, viewModel.uiState.value.selectedDate)
    }

    @Test
    fun `고른 달로 이동하면 그 달의 기록을 불러온다`() = runTest {
        advanceUntilIdle()

        viewModel.moveToMonth(RecordLatestMonth)
        advanceUntilIdle()

        assertEquals(RecordLatestMonth, viewModel.uiState.value.month)
        assertEquals(RecordLatestMonth, repository.requests.last())
    }

    @Test
    fun `기록이 없는 달이나 지금 달을 고르면 다시 불러오지 않는다`() = runTest {
        advanceUntilIdle()
        val requestCount = repository.requests.size

        viewModel.moveToMonth(RecordTestMonth.minusMonths(5))
        viewModel.moveToMonth(RecordTestMonth)
        advanceUntilIdle()

        assertEquals(RecordTestMonth, viewModel.uiState.value.month)
        assertEquals(requestCount, repository.requests.size)
    }

    @Test
    fun `기록을 불러오는 중에는 고른 달로 이동하지 않는다`() = runTest {
        advanceUntilIdle()
        repository.pendingCalendarResult = CompletableDeferred()
        viewModel.moveToPreviousMonth()
        val requestCount = repository.requests.size

        viewModel.moveToMonth(RecordLatestMonth)

        assertEquals(RecordTestMonth.minusMonths(1), viewModel.uiState.value.month)
        assertEquals(false, viewModel.uiState.value.canPickMonth)
        assertEquals(requestCount, repository.requests.size)
    }

    @Test
    fun failedMonthLoadClearsPreviousMonthContent() = runTest {
        advanceUntilIdle()
        val failedMonth = RecordTestMonth.minusMonths(1)
        repository.failureMonth = failedMonth

        viewModel.moveToPreviousMonth()
        advanceUntilIdle()

        assertEquals(failedMonth, viewModel.uiState.value.month)
        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
        assertEquals(null, viewModel.uiState.value.selectedDate)
        assertEquals("조회할 수 없는 연월이에요", viewModel.uiState.value.errorMessage)
    }

    @Test
    fun cachedMonthIsVisibleBeforeRevalidationAndReplacedOnSuccess() = runTest {
        val pending = returnToCachedMonth()
        val cachedPosts = viewModel.uiState.value.posts

        assertEquals(listOf("post-2", "post-5"), cachedPosts.map { it.postId })
        assertEquals(RecordTestMonth.atDay(5), viewModel.uiState.value.selectedDate)
        assertEquals(false, viewModel.uiState.value.isLoading)
        assertEquals(listOf(RecordTestMonth, RecordLatestMonth, RecordTestMonth), repository.requests)

        val updated = cachedPosts.last().copy(status = PostStatus.PENDING, thumbnailImageUrl = "updated")
        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, listOf(updated))))
        advanceUntilIdle()

        assertEquals(listOf(updated), viewModel.uiState.value.posts)
        assertEquals(null, viewModel.uiState.value.errorMessage)

        repository.pendingCalendarResult = null
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        repository.pendingCalendarResult = CompletableDeferred()
        viewModel.moveToPreviousMonth()
        assertEquals(listOf(updated), viewModel.uiState.value.posts)
        repository.pendingCalendarResult!!.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
    }

    @Test
    fun cachedMonthFailureKeepsPostsAndSelectionAndShowsToast() = runTest {
        val pending = returnToCachedMonth()
        val cachedPosts = viewModel.uiState.value.posts
        viewModel.selectDate(RecordTestMonth.atDay(2))

        pending.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()

        assertEquals(cachedPosts, viewModel.uiState.value.posts)
        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
        assertEquals(false, viewModel.uiState.value.isLoading)
        assertEquals(null, viewModel.uiState.value.errorMessage)
        assertEquals("기록을 불러오지 못했어요", (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text)
    }

    @Test
    fun cachedMonthUnauthorizedShowsLoginRequiredInsteadOfCachedPosts() = runTest {
        val pending = returnToCachedMonth()

        pending.complete(HomeResult.Failure(HomeFailure.Unauthorized))
        advanceUntilIdle()

        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
        assertEquals(null, viewModel.uiState.value.selectedDate)
        assertEquals("로그인이 필요해요", viewModel.uiState.value.errorMessage)
        assertEquals(true, viewModel.uiState.value.isLoginRequired)
    }

    @Test
    fun cachedMonthExceptionDoesNotRestoreDeletedPosts() = runTest {
        val pending = returnToCachedMonth()
        viewModel.removeDeletedPost("post-5")

        pending.completeExceptionally(IllegalStateException("offline"))
        advanceUntilIdle()

        assertEquals(
            listOf("post-2"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
        assertEquals("offline", (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text)
    }

    @Test
    fun uncachedMonthClearsContentWhileLoading() = runTest {
        advanceUntilIdle()
        val pending = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = pending

        viewModel.moveToNextMonth()

        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
        assertEquals(null, viewModel.uiState.value.selectedDate)
        assertEquals(true, viewModel.uiState.value.isLoading)
        pending.complete(HomeResult.Success(PostCalendar(RecordLatestMonth, emptyList())))
        advanceUntilIdle()
    }

    @Test
    fun deletingPostAlsoRemovesItFromInactiveMonthCache() = runTest {
        advanceUntilIdle()
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        viewModel.removeDeletedPost("post-5")
        val pending = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = pending

        viewModel.moveToPreviousMonth()

        assertEquals(
            listOf("post-2"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
        pending.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
    }

    @Test
    fun cachedMonthRefreshPreservesDateSelectedDuringRequest() = runTest {
        val pending = returnToCachedMonth()
        val posts = viewModel.uiState.value.posts
        viewModel.selectDate(RecordTestMonth.atDay(2))

        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, posts)))
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(2), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun cachedMonthRefreshSelectsLatestDateWhenSelectionWasNotChanged() = runTest {
        val pending = returnToCachedMonth()
        val newest = viewModel.uiState.value.posts
            .last()
            .copy(topicDate = RecordTestMonth.atDay(7))

        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, listOf(newest))))
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(7), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun cachedMonthRefreshFallsBackWhenSelectedDateDisappears() = runTest {
        val pending = returnToCachedMonth()
        val remaining = viewModel.uiState.value.posts
            .last()
        viewModel.selectDate(RecordTestMonth.atDay(2))

        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, listOf(remaining))))
        advanceUntilIdle()

        assertEquals(RecordTestMonth.atDay(5), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun lateCachedMonthResponseDoesNotReplaceNewerMonth() = runTest {
        val pending = returnToCachedMonth()
        repository.pendingCalendarResult = null
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        val currentState = viewModel.uiState.value

        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, emptyList())))
        advanceUntilIdle()

        assertEquals(currentState, viewModel.uiState.value)
    }

    @Test
    fun lateResponseDoesNotAllowDuplicateRevalidationOfCurrentMonth() = runTest {
        val previousRequest = returnToCachedMonth()
        val currentRequest = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = currentRequest
        viewModel.moveToNextMonth()
        previousRequest.complete(HomeResult.Success(PostCalendar(RecordTestMonth, emptyList())))
        advanceUntilIdle()
        val requestCount = repository.requests.size

        viewModel.revalidate()

        assertEquals(requestCount, repository.requests.size)
        currentRequest.complete(HomeResult.Success(PostCalendar(RecordLatestMonth, emptyList())))
        advanceUntilIdle()
    }

    @Test
    fun emptyCachedMonthIsVisibleWithoutLoading() = runTest {
        advanceUntilIdle()
        viewModel.moveToPreviousMonth()
        advanceUntilIdle()
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        val pending = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = pending

        viewModel.moveToPreviousMonth()

        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
        assertEquals(null, viewModel.uiState.value.selectedDate)
        assertEquals(false, viewModel.uiState.value.isLoading)
        pending.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
        assertEquals(null, viewModel.uiState.value.errorMessage)
    }

    @Test
    fun pendingSuccessCannotRestoreDeletedPostInScreenOrCache() = runTest {
        val pending = returnToCachedMonth()
        val oldPosts = viewModel.uiState.value.posts
        viewModel.removeDeletedPost("post-5")
        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, oldPosts)))
        advanceUntilIdle()

        assertEquals(
            listOf("post-2"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
        repository.pendingCalendarResult = null
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        val nextRequest = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = nextRequest
        viewModel.moveToPreviousMonth()

        assertEquals(
            listOf("post-2"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
        nextRequest.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
    }

    @Test
    fun lateSuccessUpdatesInactiveMonthCacheWithoutChangingScreen() = runTest {
        val pending = returnToCachedMonth()
        val updated = viewModel.uiState.value.posts
            .last()
            .copy(status = PostStatus.PENDING)
        repository.pendingCalendarResult = null
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        val currentState = viewModel.uiState.value

        pending.complete(HomeResult.Success(PostCalendar(RecordTestMonth, listOf(updated))))
        advanceUntilIdle()
        assertEquals(currentState, viewModel.uiState.value)
        val nextRequest = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = nextRequest
        viewModel.moveToPreviousMonth()

        assertEquals(listOf(updated), viewModel.uiState.value.posts)
        nextRequest.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
    }

    @Test
    fun olderSuccessDoesNotOverwriteNewerResponseForSameMonth() = runTest {
        val olderRequest = returnToCachedMonth()
        repository.pendingCalendarResult = null
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        viewModel.moveToPreviousMonth()
        advanceUntilIdle()
        val newerPosts = viewModel.uiState.value.posts

        olderRequest.complete(HomeResult.Success(PostCalendar(RecordTestMonth, emptyList())))
        advanceUntilIdle()
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        val nextRequest = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = nextRequest
        viewModel.moveToPreviousMonth()

        assertEquals(newerPosts, viewModel.uiState.value.posts)
        nextRequest.complete(HomeResult.Failure(HomeFailure.Network))
        advanceUntilIdle()
    }

    @Test
    fun `책자 주제는 모르는 날짜만 불러오고 받은 주제를 합친다`() = runTest {
        advanceUntilIdle()

        viewModel.loadTopicTitles(listOf(RecordTestMonth.atDay(1), RecordTestMonth.atDay(3)))
        advanceUntilIdle()
        viewModel.loadTopicTitles(listOf(RecordTestMonth.atDay(1), RecordTestMonth.atDay(4)))
        advanceUntilIdle()

        assertEquals(
            listOf(RecordTestMonth.atDay(1), RecordTestMonth.atDay(3), RecordTestMonth.atDay(4)),
            repository.topicRequests,
        )
        assertEquals(
            mapOf(RecordTestMonth.atDay(1) to "주제 1", RecordTestMonth.atDay(4) to "주제 4"),
            viewModel.uiState.value.topicTitles,
        )
    }

    @Test
    fun `연간 달력은 그 해의 받지 않은 달만 불러오고 사진 색을 채운다`() = runTest {
        val colors = FakePhotoColorRepository()
        viewModel = RecordViewModel(
            repository = repository,
            initialMonth = RecordTestMonth,
            latestMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
            photoColorRepository = colors,
        )
        advanceUntilIdle()
        repository.requests.clear()

        viewModel.loadYear(2026)
        advanceUntilIdle()

        assertEquals(setOf(RecordLatestMonth, RecordTestMonth.minusMonths(1)), repository.requests.toSet())
        assertEquals(
            setOf(RecordLatestMonth, RecordTestMonth, RecordTestMonth.minusMonths(1)),
            viewModel.uiState.value.yearPosts.keys,
        )
        assertEquals(setOf("post-2", "post-5", "post-1"), viewModel.uiState.value.photoColors.keys)
        assertEquals(2026, viewModel.uiState.value.earliestYear)

        viewModel.loadYear(2026)
        advanceUntilIdle()
        assertEquals(3, colors.requests.size)
    }

    @Test
    fun `연간 달력에서 고른 달은 받아 둔 기록으로 먼저 그리고 최신화한다`() = runTest {
        advanceUntilIdle()
        viewModel.loadYear(2026)
        advanceUntilIdle()
        repository.pendingCalendarResult = CompletableDeferred()

        viewModel.showMonth(RecordLatestMonth)

        assertEquals(RecordLatestMonth, viewModel.uiState.value.month)
        assertEquals(
            listOf("post-1"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
        assertEquals(false, viewModel.uiState.value.isLoading)

        repository.pendingCalendarResult!!.complete(HomeResult.Success(PostCalendar(RecordLatestMonth, emptyList())))
        advanceUntilIdle()
        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
    }

    @Test
    fun `묶음 모양을 바꾸면 저장하고 새 ViewModel에서 이어 쓴다`() = runTest {
        val preferences = FakeRecordPreferenceRepository()
        viewModel = RecordViewModel(repository = repository, preferenceRepository = preferences)
        advanceUntilIdle()
        assertEquals(RecordPhotoStackStyle.PILLARS, viewModel.uiState.value.photoStackStyle)

        viewModel.togglePhotoStackStyle()
        advanceUntilIdle()
        assertEquals(RecordPhotoStackStyle.BOOK, viewModel.uiState.value.photoStackStyle)
        assertEquals("BOOK", preferences.style)

        val restored = RecordViewModel(repository = repository, preferenceRepository = preferences)
        advanceUntilIdle()
        assertEquals(RecordPhotoStackStyle.BOOK, restored.uiState.value.photoStackStyle)
    }

    @Test
    fun `내 사인 API가 실패하면 기록 화면의 속표지 사인은 비어 있다`() = runTest {
        // Given Hilt용 생성자로 만든 RecordViewModel, UserRepository.getMySignature()가 예외를 던짐
        viewModel = RecordViewModel(
            repository = repository,
            savedStateHandle = SavedStateHandle(),
            photoColorRepository = FakePhotoColorRepository(),
            preferenceRepository = FakeRecordPreferenceRepository(),
            userRepository = FailingSignatureUserRepository(),
        )
        // When  기록 화면을 불러온다
        viewModel.loadSignature()
        advanceUntilIdle()
        // Then  화면 상태의 signatureUrl이 null이고 월 목록은 정상으로 불러온다
        assertEquals(null, viewModel.uiState.value.signatureUrl)
        assertEquals(null, viewModel.uiState.value.errorMessage)
        val months = viewModel.uiState.value.availableMonths
        assertEquals(true, months.containsAll(listOf(RecordLatestMonth, RecordTestMonth)))
    }

    @Test
    fun `사인을 받지 못하면 전에 받은 사인을 유지한다`() = runTest {
        var signature: String? = "https://example.com/sign.png"
        var fails = false
        viewModel = RecordViewModel(
            repository = repository,
            signatureLoader = {
                if (fails) error("network")
                signature
            },
        )
        viewModel.loadSignature()
        advanceUntilIdle()
        assertEquals("https://example.com/sign.png", viewModel.uiState.value.signatureUrl)

        fails = true
        signature = null
        viewModel.loadSignature()
        advanceUntilIdle()
        assertEquals("https://example.com/sign.png", viewModel.uiState.value.signatureUrl)
    }

    @Test
    fun `승인 전 사진을 고르면 안내 토스트를 띄운다`() = runTest {
        advanceUntilIdle()

        viewModel.onPendingPhotoSelected()

        assertEquals(
            "승인 전 사진은 아직 피드에서 볼 수 없어요",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    private fun TestScope.returnToCachedMonth(): CompletableDeferred<HomeResult<PostCalendar>> {
        advanceUntilIdle()
        viewModel.moveToNextMonth()
        advanceUntilIdle()
        return CompletableDeferred<HomeResult<PostCalendar>>().also {
            repository.pendingCalendarResult = it
            viewModel.moveToPreviousMonth()
        }
    }

    @Test
    fun `실패한 현재 월을 재시도해 복구한다`() = runTest {
        advanceUntilIdle()
        val failedMonth = RecordTestMonth.minusMonths(1)
        repository.failureMonth = failedMonth
        viewModel.moveToPreviousMonth()
        advanceUntilIdle()
        repository.failureMonth = null

        viewModel.retryCurrentMonth()
        advanceUntilIdle()

        assertEquals(listOf(RecordTestMonth, failedMonth, failedMonth), repository.requests)
        assertEquals(null, viewModel.uiState.value.errorMessage)
        assertEquals(failedMonth, viewModel.uiState.value.month)
    }

    @Test
    fun `재진입 재검증은 기존 기록을 유지한 채 최신 응답으로 교체한다`() = runTest {
        advanceUntilIdle()
        val pendingResult = CompletableDeferred<HomeResult<PostCalendar>>()
        repository.pendingCalendarResult = pendingResult
        val previousPosts = viewModel.uiState.value.posts

        viewModel.onResume()
        viewModel.onResume()

        assertEquals(previousPosts, viewModel.uiState.value.posts)
        assertEquals(false, viewModel.uiState.value.isLoading)
        assertEquals(true, viewModel.uiState.value.canGoPrevious)
        assertEquals(2, repository.requests.size)

        pendingResult.complete(
            HomeResult.Success(
                PostCalendar(
                    month = RecordTestMonth,
                    posts = listOf(
                        PostCalendarItem(
                            postId = "post-7",
                            topicDate = RecordTestMonth.atDay(7),
                            thumbnailImageUrl = "photo-7",
                            status = PostStatus.APPROVED,
                        ),
                    ),
                ),
            ),
        )
        advanceUntilIdle()

        assertEquals(
            listOf("post-7"),
            viewModel.uiState.value.posts
                .map(PostCalendarItem::postId),
        )
    }

    @Test
    fun `재진입 재검증 실패는 기존 기록을 유지하고 Toast 메시지를 보낸다`() = runTest {
        advanceUntilIdle()
        repository.pendingCalendarResult = CompletableDeferred<HomeResult<PostCalendar>>().apply {
            complete(HomeResult.Failure(HomeFailure.Network))
        }
        val previousPosts = viewModel.uiState.value.posts

        viewModel.onResume()
        viewModel.onResume()
        advanceUntilIdle()

        assertEquals(previousPosts, viewModel.uiState.value.posts)
        assertEquals(
            "기록을 불러오지 못했어요",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `인증되지 않은 기록 조회는 로그인 필요 상태로 표시한다`() = runTest {
        advanceUntilIdle()
        val unauthorizedMonth = RecordTestMonth.minusMonths(1)
        repository.unauthorizedMonth = unauthorizedMonth

        viewModel.moveToPreviousMonth()
        advanceUntilIdle()

        assertEquals("로그인이 필요해요", viewModel.uiState.value.errorMessage)
        assertEquals(true, viewModel.uiState.value.isLoginRequired)
    }

    @Test
    fun movesToCurrentMonthEvenWhenMonthListResponseOmitsIt() = runTest {
        advanceUntilIdle()

        assertEquals(true, viewModel.uiState.value.canGoNext)
        assertEquals(
            listOf(RecordLatestMonth, RecordTestMonth, RecordTestMonth.minusMonths(1)),
            viewModel.uiState.value.availableMonths,
        )
        viewModel.moveToNextMonth()
        advanceUntilIdle()

        assertEquals(RecordLatestMonth, viewModel.uiState.value.month)
        assertEquals(false, viewModel.uiState.value.canGoNext)

        viewModel.moveToNextMonth()
        advanceUntilIdle()

        assertEquals(listOf(RecordTestMonth, RecordLatestMonth), repository.requests)
    }

    @Test
    fun currentMonthRemainsAvailableAfterItsLastPostIsDeleted() = runTest {
        val currentRepository = FakePostRepository()
        val currentMonthViewModel = RecordViewModel(
            repository = currentRepository,
            initialMonth = RecordLatestMonth,
            latestMonth = RecordLatestMonth,
            currentMonthProvider = { RecordLatestMonth },
        )
        advanceUntilIdle()

        currentMonthViewModel.removeDeletedPost("post-1")

        assertEquals(emptyList<PostCalendarItem>(), currentMonthViewModel.uiState.value.posts)
        assertEquals(
            listOf(RecordLatestMonth, RecordTestMonth, RecordTestMonth.minusMonths(1)),
            currentMonthViewModel.uiState.value.availableMonths,
        )
    }

    @Test
    fun `삭제 완료된 게시물을 기록에서 제거하고 다음 게시물을 선택한다`() = runTest {
        advanceUntilIdle()

        viewModel.removeDeletedPost("post-2")

        assertEquals(
            listOf("post-5"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
        assertEquals(RecordTestMonth.atDay(5), viewModel.uiState.value.selectedDate)
    }

    @Test
    fun `달력 이미지 저장 결과를 Toast 메시지로 제공하고 표시 후 제거한다`() = runTest {
        viewModel.onCalendarImageSaved(saved = true)

        val message = viewModel.uiState.value.pendingMessage as UiMessage.Toast
        assertEquals("달력을 이미지로 저장했어요", message.text)

        viewModel.onMessageShown(message.id)

        assertEquals(null, viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `이미지 저장 권한이 없으면 Toast 메시지를 제공한다`() = runTest {
        viewModel.onStoragePermissionDenied()

        assertEquals(
            "이미지 저장 권한이 필요해요",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `사진 있는 지난 달을 고르면 그 달을 연다`() = runTest {
        // Given 이번 달이 2026-11이고 2026-10에 post-1이 있으며 연간 기록을 받아 둔 상태
        val repository = FakePostRepository().apply {
            recordedMonths = listOf(YearCalendarLastMonth)
            postsByMonth = mapOf(YearCalendarLastMonth to listOf(recordPost("post-1", YearCalendarLastMonth.atDay(3))))
        }
        val viewModel = yearCalendarViewModel(repository, initialMonth = YearCalendarCurrentMonth)
        advanceUntilIdle()
        viewModel.loadYear(2026)
        advanceUntilIdle()

        // When  연간 달력에서 2026-10을 고른다
        viewModel.showMonth(YearCalendarLastMonth)
        advanceUntilIdle()

        // Then  보이는 달이 2026-10, 게시물이 post-1
        assertEquals(YearCalendarLastMonth, viewModel.uiState.value.month)
        assertEquals(
            listOf("post-1"),
            viewModel.uiState.value.posts
                .map { it.postId },
        )
    }

    @Test
    fun `사진 없는 지난 달은 지금 보던 달이어도 열지 않는다`() = runTest {
        // Given 2026-09를 보던 중 그 달의 마지막 사진을 지워 2026-09가 비었고, 연간 기록을 받아 둔 상태
        val repository = FakePostRepository().apply {
            recordedMonths = listOf(YearCalendarLastMonth, YearCalendarTwoMonthsAgo)
            postsByMonth = mapOf(
                YearCalendarTwoMonthsAgo to listOf(recordPost("post-1", YearCalendarTwoMonthsAgo.atDay(3))),
                YearCalendarLastMonth to listOf(recordPost("post-2", YearCalendarLastMonth.atDay(4))),
            )
        }
        val viewModel = yearCalendarViewModel(repository, initialMonth = YearCalendarTwoMonthsAgo)
        advanceUntilIdle()
        viewModel.removeDeletedPost("post-1")
        viewModel.loadYear(2026)
        advanceUntilIdle()

        // When  이번 달(2026-11)로 옮긴 뒤 연간 달력에서 2026-09를 고른다
        viewModel.showMonth(YearCalendarCurrentMonth)
        advanceUntilIdle()
        repository.requests.clear()
        viewModel.showMonth(YearCalendarTwoMonthsAgo)
        advanceUntilIdle()

        // Then  보이는 달이 2026-11 그대로이고, 2026-09 달력 요청을 보내지 않는다
        assertEquals(YearCalendarCurrentMonth, viewModel.uiState.value.month)
        assertEquals(false, YearCalendarTwoMonthsAgo in repository.requests)
    }

    @Test
    fun `사진 없는 이번 달은 연다`() = runTest {
        // Given 이번 달 2026-11에 사진이 없고 2026-10을 보는 중
        val repository = FakePostRepository().apply {
            recordedMonths = listOf(YearCalendarLastMonth)
            postsByMonth = mapOf(YearCalendarLastMonth to listOf(recordPost("post-1", YearCalendarLastMonth.atDay(3))))
        }
        val viewModel = yearCalendarViewModel(repository, initialMonth = YearCalendarLastMonth)
        advanceUntilIdle()

        // When  연간 달력에서 2026-11을 고른다
        viewModel.showMonth(YearCalendarCurrentMonth)
        advanceUntilIdle()

        // Then  보이는 달이 2026-11, 게시물이 빈 목록
        assertEquals(YearCalendarCurrentMonth, viewModel.uiState.value.month)
        assertEquals(emptyList<PostCalendarItem>(), viewModel.uiState.value.posts)
    }

    @Test
    fun `연간 기록을 받지 못한 지난 달은 고르면 다시 불러와 연다`() = runTest {
        // Given 2026-10 연간 기록 요청이 서버 오류로 한 번 실패해 그 달 기록이 없는 상태
        val repository = FakePostRepository().apply {
            recordedMonths = listOf(YearCalendarLastMonth)
            postsByMonth = mapOf(YearCalendarLastMonth to listOf(recordPost("post-1", YearCalendarLastMonth.atDay(3))))
            failureMonth = YearCalendarLastMonth
        }
        val viewModel = yearCalendarViewModel(repository, initialMonth = YearCalendarCurrentMonth)
        advanceUntilIdle()
        viewModel.loadYear(2026)
        advanceUntilIdle()
        repository.failureMonth = null

        // When  연간 달력에서 2026-10을 고른다
        repository.requests.clear()
        viewModel.showMonth(YearCalendarLastMonth)
        advanceUntilIdle()

        // Then  보이는 달이 2026-10이고, 2026-10 달력 요청을 다시 보낸다
        assertEquals(YearCalendarLastMonth, viewModel.uiState.value.month)
        assertEquals(true, YearCalendarLastMonth in repository.requests)
    }

    private fun yearCalendarViewModel(
        repository: FakePostRepository,
        initialMonth: YearMonth,
    ) = RecordViewModel(
        repository = repository,
        initialMonth = initialMonth,
        latestMonth = YearCalendarCurrentMonth,
        currentMonthProvider = { YearCalendarCurrentMonth },
    )
}

private val RecordTestMonth = YearMonth.of(2026, 8)
private val RecordLatestMonth = YearMonth.of(2026, 9)

// 연간 달력 진입 TC용 달. 이번 달은 2026-11이다.
private val YearCalendarCurrentMonth = YearMonth.of(2026, 11)
private val YearCalendarLastMonth = YearMonth.of(2026, 10)
private val YearCalendarTwoMonthsAgo = YearMonth.of(2026, 9)

private fun recordPost(
    postId: String,
    topicDate: LocalDate,
) = PostCalendarItem(
    postId = postId,
    topicDate = topicDate,
    thumbnailImageUrl = "photo-$postId",
    status = PostStatus.APPROVED,
)

private class FakePhotoColorRepository : PhotoColorRepository {
    val requests = mutableListOf<String>()

    override suspend fun getPhotoColor(
        postId: String,
        imageUrl: String,
    ): PhotoColor {
        requests += postId
        return PhotoColor(0.2f, 0.4f, 0.6f)
    }
}

private class FakeRecordPreferenceRepository : RecordPreferenceRepository {
    var style: String? = null

    override suspend fun getPhotoStackStyle(): String? = style

    override suspend fun setPhotoStackStyle(name: String) {
        style = name
    }
}

private class FailingSignatureUserRepository : UserRepository {
    override suspend fun getMySignature(): UserProfile = error("network")

    override suspend fun updateMySignature(signaturePng: ByteArray): SignatureUpdateResult = error("unused")

    override suspend fun withdraw() = Unit
}

private class FakePostRepository : PostRepository {
    override suspend fun getAuthorPosts(
        authorId: String,
        page: Int,
        pageSize: Int,
    ): HomeResult<AuthorPostsPage> = HomeResult.Failure(HomeFailure.Network)

    val requests = mutableListOf<YearMonth>()
    var failureMonth: YearMonth? = null
    var unauthorizedMonth: YearMonth? = null
    var pendingCalendarResult: CompletableDeferred<HomeResult<PostCalendar>>? = null
    var pendingMonthsResult: CompletableDeferred<HomeResult<List<YearMonth>>>? = null

    // 주면 기본 달력 대신 이 값을 돌려준다. 없는 달은 빈 목록이다.
    var postsByMonth: Map<YearMonth, List<PostCalendarItem>>? = null

    // 주면 기본 기록 연월 목록 대신 이 값을 돌려준다.
    var recordedMonths: List<YearMonth>? = null

    override suspend fun getPostCalendar(month: YearMonth): HomeResult<PostCalendar> {
        requests += month
        pendingCalendarResult?.let { return it.await() }
        if (month == unauthorizedMonth) return HomeResult.Failure(HomeFailure.Unauthorized)
        if (month == failureMonth) return HomeResult.Failure(HomeFailure.Http(400))
        postsByMonth?.let { return HomeResult.Success(PostCalendar(month = month, posts = it[month].orEmpty())) }

        return HomeResult.Success(
            PostCalendar(
                month = month,
                posts = if (month == RecordTestMonth) {
                    listOf(
                        calendarPost(month, day = 2),
                        calendarPost(month, day = 5),
                    )
                } else if (month == RecordLatestMonth) {
                    listOf(calendarPost(month, day = 1))
                } else {
                    emptyList()
                },
            ),
        )
    }

    val topicRequests = mutableListOf<LocalDate>()

    override suspend fun getTopicTitle(date: LocalDate): String? {
        topicRequests += date
        return "주제 ${date.dayOfMonth}".takeIf { date.dayOfMonth != 3 }
    }

    override suspend fun getPostCalendarMonths(): HomeResult<List<YearMonth>> = pendingMonthsResult?.await()
        ?: recordedMonths?.let { HomeResult.Success(it) }
        ?: HomeResult.Success(
            listOf(RecordLatestMonth, RecordTestMonth, RecordTestMonth.minusMonths(1)),
        )

    override suspend fun getPostDetail(postId: String): HomeResult<PostDetail> = error("unused")

    override suspend fun deletePost(postId: String): HomeResult<Unit> = error("unused")

    override suspend fun updatePost(
        postId: String,
        title: String?,
        description: String?,
        instagramConsent: com.stonefive.chalkak.domain.model.InstagramConsent,
    ): HomeResult<com.stonefive.chalkak.domain.model.PostUpdate> = error("unused")

    override suspend fun getPostContent(query: HomeQuery): HomeResult<PostContent> = error("unused")

    override suspend fun getPostPage(query: HomeQuery): HomeResult<PostPage> = error("unused")

    override suspend fun updateLike(
        photoId: String,
        isLiked: Boolean,
    ): HomeResult<HomeLike> = error("unused")

    private fun calendarPost(
        month: YearMonth,
        day: Int,
    ) = PostCalendarItem(
        postId = "post-$day",
        topicDate = month.atDay(day),
        thumbnailImageUrl = "photo-$day",
        status = PostStatus.APPROVED,
    )
}
