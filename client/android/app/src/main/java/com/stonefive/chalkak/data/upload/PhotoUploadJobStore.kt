package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * 업로드 작업을 `[directory]/<작업 ID>/` 폴더에 하나씩 둔다. 폴더에는 작업 내용(job.json)과 올릴 사진(photo.webp)이 있다.
 * 쓰다가 앱이 꺼져도 이전 내용이 남도록 임시 파일에 다 쓴 뒤 바꿔 넣는다. 읽을 수 없는 작업은 처음 읽을 때 지운다.
 */
class PhotoUploadJobStore(
    private val directory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    // null이면 아직 파일을 읽지 않았다.
    private val loadedJobs = MutableStateFlow<List<PhotoUploadJob>?>(null)

    val jobs: Flow<List<PhotoUploadJob>> = loadedJobs.filterNotNull().onStart { getAll() }

    suspend fun getAll(): List<PhotoUploadJob> = withJobs { it }

    suspend fun get(id: String): PhotoUploadJob? = getAll().firstOrNull { it.id == id }

    fun photoFile(id: String): File = File(jobDirectory(id), PHOTO_FILE_NAME)

    /** [photo]를 작업 폴더로 옮기고 작업을 저장한다. 실패하면 남은 것을 지우고 던진다. [photo]는 어느 쪽이든 없어진다. */
    @Throws(IOException::class)
    suspend fun create(
        job: PhotoUploadJob,
        photo: File,
    ) {
        withJobs { jobs ->
            try {
                Files.createDirectories(jobDirectory(job.id).toPath())
                move(photo, photoFile(job.id))
                write(job)
            } catch (error: IOException) {
                photo.delete()
                jobDirectory(job.id).deleteRecursively()
                throw error
            }
            loadedJobs.value = jobs + job
        }
    }

    /** 바꾼 작업을 돌려준다. 그 사이 지워진 작업이면 다시 만들지 않고 null을 돌려준다. */
    @Throws(IOException::class)
    suspend fun update(
        id: String,
        transform: (PhotoUploadJob) -> PhotoUploadJob,
    ): PhotoUploadJob? = withJobs { jobs ->
        val current = jobs.firstOrNull { it.id == id } ?: return@withJobs null
        val updated = transform(current)
        write(updated)
        loadedJobs.value = jobs.map { if (it.id == id) updated else it }
        updated
    }

    @Throws(IOException::class)
    suspend fun replacePhoto(
        id: String,
        photo: File,
    ) {
        withJobs { jobs ->
            if (jobs.any { it.id == id }) move(photo, photoFile(id)) else photo.delete()
        }
    }

    /** 최종 실패로 바꾼다. 알리는 데 필요 없는 사진과 입력한 글은 지운다. */
    @Throws(IOException::class)
    suspend fun fail(
        id: String,
        reason: PhotoUploadFailure,
    ) {
        update(id) { job ->
            PhotoUploadJob(
                id = job.id,
                userId = job.userId,
                topicId = job.topicId,
                topicDate = job.topicDate,
                hasStarted = true,
                failure = reason,
            )
        }
        withContext(ioDispatcher) { photoFile(id).delete() }
    }

    suspend fun delete(id: String) {
        withJobs { jobs ->
            jobDirectory(id).deleteRecursively()
            loadedJobs.value = jobs.filterNot { it.id == id }
        }
    }

    private suspend fun <T> withJobs(block: (List<PhotoUploadJob>) -> T): T = withContext(ioDispatcher) {
        mutex.withLock {
            block(loadedJobs.value ?: load().also { loadedJobs.value = it })
        }
    }

    private fun load(): List<PhotoUploadJob> = directory.listFiles().orEmpty().mapNotNull { folder ->
        read(folder) ?: run {
            folder.deleteRecursively()
            null
        }
    }

    // 폴더 이름과 다른 작업이나 사진이 없는 작업은 이어 갈 수 없으므로 깨진 것으로 본다. S3까지 올렸으면 사진이 없어도 된다.
    private fun read(folder: File): PhotoUploadJob? {
        val job = try {
            json.decodeFromString<PhotoUploadJob>(File(folder, JOB_FILE_NAME).readText())
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val hasDate = runCatching { LocalDate.parse(job.topicDate) }.isSuccess
        val canResume = !job.isActive || job.upload?.isUploaded == true || photoFile(job.id).isFile
        return job.takeIf { it.id == folder.name && hasDate && canResume }
    }

    private fun write(job: PhotoUploadJob) {
        val temporary = File(jobDirectory(job.id), "$JOB_FILE_NAME.tmp")
        FileOutputStream(temporary).use { output ->
            output.write(json.encodeToString(job).encodeToByteArray())
            output.fd.sync()
        }
        move(temporary, File(jobDirectory(job.id), JOB_FILE_NAME))
    }

    private fun move(
        from: File,
        to: File,
    ) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun jobDirectory(id: String) = File(directory, id)

    private companion object {
        const val JOB_FILE_NAME = "job.json"
        const val PHOTO_FILE_NAME = "photo.webp"
    }
}
