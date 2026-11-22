// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.stream

import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.json.JsonString
import com.robinauts.client.core.sse.SseBlock
import com.robinauts.client.core.sse.SseOverflowException
import com.robinauts.client.core.sse.SseParser
import com.robinauts.client.core.wire.AguiDecoder
import com.robinauts.client.core.wire.isTerminal
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.data.http.HttpPort
import com.robinauts.client.data.http.StreamResponse
import com.robinauts.client.domain.Numbered
import com.robinauts.client.domain.TurnRequest
import com.robinauts.client.domain.TurnUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** The stream could not be picked up again. */
class StreamLostException(message: String) : Exception(message)

/** The answer was not one of our event streams. */
class UnreadableStreamException(message: String) : Exception(message)

/**
 * How many times a dropped stream is opened again, and how long before each.
 *
 * A handful: a deployment restarting, a proxy closing a connection, a phone
 * changing network. Past that, something is wrong that trying again will not
 * fix, and the conversation is still on the server — reopening it is how the
 * answer is seen.
 */
data class RetryPolicy(
    val retries: Int = 4,
    val backoffMillis: List<Long> = listOf(250, 500, 1000, 2000),
) {
    /** How long to wait before try number `tries`, counted from zero. */
    fun delay(tries: Int): Long = backoffMillis.getOrElse(tries) { backoffMillis.last() }
}

/**
 * The stream of a turn.
 *
 * A port of `frontend/src/chat/agui/client.ts`, translated rather than
 * copied. What it does, and nothing else:
 *
 * - opens the three streaming routes of `docs/specs/wire.md` and reads the
 *   run and the conversation out of the response headers, so that a client
 *   which got the headers and then lost the connection can still re-attach;
 * - turns each block into one of the AG-UI events;
 * - **carries on where it left off** when a connection drops before the run
 *   ended: the last `id:` it saw is the position, `Last-Event-ID` is how it
 *   is said, and the backend replays no event it has had in full;
 * - gives up after a bounded number of tries, because a stream nobody can
 *   open again is a thing to say rather than a thing to keep doing.
 *
 * **A refusal is a status and comes before the stream** (`docs/specs/wire.md`),
 * so everything that can be refused — a conversation already answering, a
 * body that is neither shape of a turn, a run that is not there — arrives as
 * an [ApiError] from the call that opened the stream.
 *
 * **The stream is read off the main thread.** The calls it makes are
 * blocking ones, and the platform refuses a socket that is opened on the
 * main thread of the app: the answer would be a crash, not an answer.
 */
