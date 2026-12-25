package dev.openhands.mobile

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface AuthResult {
    data object Valid : AuthResult
    data object Unauthorized : AuthResult
    data class HttpError(val code: Int) : AuthResult
    data object NetworkError : AuthResult
}

/** Blocking call; run it off the main thread. */
class AuthClient(private val endpoints: Endpoints) {

    fun validate(token: String): AuthResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoints.meUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
            }
            when (connection.responseCode) {
                200 -> AuthResult.Valid
                401, 403 -> AuthResult.Unauthorized
                else -> AuthResult.HttpError(connection.responseCode)
            }
        } catch (e: IOException) {
            AuthResult.NetworkError
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 15_000
    }
}
