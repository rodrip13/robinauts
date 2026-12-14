// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.http

import com.robinauts.client.core.json.Json
import com.robinauts.client.core.json.JsonException
import com.robinauts.client.core.json.JsonObject

/**
 * The HTTP the client speaks.
 *
 * **The port, and not the engine.** Everything above it — the API, the
 * change feed, the stream of a turn — asks for a response or for a stream
 * and never names `HttpURLConnection`. That is what lets a test hand it a
 * double and drive a turn one event at a time, and it is the same shape the
 * rest of the client has (`domain/ConversationRepository.kt`).
 */
interface HttpPort {
    /** A `GET` of that path. */
    fun get(path: String, headers: Map<String, String> = emptyMap()): HttpResponse

    /** A `POST` of that body to that path. */
    fun post(path: String, body: JsonObject, headers: Map<String, String> = emptyMap()): HttpResponse

    /** A response whose body is a stream. */
    fun openStream(path: String, headers: Map<String, String> = emptyMap()): StreamResponse

    /** A `POST` whose answer is a stream. */
    fun postStream(
        path: String,
        body: JsonObject,
        headers: Map<String, String> = emptyMap(),
    ): StreamResponse
}

/**
 * That status and body as the refusal it is.
 *
 * **One place, so that a refusal reads the same everywhere.** The backend
 * writes `{"error": ..., "detail": ...}` (`backend/api/errors.py`), and a
 * body that is not that is a body with no code in it: the status is the
 * code then, and the sentence is a fixed one.
 */
internal fun refusalOf(status: Int, body: String): ApiError {
    val read = try {
        Json.parse(body) as? JsonObject
    } catch (_: JsonException) {
        null
    }
    return ApiError(
        status = status,
        code = read?.optString("error") ?: "http_$status",
        detail = read?.optString("detail") ?: "the request was refused",
    )
}
