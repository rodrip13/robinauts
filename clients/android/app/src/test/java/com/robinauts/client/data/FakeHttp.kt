// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data

import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.data.http.HttpPort
import com.robinauts.client.data.http.HttpResponse
import com.robinauts.client.data.http.StreamResponse
import com.robinauts.client.data.http.refusalOf
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * The HTTP the client speaks, answered by the test.
 *
 * **A double, and not a server.** The client asks for a response or for a
 * stream, and this answers with whatever the test scripted — which is what
 * lets a test drive a turn one event at a time, and a refusal through the
 * same code the real engine uses.
 */
class FakeHttp : HttpPort {

    /** A request the client made. */
    data class Request(
        val method: String,
        val path: String,
        val body: JsonObject?,
        val headers: Map<String, String>,
    )

    /** What a path answers. */
    sealed interface Answer {
        /** A whole body. */
        data class Whole(val status: Int, val body: String) : Answer

        /** A refusal. */
        data class Refused(val status: Int, val body: String) : Answer

        /** A stream of blocks. */
        data class Stream(
            val headers: Map<String, String>,
            val chunks: List<String>,
        ) : Answer
    }

    /** What that path answers, by its path without the query. */
    private fun answerOf(path: String): Answer =
        answers[path.substringBefore('?')]
            ?: fallback
            ?: Answer.Refused(404, """{"error":"not_found"}""")

    /** The requests that were made, in order. */
    val requests = mutableListOf<Request>()

    /**
     * The thread each request was made on.
     *
     * **What the platform refuses is a socket opened on the main thread**,
     * and a test that does not say which thread it was on cannot tell that
     * the stream moved off it.
     */
    val threads = mutableListOf<String>()

    /** What each path answers; the last one answers every path. */
    val answers = mutableMapOf<String, Answer>()

    /** What answers when no path was scripted. */
    var fallback: Answer? = null

    override fun get(path: String, headers: Map<String, String>): HttpResponse {
        val request = Request("GET", path, null, headers)
        requests += request
        threads += Thread.currentThread().name
        val answer = answerOf(path)
        return when (answer) {
            is Answer.Whole -> HttpResponse(answer.status, answer.body, emptyMap())
            is Answer.Refused -> throw refusalOf(answer.status, answer.body)
            is Answer.Stream -> throw IllegalStateException("that path answers with a stream")
        }
    }

    override fun post(
        path: String,
        body: JsonObject,
        headers: Map<String, String>,
    ): HttpResponse {
        val request = Request("POST", path, body, headers)
        requests += request
        threads += Thread.currentThread().name
        val answer = answerOf(path)
        return when (answer) {
            is Answer.Whole -> HttpResponse(answer.status, answer.body, emptyMap())
            is Answer.Refused -> throw refusalOf(answer.status, answer.body)
            is Answer.Stream -> throw IllegalStateException("that path answers with a stream")
        }
    }

    override fun openStream(path: String, headers: Map<String, String>): StreamResponse {
        val request = Request("GET", path, null, headers)
        requests += request
        threads += Thread.currentThread().name
        val answer = answerOf(path)
        return when (answer) {
            is Answer.Stream -> StreamResponse(
                status = 200,
                headers = answer.headers.mapValues { listOf(it.value) },
                body = streamOf(answer.chunks),
            )
            is Answer.Whole -> StreamResponse(
                status = answer.status,
                headers = emptyMap(),
                body = ByteArrayInputStream(answer.body.toByteArray()),
            )
            is Answer.Refused -> throw refusalOf(answer.status, answer.body)
        }
    }

    override fun postStream(
        path: String,
        body: JsonObject,
        headers: Map<String, String>,
    ): StreamResponse {
        val request = Request("POST", path, body, headers)
        requests += request
        threads += Thread.currentThread().name
        val answer = answerOf(path)
        return when (answer) {
            is Answer.Stream -> StreamResponse(
                status = 200,
                headers = answer.headers.mapValues { listOf(it.value) },
                body = streamOf(answer.chunks),
            )
            is Answer.Whole -> StreamResponse(
                status = answer.status,
                headers = emptyMap(),
                body = ByteArrayInputStream(answer.body.toByteArray()),
            )
            is Answer.Refused -> throw refusalOf(answer.status, answer.body)
        }
    }

    /** The body of a stream, as the client reads it: in pieces. */
    private fun streamOf(chunks: List<String>): InputStream {
        val text = chunks.joinToString("")
        val bytes = text.toByteArray()
        return object : InputStream() {
            private var at = 0
            override fun read(): Int {
                if (at >= bytes.size) return -1
                return bytes[at++].toInt() and 0xFF
            }

            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                if (at >= bytes.size) return -1
                val count = minOf(length, bytes.size - at)
                System.arraycopy(bytes, at, target, offset, count)
                at += count
                return count
            }
        }
    }
}
