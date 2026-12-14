// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.wire

import com.robinauts.client.core.json.Json
import com.robinauts.client.core.json.JsonException
import com.robinauts.client.core.json.JsonBoolean
import com.robinauts.client.core.json.JsonObject
import com.robinauts.client.core.json.JsonValue

/**
 * The one file that knows how the wire spells an event.
 *
 * A port of `frontend/src/chat/agui/events.ts`, translated rather than
 * copied.
 *
 * The wire is camel case — it is the AG-UI package's own JSON on the other
 * side — and this is the one file that knows it. The one thing it reads out
 * of `metadata` is the error flag on a result, which is the one thing the
 * backend puts there (`docs/specs/wire.md`).
 */
object AguiDecoder {

    /**
     * That `data:` line as an event, or nothing for one to ignore.
     *
     * Nothing covers three things a client has to survive: a body that is
     * not JSON, an event type nobody here has a case for, and an event of a
     * known type whose fields are not what they should be. None of them is
     * worth stopping a stream for, and none of them is worth guessing at
     * either.
     */
    fun decode(data: String): AguiEvent? {
        val body = try {
            Json.parse(data)
        } catch (_: JsonException) {
            return null
        }
        val read = body as? JsonObject ?: return null
        return when (val type = read.optString("type")) {
            null -> null
            "RUN_STARTED" -> {
                val threadId = read.optString("threadId") ?: return null
                val runId = read.optString("runId") ?: return null
                AguiEvent.RunStarted(threadId, runId)
            }
            "TEXT_MESSAGE_START" -> {
                val messageId = read.optString("messageId") ?: return null
                AguiEvent.TextMessageStart(messageId, read.optString("role") ?: "assistant")
            }
            "TEXT_MESSAGE_CONTENT", "REASONING_MESSAGE_CONTENT" -> {
                val messageId = read.optString("messageId") ?: return null
                val delta = read.optString("delta") ?: return null
                if (type == "TEXT_MESSAGE_CONTENT") {
                    AguiEvent.TextMessageContent(messageId, delta)
                } else {
                    AguiEvent.ReasoningMessageContent(messageId, delta)
                }
            }
            "TEXT_MESSAGE_END", "REASONING_MESSAGE_START", "REASONING_MESSAGE_END" -> {
                val messageId = read.optString("messageId") ?: return null
                when (type) {
                    "TEXT_MESSAGE_END" -> AguiEvent.TextMessageEnd(messageId)
                    "REASONING_MESSAGE_START" -> AguiEvent.ReasoningMessageStart(messageId)
                    else -> AguiEvent.ReasoningMessageEnd(messageId)
                }
            }
            "TOOL_CALL_START" -> {
                val toolCallId = read.optString("toolCallId") ?: return null
                val toolCallName = read.optString("toolCallName") ?: return null
                AguiEvent.ToolCallStart(toolCallId, toolCallName, read.optString("parentMessageId"))
            }
            "TOOL_CALL_ARGS" -> {
                val toolCallId = read.optString("toolCallId") ?: return null
                val delta = read.optString("delta") ?: return null
                AguiEvent.ToolCallArgs(toolCallId, delta)
            }
            "TOOL_CALL_END" -> {
                val toolCallId = read.optString("toolCallId") ?: return null
                AguiEvent.ToolCallEnd(toolCallId)
            }
            "TOOL_CALL_RESULT" -> {
                val messageId = read.optString("messageId") ?: return null
                val toolCallId = read.optString("toolCallId") ?: return null
                // AG-UI allows a list of parts here; this backend sends the
                // text as one string (`api/agui.py`), and anything else is a
                // result this build does not read. The conversation, read
                // again when the run ends, still shows it.
                val content = read.optString("content") ?: return null
                AguiEvent.ToolCallResult(
                    messageId = messageId,
                    toolCallId = toolCallId,
                    content = content,
                    isError = read.isError(),
                )
            }
            "RUN_FINISHED" -> {
                val runId = read.optString("runId") ?: return null
                // **A cancellation is not a failure** (`docs/specs/wire.md`): a
                // run somebody stopped is this event with AG-UI's `cancelled`
                // outcome, and no outcome at all is a run that finished.
                val outcome = read["outcome"] as? JsonObject
                val named = outcome?.optString("type")
                AguiEvent.RunFinished(runId, named == "cancelled")
            }
            "RUN_ERROR" -> {
                // The code is what a client branches on and the message is a
                // fixed sentence of the backend's; neither is ever the run's
                // stored error.
                AguiEvent.RunError(read.optString("code") ?: "", read.optString("message") ?: "")
            }
            else -> null
        }
    }

    /** Whether that result says the tool failed. */
    private fun JsonObject.isError(): Boolean =
        (this["metadata"] as? JsonObject)?.get("isError") == JsonBoolean(true)
}
