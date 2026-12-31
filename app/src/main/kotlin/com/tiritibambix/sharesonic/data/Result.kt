package com.tiritibambix.sharesonic.data

sealed class Result<out T> {
    data class Success<T>(val data: T) : Result<T>()
    /** [code]: the HTTP status, when the server answered with one and the caller needs it. */
    data class Error(val message: String, val code: Int? = null) : Result<Nothing>()
}
