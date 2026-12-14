// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.http

import com.robinauts.client.core.json.Json
import com.robinauts.client.core.json.JsonException
import com.robinauts.client.core.json.JsonObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * A refusal of the backend: a status, the code it named, and its sentence.
 *
 * The backend writes [detail] for a person (`api/errors.py`), and it is
 * already cleared of anything that came from outside.
 */
class ApiError(
    val status: Int,
    val code: String,
    val detail: String,
) : Exception(detail)

/** A response that arrived whole. */
data class HttpResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, List<String>>,
) {
    /** The first value of that header, or nothing when it is not there. */
    fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()
}

/**
 * A response whose body is still to be read.
 *
 * The headers are read before the body is touched, which is what lets a
 * client that got the headers and then lost the connection re-attach: the
 * turn's id and the conversation's are in them (`docs/specs/wire.md`).
 */
class StreamResponse(
    val status: Int,
    val headers: Map<String, List<String>>,
    val body: InputStream,
) {
    /** The first value of that header, or nothing when it is not there. */
    fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()
}

/**
 * The HTTP of the platform.
 *
 * Over `HttpURLConnection`, as `fetch` was the platform's in the frontend:
 * no dependency, and everything the wire needs — a body read in pieces, the
 * headers before it, HTTPS, timeouts, and a `POST` with a body.
 *
 * **The bearer is added here and nowhere else.** One place decides what
 * every request carries, so no call can be made without it by accident.
 *
 * **The deployment is asked for, not held.** The address of the deployment
 * and the secret of the session are read when a request is made, so a phone
 * that pairs -- or that is unpaired -- talks to the right deployment from
 * the first request after it, with no engine to be rebuilt.
 */
class HttpEngine(
    private val baseUrl: () -> String,
    private val bearer: () -> String?,
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
) : HttpPort {
    /** A `GET` of that path. */
    override fun get(path: String, headers: Map<String, String>): HttpResponse =
        send("GET", path, null, headers)

    /** A `POST` of that body to that path. */
    override fun post(path: String, body: JsonObject, headers: Map<String, String>): HttpResponse =
        send("POST", path, body, headers)

    /**
     * A response whose body is a stream.
     *
     * The status is checked before the body is handed over: a refusal comes
     * as a status and a body of its own, never as a stream of events.
     */
    override fun openStream(path: String, headers: Map<String, String>): StreamResponse {
        val connection = open("GET", path, headers)
        val status = connection.responseCode
        if (status >= 400) {
            val body = readError(connection, status)
            connection.disconnect()
            throw refusal(status, body)
        }
        return StreamResponse(status, connection.headerFields, connection.inputStream)
    }

    /**
     * A `POST` whose answer is a stream.
     *
     * The body is written before the status is read, and the status is read
     * before the body is handed over: a refusal is a status and a body of its
     * own, never a stream of events (`docs/specs/wire.md`).
     */
    override fun postStream(
        path: String,
        body: JsonObject,
        headers: Map<String, String>,
    ): StreamResponse {
        val connection = open("POST", path, headers)
        try {
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")
            val bytes = Json.write(body).toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            if (status >= 400) {
                throw refusal(status, readError(connection, status))
            }
            return StreamResponse(status, connection.headerFields, connection.inputStream)
        } catch (error: Throwable) {
            connection.disconnect()
            throw error
        }
    }

    private fun send(
        method: String,
        path: String,
        body: JsonObject?,
        headers: Map<String, String>,
    ): HttpResponse {
        val connection = open(method, path, headers)
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("content-type", "application/json")
                val bytes = Json.write(body).toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status >= 400) {
                throw refusal(status, readError(connection, status))
            }
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return HttpResponse(status, text, connection.headerFields)
        } finally {
            connection.disconnect()
        }
    }

    private fun open(method: String, path: String, headers: Map<String, String>): HttpURLConnection {
        val connection = URL(url(path)).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = connectTimeoutMillis
        connection.readTimeout = readTimeoutMillis
        connection.instanceFollowRedirects = false
        for ((name, value) in headers) {
            connection.setRequestProperty(name, value)
        }
        connection.setRequestProperty("accept", "application/json")
        bearer()?.let { connection.setRequestProperty("authorization", "Bearer $it") }
        return connection
    }

    /** The URL of that path on the deployment this engine talks to. */
    fun url(path: String): String {
        val root = baseUrl().trimEnd('/')
        val suffix = if (path.startsWith("/")) path else "/$path"
        return root + suffix
    }

    /** The body of a refusal, read as the backend writes it. */
    private fun readError(connection: HttpURLConnection, status: Int): String {
        val stream = connection.errorStream ?: connection.inputStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    }

    /** That body as the refusal it is. */
    private fun refusal(status: Int, body: String): ApiError = refusalOf(status, body)
}
