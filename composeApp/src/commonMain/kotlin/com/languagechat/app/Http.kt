package com.languagechat.app

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException

// The app's internet connection (Ktor: OkHttp on Android, Apple's URLSession on iPhone).
// Any network failure comes out as IOException.
object Http {

    class Response(val code: Int, val body: String) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    private val client: HttpClient by lazy {
        HttpClient {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 20_000
                socketTimeoutMillis = 90_000
            }
        }
    }

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): Response = network {
        val response = client.get(url) { headers.forEach { (name, value) -> header(name, value) } }
        Response(response.status.value, response.bodyAsText())
    }

    suspend fun postForm(url: String, fields: Map<String, String>): Response = network {
        val response = client.submitForm(
            url = url,
            formParameters = parameters { fields.forEach { (name, value) -> append(name, value) } }
        )
        Response(response.status.value, response.bodyAsText())
    }

    // POSTs JSON and reads the answer line by line as it arrives (for streamed replies).
    // onResponse gets the HTTP status, a function that reads the next line (null at the end),
    // and a function that reads the whole body (for error answers).
    suspend fun <T> streamJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        onResponse: suspend (code: Int, readLine: suspend () -> String?, readAll: suspend () -> String) -> T
    ): T {
        // Errors thrown by onResponse itself (not the network) are passed on unchanged.
        var ownError: Throwable? = null
        var result: T? = null
        network {
            client.preparePost(url) {
                headers.forEach { (name, value) -> header(name, value) }
                contentType(ContentType.Application.Json)
                setBody(body)
            }.execute { response ->
                val channel = response.bodyAsChannel()
                try {
                    result = onResponse(
                        response.status.value,
                        { channel.readUTF8Line() },
                        { response.bodyAsText() }
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // The app's own errors pass through; anything else (the connection
                    // dropping mid-reply) is a network problem.
                    ownError = if (e is BackendException || e is ResponsesApi.ApiError || e is IOException) {
                        e
                    } else {
                        IOException(e.message ?: "Network error", e)
                    }
                }
            }
        }
        ownError?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private suspend fun <T> network(block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e.message ?: "Network error", e)
        }
}