class TurnStream(
    private val http: HttpPort,
    private val policy: RetryPolicy = RetryPolicy(),
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** The stream of the turn that answers the first question of a conversation. */
    fun start(agentId: String, text: String): Flow<TurnUpdate> {
        val body = JsonObject(
            mapOf(
                "agent_id" to JsonString(agentId),
                "text" to JsonString(text),
            ),
        )
        return stream("/robinauts/api/turns", body).flowOn(Dispatchers.IO)
    }

    /** The stream of a turn in a conversation that exists. */
    fun continueTurn(conversationId: String, turn: TurnRequest): Flow<TurnUpdate> =
        stream("/robinauts/api/conversations/$conversationId/turns", turn.body())
            .flowOn(Dispatchers.IO)

    /** The stream of a turn that is already going, from a position. */
    fun attach(conversationId: String, runId: String, after: Int): Flow<TurnUpdate> = flow {
        emit(TurnUpdate.Started(runId, conversationId))
        emitAll(follow(conversationId, runId, after, null))
    }.flowOn(Dispatchers.IO)

    /** A turn that begins: the response is the stream of the turn it began. */
    private fun stream(path: String, body: JsonObject): Flow<TurnUpdate> = flow {
        val response = http.postStream(path, body, headers = mapOf("accept" to "text/event-stream"))
        // Every stream of ours carries both headers and a body, and **both
        // ids are uuids**: they go straight into a request path and into a
        // route, so a header that is not one is not read as one. Anything else
        // answering here is not one of our streams.
        val runId = response.header(RUN_ID_HEADER)
        val conversationId = response.header(CONVERSATION_ID_HEADER)
        if (runId == null || conversationId == null || !isUuid(runId) || !isUuid(conversationId)) {
            response.body.close()
            throw UnreadableStreamException("the answer was not one of our event streams")
        }
        // The run is said before its first event: the headers that carry it
        // arrive before anything else does.
        emit(TurnUpdate.Started(runId, conversationId))
        emitAll(follow(conversationId, runId, 0, response))
    }

    /**
     * The events of that run, picking the stream up again when it drops.
     *
     * The loop is: read until the stream ends; if it ended with a terminal
     * event the run is over and so is this; otherwise the connection went and
     * the run did not, so wait a moment and open
     * `GET /robinauts/api/conversations/{id}/runs/{run_id}/events` after the
     * last position seen. `Last-Event-ID` is how that position is said.
     */
    private fun follow(
        conversationId: String,
        runId: String,
        from: Int,
        first: StreamResponse?,
    ): Flow<TurnUpdate> = flow {
        var response = first
        var position = from
        var tries = 0
        while (true) {
            var carried = false
            try {
                // **The opening is inside the try**, so that a re-attach whose
                // *request* does not arrive is retried like a stream that
                // connected and then ended. Outside it, the one failure that a
                // dropped network is most likely to produce — the next `GET`
                // never getting through — would have been the one failure that
                // ended the watch.
                val current = response ?: http.openStream(
                    eventsPath(conversationId, runId),
                    headers(position),
                )
                response = current
                // **The blocks are read as they arrive**, never collected
                // first: a long answer is held in memory a word at a time.
                var finished = false
                blocks(current).collect { block ->
                    if (finished) return@collect
                    val event = AguiDecoder.decode(block.data) ?: return@collect
                    val over = event.isTerminal()
                    var numbered = false
                    // An id nothing here could have sent is **not a position**,
                    // and not a reason to drop the event either: this build
                    // writes whole numbers and only whole numbers, so anything
                    // else came from something in front of the deployment.
                    // The event is read; the id is not.
                    val seen = positionOf(block.id)
                    if (seen != null) {
                        if (seen > position) {
                            position = seen
                            numbered = true
                            // A stream that is delivering is a connection that
                            // works, so the budget below is about connections
                            // that do not: it counts tries since the last
                            // event the platform numbered, not since the watch
                            // began.
                            carried = true
                        } else if (!over) {
                            // **A numbered event that does not move the
                            // position forward is one this watcher has had in
                            // full.** An id means "everything derived from the
                            // run's events up to here has been sent", and this
                            // build never asks from before what it has seen,
                            // so the backend cannot send one: what can is
                            // something in front of the deployment replaying a
                            // block. Reading it would say a delta twice, and
                            // counting it as delivery would reset the budget
                            // below — so a proxy replaying one event and
                            // cutting would be reconnected to for ever.
                            //
                            // **Never an ending, whatever its id says.**
                            // Every stream ends with one, and a watcher that
                            // dropped the one it was sent would wait for an
                            // answer that has already been given.
                            return@collect
                        }
                    }
                    emit(TurnUpdate.Event(Numbered(if (numbered) position else null, event)))
                    // The run is over: every stream ends with one of these, and
                    // one that merely closed is a connection to make again.
                    if (over) finished = true
                }
                if (finished) return@flow
            } catch (refusal: ApiError) {
                // **A refusal is an answer, not a connection that went.** A run
                // that is not this person's (404), a position it has not
                // reached (422), a session that ended (401): asking again asks
                // the same question and gets the same answer.
                throw refusal
            } catch (overflow: SseOverflowException) {
                throw overflow
            } catch (network: IOException) {
                // The connection went. Another try may pick it up.
            }
            response = null
            if (carried) tries = 0
            // Here three ways — the body ended, reading it threw, or the
            // request for it did — and none of them is the run saying it is
            // over. So the connection went and the run did not: it is picked
            // up where it was left off.
            if (tries >= policy.retries) {
                throw StreamLostException(
                    "the connection to this answer was lost and could not be picked up again",
                )
            }
            wait(policy.delay(tries))
            tries += 1
        }
    }

    /** The headers that re-attach at that position. */
    private fun headers(position: Int): Map<String, String> {
        val headers = mutableMapOf("accept" to "text/event-stream")
        // Said once. The backend reads both `after` and this and refuses two
        // that disagree, so there is nothing to gain from sending the same
        // number twice.
        if (position > 0) headers["last-event-id"] = position.toString()
        return headers
    }

    /** The route that carries the events of a run. */
    private fun eventsPath(conversationId: String, runId: String): String =
        "/robinauts/api/conversations/$conversationId/runs/$runId/events"

    /**
     * The blocks of that stream, as they arrive.
     *
     * The body is read in pieces and never whole: a turn's answer can be
     * long, and a phone holds it in memory a word at a time.
     */
    private fun blocks(response: StreamResponse): Flow<SseBlock> = flow {
        val parser = SseParser()
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val bytes = ByteArray(8 * 1024)
        val chars = CharBuffer.allocate(8 * 1024)
        response.body.use { stream ->
            while (true) {
                val read = stream.read(bytes)
                if (read == -1) break
                // The decoder is given the bytes as they come: a chunk may end
                // in the middle of a character, and the rest of it is in the
                // next one.
                decoder.decode(ByteBuffer.wrap(bytes, 0, read), chars, true)
                chars.flip()
                val text = chars.toString()
                chars.clear()
                for (block in parser.feed(text)) emit(block)
            }
        }
        decoder.decode(ByteBuffer.allocate(0), chars, true)
        decoder.flush(chars)
        chars.flip()
        if (chars.hasRemaining()) {
            for (block in parser.feed(chars.toString())) emit(block)
        }
        // A stream that ended without its last blank line still said
        // something: what is left is used only when it is a complete block.
        parser.finish()?.let { emit(it) }
    }
}

/** The position that id is, when it is one. */
private fun positionOf(id: String?): Int? {
    if (id == null || id.isEmpty()) return null
    if (!id.all { it in '0'..'9' }) return null
    return id.toIntOrNull()?.takeIf { it <= Int.MAX_VALUE }
}

/** Whether that is one of the backend's ids. */
private fun isUuid(value: String): Boolean = UUID_PATTERN.matches(value)

private val UUID_PATTERN =
    Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/** The header that carries the turn's id. */
const val RUN_ID_HEADER = "x-robinauts-run-id"

/** The header that carries the conversation's id. */
const val CONVERSATION_ID_HEADER = "x-robinauts-conversation-id"

/** The body of that turn, as the wire writes it. */
private fun TurnRequest.body(): JsonObject = when (this) {
    is TurnRequest.Text -> JsonObject(
        mapOf(
            "text" to JsonString(text),
            "parent_id" to JsonString(parentId),
        ),
    )
    is TurnRequest.Edit -> JsonObject(
        mapOf(
            "text" to JsonString(text),
            "edit" to JsonString(editId),
        ),
    )
    is TurnRequest.Regenerate -> JsonObject(mapOf("regenerate" to JsonString(answerId)))
    is TurnRequest.Retry -> JsonObject(mapOf("retry" to JsonString(failedAnswerId)))
}
