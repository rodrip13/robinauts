// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one file that knows how the wire spells an event.
 *
 * The rules that matter: an event of a type nobody knows is ignored rather
 * than stopping the stream, and an event of a known type whose fields are
 * not what they should be is ignored too.
 */
class AguiDecoderTest {

    @Test
    fun `a run that started is read`() {
        val event = AguiDecoder.decode(
            """{"type":"RUN_STARTED","threadId":"t","runId":"r"}""",
        )
        assertEquals(AguiEvent.RunStarted("t", "r"), event)
    }

    @Test
    fun `a message that opened and ended is read`() {
        assertEquals(
            AguiEvent.TextMessageStart("m", "assistant"),
            AguiDecoder.decode("""{"type":"TEXT_MESSAGE_START","messageId":"m"}"""),
        )
        assertEquals(
            AguiEvent.TextMessageEnd("m"),
            AguiDecoder.decode("""{"type":"TEXT_MESSAGE_END","messageId":"m"}"""),
        )
    }

    @Test
    fun `what was said and what was thought are different events`() {
        assertEquals(
            AguiEvent.TextMessageContent("m", "hello"),
            AguiDecoder.decode("""{"type":"TEXT_MESSAGE_CONTENT","messageId":"m","delta":"hello"}"""),
        )
        assertEquals(
            AguiEvent.ReasoningMessageContent("m", "hmm"),
            AguiDecoder.decode(
                """{"type":"REASONING_MESSAGE_CONTENT","messageId":"m","delta":"hmm"}""",
            ),
        )
    }

    @Test
    fun `a call and its result are read`() {
        assertEquals(
            AguiEvent.ToolCallStart("c", "server__tool", "m"),
            AguiDecoder.decode(
                """{"type":"TOOL_CALL_START","toolCallId":"c","toolCallName":"server__tool","parentMessageId":"m"}""",
            ),
        )
        assertEquals(
            AguiEvent.ToolCallArgs("c", "{}"),
            AguiDecoder.decode("""{"type":"TOOL_CALL_ARGS","toolCallId":"c","delta":"{}"}"""),
        )
        assertEquals(
            AguiEvent.ToolCallEnd("c"),
            AguiDecoder.decode("""{"type":"TOOL_CALL_END","toolCallId":"c"}"""),
        )
    }

    @Test
    fun `a result that failed says so`() {
        val event = AguiDecoder.decode(
            """{"type":"TOOL_CALL_RESULT","messageId":"m","toolCallId":"c","content":"no","metadata":{"isError":true}}""",
        ) as AguiEvent.ToolCallResult
        assertTrue(event.isError)
        assertEquals("no", event.content)
    }

    @Test
    fun `a result that did not fail does not say so`() {
        val event = AguiDecoder.decode(
            """{"type":"TOOL_CALL_RESULT","messageId":"m","toolCallId":"c","content":"yes"}""",
        ) as AguiEvent.ToolCallResult
        assertFalse(event.isError)
    }

    @Test
    fun `a run that finished is not a cancellation`() {
        val event = AguiDecoder.decode("""{"type":"RUN_FINISHED","runId":"r"}""") as AguiEvent.RunFinished
        assertFalse(event.cancelled)
    }

    @Test
    fun `a run somebody stopped is a cancellation`() {
        val event = AguiDecoder.decode(
            """{"type":"RUN_FINISHED","runId":"r","outcome":{"type":"cancelled"}}""",
        ) as AguiEvent.RunFinished
        assertTrue(event.cancelled)
    }

    @Test
    fun `a run that ended badly is read`() {
        assertEquals(
            AguiEvent.RunError("failed", "it failed"),
            AguiDecoder.decode("""{"type":"RUN_ERROR","code":"failed","message":"it failed"}"""),
        )
    }

    @Test
    fun `an event of a type nobody knows is ignored`() {
        assertNull(AguiDecoder.decode("""{"type":"SOMETHING_NEW","messageId":"m"}"""))
    }

    @Test
    fun `a body that is not JSON is ignored`() {
        assertNull(AguiDecoder.decode("not json"))
        assertNull(AguiDecoder.decode("[]"))
    }

    @Test
    fun `an event whose fields are not what they should be is ignored`() {
        assertNull(AguiDecoder.decode("""{"type":"TEXT_MESSAGE_START"}"""))
        assertNull(AguiDecoder.decode("""{"type":"RUN_STARTED","threadId":"t"}"""))
    }

    @Test
    fun `the events that say a run is over are the terminal ones`() {
        assertTrue(
            AguiDecoder.decode("""{"type":"RUN_FINISHED","runId":"r"}""")!!.isTerminal(),
        )
        assertTrue(
            AguiDecoder.decode("""{"type":"RUN_ERROR","code":"failed"}""")!!.isTerminal(),
        )
        assertFalse(
            AguiDecoder.decode("""{"type":"TEXT_MESSAGE_CONTENT","messageId":"m","delta":"x"}""")!!.isTerminal(),
        )
    }
}
