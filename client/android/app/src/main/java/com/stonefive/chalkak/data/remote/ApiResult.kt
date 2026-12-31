package com.stonefive.chalkak.data.remote

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    data class Failure(val error: ApiError) : ApiResult<Nothing>
}

sealed interface ApiError {
    data object Network : ApiError

    data object InvalidResponse : ApiError

    data class Http(
        val statusCode: Int,
        val errorCode: String?,
        val message: String? = null,
    ) : ApiError
}

/** 같은 요청을 나중에 다시 보내면 될 수 있는 응답이다(5xx, 요청 시간 초과 408, 너무 많은 요청 429). */
internal fun isTransientHttpStatus(statusCode: Int): Boolean =
    statusCode >= 500 || statusCode == 408 || statusCode == 429
