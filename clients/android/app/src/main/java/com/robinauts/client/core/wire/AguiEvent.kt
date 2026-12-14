// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.core.wire

/**
 * The AG-UI events this backend emits, as one type each.
 *
 * The vocabulary is `docs/specs/wire.md` and what `api/agui.py` really
 * writes: a run started, a message opened, appended to and ended, the same
 * three for a stretch of thinking, a tool call started, its arguments, its
 * end and its result, and one event saying the run is over.
 *
 * **What it does not know, it ignores.** AG-UI is a protocol with more in it
 * than this build uses, and a deployment newer than the client in front of it
 * will send events this has no case for. Ignoring them is what lets an answer
 * carry on arriving rather than stopping at the first unfamiliar word; a
 * stream always ends with an event that says the run is over, and those are
 * the three cases below that can never be dropped.
 */
sealed interface AguiEvent {
    /** The run opened. `threadId` is the conversation's id. */
    data class RunStarted(val threadId: String, val runId: String) : AguiEvent

    /** A message opened. */
    data class TextMessageStart(val messageId: String, val role: String) : AguiEvent

    /** A piece of a message's text. */
    data class TextMessageContent(val messageId: String, val delta: String) : AguiEvent

    /** A message ended. */
    data class TextMessageEnd(val messageId: String) : AguiEvent

    /** A stretch of thinking opened. */
    data class ReasoningMessageStart(val messageId: String) : AguiEvent

    /** A piece of a stretch of thinking. */
    data class ReasoningMessageContent(val messageId: String, val delta: String) : AguiEvent

    /** A stretch of thinking ended. */
    data class ReasoningMessageEnd(val messageId: String) : AguiEvent

    /**
     * A tool call opened.
     *
     * [toolCallId] is the call's id: the vendor's, carried as data, and what
     * a result names. [toolCallName] is the tool's full name,
     * `<server>__<tool>`.
     */
    data class ToolCallStart(
        val toolCallId: String,
        val toolCallName: String,
        val parentMessageId: String?,
    ) : AguiEvent

    /**
     * A piece of a call's arguments.
     *
     * The arguments arrive as one piece, since the engine hands them over
     * whole once it is about to run the call; a client built for arguments
     * that stream reads one piece as it reads several.
     */
    data class ToolCallArgs(val toolCallId: String, val delta: String) : AguiEvent

    /** A call's arguments ended. */
    data class ToolCallEnd(val toolCallId: String) : AguiEvent

    /**
     * A call's result, as it landed.
     *
     * [content] is the tool's text, to be rendered as data and never as
     * markup: it is text a model wrote and text an attacker influenced.
     */
    data class ToolCallResult(
        val messageId: String,
        val toolCallId: String,
        val content: String,
        val isError: Boolean,
    ) : AguiEvent

    /**
     * The run ended.
     *
     * [cancelled] is true when somebody stopped it: a cancellation is not a
     * failure (`docs/specs/wire.md`).
     */
    data class RunFinished(val runId: String, val cancelled: Boolean) : AguiEvent

    /**
     * The run ended badly.
     *
     * [code] is the turn's state where it ended in an error (`failed`, or
     * `interrupted`) and [message] is a fixed sentence of the backend's,
     * never the turn's stored error, which is written for an operator.
     */
    data class RunError(val code: String, val message: String) : AguiEvent
}

/**
 * The events that say a run is over, and after which nothing else arrives.
 *
 * Every stream ends with one (`docs/specs/wire.md`), which is what tells a
 * stream that finished from a connection that dropped — the first is the end
 * of the run and the second is something to re-attach to.
 */
fun AguiEvent.isTerminal(): Boolean = this is AguiEvent.RunFinished || this is AguiEvent.RunError
