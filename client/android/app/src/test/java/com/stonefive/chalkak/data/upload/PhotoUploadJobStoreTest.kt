package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// 추가 TC: 앱이 꺼지거나 파일이 깨져도 작업을 안전하게 읽는다.
class PhotoUploadJobStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var directory: File
    private lateinit var store: PhotoUploadJobStore

    @Before
    fun setUp() {
        directory = File(folder.root, "jobs")
        store = PhotoUploadJobStore(directory)
    }

    @Test
    fun `저장한 작업과 사진을 앱을 다시 켠 뒤에도 읽는다`() = runTest {
        // Given 저장하고 단계를 바꾼 작업
        // When  새 저장소로 읽는다
        // Then  바꾼 내용과 사진이 그대로다
        store.create(job("a"), photo(byteArrayOf(1, 2)))
        store.update("a") { it.copy(isCreateRequested = true) }

        val reopened = PhotoUploadJobStore(directory)

        assertEquals(listOf(job("a").copy(isCreateRequested = true)), reopened.getAll())
        assertArrayEquals(byteArrayOf(1, 2), reopened.photoFile("a").readBytes())
    }

    @Test
    fun `읽을 수 없는 작업은 지우고 나머지만 읽는다`() = runTest {
        // Given 정상 작업, 깨진 JSON, 작업 내용이 없는 폴더, 사진이 없는 작업, 날짜가 이상한 작업
        // When  새 저장소로 읽는다
        // Then  정상 작업만 읽고 나머지 폴더는 지워진다
        listOf("good", "broken", "no-job", "no-photo", "bad-date").forEach { store.create(job(it), photo()) }
        File(directory, "broken/job.json").writeText("{\"id\":\"brok")
        File(directory, "no-job/job.json").delete()
        File(directory, "no-photo/photo.webp").delete()
        store.update("bad-date") { it.copy(topicDate = "12월 29일") }

        val jobs = PhotoUploadJobStore(directory).getAll()

        assertEquals(listOf("good"), jobs.map { it.id })
        assertEquals(
            listOf("good"),
            directory
                .list()
                .orEmpty()
                .toList(),
        )
    }

    @Test
    fun `쓰다가 꺼져 남은 임시 파일은 이전 내용을 가리지 않는다`() = runTest {
        // Given 저장된 작업과 쓰다 만 임시 파일
        // When  새 저장소로 읽는다
        // Then  이전 내용이 나온다
        store.create(job("a"), photo())
        File(directory, "a/job.json.tmp").writeText("{\"id\":")

        assertEquals(listOf(job("a")), PhotoUploadJobStore(directory).getAll())
    }

    @Test
    fun `지운 작업은 나중에 고쳐도 되살아나지 않는다`() = runTest {
        // Given 실행하는 사이 지워진 작업
        // When  실행이 단계를 저장하고 실패로 끝낸다
        // Then  null, 폴더도 생기지 않는다
        store.create(job("a"), photo())
        store.delete("a")

        assertNull(store.update("a") { it.copy(hasStarted = true) })
        store.fail("a", PhotoUploadFailure.Failed)

        assertFalse(File(directory, "a").exists())
        assertTrue(store.getAll().isEmpty())
    }

    @Test
    fun `실패로 끝내면 입력한 글과 사진을 지운다`() = runTest {
        // Given 제목과 인스타 ID가 있는 작업
        // When  실패로 끝낸다
        // Then  이유만 남고 글과 사진은 없다
        store.create(job("a").copy(title = "한낮의 다리", instagramId = "chalkak"), photo())

        store.fail("a", PhotoUploadFailure.Failed)

        val saved = PhotoUploadJobStore(directory).get("a")
        assertEquals(PhotoUploadFailure.Failed, saved?.failure)
        assertNull(saved?.title)
        assertNull(saved?.instagramId)
        assertFalse(store.photoFile("a").exists())
    }

    private fun photo(bytes: ByteArray = byteArrayOf(1)): File = folder.newFile().apply { writeBytes(bytes) }

    private fun job(id: String) =
        PhotoUploadJob(id = id, userId = "user-a", topicId = "topic-id", topicDate = TOPIC_DATE.toString())
}
