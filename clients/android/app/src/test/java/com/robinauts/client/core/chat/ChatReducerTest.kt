// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.chat

import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.model.Message
import com.robinauts.client.core.model.Part
import com.robinauts.client.core.wire.AguiEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one function that changes the chat.
 *
 * The rules the wire sets, as the frontend's own tests hold them: the three
 * no-ops that let a client re-attach without seeing anything twice, the
 * folding of a tool message into the answer that made it, and the sentences
 * a run that ended badly is said with.
 */
class ChatReducerTest {

    @Test
    fun `a message that opened is held open, and what is said goes into it`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", "he")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", "llo")))
        assertEquals(1, state.messages.size)
        val part = state.messages[0].parts[0] as ChatPart.Text
        assertEquals("hello", part.text)
        assertEquals(MessageState.Running, state.messages[0].state)
    }

    @Test
    fun `a start that is already held is nothing`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        val held = state
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        assertSame(held, state)
        assertEquals(1, state.messages.size)
    }

    @Test
    fun `an end of a message that is not held is nothing`() {
        val state = ChatState(conversationId = "c")
        assertSame(state, reduce(state, ChatAction.Event(AguiEvent.TextMessageEnd("m"))))
    }

    @Test
    fun `an ending of a run that was already seen end is nothing`() {
        val state = ChatState(conversationId = "c")
        assertSame(state, reduce(state, ChatAction.Event(AguiEvent.RunFinished("r", false))))
    }

    @Test
    fun `what arrives for a message no start was seen for opens one`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", "hello")))
        assertEquals(1, state.messages.size)
        assertEquals("hello", (state.messages[0].parts[0] as ChatPart.Text).text)
    }

    @Test
    fun `what arrives for a message that is complete is nothing`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", "hello")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageEnd("m")))
        val ended = state
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", " again")))
        assertSame(ended, state)
        assertEquals("hello", (state.messages[0].parts[0] as ChatPart.Text).text)
    }

    @Test
    fun `a result is drawn on the call that made it, and the answer remembers the tool message`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.ToolCallStart("c1", "server__tool", "m")))
        state = reduce(state, ChatAction.Event(AguiEvent.ToolCallArgs("c1", """{"path":"a"}""")))
        state = reduce(state, ChatAction.Event(AguiEvent.ToolCallEnd("c1")))
        state = reduce(state, ChatAction.Event(AguiEvent.ToolCallResult("t1", "c1", "done", false)))
        val call = state.messages[0].parts[0] as ChatPart.ToolCall
        assertEquals("done", call.result)
        assertEquals("""{"path":"a"}""", call.argsText)
        assertEquals("t1", state.messages[0].resultsId)
    }

    @Test
    fun `an answer whose calls were answered stays open until its text has ended`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.ToolCallStart("c1", "server__tool", "m")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageEnd("m")))
        assertEquals(MessageState.Running, state.messages[0].state)
        state = reduce(state, ChatAction.Event(AguiEvent.ToolCallResult("t1", "c1", "done", false)))
        assertEquals(MessageState.Stored, state.messages[0].state)
    }

    @Test
    fun `thinking is shown apart from what the answer says`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.ReasoningMessageStart("r1")))
        state = reduce(state, ChatAction.Event(AguiEvent.ReasoningMessageContent("r1", "hmm")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", "hello")))
        val parts = state.messages[0].parts
        assertEquals(2, parts.size)
        assertTrue((parts[0] as ChatPart.Text).reasoning)
        assertEquals("hmm", (parts[0] as ChatPart.Text).text)
        assertEquals("hello", (parts[1] as ChatPart.Text).text)
    }

    @Test
    fun `a run that ends closes the answer it was writing`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Started("r", "c"))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageContent("m", "hello")))
        state = reduce(state, ChatAction.Event(AguiEvent.RunFinished("r", false)))
        assertEquals(MessageState.Stored, state.messages[0].state)
        assertNull(state.runId)
    }

    @Test
    fun `a run somebody stopped is said so, and is not a failure`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Started("r", "c"))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.RunFinished("r", true)))
        assertEquals(MessageState.Cancelled, state.messages[0].state)
        assertEquals(ENDED_BADLY["cancelled"], state.ended)
    }

    @Test
    fun `a run that ended badly says its sentence`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Started("r", "c"))
        state = reduce(state, ChatAction.Event(AguiEvent.TextMessageStart("m", "assistant")))
        state = reduce(state, ChatAction.Event(AguiEvent.RunError("failed", "the backend's words")))
        assertEquals(MessageState.Failed, state.messages[0].state)
        assertEquals(RUN_ERRORS["failed"], state.messages[0].detail)
    }

    @Test
    fun `a conversation that is read replaces the thread, and says nothing twice`() {
        val state = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened(
                conversationId = "c",
                messages = listOf(
                    message("q", "user", "why?"),
                    message("a", "assistant", "because"),
                ),
                runId = null,
                endedBadly = null,
            ),
        )
        assertEquals(2, state.messages.size)
        assertEquals("why?", (state.messages[0].parts[0] as ChatPart.Text).text)
    }

    @Test
    fun `a message the state already holds is not rebuilt`() {
        val opened = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened(
                conversationId = "c",
                messages = listOf(message("q", "user", "why?")),
                runId = null,
                endedBadly = null,
            ),
        )
        val again = reduce(
            opened,
            ChatAction.Opened(
                conversationId = "c",
                messages = listOf(message("q", "user", "why?")),
                runId = null,
                endedBadly = null,
            ),
        )
        assertSame(opened.messages[0], again.messages[0])
    }

    @Test
    fun `a tool message is folded into the answer that made it`() {
        val state = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened(
                conversationId = "c",
                messages = listOf(
                    message(
                        "a",
                        "assistant",
                        "let me look",
                        Part.ToolCall("c1", "server__tool", JsonObject(emptyMap())),
                    ),
                    message(
                        "t1",
                        "tool",
                        "",
                        Part.ToolResult("c1", "done", false),
                    ),
                ),
                runId = null,
                endedBadly = null,
            ),
        )
        assertEquals(1, state.messages.size)
        val call = state.messages[0].parts[1] as ChatPart.ToolCall
        assertEquals("done", call.result)
        assertEquals("t1", state.messages[0].resultsId)
    }

    @Test
    fun `a turn that was refused puts the thread back as it was`() {
        var state = ChatState(conversationId = "c")
        state = reduce(state, ChatAction.Opened("c", listOf(message("q", "user", "why?")), null, null))
        val before = state.messages
        state = reduce(state, ChatAction.Asked("unsent:1", "q", "why not"))
        assertEquals(2, state.messages.size)
        state = reduce(state, ChatAction.Refused("the conversation is answering"))
        assertEquals(before, state.messages)
        assertEquals("the conversation is answering", state.ended)
    }

    @Test
    fun `a new message goes after the end of the thread`() {
        val state = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened(
                "c",
                listOf(message("q", "user", "why?"), message("a", "assistant", "because")),
                null,
                null,
            ),
        )
        assertEquals("a", under(state))
        val asked = askedIn(state, "and why?")
        assertEquals(AskedIn.Reply("and why?", "a"), asked)
    }

    @Test
    fun `a message after a question nobody answered replaces that question`() {
        // A conversation whose last message is a question with no answer: the
        // question was stored and nothing came of it, so what is written now
        // is a new version of it.
        val state = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened("c", listOf(message("q", "user", "why?")), null, null),
        )
        assertEquals(AskedIn.Edit("why not", "q"), askedIn(state, "why not"))
        // The thread is cut after what came before the question, which here
        // is nothing: the question is replaced, not appended to.
        assertNull(under(state))
    }

    @Test
    fun `the parent of a message is the one before it`() {
        val messages = listOf(
            ChatMessage("q", "user", emptyList(), MessageState.Stored),
            ChatMessage("a", "assistant", emptyList(), MessageState.Stored),
        )
        assertEquals("q", parentOf(messages, "a"))
        assertNull(parentOf(messages, "q"))
    }

    @Test
    fun `the question of a turn is the nearest one before it`() {
        val state = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened(
                "c",
                listOf(
                    message("q", "user", "why?"),
                    message("a", "assistant", "because"),
                    message("q2", "user", "and?"),
                    message("a2", "assistant", "so"),
                ),
                null,
                null,
            ),
        )
        assertEquals("q", turnStart(state, "a"))
        assertEquals("q2", turnStart(state, "a2"))
    }

    @Test
    fun `the stored parent of an answer is its tool message`() {
        val state = reduce(
            ChatState(conversationId = "c"),
            ChatAction.Opened(
                "c",
                listOf(
                    message("q", "user", "why?"),
                    message(
                        "a",
                        "assistant",
                        "let me look",
                        Part.ToolCall("c1", "server__tool", JsonObject(emptyMap())),
                    ),
                    message("t1", "tool", "", Part.ToolResult("c1", "done", false)),
                ),
                null,
                null,
            ),
        )
        assertEquals("t1", storedParent(state, "a"))
    }

    @Test
    fun `a message the server has never been told about is said so`() {
        assertTrue(isUnsent("unsent:1"))
        assertTrue(!isUnsent("6b1f0f4e-0000-4000-8000-000000000000"))
        assertNotNull(UNSENT)
    }

    /** A message of the API's, as the chat reads it. */
    private fun message(
        id: String,
        role: String,
        text: String,
        vararg extra: Part,
    ): Message = Message(
        id = id,
        role = role,
        createdAt = "",
        failed = false,
        parts = listOf(Part.Text(text)) + extra.toList(),
        provenance = null,
    )
}
