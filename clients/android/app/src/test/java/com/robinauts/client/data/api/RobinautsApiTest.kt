// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.api

import com.robinauts.client.core.model.Part
import com.robinauts.client.data.FakeHttp
import com.robinauts.client.data.http.ApiError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The plain JSON part of the wire.
 *
 * The shapes are the API's own (`backend/openapi.json`), and what is read
 * here is what the client draws: a conversation, its messages, and the run
 * it may attach to.
 */
class RobinautsApiTest {

    private val http = FakeHttp()

    @Test
    fun `the conversations are read as the API lists them`() = runTest {
        http.answers["/robinauts/api/conversations"] = FakeHttp.Answer.Whole(
            200,
            """
            {"items":[
              {"id":"c1","title":"Why do robins sing?","agent":"ada","model":"sonnet",
               "project_id":"p1","created_at":"2026-01-01","updated_at":"2026-01-02","running":true}
            ],"next_cursor":null}
            """.trimIndent(),
        )
        val conversations = api().conversations()
        assertEquals(1, conversations.size)
        val conversation = conversations[0]
        assertEquals("c1", conversation.id)
        assertEquals("Why do robins sing?", conversation.title)
        assertEquals("ada", conversation.agent)
        assertTrue(conversation.running)
    }

    @Test
    fun `a conversation is read with its messages and the run it may attach to`() = runTest {
        http.answers["/robinauts/api/conversations/c1"] = FakeHttp.Answer.Whole(
            200,
            """
            {
              "conversation":{"id":"c1","title":"Why","agent":"ada","model":"sonnet",
                "project_id":"p1","created_at":"","updated_at":"","running":true},
              "messages":[
                {"id":"q","role":"user","channel":"web","created_at":"","parts":[
                    {"kind":"text","text":"why?"}],"failed":false,"task_payload":null},
                {"id":"a","role":"assistant","channel":"web","created_at":"","parts":[
                    {"kind":"text","text":"because"},
                    {"kind":"tool_call","call_id":"c1","name":"server__tool","arguments":{"path":"a"}},
                    {"kind":"tool_result","call_id":"c1","text":"done","is_error":false}],
                 "failed":false,"task_payload":null,
                 "provenance":{"agent":"ada","engine":"claude","model":"sonnet","run_id":"r1"}}
              ],
              "run_id":"r1",
              "resume":{"after":12,"follows":"q"},
              "ended_badly":null
            }
            """.trimIndent(),
        )
        val opened = api().conversation("c1")
        assertEquals("c1", opened.conversation.id)
        assertEquals(2, opened.messages.size)
        assertEquals("why?", (opened.messages[0].parts[0] as Part.Text).text)
        assertEquals("r1", opened.messages[1].provenance?.runId)
        assertEquals("r1", opened.runId)
        assertEquals(12, opened.resumeAfter)
        assertEquals("q", opened.resumeFollows)
        assertNull(opened.endedBadly)
    }

    @Test
    fun `a run that ended badly is said in this build's words`() = runTest {
        http.answers["/robinauts/api/conversations/c1"] = FakeHttp.Answer.Whole(
            200,
            """
            {"conversation":{"id":"c1"},"messages":[],
             "run_id":null,"resume":null,
             "ended_badly":{"run_id":"r1","state":"interrupted","ended_at":""}}
            """.trimIndent(),
        )
        val opened = api().conversation("c1")
        assertEquals("interrupted", opened.endedState)
        assertTrue(opened.endedBadly!!.contains("interrupted"))
    }

    @Test
    fun `a refusal is a status, a code and a sentence`() = runTest {
        http.answers["/robinauts/api/conversations/nope"] = FakeHttp.Answer.Refused(
            404,
            """{"error":"not_found","detail":"that conversation is not yours"}""",
        )
        try {
            api().conversation("nope")
            fail("the refusal was not raised")
        } catch (refused: ApiError) {
            assertEquals(404, refused.status)
            assertEquals("not_found", refused.code)
            assertEquals("that conversation is not yours", refused.detail)
        }
    }

    @Test
    fun `the agents are read as the API lists them`() = runTest {
        http.answers["/robinauts/api/agents"] = FakeHttp.Answer.Whole(
            200,
            """{"items":[{"id":"ada","title":"Ada","engine":"claude","model":"sonnet",
               "models":["sonnet","opus"]}]}""",
        )
        val agents = api().agents()
        assertEquals(1, agents.size)
        assertEquals("ada", agents[0].id)
        assertEquals(listOf("sonnet", "opus"), agents[0].models)
    }

    @Test
    fun `the change feed answers with a version`() = runTest {
        http.answers["/robinauts/api/changes"] = FakeHttp.Answer.Whole(200, """{"version":42}""")
        assertEquals(42, feed().version())
    }

    @Test
    fun `the change feed is asked from a version`() = runTest {
        http.answers["/robinauts/api/changes"] = FakeHttp.Answer.Whole(200, """{"version":8}""")
        assertEquals(8, feed().await(7, 25))
        assertEquals("/robinauts/api/changes?after=7&timeout=25", http.requests.last().path)
    }

    /** The API, on the double of the test. */
    private fun api(): RobinautsApi = RobinautsApi(http)

    /** The change feed, on the double of the test. */
    private fun feed(): ChangeFeed = ChangeFeed(http)
}
