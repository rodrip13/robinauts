// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.stream

import com.robinauts.client.core.wire.AguiEvent
import com.robinauts.client.data.FakeHttp
import com.robinauts.client.data.http.ApiError
import com.robinauts.client.domain.TurnRequest
import com.robinauts.client.domain.TurnUpdate
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The stream of a turn.
 *
 * The rules that matter to a phone: the run is said before any event, a
 * dropped connection is picked up again from the last position, and a
 * refusal is not a connection that went.
 */
class TurnStreamTest {

    private val http = FakeHttp()

    private val runId = "11111111-1111-4111-8111-111111111111"
    private val conversationId = "22222222-2222-4222-8222-222222222222"

    private val turnsPath = "/robinauts/api/turns"
    private val continuePath = "/robinauts/api/conversations/$conversationId/turns"
    private val eventsPath = "/robinauts/api/conversations/$conversationId/runs/$runId/events"

    @Test
    fun `the run is said before any event of it`() = runTest {
        http.answers[turnsPath] = FakeHttp.Answer.Stream(
            headers = headers(),
            chunks = listOf(
                "data: {\"type\":\"TEXT_MESSAGE_START\",\"messageId\":\"m\"}\n\n",
                "data: {\"type\":\"RUN_FINISHED\",\"runId\":\"$runId\"}\n\n",
            ),
        )
        val updates = stream().start("agent", "hello").toList()
        assertEquals(TurnUpdate.Started(runId, conversationId), updates.first())
        assertEquals(2, updates.size - 1)
    }

    @Test
    fun `the events of the run arrive in order`() = runTest {
        http.answers[turnsPath] = FakeHttp.Answer.Stream(
            headers = headers(),
            chunks = listOf(
                "data: {\"type\":\"TEXT_MESSAGE_START\",\"messageId\":\"m\"}\n\n",
                "data: {\"type\":\"TEXT_MESSAGE_CONTENT\",\"messageId\":\"m\",\"delta\":\"hi\"}\n\n",
                "data: {\"type\":\"RUN_FINISHED\",\"runId\":\"$runId\"}\n\n",
            ),
        )
        val updates = stream().start("agent", "hello").toList()
        assertEquals(3, updates.size - 1)
        val event = (updates[2] as TurnUpdate.Event).numbered.event
        assertEquals("hi", (event as AguiEvent.TextMessageContent).delta)
    }

    @Test
    fun `a connection that went is picked up again from the last position`() = runTest {
        http.answers[turnsPath] = FakeHttp.Answer.Stream(
            headers = headers(),
            chunks = listOf("id: 3\ndata: {\"type\":\"TEXT_MESSAGE_START\",\"messageId\":\"m\"}\n\n"),
        )
        http.answers[eventsPath] = FakeHttp.Answer.Stream(
            headers = emptyMap(),
            chunks = listOf("data: {\"type\":\"RUN_FINISHED\",\"runId\":\"$runId\"}\n\n"),
        )
        val updates = stream().start("agent", "hello").toList()

        // The event that was seen, and the ending that came after the
        // re-attach.
        assertEquals(2, updates.size - 1)
        // The re-attach asks from the last position it saw.
        val reattach = http.requests.last { it.path == eventsPath }
        assertEquals("3", reattach.headers["last-event-id"])
    }

    @Test
    fun `a refusal is an answer and is not asked again`() = runTest {
        http.answers[continuePath] = FakeHttp.Answer.Refused(
            409,
            """{"error":"one_at_a_time","detail":"the conversation is answering"}""",
        )
        try {
            stream().continueTurn(conversationId, TurnRequest.Text("hi", "p")).toList()
            fail("the refusal was not raised")
        } catch (refused: ApiError) {
            assertEquals(409, refused.status)
            assertEquals("one_at_a_time", refused.code)
            assertEquals("the conversation is answering", refused.detail)
        }
        assertEquals(1, http.requests.count { it.path == continuePath })
    }

    @Test
    fun `a stream that cannot be picked up again is a thing to say`() = runTest {
        http.answers[continuePath] = FakeHttp.Answer.Stream(headers = headers(), chunks = listOf())
        http.answers[eventsPath] = FakeHttp.Answer.Stream(headers = emptyMap(), chunks = listOf())
        try {
            stream().continueTurn(conversationId, TurnRequest.Text("hi", "p")).toList()
            fail("the loss was not raised")
        } catch (_: StreamLostException) {
            // The budget of tries ran out, which is what is said.
        }
        // The first try, and the four tries after it.
        assertEquals(5, http.requests.size)
        assertTrue(http.requests.count { it.path == eventsPath } == 4)
    }

    @Test
    fun `a stream that is not ours is refused`() = runTest {
        http.answers[turnsPath] = FakeHttp.Answer.Stream(
            headers = emptyMap(),
            chunks = listOf("data: {}\n\n"),
        )
        try {
            stream().start("agent", "hello").toList()
            fail("the stream was read")
        } catch (_: UnreadableStreamException) {
            // No run id and no conversation id: this is not one of ours.
        }
    }

    @Test
    fun `the stream is read off the thread that asked for it`() = runTest {
        http.answers[turnsPath] = FakeHttp.Answer.Stream(
            headers = headers(),
            chunks = listOf("data: {\"type\":\"RUN_FINISHED\",\"runId\":\"$runId\"}\n\n"),
        )
        val caller = Thread.currentThread().name
        stream().start("agent", "hello").toList()

        // **The platform refuses a socket opened on the main thread of the
        // app**, and the app asks for a turn from its own thread. So the call
        // has to be made somewhere else: the phone would crash otherwise.
        assertTrue(http.threads.isNotEmpty())
        assertTrue(
            "the stream was read on the thread that asked for it: ${http.threads}",
            http.threads.none { it == caller },
        )    }

    /** The headers every stream of ours carries. */
    private fun headers(): Map<String, String> = mapOf(
        RUN_ID_HEADER to runId,
        CONVERSATION_ID_HEADER to conversationId,
    )

    /** A stream that does not wait between tries, so the test does not. */
    private fun stream(): TurnStream = TurnStream(http, RetryPolicy(retries = 4), wait = { })
}
